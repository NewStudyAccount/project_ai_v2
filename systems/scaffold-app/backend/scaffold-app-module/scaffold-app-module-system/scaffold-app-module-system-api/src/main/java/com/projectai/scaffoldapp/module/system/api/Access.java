package com.projectai.scaffoldapp.module.system.api;

import java.util.*;

public interface Access {
    record Scope(String scopeType,String scopeTarget) {}
    record Grant(String permissionCode,String roleId,String roleCode,Scope scope) {}
    record Identity(long memberId,Set<String> roles,List<Grant> grants) {
        public Identity {
            roles = Set.copyOf(roles);
            grants = List.copyOf(grants);
        }
        public boolean admin() { return roles.contains("ADMIN"); }
        public boolean has(String code) { return grants.stream().anyMatch(g -> g.permissionCode().equals(code)); }
        public Set<Scope> scopes(String code) {
            Set<Scope> result = new LinkedHashSet<>();
            for (Grant g : grants) if (g.permissionCode().equals(code)) result.add(g.scope());
            return Set.copyOf(result);
        }
    }
    Identity current(long memberId,String systemRole);
    long policyVersion();
    void ensureUnreferenced(Scope target);
}
