package com.projectai.authcenter.application;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.protocol.Revocations;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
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
                              String manualPassword, Map<String,String> initialGrants) {
        require("MANUAL".equals(passwordMode) || "GENERATED".equals(passwordMode));
        boolean generated = "GENERATED".equals(passwordMode);
        require(generated ? manualPassword == null : manualPassword != null);
        String raw = generated ? users.generatePassword() : manualPassword;
        var account = users.create(username, displayName, raw);
        for (var site : access.lockByKeys(initialGrants.keySet())) {
            apply(actor,account,site,initialGrants.get(site.systemKey()),0);
        }
        events.success(actor, Action.USER_CREATE, Target.USER, account.id(),
                Map.of("initialStatus", "ACTIVE", "passwordMode", passwordMode, "initialGrants", initialGrants.size()));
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
            for (var old:access.revokeAll(id,actor)) {
                auditRole(actor,id,old.system().systemKey(),old.role(),null);
            }
            invalidate(id);
        }
        events.success(actor, Action.USER_UPDATE, Target.USER, id,
                Map.of("status", status, "credentialRetained", true));
    }

    public void grant(String actor,String id,String key,String role,long version) {
        Accounts.Account admin;
        Accounts.Account user;
        if (actor.equals(id)) {
            admin = users.lock(actor);
            user = admin;
        } else {
            var first = users.lock(actor.compareTo(id) < 0 ? actor : id);
            var second = users.lock(actor.compareTo(id) < 0 ? id : actor);
            admin = first.id().equals(actor) ? first : second;
            user = first.id().equals(id) ? first : second;
        }
        allowed(admin.active() && admin.isAdmin());
        state(user.active());
        apply(actor,user,access.byKey(key),role,version);
    }

    private void apply(String actor,Accounts.Account user,Access.Site site,String role,long version) {
        state(role==null || site.enabled() || site.initialized());
        var change=access.change(user.id(),site,role,version,actor,user.isAdmin());
        if (change==null) return;
        revoke.access(user.id(),site.id());
        auditRole(actor,user.id(),site.systemKey(),change.before(),change.after());
    }

    private void auditRole(String actor,String id,String key,String before,String after) {
        events.success(actor,Action.ACCESS_CHANGE,Target.ACCESS,id,
                Map.of("systemKey",key,"beforeRole",before==null?"NONE":before,"afterRole",after==null?"NONE":after));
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
