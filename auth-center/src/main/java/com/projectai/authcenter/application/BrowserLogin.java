package com.projectai.authcenter.application;

import java.io.IOException;
import java.util.*;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.audit.*;
import com.projectai.authcenter.modules.protocol.*;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import jakarta.servlet.http.*;
import org.springframework.http.*;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@RestController
class BrowserLogin {
    private final TransactionTemplate tx;
    private final Accounts users;
    private final Sessions sessions;
    private final AuthorizationFlowStore flows;
    private final Attempts attempts;
    private final Revocations revoke;
    private final Events events;
    private final EmergencyRevocation emergency;
    private final AccountPage page;

    BrowserLogin(TransactionTemplate tx, Accounts users, Sessions sessions, AuthorizationFlowStore flows,
                 Attempts attempts, Revocations revoke, Events events,
                 EmergencyRevocation emergency, AccountPage page) {
        this.page = page;
        this.tx = tx;
        this.users = users;
        this.sessions = sessions;
        this.flows = flows;
        this.attempts = attempts;
        this.revoke = revoke;
        this.events = events;
        this.emergency = emergency;
    }

    static byte[] browser(HttpSession session) {
        String binding = (String) session.getAttribute("browser");
        if (binding == null) {
            binding = Fingerprints.secret();
            session.setAttribute("browser", binding);
        }
        return Fingerprints.digest(binding);
    }

    static UUID flow(String value) {
        try {
            var id = UUID.fromString(value);
            Problem.require(id.toString().equals(value));
            return id;
        } catch (IllegalArgumentException e) { throw new Problem(400, "INVALID_REQUEST"); }
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> login(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String login = request.getParameter("username");
        String password = request.getParameter("password");
        String flow = request.getParameter("flowId");
        Problem.require(login != null && login.length() <= 128 && password != null &&
                request.getParameterMap().values().stream().allMatch(v -> v.length == 1));
        HttpSession session = request.getSession();
        if (flow != null) Problem.require(flows.exists(browser(session), flow(flow)));
        try {
            attempts.check(request, RateLimits.Scene.LOGIN, login, () -> tx.execute(status -> {
                var user = users.authenticate(login, password);
                String old = (String) session.getAttribute("logicalId");
                if (old != null) {
                    String previous = (String) session.getAttribute("subject");
                    sessions.revoke(previous, old);
                    revoke.session(old);
                }
                request.changeSessionId();
                new HttpSessionCsrfTokenRepository().saveToken(null, request, response);
                var device = sessions.create(user.id(), user.securityVersion(), session.getId(), "浏览器");
                session.setAttribute("subject", user.id());
                session.setAttribute("logicalId", device.sessionId());
                if (!sessions.present(device)) throw Problem.unavailable();
                events.success(user.id(), Action.LOGIN, Target.SESSION, device.sessionId());
                return device;
            }));
        } catch (Problem failure) {
            if (!Optional.ofNullable(request.getHeader("Accept")).orElse("").contains("text/html")
                    || failure.status != 401 && failure.status != 429 && failure.status != 503) throw failure;
            if (failure.retryAfter > 0) response.setHeader("Retry-After", Long.toString(failure.retryAfter));
            String html = page.html();
            String meta = "<meta name=\"login-error\" content=\"" + failure.hint() + "\" data-username=\""
                    + HtmlUtils.htmlEscape(login, "UTF-8") + "\" data-flow=\"" + (flow == null ? "" : flow) + "\">";
            return ResponseEntity.status(failure.status).contentType(MediaType.TEXT_HTML)
                    .body(html.replace("</head>", meta + "</head>"));
        }
        return ResponseEntity.status(303).header("Location", flow == null ? "/home" : "/oauth2/authorize?flowId=" + flow).build();
    }

    @PostMapping("/api/v1/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) return;
        String id = (String) session.getAttribute("logicalId");
        String user = (String) session.getAttribute("subject");
        if (id != null && user != null) emergency.execute(() -> {
            users.lock(user);
            if (sessions.lock(id, user).isEmpty()) return null;
            sessions.revoke(user, id);
            revoke.session(id);
            return events.event(Actor.USER, user, null, Action.LOGOUT, Target.SESSION, id, Result.SUCCESS);
        });
        session.invalidate();
    }
}
