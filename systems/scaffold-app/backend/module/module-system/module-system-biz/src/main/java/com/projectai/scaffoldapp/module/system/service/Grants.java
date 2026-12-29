package com.projectai.scaffoldapp.module.system.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.projectai.scaffoldapp.module.system.api.*;
import com.projectai.scaffoldapp.module.system.dal.MemberMapper;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

@Service
public class Grants implements Access {
    private final JdbcTemplate db;
    private final Catalog catalog;
    private final MemberMapper members;

    public Grants(JdbcTemplate db,Catalog catalog,MemberMapper members) {
        this.db=db; this.catalog=catalog; this.members=members;
    }

    public long policyVersion() {
        return db.queryForObject("SELECT policy_version FROM sys_policy WHERE singleton=1",Long.class);
    }

    public Identity current(long memberId,String systemRole) {
        var member=members.byId(memberId);
        check(member!=null && member.enabled(),403);
        check("ADMIN".equals(systemRole) || "DEFAULT".equals(systemRole),503);
        Set<String> roles=new LinkedHashSet<>();
        List<Grant> grants=new ArrayList<>();
        // 内置角色只取本次核验结果，成员绑定表中即使残留同名记录也没有提权作用。
        db.query("""
            SELECT r.id,r.code,r.module_code,p.code AS permission_code,g.scope_type,g.scope_target
              FROM sys_role r
              LEFT JOIN sys_role_rule g ON r.id=g.role_id AND r.code<>'ADMIN'
              LEFT JOIN sys_permission p ON p.code=g.permission_code AND p.lifecycle='ACTIVE'
             WHERE r.enabled=1 AND (
                (r.role_type='SYSTEM' AND r.module_code='sys' AND r.code=?)
                OR (r.role_type IN ('CUSTOM','MODULE') AND UPPER(r.code) NOT IN ('ADMIN','DEFAULT')
                    AND EXISTS (SELECT 1 FROM sys_member_role b WHERE b.member_id=? AND b.role_id=r.id)))
             ORDER BY r.id,p.code
            """,rs -> {
                if (!catalog.enabled(rs.getString("module_code"))) return;
                String role=rs.getString("code");
                roles.add(role);
                String code=rs.getString("permission_code");
                if (code==null || !catalog.enabled(code) || Catalog.ADMIN_ONLY.contains(code)) return;
                var scope=new Scope(rs.getString("scope_type"),rs.getString("scope_target"));
                if (catalog.valid(code,scope)) grants.add(new Grant(code,rs.getString("id"),role,scope));
            },systemRole,memberId);
        check(roles.contains(systemRole),503);
        if ("ADMIN".equals(systemRole)) {
            var roleId=db.queryForObject("SELECT id FROM sys_role WHERE code='ADMIN'",String.class);
            for (var code:catalog.activePermissions(db))
                grants.add(new Grant(code,roleId,"ADMIN",new Scope("ALL","")));
        }
        return new Identity(memberId,roles,grants);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void ensureUnreferenced(Scope target) {
        catalog.lock(target);
        check(db.queryForList("SELECT role_id FROM sys_role_rule WHERE scope_type=? AND scope_target=? FOR UPDATE",
            target.scopeType(),target.scopeTarget()).isEmpty(),409);
    }
}
