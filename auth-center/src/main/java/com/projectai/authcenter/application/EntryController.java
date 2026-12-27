package com.projectai.authcenter.application;

import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EntryController {
    private final com.projectai.authcenter.modules.protocol.SigningKeys signing;
    private final AccountPage page;

    EntryController(com.projectai.authcenter.modules.protocol.SigningKeys signing, AccountPage page) {
        this.page = page;
        this.signing = signing;
    }

    @GetMapping("/.well-known/openid-configuration")
    Object discovery() { return signing.discovery(); }

    @GetMapping("/oauth2/jwks")
    Object publicKeys() { return signing.publicKeys(); }

    @GetMapping(value = {"/", "/login", "/home", "/sign-out", "/oauth/callback", "/me", "/me/sessions",
            "/admin/users", "/admin/users/{id}/sessions", "/admin/users/{id}/access", "/admin/clients",
            "/admin/systems", "/admin/audit"}, produces = MediaType.TEXT_HTML_VALUE)
    String entry() throws IOException {
        return page.html();
    }

    @GetMapping("/api/v1/csrf")
    Token csrf(CsrfToken token) {
        return new Token(token.getToken());
    }

    record Token(String token) {}
}
