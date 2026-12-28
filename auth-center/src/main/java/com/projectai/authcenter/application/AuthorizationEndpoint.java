package com.projectai.authcenter.application;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.*;
import com.projectai.authcenter.modules.protocol.AuthorizationFlowStore.Request;
import com.projectai.authcenter.modules.session.Sessions;
import jakarta.servlet.http.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.projectai.authcenter.application.OAuthRequests.*;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@RestController
class AuthorizationEndpoint {
    private final AuthorizationFlowStore flows;
    private final Authorizations grants;
    private final LiveGrants live;
    private final OAuthRequests requests;
    private final Sessions sessions;
    private final Events events;

    AuthorizationEndpoint(AuthorizationFlowStore flows, Authorizations grants, LiveGrants live, OAuthRequests requests,
                          Sessions sessions, Events events) {
        this.flows = flows;
        this.grants = grants;
        this.live = live;
        this.requests = requests;
        this.sessions = sessions;
        this.events = events;
    }

    private static ResponseEntity<Void> redirect(String url) {
        return ResponseEntity.status(302).header("Location",url).build();
    }
    private static String encode(String value) { return URLEncoder.encode(value,StandardCharsets.UTF_8); }

    @GetMapping("/oauth2/authorize")
    ResponseEntity<Void> authorize(HttpServletRequest req) {
        String destination=req.getHeader("Sec-Fetch-Dest");
        Problem.require(destination==null || "document".equals(destination));
        var session=req.getSession();
        Request saved;
        if (req.getParameter("flowId")!=null) {
            fields(req,"flowId");
            saved=flows.consume(BrowserLogin.browser(session),BrowserLogin.flow(field(req,"flowId")))
                    .orElseThrow(()->new Problem(400,"invalid_request"));
        } else saved=null;
        String clientId=saved==null?field(req,"client_id"):saved.clientId();
        String callback=saved==null?field(req,"redirect_uri"):saved.redirectUri();
        var app=live.transaction(()->requests.spa(clientId,null));
        Problem.require(callback.startsWith("http://") && app.redirectUris().contains(callback));
        String state=saved==null?field(req,"state"):saved.state();
        String suffix="&state="+encode(state);
        try {
            Request auth=saved==null?parse(req,clientId,callback,state):saved;
            var scopes=scopes(auth.scope());
            if (!app.scopes().containsAll(scopes) || !scopes.contains("openid") || !scopes.contains("profile")
                    || scopes.stream().noneMatch(s->s.endsWith(".api"))) throw new Problem(400,"invalid_scope");
            String user=(String)session.getAttribute("subject");
            String id=(String)session.getAttribute("logicalId");
            if (user==null || id==null) return login(session,auth);
            String code=live.transaction(()->{
                var identity=live.check(user,id,app,null,scopes);
                if (!identity.client().redirectUris().contains(callback)) throw new Problem(400,"unsafe_callback");
                var login=sessions.lock(id,user).orElseThrow(Problem::invalidToken);
                if (!MessageDigest.isEqual(login.fingerprint(),Fingerprints.digest(session.getId()))) throw Problem.invalidToken();
                String value=grants.issue(identity.binding(),auth,String.join(" ",identity.scopes()));
                events.success(user,Action.AUTHORIZE,Target.AUTHORIZATION,identity.binding().id());
                return value;
            });
            return redirect(callback+"?code="+code+suffix);
        } catch (Problem e) {
            if ("unsafe_callback".equals(e.code)) throw new Problem(400,"invalid_request");
            if ("INVALID_TOKEN".equals(e.code)) {
                session.invalidate();
                return login(req.getSession(true),saved==null?parse(req,clientId,callback,state):saved);
            }
            events.reject(null,Action.AUTHORIZE,Target.CLIENT,app.id(),Result.DENIED);
            String error=switch(e.code) {
                case "invalid_scope" -> "invalid_scope";
                case "INVALID_REQUEST" -> "invalid_request";
                case "DEPENDENCY_UNAVAILABLE" -> "temporarily_unavailable";
                default -> "access_denied";
            };
            return redirect(callback+"?error="+error+suffix);
        }
    }

    private ResponseEntity<Void> login(HttpSession session,Request auth) {
        var id=flows.save(BrowserLogin.browser(session),auth);
        return redirect("/login?flowId="+id);
    }

    private Request parse(HttpServletRequest req,String client,String uri,String state) {
        fields(req,"response_type","client_id","redirect_uri","scope","state","nonce","code_challenge","code_challenge_method");
        Problem.require("code".equals(field(req,"response_type")) && "S256".equals(field(req,"code_challenge_method"))
                && field(req,"code_challenge").matches("[a-zA-Z0-9_-]{43}"));
        return new Request(client,uri,field(req,"scope"),state,field(req,"nonce"),field(req,"code_challenge"));
    }
}
