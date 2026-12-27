package com.projectai.scaffoldapp.modules.rbac.facade;

import java.util.*;

public interface ResourceAccess {
    boolean covers(Access.Identity actor,String code,long owner,Object resource);

    default boolean permits(Access.Identity actor,Collection<String> codes,Guard.Combination mode,
                            long owner,Object resource) {
        if (codes.isEmpty() || resource==null || mode==null || mode==Guard.Combination.SINGLE && codes.size()!=1)
            return false;
        return mode==Guard.Combination.ANY
            ? codes.stream().anyMatch(c -> covers(actor,c,owner,resource))
            : codes.stream().allMatch(c -> covers(actor,c,owner,resource));
    }
}
