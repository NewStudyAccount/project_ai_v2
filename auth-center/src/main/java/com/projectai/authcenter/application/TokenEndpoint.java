package com.projectai.authcenter.application;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.audit.*;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.*;
import com.projectai.authcenter.modules.protocol.Authorizations.Binding;
import jakarta.servlet.http.*;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.bind.annotation.*;

import static com.projectai.authcenter.application.OAuthRequests.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@RestController
class TokenEndpoint {
    private final Clients clients;
    private final OAuthRequests requests;
    private final LiveGrants live;
    private final Authorizations grants;
    private final SigningKeys keys;
    private final RateLimits rates;
    private final ClientAddress address;
    private final Revocations revoke;
    private final EmergencyRevocation emergency;
    private final Events events;

    TokenEndpoint(Clients clients,OAuthRequests requests,LiveGrants live,Authorizations grants,SigningKeys keys,
                  RateLimits rates,ClientAddress address,Revocations revoke,EmergencyRevocation emergency,Events events) {
        this.clients=clients;
        this.requests=requests;
        this.live=live;
        this.grants=grants;
        this.keys=keys;
        this.rates=rates;
        this.address=address;
        this.revoke=revoke;
        this.emergency=emergency;
        this.events=events;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Pair(String access_token,String refresh_token,String token_type,long expires_in,String scope,String id_token) {
        @Override public String toString() { return "Pair[redacted]"; }
    }

    private static Problem invalid() { return new Problem(400,"invalid_grant"); }
    private static class Reuse extends RuntimeException {}

    @PostMapping(value="/oauth2/token",consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    Pair token(HttpServletRequest req,HttpServletResponse res) {
        res.setHeader("Pragma","no-cache");
        Problem.require(req.getHeader("Authorization")==null);
        boolean refresh=switch(field(req,"grant_type")) {
            case "authorization_code" -> false;
            case "refresh_token" -> true;
            default -> throw new Problem(400,"unsupported_grant_type");
        };
        if (refresh) fields(req,"client_id","grant_type","refresh_token","scope");
        else fields(req,"client_id","grant_type","code","redirect_uri","code_verifier");
        String client=field(req,"client_id");
        String raw=field(req,refresh?"refresh_token":"code");
        String origin=req.getHeader("Origin");
        try {
            return live.transaction(()->{
                var app=requests.spa(client,origin);
                var b=grants.locate(raw,refresh?"REFRESH":"CODE");
                if (b==null || !app.id().equals(b.client())) throw invalid();
                var identity=live.check(b);
                if (origin!=null && !identity.client().origin(origin)) throw invalid();
                return refresh?refresh(req,raw,identity):exchange(req,raw,identity);
            });
        } catch (Reuse e) {
            // 不能在轮换事务抛错前执行撤销，否则错误返回会把撤销一并回滚。
            emergency.execute(()->{
                var b=grants.locate(raw,"REFRESH");
                if (b==null || !clients.byId(b.client()).clientId().equals(client) || !live.lockForRevocation(b)) return null;
                var token=grants.lockToken(b.id(),raw,"REFRESH");
                if (token==null || !"USED".equals(token.state())) return null;
                revoke.chain(b.id());
                return event(b,Action.REFRESH_REUSE);
            });
            throw invalid();
        } catch (Problem e) {
            events.reject(null,refresh?Action.REFRESH:Action.TOKEN_EXCHANGE,Target.AUTHORIZATION,null,Result.DENIED);
            if ("INVALID_TOKEN".equals(e.code)) throw invalid();
            throw e;
        }
    }

    private Pair exchange(HttpServletRequest req,String code,LiveGrants.Identity identity) {
        String verifier=field(req,"code_verifier");
        String redirect=field(req,"redirect_uri");
        if (!verifier.matches("[a-zA-Z0-9._~-]{43,128}")) throw invalid();
        var b=identity.binding();
        OAuth2AuthorizationRequest saved=grants.findById(b.id()).getAttribute(OAuth2AuthorizationRequest.class.getName());
        if (!redirect.equals(saved.getRedirectUri()) || !identity.client().redirectUris().contains(redirect)) throw invalid();
        clients.verifyCode(identity.client().clientId(),code,verifier,grants);
        grants.consume(b.id(),code);
        return issue(identity,1,(String)saved.getAdditionalParameters().get("nonce"));
    }

    private Pair refresh(HttpServletRequest req,String raw,LiveGrants.Identity identity) {
        String id=identity.binding().id();
        var token=grants.lockToken(id,raw,"REFRESH");
        if (token==null) throw invalid();
        if ("USED".equals(token.state())) throw new Reuse();
        if (!"ACTIVE".equals(token.state())) throw invalid();
        if (req.getParameter("scope")!=null && !identity.scopes().equals(scopes(field(req,"scope"))))
            throw new Problem(400,"invalid_scope");
        rates.apply(RateLimits.Scene.REFRESH,id,identity.client().clientId()+"|"+address.resolve(req),RateLimits.Mode.TAKE);
        grants.rotate(id,raw);
        return issue(identity,token.generation()+1,null);
    }

    private Pair issue(LiveGrants.Identity identity,int generation,String nonce) {
        var b=identity.binding();
        Instant now=Instant.now().truncatedTo(ChronoUnit.SECONDS);
        long seconds=Math.min(600,ChronoUnit.SECONDS.between(now,b.expires()));
        if (seconds<=0) throw invalid();
        Instant end=now.plusSeconds(seconds);
        String client=identity.client().clientId();
        String scope=String.join(" ",identity.scopes());
        String jwt=keys.sign(b.user(),identity.audience(keys.issuer()),now,end,client,scope,null);
        String refresh=Fingerprints.secret();
        String id=nonce==null?null:keys.sign(b.user(),List.of(client),now,end,null,null,nonce);
        grants.pair(b,jwt,refresh,generation,now,end);
        events.success(b.user(),generation==1?Action.TOKEN_EXCHANGE:Action.REFRESH,Target.AUTHORIZATION,b.id());
        return new Pair(jwt,refresh,"Bearer",seconds,scope,id);
    }

    private AuditEvent event(Binding b,Action action) {
        return events.event(Actor.USER,b.user(),null,action,Target.AUTHORIZATION,b.id(),Result.SUCCESS);
    }

    @PostMapping(value="/oauth2/revoke",consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    void revoke(HttpServletRequest req) {
        fields(req,"client_id","token","token_type_hint");
        Problem.require(req.getHeader("Authorization")==null && (req.getParameter("token_type_hint")==null
                || "refresh_token".equals(req.getParameter("token_type_hint"))));
        String raw=field(req,"token");
        emergency.execute(()->{
            var client=requests.spa(field(req,"client_id"),req.getHeader("Origin"));
            var b=grants.locate(raw,"REFRESH");
            if (b==null) return null;
            Problem.require(client.id().equals(b.client()));
            if (!live.lockForRevocation(b)) return null;
            var token=grants.lockToken(b.id(),raw,"REFRESH");
            if (token==null || !"ACTIVE".equals(token.state())) return null;
            revoke.site(b.session(),client.id());
            return event(b,Action.REVOKE);
        });
    }
}
