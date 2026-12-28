package com.projectai.authcenter.modules.access;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import com.projectai.authcenter.config.CenterProperties;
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
                       long version, boolean initialized, @JsonIgnore long securityVersion) {
        public boolean enabled() { return status.equals("ENABLED"); }
        public Entry entry() { return new Entry(systemKey,name,entryUrl,status); }
    }
    public record Entry(String systemKey,String name,String entryUrl,String status) {}
    public record Grant(Entry system, boolean granted, long version, String role, boolean implicit) {
        public Grant resolve(boolean centerAdmin) {
            return centerAdmin && !granted ? new Grant(system,true,version,"DEFAULT",true) : this;
        }
    }
    public record RoleState(String userId,String role,long version,boolean blocked,String memberVersion) {}
    public record Availability(RoleState state,boolean changed) {}
    public record Change(String systemId,String before,String after) {}
    public static String role(String value) {
        require("DEFAULT".equals(value) || "ADMIN".equals(value));
        return value;
    }
    private final JdbcTemplate db;
    private static final RowMapper<Site> SITE=(r,i)->new Site(r.getString("system_id"),r.getString("system_key"),
            r.getString("name"),r.getString("entry_url"),r.getString("status"),r.getLong("row_version"),r.getTimestamp("first_enabled_at")!=null,r.getLong("security_version"));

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
            require(CenterProperties.isHttpUrl(uri) && uri.getFragment()==null);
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
                UPDATE ac_system SET first_enabled_at=IF(?='ENABLED',COALESCE(first_enabled_at,UTC_TIMESTAMP(6)),first_enabled_at),
                status=?,security_version=security_version+1,row_version=row_version+1,
                updated_at=UTC_TIMESTAMP(6) WHERE system_id=? AND status<>?
                """,status,status,id,status);
    }

    public List<Grant> matrix(String user) {
        return db.query("""
                SELECT s.*,a.granted,a.role_code,a.row_version access_version FROM ac_system s LEFT JOIN ac_user_system_access a
                ON s.system_id=a.system_id AND a.user_id=? ORDER BY s.system_key
                """,(r,i)->new Grant(SITE.mapRow(r,i).entry(),r.getBoolean("granted"),r.getLong("access_version"),r.getString("role_code"),false),user);
    }

    public Grant lockGrant(String user, Site site) {
        return db.query("SELECT granted,row_version,role_code FROM ac_user_system_access WHERE user_id=? AND system_id=? FOR UPDATE",
                (r,i)->new Grant(site.entry(),r.getBoolean(1),r.getLong(2),r.getString(3),false),user,site.id()).stream()
                .findFirst().orElse(new Grant(site.entry(),false,0,null,false));
    }

    public Site byKey(String key) {
        return db.query("SELECT * FROM ac_system WHERE system_key=? FOR UPDATE",SITE,key)
                .stream().findFirst().orElseThrow(Problem::missing);
    }

    public List<Site> lockByKeys(Collection<String> keys) {
        if (keys.isEmpty()) return List.of();
        var ids = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db).queryForList(
                "SELECT system_id FROM ac_system WHERE system_key IN (:keys) ORDER BY system_id",
                Map.of("keys", keys), String.class);
        if (ids.size() != keys.size()) throw Problem.missing();
        return ids.stream().map(this::lock).toList();
    }

    // 所有减少管理员的路径都先锁住系统行，使用当前读判定剩余集合。
    public void ensureAdmin(String system) {
        var ids=db.queryForList("""
                SELECT a.user_id FROM ac_user_system_access a JOIN ac_user u ON u.user_id=a.user_id
                WHERE a.system_id=? AND a.granted=1 AND a.role_code='ADMIN'
                  AND a.local_blocked=0 AND u.status='ACTIVE' LIMIT 1 FOR UPDATE OF a
                """,String.class,system);
        if (ids.isEmpty()) throw new Problem(409,"LAST_SYSTEM_ADMIN");
    }

    public Change change(String user,Site site,String requested,long expected,String actor,boolean centerAdmin) {
        var old=lockGrant(user,site);
        version(old.version(),expected);
        if (requested!=null) role(requested);
        require(!centerAdmin || requested!=null);
        String next=centerAdmin && "DEFAULT".equals(requested)?null:requested;
        if (Objects.equals(old.resolve(centerAdmin).role(),requested)) return null;
        int changed=db.update("""
                UPDATE ac_user_system_access SET granted=?,role_code=?,row_version=row_version+1,
                  changed_by=?,changed_at=UTC_TIMESTAMP(6) WHERE user_id=? AND system_id=?
                """,next!=null,next,actor,user,site.id());
        if (changed==0) db.update("""
                INSERT INTO ac_user_system_access(id,user_id,system_id,granted,role_code,changed_by,changed_at)
                VALUES(?,?,?,1,?,?,UTC_TIMESTAMP(6))
                """,generator.nextId(),user,site.id(),next,actor);
        if ("ADMIN".equals(old.role())) ensureAdmin(site.id());
        return new Change(site.id(),old.resolve(centerAdmin).role(),requested);
    }

    public List<Grant> revokeAll(String user,String actor) {
        var before=matrix(user).stream().filter(Grant::granted).toList();
        var systems=db.queryForList("""
                SELECT system_id FROM ac_user_system_access WHERE user_id=? AND role_code='ADMIN'
                ORDER BY system_id
                """,String.class,user);
        systems.forEach(this::lock);
        db.update("""
                UPDATE ac_user_system_access SET granted=0,role_code=NULL,row_version=row_version+1,
                  changed_by=?,changed_at=UTC_TIMESTAMP(6) WHERE user_id=? AND granted=1 ORDER BY system_id
                """,actor,user);
        systems.forEach(this::ensureAdmin);
        return before;
    }

    public List<RoleState> states(String system,List<String> ids) {
        if (ids.isEmpty()) return List.of();
        return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db).query("""
                SELECT u.user_id,u.status,u.is_admin,a.role_code,
                  a.row_version,a.local_blocked,COALESCE(a.member_version,0) member_version
                FROM ac_user u LEFT JOIN ac_user_system_access a ON a.user_id=u.user_id AND a.system_id=:system
                WHERE u.user_id IN (:ids) ORDER BY u.user_id
                """,Map.of("system",system,"ids",ids),(r,i)->{
                    String explicit = r.getString("role_code");
                    String role = "ACTIVE".equals(r.getString("status"))
                            ? (explicit != null ? explicit : (r.getBoolean("is_admin") ? "DEFAULT" : null))
                            : null;
                    return new RoleState(r.getString("user_id"),role,
                            r.getLong("row_version"),r.getBoolean("local_blocked"),r.getString("member_version"));
                });
    }

    // LiveGrants 已锁住本站。保护标记与准入版本独立，隐式准入的版本从 0 起。
    public Availability availability(String system,String user,boolean enabled,long revision,String actor) {
        var old=states(system,List.of(user)).stream().findFirst().orElseThrow(Problem::missing);
        long previous=Long.parseLong(old.memberVersion());
        if (revision==previous && old.blocked()==!enabled) return new Availability(old,false);
        state(revision>previous);
        if (db.update("""
                UPDATE ac_user_system_access SET local_blocked=?,member_version=? WHERE user_id=? AND system_id=?
                """,!enabled,revision,user,system)==0) {
            db.update("""
                INSERT INTO ac_user_system_access
                (id,user_id,system_id,granted,row_version,local_blocked,member_version,changed_by,changed_at)
                VALUES (?,?,?,0,0,?,?,?,UTC_TIMESTAMP(6))
                """,generator.nextId(),user,system,!enabled,revision,actor);
        }
        if (!enabled) ensureAdmin(system);
        return new Availability(new RoleState(user,old.role(),old.version(),!enabled,Long.toString(revision)),true);
    }

    public Set<String> granted(String system,List<String> ids) {
        var visible=new HashSet<String>();
        for(var item:states(system,ids)) if(item.role()!=null) visible.add(item.userId());
        return visible;
    }

    public List<String> candidates(String system,String after,int limit) {
        return db.queryForList("""
                SELECT u.user_id FROM ac_user u LEFT JOIN ac_user_system_access a
                  ON a.user_id=u.user_id AND a.system_id=?
                WHERE u.status='ACTIVE' AND (u.is_admin=1 OR a.granted=1) AND u.user_id>?
                ORDER BY u.user_id LIMIT ?
                """,String.class,system,after,limit);
    }
}
