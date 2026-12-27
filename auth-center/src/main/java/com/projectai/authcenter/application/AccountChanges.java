package com.projectai.authcenter.application;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.protocol.Revocations;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Service
@Transactional
public class AccountChanges {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UserCreated(Accounts.Account user, String initialPassword) {
        @Override public String toString() { return "UserCreated[user=" + user.id() + "]"; }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminPasswordResult(long version, String generatedPassword) {
        @Override public String toString() { return "AdminPasswordResult[version=" + version + "]"; }
    }

    private final Accounts users;
    private final Access access;
    private final Sessions sessions;
    private final Revocations revoke;
    private final Events events;
    private final RateLimits rates;

    public AccountChanges(Accounts users, Access access, Sessions sessions, Revocations revoke, Events events, RateLimits rates) {
        this.users = users;
        this.access = access;
        this.sessions = sessions;
        this.revoke = revoke;
        this.events = events;
        this.rates = rates;
    }

    public Accounts.Account ordinary(String id) {
        var target = users.lock(id);
        allowed(!target.isAdmin());
        return target;
    }

    private Accounts.Account managedBy(String actor, String id) {
        allowed(!actor.equals(id));
        var first = users.lock(actor.compareTo(id) < 0 ? actor : id);
        var second = users.lock(actor.compareTo(id) < 0 ? id : actor);
        var admin = first.id().equals(actor) ? first : second;
        var target = first.id().equals(id) ? first : second;
        allowed(admin.active() && admin.isAdmin() && !target.isAdmin());
        return target;
    }

    public UserCreated create(String actor, String username, String displayName, String passwordMode,
                              String manualPassword, List<String> initialSystemKeys) {
        require("MANUAL".equals(passwordMode) || "GENERATED".equals(passwordMode));
        boolean generated = "GENERATED".equals(passwordMode);
        require(generated ? manualPassword == null : manualPassword != null);
        String raw = generated ? users.generatePassword() : manualPassword;
        var account = users.create(username, displayName, raw);
        List<String> keys = initialSystemKeys == null ? List.of() : initialSystemKeys;
        for (String key : keys) {
            access.change(account.id(), key, true, 0, actor);
        }
        events.success(actor, Action.USER_CREATE, Target.USER, account.id(),
                Map.of("initialStatus", "ACTIVE", "passwordMode", passwordMode, "initialGrants", keys.size()));
        return new UserCreated(account, generated ? raw : null);
    }

    public AdminPasswordResult setPassword(String actor, String id, long version, String passwordMode, String manualPassword) {
        require("MANUAL".equals(passwordMode) || "GENERATED".equals(passwordMode));
        boolean generated = "GENERATED".equals(passwordMode);
        require(generated ? manualPassword == null : manualPassword != null);
        managedBy(actor, id);
        rates.apply(RateLimits.Scene.ADMIN_PASSWORD, id, actor, RateLimits.Mode.TAKE);
        String raw = generated ? users.generatePassword() : manualPassword;
        var updated = users.setPassword(id, version, raw);
        invalidate(id);
        events.success(actor, Action.ADMIN_PASSWORD_SET, Target.USER, id, Map.of("passwordMode", passwordMode));
        return new AdminPasswordResult(updated.version(), generated ? raw : null);
    }

    public void status(String actor, String id, String status, long version) {
        managedBy(actor, id);
        boolean changed = users.status(id, version, status);
        if (changed && "DISABLED".equals(status)) {
            access.revokeAll(id, actor);
            invalidate(id);
        }
        events.success(actor, Action.USER_UPDATE, Target.USER, id,
                Map.of("status", status, "credentialRetained", true));
    }

    public void grant(String actor, String id, String key, boolean granted, long version) {
        var user = managedBy(actor, id);
        state(!granted || !user.status().equals("DISABLED"));
        String system = access.change(id, key, granted, version, actor);
        if (system != null && !granted) revoke.access(id, system);
        events.success(actor, Action.ACCESS_CHANGE, Target.ACCESS, id,
                Map.of("systemKey", key, "granted", granted));
    }

    public void password(String id, String current, String next) {
        users.password(id, current, next);
        invalidate(id);
        events.success(id, Action.PASSWORD_CHANGE, Target.USER, id, Map.of("self", true));
    }

    public void invalidate(String id) {
        sessions.revoke(id, null);
        revoke.user(id);
    }
}
