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

    public Identity current(long memberId) {
        var member=members.byId(memberId);
        check(member!=null && member.enabled(),403);
        Set<String> roles=new LinkedHashSet<>();
        List<Grant> grants=new ArrayList<>();
        db.query("""
            SELECT r.id,r.code,r.module_code,p.code AS permission_code,g.scope_type,g.scope_target
              FROM sys_member_role b JOIN sys_role r ON b.role_id=r.id AND r.enabled=1
              LEFT JOIN sys_role_rule g ON r.id=g.role_id
              LEFT JOIN sys_permission p ON p.code=g.permission_code AND p.lifecycle='ACTIVE'
             WHERE b.member_id=? ORDER BY r.id,p.code
            """,rs -> {
                if (!catalog.enabled(rs.getString("module_code"))) return;
                String role=rs.getString("code");
                roles.add(role);
                String code=rs.getString("permission_code");
                if (code==null || !catalog.enabled(code)) return;
                if (Catalog.ADMIN_ONLY.contains(code) && !"ADMIN".equals(role)) return;
                if ("ADMIN".equals(role) && !(Catalog.ADMIN_ONLY.contains(code) || code.startsWith("sys.") && catalog.query(code))) return;
                var scope=new Scope(rs.getString("scope_type"),rs.getString("scope_target"));
                if (catalog.valid(code,scope)) grants.add(new Grant(code,rs.getString("id"),role,scope));
            },memberId);
        return new Identity(memberId,roles,grants);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void ensureUnreferenced(Scope target) {
        catalog.lock(target);
        check(db.queryForList("SELECT role_id FROM sys_role_rule WHERE scope_type=? AND scope_target=? FOR UPDATE",
            target.scopeType(),target.scopeTarget()).isEmpty(),409);
    }
}
