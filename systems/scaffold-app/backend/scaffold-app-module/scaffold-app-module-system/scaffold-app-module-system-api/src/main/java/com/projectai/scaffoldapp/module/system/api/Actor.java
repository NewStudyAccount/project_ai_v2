package com.projectai.scaffoldapp.module.system.api;

import com.projectai.scaffoldapp.common.core.security.TokenClaims;

public record Actor(TokenClaims token,Access.Identity identity,String trace) {
    public long id() { return identity.memberId(); }
    public boolean admin() { return identity.admin(); }
}
