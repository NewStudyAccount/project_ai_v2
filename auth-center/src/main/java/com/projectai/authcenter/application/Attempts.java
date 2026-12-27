package com.projectai.authcenter.application;

import java.util.function.Supplier;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.audit.AuditEvent.*;
import com.projectai.authcenter.modules.user.Accounts;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
class Attempts {
    private final Events events;
    private final RateLimits rates;
    private final ClientAddress address;
    Attempts(Events events, RateLimits rates, ClientAddress address) {
        this.events = events;
        this.rates = rates;
        this.address = address;
    }

    <T> T check(HttpServletRequest request, RateLimits.Scene scene, String account, Supplier<T> operation) {
        var action = switch (scene) {
            case LOGIN -> Action.LOGIN;
            case PASSWORD -> Action.PASSWORD_CHANGE;
            default -> throw new IllegalArgumentException();
        };
        String key = Accounts.normalize(account);
        String source = address.resolve(request);
        try {
            rates.apply(scene, key, source, RateLimits.Mode.CHECK);
            return operation.get();
        } catch (Problem e) {
            events.reject(null, action, Target.USER, null, Result.DENIED);
            if (e.status < 429) rates.apply(scene, key, source, RateLimits.Mode.FAILURE);
            throw e;
        }
    }
}
