package com.projectai.authcenter.application;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.audit.*;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.*;
import com.projectai.authcenter.modules.protocol.Authorizations.Binding;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Service
class LiveGrants {
    private final DateTimeIdGenerator generator;
    record Identity(Binding binding,Accounts.Account user,Clients.Client client,Access.Site site,Set<String> scopes,String systemRole) {
        List<String> audience(String issuer) {
            return List.of(site==null?"auth-center-api":site.systemKey()+"-api",issuer+"/userinfo");
        }
    }

    private final TransactionTemplate tx;
    private final Accounts users;
    private final Access access;
    private final Clients clients;
    private final Sessions sessions;
    private final Authorizations grants;
    private final SigningKeys keys;
    private final Revocations revoke;
    private final EmergencyRevocation emergency;
    private final Events events;

    LiveGrants(PlatformTransactionManager manager,Accounts users,Access access,Clients clients,Sessions sessions,
               Authorizations grants,SigningKeys keys,Revocations revoke,EmergencyRevocation emergency,Events events, DateTimeIdGenerator generator) {
        this.generator = generator;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.users=users;
        this.access=access;
        this.clients=clients;
        this.sessions=sessions;
        this.grants=grants;
        this.keys=keys;
        this.revoke=revoke;
        this.emergency=emergency;
        this.events=events;
    }

    private static class MissingSession extends RuntimeException {
        final String user,id;
        MissingSession(String user,String id) { this.user=user; this.id=id; }
    }

    <T> T transaction(Supplier<T> work) {
        try {
            return tx.execute(status->work.get());
        } catch (org.springframework.transaction.CannotCreateTransactionException unavailable) {
            throw Problem.unavailable();
        } catch (MissingSession lost) {
            // 首次校验的事务已经回滚，释放行锁后重新核验，不能用错误响应回滚撤销。
            emergency.execute(()-> {
                users.lock(lost.user);
                var login=sessions.lock(lost.id,lost.user);
                if (login.isPresent() && sessions.present(login.get())) return null;
                if (!sessions.open(lost.id,lost.user)) return null;
                sessions.revoke(lost.user,lost.id);
                revoke.session(lost.id);
                return events.event(Actor.SYSTEM,null,null,Action.SESSION_REVOKE,Target.SESSION,lost.id,Result.SUCCESS);
            });
            throw Problem.invalidToken();
        }
    }

    Identity check(String userId,String sessionId,Clients.Client requested,Binding existing,Set<String> requestedScopes) {
        var user=users.lock(userId);
        var site=requested.center()?null:access.lock(requested.systemId());
        var client=clients.lock(requested.id());
        var grant=site==null?null:access.lockGrant(user.id(),site).resolve(user.isAdmin());
        var login=sessions.lock(sessionId,user.id()).orElseThrow(()->new MissingSession(userId,sessionId));
        if (!sessions.present(login)) throw new MissingSession(userId,sessionId);
        if (!user.active() || login.securityVersion()!=user.securityVersion()) throw Problem.invalidToken();
        boolean permitted = site == null || (site.enabled() && grant.granted());
        if (!client.enabled() || client.resource() || !permitted)
            throw existing==null?new Problem(403,"ACCESS_DENIED"):Problem.invalidToken();
        var current=new Binding(existing==null?generator.nextIdStr():existing.id(),user.id(),client.id(),
                client.systemId(),sessionId,user.securityVersion(),client.securityVersion(),
                site==null?null:site.securityVersion(),grant==null?null:grant.version(),login.expiresAt());
        if (existing!=null && !current.equals(grants.lock(existing.id()))) throw Problem.invalidToken();
        var scopes=existing==null?new LinkedHashSet<>(requestedScopes):grants.findById(existing.id()).getAuthorizedScopes();
        if (existing==null && !user.isAdmin()) scopes.remove("center.admin");
        if (!client.scopes().containsAll(scopes) || !user.isAdmin() && scopes.contains("center.admin"))
            throw Problem.invalidToken();
        sessions.touch(login.sessionId());
        return new Identity(current,user,client,site,scopes,grant==null?null:Access.role(grant.role()));
    }

    boolean lockForRevocation(Binding b) {
        users.lock(b.user());
        if (b.system()!=null) access.lock(b.system());
        clients.lock(b.client());
        return sessions.lock(b.session(),b.user()).isPresent() && grants.lock(b.id())!=null;
    }

    Identity check(Binding b) {
        if (b==null) throw Problem.invalidToken();
        return check(b.user(),b.session(),clients.byId(b.client()),b,null);
    }

    Identity bearer(String raw) {
        var claims=keys.verify(raw,Instant.now());
        var identity=check(grants.locate(raw,"ACCESS"));
        var token=grants.lockToken(identity.binding().id(),raw,"ACCESS");
        if (token==null || !"ACTIVE".equals(token.state()) || !claims.getSubject().equals(identity.user().id())
                || !identity.client().clientId().equals(claims.getClaim("client_id"))
                || !identity.audience(keys.issuer()).equals(claims.getAudience())
                || !identity.scopes().equals(new HashSet<>(List.of(claims.getClaim("scope").toString().split(" ")))))
            throw Problem.invalidToken();
        return identity;
    }
}
