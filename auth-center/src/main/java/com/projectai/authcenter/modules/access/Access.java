package com.projectai.authcenter.modules.access;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.net.URI;
import java.util.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.projectai.authcenter.config.Problem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Access {
    private final DateTimeIdGenerator generator;
    public record Site(String id, String systemKey, String name, String entryUrl, String status,
                       long version, @JsonIgnore long securityVersion) {
        public boolean enabled() { return status.equals("ENABLED"); }
        public Entry entry() { return new Entry(systemKey,name,entryUrl,status); }
    }
    public record Entry(String systemKey,String name,String entryUrl,String status) {}
    public record Grant(Entry system, boolean granted, long version) {}
    private final JdbcTemplate db;
    private static final RowMapper<Site> SITE=(r,i)->new Site(r.getString("system_id"),r.getString("system_key"),
            r.getString("name"),r.getString("entry_url"),r.getString("status"),r.getLong("row_version"),r.getLong("security_version"));

    public Access(JdbcTemplate db, DateTimeIdGenerator generator) {
        this.generator = generator;
        this.db = db;
    }

    public Site lock(String id) {
        return db.query("SELECT * FROM ac_system WHERE system_id=? FOR UPDATE",SITE,id)
                .stream().findFirst().orElseThrow(Problem::missing);
    }

    public List<Site> page(String after, int limit) {
        return search(null, null, after, limit);
    }

    public List<Site> search(String q, String status, String after, int limit) {
        String pattern = q == null ? null : "%" + q.toLowerCase(Locale.ROOT) + "%";
        return db.query("""
                SELECT * FROM ac_system
                WHERE system_id > ?
                  AND (? IS NULL OR status = ?)
                  AND (? IS NULL OR system_id LIKE ? OR system_key LIKE ? OR LOWER(name) LIKE ?)
                ORDER BY system_id LIMIT ?
                """, SITE, after, status, status, pattern, pattern, pattern, pattern, limit);
    }

    private void validate(String name,String url) {
        require(name!=null && !name.isBlank() && name.length()<=100 && url!=null && url.length()<=512 && !url.contains("*"));
        try {
            var uri=URI.create(url);
            require("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null && uri.getFragment()==null);
        } catch (IllegalArgumentException ex) { throw new Problem(400,"INVALID_REQUEST"); }
    }

    public Site create(String key,String name,String url) {
        require(key!=null && key.length()<=64 && key.matches("[a-z][a-z0-9]*(-[a-z0-9]+)*") && !key.equals("auth-center"));
        validate(name,url);
        long rowId = generator.nextId();
        String id = Long.toString(rowId);
        db.update("""
                INSERT INTO ac_system(id,system_id,system_key,name,entry_url,created_at,updated_at)
                VALUES(?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,rowId,id,key,name,url);
        return lock(id);
    }

    public Site edit(String id,long expected,String name,String entry) {
        Site site=lock(id);
        version(site.version(),expected);
        require(name!=null || entry!=null);
        if (name==null) name=site.name();
        if (entry==null) entry=site.entryUrl();
        validate(name,entry);
        db.update("UPDATE ac_system SET name=?,entry_url=?,row_version=row_version+1,updated_at=UTC_TIMESTAMP(6) WHERE system_id=?",name,entry,id);
        return lock(id);
    }

    public void status(String id, String status) {
        require(Set.of("ENABLED","DISABLED").contains(status));
        db.update("""
                UPDATE ac_system SET status=?,security_version=security_version+1,row_version=row_version+1,
                updated_at=UTC_TIMESTAMP(6) WHERE system_id=? AND status<>?
                """,status,id,status);
    }

    public List<Grant> matrix(String user) {
        return db.query("""
                SELECT s.*,a.granted,a.row_version access_version FROM ac_system s LEFT JOIN ac_user_system_access a
                ON s.system_id=a.system_id AND a.user_id=? ORDER BY s.system_key
                """,(r,i)->new Grant(SITE.mapRow(r,i).entry(),r.getBoolean("granted"),r.getLong("access_version")),user);
    }

    public Grant lockGrant(String user, Site site) {
        return db.query("SELECT granted,row_version FROM ac_user_system_access WHERE user_id=? AND system_id=? FOR UPDATE",
                (r,i)->new Grant(site.entry(),r.getBoolean(1),r.getLong(2)),user,site.id()).stream()
                .findFirst().orElse(new Grant(site.entry(),false,0));
    }

    public String change(String user,String key,boolean granted,long expected,String actor) {
        var site=db.query("SELECT * FROM ac_system WHERE system_key=? FOR UPDATE",SITE,key)
                .stream().findFirst().orElseThrow(Problem::missing);
        var old=lockGrant(user,site);
        version(old.version(),expected);
        if (granted==old.granted()) return null;
        if (expected==0) db.update("""
                INSERT INTO ac_user_system_access(id,user_id,system_id,granted,changed_by,changed_at)
                VALUES(?,?,?,1,?,UTC_TIMESTAMP(6))
                """,generator.nextId(),user,site.id(),actor);
        else db.update("""
                UPDATE ac_user_system_access SET granted=?,row_version=row_version+1,changed_by=?,changed_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND system_id=?
                """,granted,actor,user,site.id());
        return site.id();
    }

    public void revokeAll(String user,String actor) {
        db.update("""
                UPDATE ac_user_system_access SET granted=0,row_version=row_version+1,changed_by=?,changed_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND granted=1 ORDER BY system_id
                """,actor,user);
    }

    public Set<String> granted(String system,List<String> ids) {
        var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
        return new HashSet<>(sql.queryForList("""
                SELECT user_id FROM ac_user_system_access WHERE system_id=:system AND granted=1 AND user_id IN (:ids)
                """,Map.of("system",system,"ids",ids),String.class));
    }

    public List<String> candidates(String system,String after,int limit) {
        return db.queryForList("""
                SELECT user_id FROM ac_user_system_access WHERE system_id=? AND granted=1 AND user_id>?
                ORDER BY user_id LIMIT ?
                """,String.class,system,after,limit);
    }
}
