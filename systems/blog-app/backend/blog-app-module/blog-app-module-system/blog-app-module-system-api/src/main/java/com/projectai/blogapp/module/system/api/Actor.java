package com.projectai.blogapp.module.system.api;

import com.projectai.blogapp.common.core.security.TokenClaims;

public record Actor(TokenClaims token,Access.Identity identity,String trace) {
    public long id() { return identity.memberId(); }
    public boolean admin() { return identity.admin(); }
}
