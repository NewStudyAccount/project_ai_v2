package com.projectai.authcenter.application;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.client.Clients;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
class OAuthRequests {
    private final Clients clients;
    OAuthRequests(Clients clients) { this.clients=clients; }

    static void fields(HttpServletRequest req,String... allowed) {
        Set<String> names=Set.of(allowed);
        Problem.require(req.getParameterMap().entrySet().stream().allMatch(e->
                names.contains(e.getKey()) && e.getValue().length==1 && !e.getValue()[0].isBlank()
                        && e.getValue()[0].length()<=4096));
        if ("POST".equals(req.getMethod())) Problem.require(req.getQueryString()==null);
    }

    static String field(HttpServletRequest req,String name) {
        var values=req.getParameterValues(name);
        Problem.require(values!=null && values.length==1 && !values[0].isBlank() && values[0].length()<=4096);
        return values[0];
    }

    static String header(HttpServletRequest req,String name,String scheme) {
        var headers=Collections.list(req.getHeaders(name));
        if (headers.size()!=1 || !headers.getFirst().regionMatches(true,0,scheme,0,scheme.length())) return "";
        return headers.getFirst().substring(scheme.length());
    }

    Clients.Client spa(String id,String origin) {
        Clients.Client client;
        try { client=clients.external(id); }
        catch (Problem ex) { throw new Problem(400,"invalid_request"); }
        Problem.require(client.enabled() && !client.resource() && (origin==null || client.origin(origin)));
        return client;
    }

    Clients.Client server(HttpServletRequest request) {
        try {
            String auth=header(request,"Authorization","Basic ");
            String[] pair=new String(Base64.getDecoder().decode(auth),StandardCharsets.UTF_8).split(":",2);
            if (pair.length==2 && !pair[1].isBlank())
                return clients.resource(URLDecoder.decode(pair[0],StandardCharsets.UTF_8),
                        URLDecoder.decode(pair[1],StandardCharsets.UTF_8));
        } catch (IllegalArgumentException | Problem ignored) {
            // 未知客户端、格式错误与错误凭据统一拒绝。
        }
        throw new Problem(401,"AUTHENTICATION_FAILED");
    }

    static Set<String> scopes(String scope) {
        var parts=List.of(scope.split(" ",-1));
        var set=new LinkedHashSet<>(parts);
        if (parts.size()!=set.size() || set.contains("")) throw new Problem(400,"invalid_scope");
        return set;
    }
}
