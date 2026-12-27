package com.projectai.scaffoldapp.modules.rbac.facade;

import java.util.*;
import com.projectai.scaffoldapp.modules.rbac.facade.Access.*;

public interface Extension {
    String module();
    boolean enabled();
    List<Page> pages();
    List<Operation> operations();
    default List<ModuleRole> roles() { return List.of(); }
    default Map<String,Resolver> resolvers() { return Map.of(); }

    record Page(String key,String name,String query,String icon) {}
    record Operation(String code,String page,Set<String> ranges) {
        public Operation { ranges=Set.copyOf(ranges); }
    }
    record ModuleRole(String code,Set<String> permissions) {
        public ModuleRole { permissions=Set.copyOf(permissions); }
    }
    interface Resolver {
        boolean valid(String target);
        boolean covers(String target,Object resource);
        void lock(String target);
    }
}
