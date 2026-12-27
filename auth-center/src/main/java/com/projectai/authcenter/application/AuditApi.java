package com.projectai.authcenter.application;

import java.time.*;
import java.util.Set;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.audit.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
class AuditApi {
    private final CenterAccess security;
    private final Pages pages;
    private final AuditSearch audit;

    AuditApi(CenterAccess security, Pages pages, AuditSearch audit) {
        this.security = security;
        this.pages = pages;
        this.audit = audit;
    }

    private Instant time(String value, Instant fallback) {
        try { return value == null ? fallback : Instant.parse(value); }
        catch (DateTimeException e) { throw new Problem(400, "INVALID_REQUEST"); }
    }

    @GetMapping("/api/v1/admin/audit-events")
    Pages.Page<AuditEvent> list(HttpServletRequest req) {
        return security.run(req, i -> {
            var c = pages.read(req, i.user().id(), "from", "to", "q", "actorUserId", "action", "result");
            String[] after = c.after.split(",");
            Instant to = c.after.isEmpty() ? time(req.getParameter("to"), Instant.now()) : Instant.parse(after[0]);
            Instant from = time(req.getParameter("from"), to.minus(Duration.ofDays(1)));
            Problem.require(from.isBefore(to) && Duration.between(from, to).compareTo(Duration.ofDays(31)) <= 0);
            String q = req.getParameter("q");
            String user = req.getParameter("actorUserId");
            String action = req.getParameter("action");
            String result = req.getParameter("result");
            if (user != null) Inputs.recordId(user);
            Problem.require((q == null || q.length() <= 100)
                    && (action == null || action.length() <= 64)
                    && (result == null || Set.of("SUCCESS", "DENIED", "FAILURE").contains(result)));
            var rows = audit.search(from, to, q, user, action, result, c.after.isEmpty() ? to : Instant.parse(after[1]),
                    c.after.isEmpty() ? "" : after[2], c.limit + 1);
            return c.page(rows, e -> to + "," + e.occurredAt() + "," + e.eventId());
        });
    }
}
