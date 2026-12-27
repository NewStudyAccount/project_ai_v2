package com.projectai.scaffoldapp.modules.rbac.facade;

import org.springframework.security.oauth2.jwt.Jwt;
public record Actor(Jwt jwt,Access.Identity identity,String trace) {
    public long id() { return identity.memberId(); }
    public boolean admin() { return identity.admin(); }
}
