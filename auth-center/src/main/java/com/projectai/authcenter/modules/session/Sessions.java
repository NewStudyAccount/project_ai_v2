package com.projectai.authcenter.modules.session;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;

import com.projectai.authcenter.modules.user.Accounts;
import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.Problem;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class Sessions {
    private final DateTimeIdGenerator generator;
    public record Login(String sessionId, String userId, long securityVersion, Instant expiresAt, byte[] fingerprint) {}
    public record Device(String sessionId, String deviceLabel, Instant createdAt, Instant lastSeenAt,
                         Instant expiresAt, boolean current) {}
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final RedisSessionRepository sessions;
    private final CenterProperties props;

    private final Accounts accounts;

    public Sessions(JdbcTemplate db, StringRedisTemplate redis, RedisSessionRepository sessions, CenterProperties props, DateTimeIdGenerator generator, Accounts accounts) {
        this.accounts = accounts;
        this.generator = generator;
        this.db=db;
        this.redis=redis;
        this.sessions=sessions;
        this.props=props;
    }

    private String index(String id) { return props.namespace("session")+":index:"+id; }

    public Login create(String user, long version, String cookie, String label) {
        var account = accounts.lock(user);
        if (!account.active() || account.securityVersion() != version) throw Problem.invalidToken();
        long rowId = generator.nextId();
        String id = Long.toString(rowId);
        Instant expires=Instant.now().plus(props.sessionLifetime()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        byte[] fp=Fingerprints.digest(cookie);
        db.update("""
                INSERT INTO ac_sso_session(id,sso_session_id,session_id_fingerprint,user_id,user_security_version,
                device_label,created_at,last_seen_at,expires_at) VALUES(?,?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),?)
                """,rowId,id,fp,user,version,label,expires);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    redis.delete(index(id));
                    sessions.deleteById(cookie);
                }
            }
        });
        redis.opsForValue().set(index(id),cookie,Duration.between(Instant.now(),expires));
        return new Login(id,user,version,expires,fp);
    }

    public boolean open(String id,String user) {
        return !db.queryForList("""
                SELECT sso_session_id FROM ac_sso_session WHERE sso_session_id=? AND user_id=?
                AND revoked_at IS NULL FOR UPDATE
                """,String.class,id,user).isEmpty();
    }

    public Optional<Login> lock(String id, String user) {
        return db.query("""
                SELECT * FROM ac_sso_session WHERE sso_session_id=? AND user_id=? AND revoked_at IS NULL
                AND expires_at>UTC_TIMESTAMP(6) FOR UPDATE
                """,(rs,i)->new Login(id,user,rs.getLong("user_security_version"),
                rs.getTimestamp("expires_at").toInstant(),rs.getBytes("session_id_fingerprint")),id,user).stream().findFirst();
    }

    public boolean present(Login login) {
        String cookie=redis.opsForValue().get(index(login.sessionId()));
        if (cookie==null || !MessageDigest.isEqual(login.fingerprint(),Fingerprints.digest(cookie))) return false;
        org.springframework.session.Session session=sessions.findById(cookie);
        return session!=null && login.userId().equals(session.getAttribute("subject"))
                && login.sessionId().equals(session.getAttribute("logicalId"));
    }

    public void touch(String id) {
        db.update("UPDATE ac_sso_session SET last_seen_at=UTC_TIMESTAMP(6) WHERE sso_session_id=?",id);
    }

    public List<Device> devices(String user, String current, String after, int limit) {
        return db.query("""
                SELECT * FROM ac_sso_session WHERE user_id=? AND sso_session_id>? AND revoked_at IS NULL
                AND expires_at>UTC_TIMESTAMP(6) ORDER BY sso_session_id LIMIT ?
                """,(rs,i)->new Device(rs.getString(1),rs.getString("device_label"),rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("last_seen_at").toInstant(),rs.getTimestamp("expires_at").toInstant(),
                rs.getString(1).equals(current)),user,after,limit);
    }

    public void revoke(String user, String session) {
        if (session!=null && !Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM ac_sso_session WHERE user_id=? AND sso_session_id=?)",
                Boolean.class,user,session))) throw Problem.missing();
        while (true) {
            List<String> ids=db.queryForList("""
                    SELECT sso_session_id FROM ac_sso_session WHERE user_id=? AND revoked_at IS NULL
                    AND (? IS NULL OR sso_session_id=?) ORDER BY sso_session_id LIMIT 200 FOR UPDATE
                    """,String.class,user,session,session);
            for (String id : ids) {
                db.update("UPDATE ac_sso_session SET revoked_at=UTC_TIMESTAMP(6),row_version=row_version+1 WHERE sso_session_id=?",id);
                db.update("INSERT INTO ac_session_cleanup(id,sso_session_id,next_retry_at,created_at) VALUES(?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",generator.nextId(),id);
            }
            if (ids.size()<200) break;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) clean();
            }
        });
    }

    public int purge() {
        return db.update("""
                DELETE FROM ac_sso_session WHERE expires_at<=UTC_TIMESTAMP(6)-INTERVAL 30 DAY
                AND NOT EXISTS(SELECT 1 FROM ac_session_cleanup c WHERE c.sso_session_id=ac_sso_session.sso_session_id)
                AND NOT EXISTS(SELECT 1 FROM ac_authorization_binding b WHERE b.sso_session_id=ac_sso_session.sso_session_id)
                ORDER BY expires_at LIMIT 500
                """);
    }

    @Scheduled(initialDelay=30000,fixedDelay=10000)
    public void clean() {
        try {
            var jobs=db.query("""
                    SELECT c.sso_session_id,c.attempts,s.expires_at,s.session_id_fingerprint FROM ac_session_cleanup c
                    JOIN ac_sso_session s USING(sso_session_id) WHERE next_retry_at<=UTC_TIMESTAMP(6)
                    ORDER BY next_retry_at LIMIT 100
                    """,(rs,i)->new Job(rs.getString(1),rs.getInt(2),rs.getTimestamp(3).toInstant(),rs.getBytes(4)));
            for (Job job: jobs) clear(job);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(Sessions.class).error("清理队列读取失败，将重试 {}",e.getClass().getSimpleName());
        }
    }

    private record Job(String id, int attempts, Instant expires, byte[] fingerprint) {}
    private void clear(Job job) {
        try {
            if (Instant.now().isBefore(job.expires())) {
                String cookie=redis.opsForValue().get(index(job.id()));
                if (cookie!=null && MessageDigest.isEqual(job.fingerprint(),Fingerprints.digest(cookie))) {
                    sessions.deleteById(cookie);
                }
                redis.delete(index(job.id()));
            }
            db.update("DELETE FROM ac_session_cleanup WHERE sso_session_id=?",job.id());
        } catch (RuntimeException failure) {
            int delay=Math.min(600,10 << Math.min(6,job.attempts()));
            db.update("""
                    UPDATE ac_session_cleanup SET attempts=attempts+1,next_retry_at=TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6))
                    WHERE sso_session_id=? AND attempts=?
                    """,delay,job.id(),job.attempts());
            if (job.attempts()>=4) LoggerFactory.getLogger(Sessions.class).error("会话清理连续失败 {}",job.id());
        }
    }
}
