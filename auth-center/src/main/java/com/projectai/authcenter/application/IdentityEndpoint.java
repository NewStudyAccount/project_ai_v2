package com.projectai.authcenter.application;

import java.time.Instant;
import java.util.*;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.protocol.SigningKeys;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import static com.projectai.authcenter.application.OAuthRequests.*;

@RestController
class IdentityEndpoint {
    private final LiveGrants live;
    private final OAuthRequests requests;
    private final SigningKeys keys;

    IdentityEndpoint(LiveGrants live,OAuthRequests requests,SigningKeys keys) {
        this.live=live;
        this.requests=requests;
        this.keys=keys;
    }

    record Profile(String sub,String name,String preferred_username) {}
    record Active(boolean active,String iss,String sub,List<String> aud,String client_id,String jti,String scope,long exp,String system_role,long access_version) {}

    @RequestMapping(value="/userinfo",method={RequestMethod.GET,RequestMethod.POST})
    Profile profile(HttpServletRequest req) {
        fields(req);
        String raw=header(req,"Authorization","Bearer ");
        if (raw.isBlank()) throw Problem.invalidToken();
        return live.transaction(()-> {
            var identity=live.bearer(raw);
            String origin=req.getHeader("Origin");
            if (!identity.scopes().contains("openid") || origin!=null && !identity.client().origin(origin))
                throw Problem.invalidToken();
            var user=identity.user();
            return new Profile(user.id(),user.displayName(),user.username());
        });
    }

    @PostMapping("/oauth2/introspect")
    Object introspect(HttpServletRequest req) {
        if (header(req,"Authorization","Basic ").isEmpty()) throw new Problem(401,"AUTHENTICATION_FAILED");
        try {
            return live.transaction(()-> {
                fields(req,"token","token_type_hint");
                Problem.require(req.getContentType()!=null && MediaType.APPLICATION_FORM_URLENCODED
                        .isCompatibleWith(MediaType.parseMediaType(req.getContentType()))
                        && (req.getParameter("token_type_hint")==null || "access_token".equals(req.getParameter("token_type_hint"))));
                String raw=field(req,"token");
                var identity=live.bearer(raw);
                var client=requests.server(req);
                if (!client.systemId().equals(identity.binding().system())) throw Problem.invalidToken();
                var c=keys.verify(raw,Instant.now());
                return new Active(true,c.getIssuer(),c.getSubject(),c.getAudience(),identity.client().clientId(),
                        c.getJWTID(),c.getClaim("scope").toString(),c.getExpirationTime().toInstant().getEpochSecond(),
                        identity.systemRole(),identity.binding().grantVersion());
            });
        } catch (Problem e) {
            if ("INVALID_TOKEN".equals(e.code)) return Map.of("active",false);
            throw e;
        }
    }
}
