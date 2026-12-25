package com.projectai.authcenter.application;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EntryController {
    @GetMapping(value = {"/", "/login", "/activate"}, produces = MediaType.TEXT_HTML_VALUE)
    ClassPathResource entry() {
        return new ClassPathResource("static/index.html");
    }

    @GetMapping("/api/v1/csrf")
    Token csrf(CsrfToken token) {
        return new Token(token.getToken());
    }

    record Token(String token) {}
}
