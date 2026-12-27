package com.projectai.authcenter.application;

import java.util.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.protocol.Revocations;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import jakarta.servlet.http.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@RestController
@RequestMapping("/api/v1")
class AccountApi {
    private final CenterAccess security;
    private final Accounts users;
    private final AccountChanges changes;
    private final Access sites;
    private final Events events;
    private final Attempts attempts;
    private final Pages pages;
    private final Sessions sessions;
    private final Revocations revoke;
    private final String cookieName;

    AccountApi(CenterAccess security, Accounts users, AccountChanges changes, Access sites, Events events,
               Attempts attempts, Pages pages, Sessions sessions, Revocations revoke,
               @org.springframework.beans.factory.annotation.Value("${server.servlet.session.cookie.name:__Host-ac}") String cookieName) {
        this.cookieName = cookieName;
        this.security = security;
        this.users = users;
        this.changes = changes;
        this.sites = sites;
        this.events = events;
        this.attempts = attempts;
        this.pages = pages;
        this.sessions = sessions;
        this.revoke = revoke;
    }

    record Me(Accounts.Account user, List<Access.Entry> systems) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UserPage(List<Accounts.AdminAccount> items, String nextCursor, Accounts.UserSummary summary) {}

    @GetMapping("/me")
    Me me(HttpServletRequest req) {
        return security.run(req, i -> new Me(i.user(), sites.matrix(i.user().id()).stream()
                .filter(g -> (i.user().isAdmin() || g.granted()) && "ENABLED".equals(g.system().status()))
                .map(Access.Grant::system).toList()));
    }

    @GetMapping("/admin/users")
    UserPage list(HttpServletRequest req) {
        return security.run(req, i -> {
            var c = pages.read(req, i.user().id(), "q", "status", "isAdmin");
            String q = req.getParameter("q");
            String status = req.getParameter("status");
            String rawAdmin = req.getParameter("isAdmin");
            Problem.require((q == null || q.length() <= 100)
                    && (status == null || Set.of("ACTIVE", "DISABLED").contains(status))
                    && (rawAdmin == null || Set.of("true", "false").contains(rawAdmin)));
            Boolean isAdmin = rawAdmin == null ? null : Boolean.valueOf(rawAdmin);
            var page = c.page(users.search(q, status, isAdmin, c.after, c.limit + 1), Accounts.AdminAccount::id);
            return new UserPage(page.items(), page.nextCursor(), users.summary());
        });
    }

    @GetMapping("/admin/users/{userId}")
    Accounts.AdminAccount detail(HttpServletRequest req, @PathVariable String userId) {
        return security.run(req, i -> users.adminView(userId));
    }

    @PostMapping("/admin/users")
    @ResponseStatus(HttpStatus.CREATED)
    AccountChanges.UserCreated create(HttpServletRequest req, @RequestBody JsonNode body) {
        return security.run(req, i -> {
            var input = Inputs.only(body, "username", "displayName", "passwordMode", "password", "initialSystemKeys");
            return changes.create(i.user().id(), input.text("username"), input.text("displayName"),
                    input.text("passwordMode"), input.optionalRaw("password"), input.optionalList("initialSystemKeys"));
        });
    }

    @PatchMapping({"/me", "/admin/users/{userId}"})
    Accounts.Account edit(HttpServletRequest req, @PathVariable(required = false) String userId, @RequestBody JsonNode body) {
        return security.run(req, i -> {
            String target = userId == null ? i.user().id() : changes.ordinary(userId).id();
            var result = users.edit(target, new Inputs(body).version(), body);
            events.success(i.user().id(), Action.USER_UPDATE, Target.USER, target,
                    Map.of("self", userId == null, "version", result.version()));
            return result;
        });
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(HttpServletRequest req, HttpServletResponse res, @RequestBody JsonNode body) {
        security.run(req, i -> attempts.check(req, RateLimits.Scene.PASSWORD, i.user().username(), () -> {
            var input = Inputs.only(body, "currentPassword", "newPassword");
            changes.password(i.user().id(), input.rawText("currentPassword"), input.rawText("newPassword"));
            return null;
        }));
        clearCookie(res);
    }

    @PutMapping("/admin/users/{userId}/password")
    AccountChanges.AdminPasswordResult adminSetPassword(HttpServletRequest req, @PathVariable String userId,
                                                        @RequestBody JsonNode body) {
        return security.run(req, i -> {
            var input = Inputs.only(body, "version", "passwordMode", "newPassword");
            return changes.setPassword(i.user().id(), userId, input.version(),
                    input.text("passwordMode"), input.optionalRaw("newPassword"));
        });
    }

    @PutMapping("/admin/users/{userId}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(HttpServletRequest req, @PathVariable String userId, @RequestBody JsonNode body) {
        security.run(req, i -> {
            var input = Inputs.only(body, "version", "status");
            changes.status(i.user().id(), userId, input.text("status"), input.version());
            return null;
        });
    }

    @GetMapping("/admin/users/{userId}/access")
    List<Access.Grant> matrix(HttpServletRequest req, @PathVariable String userId) {
        return security.run(req, i -> {
            var target = users.get(userId);
            var list = sites.matrix(target.id());
            if (!target.isAdmin()) return list;
            return list.stream().map(g -> new Access.Grant(g.system(), true, g.version())).toList();
        });
    }

    @PutMapping("/admin/users/{userId}/access/{systemKey}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void grant(HttpServletRequest req, @PathVariable String userId, @PathVariable String systemKey, @RequestBody JsonNode body) {
        security.run(req, i -> {
            var input = Inputs.only(body, "version", "granted");
            Problem.require(input.flag("granted") != null);
            changes.grant(i.user().id(), userId, systemKey, input.flag("granted"), input.version());
            return null;
        });
    }

    @GetMapping({"/me/sessions", "/admin/users/{userId}/sessions"})
    Pages.Page<Sessions.Device> devices(HttpServletRequest req, @PathVariable(required = false) String userId) {
        return security.run(req, i -> {
            String target = userId == null ? i.user().id() : changes.ordinary(userId).id();
            var c = pages.read(req, i.user().id());
            return c.page(sessions.devices(target, i.binding().session(), c.after, c.limit + 1), Sessions.Device::sessionId);
        });
    }

    @DeleteMapping({"/me/sessions", "/me/sessions/{sessionId}", "/admin/users/{userId}/sessions",
            "/admin/users/{userId}/sessions/{sessionId}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(HttpServletRequest req, HttpServletResponse res, @PathVariable(required = false) String userId,
               @PathVariable(required = false) String sessionId) {
        boolean current = security.run(req, i -> {
            String target = userId == null ? i.user().id() : changes.ordinary(userId).id();
            sessions.revoke(target, sessionId);
            if (sessionId == null) revoke.user(target);
            else revoke.session(sessionId);
            events.success(i.user().id(), Action.SESSION_REVOKE, sessionId == null ? Target.USER : Target.SESSION,
                    sessionId == null ? target : sessionId);
            return userId == null && (sessionId == null || sessionId.equals(i.binding().session()));
        });
        if (current) clearCookie(res);
    }

    private void clearCookie(HttpServletResponse response) {
        response.addHeader("Set-Cookie", cookieName + "=; Max-Age=0; Path=/; Secure; HttpOnly; SameSite=Lax");
    }
}
