package com.projectai.authcenter.application;

import java.util.function.Function;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.audit.AuditEvent;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

@Component
class CenterAccess {
    private final LiveGrants live;
    private final Events events;
    CenterAccess(LiveGrants live, Events events) {
        this.live = live;
        this.events = events;
    }

    <T> T run(HttpServletRequest request, Function<LiveGrants.Identity, T> operation) {
        String raw = OAuthRequests.header(request, "Authorization", "Bearer ");
        if (raw.isBlank()) throw Problem.invalidToken();
        Object route = request.getAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        boolean admin = route == null || !route.toString().startsWith("/api/v1/me");
        try {
            return live.transaction(() -> {
                var identity = live.bearer(raw);
                if (!identity.client().center()) throw Problem.invalidToken();
                Problem.allowed(identity.scopes().contains("center.api"));
                if (admin && (!identity.user().isAdmin() || !identity.scopes().contains("center.admin"))) {
                    events.rejectSafely(identity.user().id(), AuditEvent.Action.ACCESS_CHANGE,
                            AuditEvent.Target.ACCESS, identity.user().id(), AuditEvent.Result.DENIED, null);
                    throw new Problem(403, "ACCESS_DENIED");
                }
                var paths = request.getAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                if (paths instanceof java.util.Map<?, ?> vars) {
                    for (String name : java.util.List.of("id", "userId", "sessionId")) {
                        if (vars.containsKey(name)) Inputs.recordId((String) vars.get(name));
                    }
                }
                return operation.apply(identity);
            });
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(409, "DUPLICATE_KEY");
        }
    }
}
