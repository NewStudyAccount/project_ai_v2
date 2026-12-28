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
    private final Access access;
    private final DateTimeIdGenerator ids;
    private final String issuer;

    public Members(JdbcTemplate db,MemberMapper mapper,TransactionTemplate tx,Changes changes,Center center,
                   Access access,DateTimeIdGenerator ids,
                   @Value("${app.issuer}") String issuer) {
        this.db=db; this.mapper=mapper;
        this.tx=new TransactionTemplate(tx.getTransactionManager());
        this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.changes=changes; this.center=center;
        this.access=access; this.ids=ids; this.issuer=issuer;
    }

    public Access.Identity login(TokenClaims token,String trace) {
        String systemRole=center.active(token);
        check(issuer.equals(token.issuer()),401);
        var member=mapper.find(issuer,token.subject());
        long id=member==null?tx.execute(status -> enroll(token.subject())):member.id();
        return access.current(id,systemRole);
    }

    private long enroll(String subject) {
        var existing=db.queryForList("SELECT id FROM sys_member WHERE issuer=? AND subject=?",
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

    public record Candidate(String id,String displayName,boolean enrolled) {}

    public Pages.Page<Candidate> directory(Actor actor,String cursor,int limit) {
        var page=center.people(actor.token(),cursor,limit);
        var args=new ArrayList<Object>();
        args.add(issuer);
        for (var person:page.items()) args.add(person.id());
        var placeholders=String.join(",",Collections.nCopies(page.items().size(),"?"));
        var existing=page.items().isEmpty()?List.<String>of():db.queryForList(
                "SELECT subject FROM sys_member WHERE issuer=? AND subject IN ("+placeholders+")",String.class,args.toArray());
        return new Pages.Page<>(page.items().stream().map(person ->
                new Candidate(person.id(),person.displayName(),existing.contains(person.id()))).toList(),page.nextCursor());
    }

    public Map<String,Object> add(Actor actor,String subject,String reason) {
        check(center.names(actor.token(),List.of(required(subject,255))).containsKey(subject),404);
        return changes.write(actor,"sys.member.add","member.add","member","new",reason,() -> {
            long id=enroll(subject);
            return new Changes.Changed<>(result(id,mapper.byId(id).version()),""+id,Map.of("memberId",""+id));
        });
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Member(String id,boolean enabled,String version,String displayName,List<Role> roles,String systemRole,Boolean pendingEnabled) {}
    public record Role(String id,String code,String name,String roleType,boolean enabled,String version) {}
    public List<Role> roles(long id) {
        return db.query("""
            SELECT r.id,r.code,r.name,r.role_type,r.enabled,r.row_version FROM sys_role r
            JOIN sys_member_role m ON r.id=m.role_id WHERE m.member_id=? AND r.role_type<>'SYSTEM' ORDER BY r.id
            """,(rs,n) -> new Role(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getBoolean(5),rs.getString(6)),id);
    }

    public Pages.Page<Member> list(Actor actor,String cursor,int limit,String id,String roleId,Boolean enabled) {
        size(limit);
        String sql="SELECT id,issuer,subject,enabled,row_version,pending_enabled FROM sys_member WHERE issuer=? AND id>?";
        List<Object> params=new ArrayList<>();
        String filter=null;
        if (id!=null) { sql+=" AND id=?"; params.add(localId(id)); }
        if (roleId!=null) {
            var codes=db.queryForList("SELECT code FROM sys_role WHERE id=? AND role_type='SYSTEM'",String.class,localId(roleId));
            if (!codes.isEmpty()) {
                check(actor.admin(),403);
                filter=codes.getFirst();
            } else {
                sql+=" AND id IN (SELECT member_id FROM sys_member_role WHERE role_id=?)";
                params.add(localId(roleId));
            }
        }
        if (enabled!=null) { sql+=" AND enabled=?"; params.add(enabled); }
        long last=after(cursor);
        var result=new ArrayList<Member>();
        int batch=filter==null?limit+1:100;
        do {
            var args=new ArrayList<Object>(List.of(issuer,last));
            args.addAll(params);
            args.add(batch);
            var rows=db.query(sql+" ORDER BY id LIMIT ?",(rs,n) -> new Local(rs.getLong("id"),
                    rs.getString("subject"),rs.getBoolean("enabled"),rs.getString("row_version"),
                    rs.getObject("pending_enabled")==null?null:rs.getBoolean("pending_enabled")),args.toArray());
            if (rows.isEmpty()) break;
            var states=actor.admin()?center.roles(actor.token(),rows.stream().map(Local::subject).toList()):Map.<String,Center.RoleState>of();
            var selected=new ArrayList<Local>();
            for (var row:rows) {
                var state=states.get(row.subject());
                if (filter==null || state!=null && filter.equals(state.role())) selected.add(row);
                if (result.size()+selected.size()>limit) break;
            }
            var names=display(actor,selected.stream().map(Local::id).toList());
            for (var row:selected) {
                var state=states.get(row.subject());
                result.add(new Member(""+row.id(),row.enabled(),row.version(),names.get(row.id()),
                        roles(row.id()),state==null?null:state.role(),row.pending()));
            }
            last=rows.getLast().id();
            if (rows.size()<batch) break;
        } while(result.size()<=limit);
        return page(result,limit,Member::id);
    }

    private record Local(long id,String subject,boolean enabled,String version,Boolean pending) {}

    public Map<String,Long> counts(Actor actor) {
        check(actor.admin(),403);
        var counts=new HashMap<String,Long>();
        long last=0;
        while(true) {
            var rows=db.query("SELECT id,subject FROM sys_member WHERE issuer=? AND id>? ORDER BY id LIMIT 100",
                    (rs,n)->Map.entry(rs.getLong(1),rs.getString(2)),issuer,last);
            if (rows.isEmpty()) break;
            var states=center.roles(actor.token(),rows.stream().map(Map.Entry::getValue).toList());
            for (var row:states.values()) if(row.role()!=null) counts.merge(row.role(),1L,Long::sum);
            if(rows.size()<100) break;
            last=rows.getLast().getKey();
        }
        return counts;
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
        String visibility="已核验系统角色";
        if (center.directory(actor.token()) && issuer.equals(member.issuer()))
            visibility=center.names(actor.token(),List.of(member.subject())).isEmpty() ? "不可用用户" : "目录可见";
        check(issuer.equals(member.issuer()),404);
        var state=center.roles(actor.token(),List.of(member.subject())).get(member.subject());
        boolean authorized=state!=null && state.role()!=null;
        if (!authorized) visibility="未获系统授权";
        var identity=member.enabled() && authorized?access.current(id,state.role()):new Access.Identity(id,Set.of(),List.of());
        var entries=identity.grants().stream().map(Access.Grant::permissionCode).distinct().sorted()
            .map(code -> Map.of("permissionCode",code,"scopes",identity.scopes(code),"sources",
                identity.grants().stream().filter(g -> g.permissionCode().equals(code)).toList())).toList();
        return Map.of("computedAt",java.time.Instant.now(),"visibility",visibility,"permissions",entries);
    }

    private void bump(long id) {
        db.update("UPDATE sys_member SET row_version=row_version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",id);
    }
    private void grantWithRowId(long rowId,long id,long role,Long by,String reason) {
        db.update("""
            INSERT INTO sys_member_role(id,member_id,role_id,granted_by,granted_at,grant_reason)
            VALUES(?,?,?,?,UTC_TIMESTAMP(6),?)
            """,rowId,id,role,by,reason);
    }

    private Boolean pending(long id) {
        return db.queryForObject("SELECT pending_enabled FROM sys_member WHERE id=?",Boolean.class,id);
    }

    private record Pending(String subject,long version,boolean resume) {}

    // 两次短事务之间核对中心裁决。停用先排除候选，启用先恢复本地状态。
    private Map<String,Object> status(Actor actor,long id,String etag,boolean enabled,String reason) {
        var intent=changes.write(actor,"sys.member.status","member.status.request","member",""+id,reason,()->{
            var m=mapper.byId(id);
            check(m!=null && issuer.equals(m.issuer()),404);
            match(etag,m.version());
            var target=pending(id);
            check(target==null?m.enabled()!=enabled:target==enabled,409);
            long revision=m.version();
            if (target==null) {
                db.update("UPDATE sys_member SET pending_enabled=?,enabled=IF(?,1,enabled) WHERE id=?",enabled,enabled,id);
                bump(id);
                revision++;
            }
            return new Changes.Changed<>(new Pending(m.subject(),revision,target!=null),""+id,
                    Map.of("enabled",enabled,"memberVersion",""+revision));
        });
        String revision=Long.toString(intent.version());
        try {
            boolean confirmed=false;
            if (intent.resume()) {
                var state=center.roles(actor.token(),List.of(intent.subject())).get(intent.subject());
                check(state!=null,503);
                long remoteVersion=Long.parseLong(state.memberVersion());
                if (remoteVersion>intent.version()) throw new Problem(409);
                if (remoteVersion==intent.version()) {
                    check(state.blocked()!=enabled,503);
                    confirmed=true;
                }
            }
            if (!confirmed) center.availability(actor.token(),intent.subject(),enabled,revision);
        } catch (Problem failure) {
            // 仅在中心明确以 LAST_SYSTEM_ADMIN 拒绝停用时取消待办；版本冲突或响应不明时保留待办供人工核对。
            if (failure.status==409 && "LAST_SYSTEM_ADMIN".equals(failure.code) && !enabled)
                finish(actor,id,intent,false,false,reason);
            throw failure;
        }
        return finish(actor,id,intent,enabled,true,reason);
    }

    private Map<String,Object> finish(Actor actor,long id,Pending intent,boolean enabled,boolean accepted,String reason) {
        return changes.write(actor,"sys.member.status",accepted?"member.status":"member.status.cancel",
                "member",""+id,reason,()->{
            check(db.update("""
                    UPDATE sys_member SET enabled=?,pending_enabled=NULL,row_version=row_version+1,updated_at=UTC_TIMESTAMP(6)
                    WHERE id=? AND row_version=? AND pending_enabled=?
                    """,!accepted || enabled,id,intent.version(),enabled)==1,409);
            return new Changes.Changed<>(result(id,intent.version()+1),""+id,
                    Map.of("before",!enabled,"after",!accepted || enabled,"memberVersion",""+intent.version()));
        });
    }

    public record Binding(String id,String version) {}
    public Map<String,Object> update(Actor actor,long id,String etag,Boolean enabled,List<Binding> bindings,String reason) {
        if (bindings==null) {
            check(enabled!=null,400);
            return status(actor,id,etag,enabled,reason);
        }
        Map<Long,Long> requested=new TreeMap<>();
        for (Binding r:bindings) check(r!=null && requested.put(localId(r.id()),number(r.version()))==null,400);
        return changes.write(actor,"sys.member.grant","member.grant","member",""+id,reason,requested.keySet(),() -> {
            var member=mapper.byId(id);
            check(member!=null && issuer.equals(member.issuer()),404);
            match(etag,member.version());
            check(pending(id)==null,409);
            Map<String,Object> diff=new LinkedHashMap<>();
            Set<Long> old=new TreeSet<>(db.queryForList("SELECT role_id FROM sys_member_role WHERE member_id=? ORDER BY role_id FOR UPDATE",Long.class,id));
            for (var entry:requested.entrySet()) {
                var selected=db.queryForList("SELECT enabled,row_version,role_type FROM sys_role WHERE id=?",entry.getKey());
                check(!selected.isEmpty() && entry.getValue().equals(((Number)selected.getFirst().get("row_version")).longValue()),412);
                check(!"SYSTEM".equals(selected.getFirst().get("role_type")),403);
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
            bump(id);
            return new Changes.Changed<>(result(id,member.version()+1),""+id,diff);
        });
    }
}
