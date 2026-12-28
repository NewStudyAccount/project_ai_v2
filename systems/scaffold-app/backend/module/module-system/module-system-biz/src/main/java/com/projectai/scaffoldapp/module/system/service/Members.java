package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.beans.factory.annotation.Value;
import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import com.projectai.scaffoldapp.module.audit.api.Audit;
import com.projectai.scaffoldapp.module.system.dal.MemberMapper;
import com.projectai.scaffoldapp.common.security.Center;
import com.projectai.scaffoldapp.common.web.Pages;

@Service
public class Members implements DisplayNames {
    private static final Logger log = LoggerFactory.getLogger(Members.class);
    private final JdbcTemplate db;
    private final MemberMapper mapper;
    private final TransactionTemplate tx;
    private final Changes changes;
    private final Center center;
    private final Audit audit;
    private final Access access;
    private final DateTimeIdGenerator ids;
    private final String first;
    private final String issuer;

    public Members(JdbcTemplate db,MemberMapper mapper,TransactionTemplate tx,Changes changes,Center center,
                   Audit audit,Access access,DateTimeIdGenerator ids,
                   @Value("${app.bootstrap-subject}") String first,
                   @Value("${app.issuer}") String issuer) {
        this.db=db; this.mapper=mapper; this.tx=tx; this.changes=changes; this.center=center;
        this.audit=audit; this.access=access; this.ids=ids; this.first=first; this.issuer=issuer;
    }

    @Value("${app.recovery.subject:}") private String replacement;
    @Value("${app.recovery.admin-ids:}") private String previous;
    @Value("${app.recovery.policy-version:0}") private long expectedVersion;
    @Value("${app.recovery.reason:}") private String recoveryReason;

    // 仅运维私有配置可启用。绑定预期策略版本，成功后旧配置自动失效。
    private void recover(long id,String trace) {
        String reason=required(recoveryReason,500);
        var old=Arrays.stream(previous.split(",")).map(s -> localId(s.strip())).distinct().sorted().toList();
        check(!old.contains(id),409);
        long adminRoleId=changes.adminRoleId();
        db.queryForList("SELECT id FROM sys_role WHERE id=? FOR UPDATE",adminRoleId);
        check(db.queryForObject("""
            SELECT COUNT(*) FROM sys_role
            WHERE id=? AND code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
            """,Integer.class,adminRoleId)==1,409);
        var actual=db.queryForList("SELECT member_id FROM sys_member_role WHERE role_id=? ORDER BY member_id FOR UPDATE",
            Long.class,adminRoleId);
        check(old.equals(actual),409);
        check(db.queryForObject("SELECT enabled FROM sys_member WHERE id=?",Boolean.class,id),403);
        check(db.update("""
            UPDATE sys_policy SET policy_version=policy_version+1,updated_at=UTC_TIMESTAMP(6)
             WHERE singleton=1 AND policy_version=? AND bootstrapped_at IS NOT NULL
            """,expectedVersion)==1,409);
        db.update("DELETE FROM sys_member_role WHERE role_id=?",adminRoleId);
        old.forEach(this::bump);
        grant(id,adminRoleId,null,reason);
        bump(id);
        audit.success(new Audit.Event(id,"OPERATOR","admin.recover","member",""+id,trace,reason,
            Map.of("before",old.stream().map(String::valueOf).toList(),"after",List.of(""+id))),changes.version());
    }

    public Access.Identity login(TokenClaims token,String trace) {
        String sub=token.subject();
        var member=mapper.find(issuer,sub);
        boolean bootstrap=first.equals(sub) && db.queryForObject(
            "SELECT bootstrapped_at IS NULL FROM sys_policy WHERE singleton=1",Boolean.class);
        boolean recovery=replacement.equals(sub) && expectedVersion>0 && expectedVersion==changes.version();
        if (member!=null && !bootstrap && !recovery) return access.current(member.id());
        center.active(token);
        long id=tx.execute(status -> {
            if (recovery) {
                var lockIds=new TreeSet<Long>();
                for (var old:previous.split(",")) lockIds.add(localId(old.strip()));
                if (member!=null) lockIds.add(member.id());
                for (long key:lockIds) db.queryForList("SELECT id FROM sys_member WHERE id=? FOR UPDATE",key);
            }
            long current=enroll(sub);
            if (recovery) recover(current,trace);
            if (bootstrap) {
                check(db.queryForObject("SELECT enabled FROM sys_member WHERE id=?",Boolean.class,current),403);
                long adminRoleId=changes.adminRoleId();
                db.queryForList("SELECT id FROM sys_role WHERE id=? FOR UPDATE",adminRoleId);
                check(db.queryForObject("""
                    SELECT COUNT(*) FROM sys_role
                    WHERE id=? AND code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
                    """,Integer.class,adminRoleId)==1,409);
                int changed=db.update("""
                    UPDATE sys_policy SET bootstrapped_at=UTC_TIMESTAMP(6),updated_at=UTC_TIMESTAMP(6),
                      policy_version=policy_version+1 WHERE singleton=1 AND bootstrapped_at IS NULL
                    """);
                if (changed==1) {
                    grant(current,adminRoleId,null,"一次性管理员引导");
                    bump(current);
                    audit.success(new Audit.Event(current,"BOOTSTRAP","bootstrap","member",""+current,trace,
                        "一次性管理员引导",Map.of("added",List.of("ADMIN"))),changes.version());
                }
            }
            return current;
        });
        if (bootstrap || recovery) changes.notifyChange();
        return access.current(id);
    }

    private long enroll(String subject) {
        var existing=db.queryForList("SELECT id FROM sys_member WHERE issuer=? AND subject=? FOR UPDATE",
            Long.class,issuer,subject);
        if (!existing.isEmpty()) return existing.getFirst();
        long candidate=ids.nextId();
        try {
            db.update("""
                INSERT INTO sys_member(id,issuer,subject,created_at,updated_at)
                VALUES(?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,candidate,issuer,subject);
            return candidate;
        } catch (DuplicateKeyException ex) {
            var raced=db.queryForList("SELECT id FROM sys_member WHERE issuer=? AND subject=? FOR UPDATE",
                Long.class,issuer,subject);
            if (!raced.isEmpty()) return raced.getFirst();
            log.error("成员建档主键冲突，非同一身份并发重复，candidate={}", candidate);
            throw ex;
        }
    }

    public Map<String,Object> add(Actor actor,String subject,String reason) {
        check(center.names(actor.token(),List.of(required(subject,255))).containsKey(subject),404);
        return changes.write(actor,"sys.member.add","member.add","member","new",reason,() -> {
            long id=enroll(subject);
            return new Changes.Changed<>(result(id,mapper.byId(id).version()),""+id,Map.of("memberId",""+id));
        });
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Member(String id,boolean enabled,String version,String displayName,List<Role> roles) {}
    public record Role(String id,String code,String name,String roleType,boolean enabled,String version) {}
    public List<Role> roles(long id) {
        return db.query("""
            SELECT r.id,r.code,r.name,r.role_type,r.enabled,r.row_version FROM sys_role r
            JOIN sys_member_role m ON r.id=m.role_id WHERE m.member_id=? ORDER BY r.id
            """,(rs,n) -> new Role(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getBoolean(5),rs.getString(6)),id);
    }

    public Pages.Page<Member> list(Actor actor,String cursor,int limit,String id,String roleId,Boolean enabled) {
        String sql="SELECT id,issuer,subject,enabled,row_version FROM sys_member WHERE id>?";
        List<Object> args=new ArrayList<>();
        args.add(after(cursor));
        if (id!=null) { sql+=" AND id=?"; args.add(localId(id)); }
        if (roleId!=null) {
            sql+=" AND id IN (SELECT member_id FROM sys_member_role WHERE role_id=?)";
            args.add(localId(roleId));
        }
        if (enabled!=null) { sql+=" AND enabled=?"; args.add(enabled); }
        args.add(size(limit)+1);
        var rows=db.query(sql+" ORDER BY id LIMIT ?",(rs,n) -> new MemberMapper.Member(rs.getLong(1),
            rs.getString(2),rs.getString(3),rs.getBoolean(4),rs.getLong(5)),args.toArray());
        var page=page(rows,limit,m -> ""+m.id());
        var names=display(actor,page.items().stream().map(MemberMapper.Member::id).toList());
        return new Pages.Page<>(page.items().stream().map(m -> new Member(""+m.id(),m.enabled(),""+m.version(),
            names.get(m.id()),roles(m.id()))).toList(),page.nextCursor());
    }

    public Map<Long,String> display(Actor actor,List<Long> ids) {
        if (ids.isEmpty() || !actor.identity().has("sys.member.read") || !center.directory(actor.token())) return Map.of();
        Map<Long,String> subjects=new HashMap<>();
        var placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));
        var args=new ArrayList<Object>(ids);
        args.add(issuer);
        db.query("SELECT id,subject FROM sys_member WHERE id IN ("+placeholders+") AND issuer=?",
            rs -> { subjects.put(rs.getLong(1),rs.getString(2)); },args.toArray());
        var names=center.names(actor.token(),subjects.values());
        subjects.replaceAll((k,v) -> names.getOrDefault(v,"不可用用户"));
        return subjects;
    }

    public Map<String,Object> effective(Actor actor,long id) {
        var member=mapper.byId(id);
        check(member!=null,404);
        String visibility="仅本地授权结果";
        if (center.directory(actor.token()) && issuer.equals(member.issuer()))
            visibility=center.names(actor.token(),List.of(member.subject())).isEmpty() ? "不可用用户" : "目录可见";
        var identity=member.enabled()?access.current(id):new Access.Identity(id,Set.of(),List.of());
        var entries=identity.grants().stream().map(Access.Grant::permissionCode).distinct().sorted()
            .map(code -> Map.of("permissionCode",code,"scopes",identity.scopes(code),"sources",
                identity.grants().stream().filter(g -> g.permissionCode().equals(code)).toList())).toList();
        return Map.of("computedAt",java.time.Instant.now(),"visibility",visibility,"permissions",entries);
    }

    private void bump(long id) {
        db.update("UPDATE sys_member SET row_version=row_version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",id);
    }
    private void grant(long id,long role,Long by,String reason) {
        grantWithRowId(ids.nextId(),id,role,by,reason);
    }
    private void grantWithRowId(long rowId,long id,long role,Long by,String reason) {
        db.update("""
            INSERT INTO sys_member_role(id,member_id,role_id,granted_by,granted_at,grant_reason)
            VALUES(?,?,?,?,UTC_TIMESTAMP(6),?)
            """,rowId,id,role,by,reason);
    }

    private List<String> admins(long except,long adminRoleId) {
        return db.queryForList("""
            SELECT m.subject FROM sys_member m JOIN sys_member_role b ON m.id=b.member_id
            WHERE m.enabled=1 AND b.role_id=? AND m.id<>? AND m.issuer=? ORDER BY m.id
            """,String.class,adminRoleId,except,issuer);
    }

    public record Binding(String id,String version) {}
    public Map<String,Object> update(Actor actor,long id,String etag,Boolean enabled,List<Binding> bindings,String reason) {
        boolean assign=bindings!=null;
        Map<Long,Long> requested=new TreeMap<>();
        if (assign) for (Binding r:bindings) check(r!=null && requested.put(localId(r.id()),number(r.version()))==null,400);
        long adminRoleId=changes.adminRoleId();
        boolean selfRemoval=id==actor.id() && (assign ? !requested.containsKey(adminRoleId) : Boolean.FALSE.equals(enabled));
        Set<String> confirmed=selfRemoval && center.directory(actor.token()) ?
            center.names(actor.token(),admins(id,adminRoleId)).keySet():Set.of();
        String action=assign?"member.grant":"member.status";
        return changes.write(actor,"sys."+action,action,"member",""+id,reason,requested.keySet(),() -> {
            var member=mapper.byId(id);
            check(member!=null,404);
            match(etag,member.version());
            long lockedAdminId=changes.adminRoleId();
            if (selfRemoval) check(admins(id,lockedAdminId).stream().anyMatch(confirmed::contains),409);
            Map<String,Object> diff=new LinkedHashMap<>();
            if (!assign) {
                check(enabled!=null,400);
                db.update("UPDATE sys_member SET enabled=? WHERE id=?",enabled,id);
                diff.put("before",member.enabled());
                diff.put("after",enabled);
            } else {
                Set<Long> old=new TreeSet<>(db.queryForList("SELECT role_id FROM sys_member_role WHERE member_id=? ORDER BY role_id FOR UPDATE",Long.class,id));
                for (var entry:requested.entrySet()) {
                    var selected=db.queryForList("SELECT enabled,row_version FROM sys_role WHERE id=?",entry.getKey());
                    check(!selected.isEmpty() && entry.getValue().equals(((Number)selected.getFirst().get("row_version")).longValue()),412);
                    check(old.contains(entry.getKey()) || "1".equals(selected.getFirst().get("enabled").toString()),409);
                }
                for (long role:old) if (!requested.containsKey(role))
                    db.update("DELETE FROM sys_member_role WHERE member_id=? AND role_id=?",id,role);
                List<Long> toAdd=requested.keySet().stream().filter(role -> !old.contains(role)).toList();
                if (!toAdd.isEmpty()) {
                    long[] rowIds=ids.nextIds(toAdd.size());
                    for (int i=0;i<toAdd.size();i++) grantWithRowId(rowIds[i],id,toAdd.get(i),actor.id(),reason);
                }
                diff.put("before",old.stream().map(String::valueOf).toList());
                diff.put("after",requested.keySet().stream().map(String::valueOf).toList());
            }
            bump(id);
            return new Changes.Changed<>(result(id,member.version()+1),""+id,diff);
        });
    }
}
