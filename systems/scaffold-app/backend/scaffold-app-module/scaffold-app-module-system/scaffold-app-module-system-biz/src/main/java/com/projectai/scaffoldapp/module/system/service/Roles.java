package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import static com.projectai.scaffoldapp.common.web.Pages.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import org.springframework.stereotype.Service;
import com.projectai.scaffoldapp.common.web.Pages;

@Service
public class Roles {
    public record Rule(String permissionCode,String scopeType,String scopeTarget) {
        public Rule {
            required(permissionCode,100);
            if (scopeType==null) scopeType="ALL";
            if (scopeTarget==null) scopeTarget="";
            check(scopeType.length()<=64 && scopeTarget.length()<=128,400);
        }
    }
    public record Role(String id,String code,String name,String description,String roleType,boolean enabled,
                       String version,long memberCount) {}
    public record Create(String code,String name,String description,String sourceId,String sourceVersion,String reason) {}
    public record Edit(String name,String description,Boolean enabled,String reason) {}
    private final JdbcTemplate db;
    private final Changes changes;
    private final Catalog catalog;
    private final DateTimeIdGenerator ids;

    public Roles(JdbcTemplate db,Changes changes,Catalog catalog,DateTimeIdGenerator ids) {
        this.db=db; this.changes=changes; this.catalog=catalog; this.ids=ids;
    }

    public Pages.Page<Role> list(String cursor,int limit,String id) {
        var rows=db.query("""
            SELECT id,code,name,description,role_type,enabled,row_version,
              (SELECT COUNT(*) FROM sys_member_role WHERE role_id=r.id)
            FROM sys_role r WHERE id>? AND (? IS NULL OR id=?) ORDER BY id LIMIT ?
            """,(rs,n) -> new Role(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
            rs.getString(5),rs.getBoolean(6),rs.getString(7),rs.getLong(8)),
            after(cursor),id,id==null?null:localId(id),size(limit)+1);
        return page(rows,limit,Role::id);
    }

    public Role role(String id) {
        var rows=list(null,1,id).items();
        check(!rows.isEmpty(),404);
        return rows.getFirst();
    }

    public List<Rule> rules(long id) {
        return db.query("""
            SELECT permission_code,scope_type,scope_target FROM sys_role_rule
            WHERE role_id=? ORDER BY permission_code,scope_type,scope_target
            """,(rs,n) -> new Rule(rs.getString(1),rs.getString(2),rs.getString(3)),id);
    }

    public List<Rule> displayedRules(Role role) {
        return "ADMIN".equals(role.code()) ? catalog.activePermissions(db).stream()
                .map(code->new Rule(code,"ALL","")).toList() : rules(localId(role.id()));
    }

    private Role locked(String id) {
        long roleId=localId(id);
        check(!db.queryForList("SELECT id FROM sys_role WHERE id=? FOR UPDATE",roleId).isEmpty(),404);
        var role=role(id);
        check("CUSTOM".equals(role.roleType()),403);
        return role;
    }

    public Object create(Actor actor,Create input) {
        boolean copy=input.sourceId()!=null;
        check(copy==(input.sourceVersion()!=null),400);
        List<Long> extraRoles=copy ? List.of(localId(input.sourceId())) : List.of();
        return changes.write(actor,"sys.role.write","role.create","role","new",input.reason(),extraRoles,() -> {
            check(required(input.code(),64).matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}") &&
                input.code().equals(input.code().strip()) && !Catalog.builtin(input.code()),400);
            String name=required(input.name(),80);
            check(input.description()==null || input.description().length()<=255,400);
            List<Rule> source=List.of();
            if (copy) {
                check(actor.identity().has("sys.role.grant"),403);
                var original=locked(input.sourceId());
                check(original.version().equals(input.sourceVersion()),412);
                var existing=rules(localId(input.sourceId()));
                check(existing.stream().noneMatch(r -> Catalog.ADMIN_ONLY.contains(r.permissionCode())),403);
                source=existing.stream().filter(r -> catalog.enabled(r.permissionCode())
                    && catalog.valid(r.permissionCode(),new Access.Scope(r.scopeType(),r.scopeTarget()))
                    && db.queryForObject("SELECT COUNT(*) FROM sys_permission WHERE code=? AND lifecycle='ACTIVE'",
                        Integer.class,r.permissionCode())==1).toList();
            }
            long id=ids.nextId();
            db.update("""
                INSERT INTO sys_role(id,code,name,description,module_code,role_type,enabled,created_at,updated_at)
                VALUES(?,?,?,?,'sys','CUSTOM',?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,id,input.code(),name,input.description(),!copy);
            replace(id,source,null);
            return new Changes.Changed<>(result(id,1),""+id,Map.of("code",input.code(),"rules",source,"enabled",!copy));
        });
    }

    public Map<String,Object> edit(Actor actor,String id,String etag,Edit input,boolean delete) {
        long roleId=localId(id);
        return changes.write(actor,"sys.role.write",delete?"role.delete":"role.edit","role",id,input.reason(),List.of(roleId),() -> {
            var old=locked(id);
            long version=number(old.version());
            match(etag,version);
            if (delete) {
                check(!old.enabled() && old.memberCount()==0 && rules(roleId).isEmpty(),409);
                db.update("DELETE FROM sys_role WHERE id=?",roleId);
                return new Changes.Changed<>(Map.<String,Object>of("id",id),id,Map.of("before",old.code()));
            }
            check(input.name()!=null || input.description()!=null || input.enabled()!=null,400);
            String name=input.name()==null?old.name():required(input.name(),80);
            check(input.description()==null || input.description().length()<=255,400);
            boolean enabled=input.enabled()==null?old.enabled():input.enabled();
            db.update("""
                UPDATE sys_role SET name=?,description=COALESCE(?,description),enabled=?,
                    row_version=row_version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """,name,input.description(),enabled,roleId);
            return new Changes.Changed<>(result(roleId,version+1),id,Map.of("before",old,"after",role(id)));
        });
    }

    public Map<String,Object> grant(Actor actor,String id,String etag,List<Rule> wanted,String reason) {
        long roleId=localId(id);
        // 在业务加锁前做基础结构检查并拆批预留规则主键，避免持锁跨秒等待。
        long[] preallocated=null;
        if (wanted!=null && wanted.stream().noneMatch(Objects::isNull)
                && new HashSet<>(wanted).size()==wanted.size() && !wanted.isEmpty()) {
            preallocated=reserveRuleIds(wanted.size());
        }
        final long[] reserved=preallocated;
        return changes.write(actor,"sys.role.grant","role.rules","role",id,reason,List.of(roleId),() -> {
            var target=role(id);
            boolean initial="DEFAULT".equals(target.code()) && "SYSTEM".equals(target.roleType());
            check(initial || "CUSTOM".equals(target.roleType()),403);
            long version=number(target.version());
            match(etag,version);
            check(wanted!=null && wanted.stream().noneMatch(Objects::isNull),400);
            if (initial) check(wanted.stream().map(Rule::permissionCode).collect(java.util.stream.Collectors.toSet())
                    .containsAll(Catalog.BASE),400);
            var before=rules(roleId);
            replace(roleId,wanted,reserved);
            db.update("UPDATE sys_role SET row_version=row_version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",roleId);
            return new Changes.Changed<>(result(roleId,version+1),id,Map.of("before",before,"after",wanted));
        });
    }

    private long[] reserveRuleIds(int total) {
        long[] result=new long[total];
        int offset=0;
        while (offset<total) {
            int chunk=Math.min(10_000,total-offset);
            long[] batch=ids.nextIds(chunk);
            System.arraycopy(batch,0,result,offset,chunk);
            offset+=chunk;
        }
        return result;
    }

    private void replace(long id,List<Rule> wanted,long[] preallocated) {
        check(new HashSet<>(wanted).size()==wanted.size(),400);
        var codes=new TreeSet<String>();
        wanted.forEach(r -> codes.add(r.permissionCode()));
        for (String code:codes) {
            check(!Catalog.ADMIN_ONLY.contains(code),403);
            check(catalog.enabled(code) && db.queryForList(
                "SELECT code FROM sys_permission WHERE code=? AND lifecycle='ACTIVE' FOR UPDATE",code).size()==1,409);
            var op=catalog.operation(code);
            var owners=db.queryForList("SELECT owner_route_key FROM sys_menu WHERE permission_code=?",String.class,code);
            if (!owners.isEmpty()) {
                var page=catalog.page(owners.getFirst());
                check(page!=null && codes.contains(page.query()) && (op==null || page.key().equals(op.page())),400);
            } else check(op!=null && (catalog.query(code) || op.page()==null),409);
        }
        for (Rule rule:wanted) {
            var scope=new Access.Scope(rule.scopeType(),rule.scopeTarget());
            catalog.lock(scope);
            check(catalog.valid(rule.permissionCode(),scope),400);
        }
        db.update("DELETE FROM sys_role_rule WHERE role_id=?",id);
        if (!wanted.isEmpty()) {
            long[] ruleIds=preallocated!=null ? preallocated : reserveRuleIds(wanted.size());
            int index=0;
            for (Rule r:wanted) db.update("""
                INSERT INTO sys_role_rule(id,role_id,permission_code,scope_type,scope_target) VALUES(?,?,?,?,?)
                """,ruleIds[index++],id,r.permissionCode(),r.scopeType(),r.scopeTarget());
        }
    }
}
