package com.projectai.scaffoldapp.common.security;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.*;
import java.util.*;

@Component
public class Center {
    private final RestClient http;
    private final String secret;
    private final boolean directory;

    public Center(@Value("${app.issuer}") String issuer,@Value("${app.introspection-client}") String client,
                  @Value("${app.introspection-secret}") String secret,@Value("${app.directory}") boolean directory) {
        this.secret = secret;
        this.directory = directory;
        http = RestClient.builder().baseUrl(httpIssuer(issuer)).requestFactory(factory())
            .defaultHeaders(h -> h.setBasicAuth(client,secret)).build();
    }

    static String httpIssuer(String value) {
        var uri = java.net.URI.create(value);
        if (!"http".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || !value.equals("http://" + uri.getRawAuthority())) {
            throw new IllegalArgumentException("app.issuer 必须为固定 HTTP 来源");
        }
        return value;
    }

    static JdkClientHttpRequestFactory factory() {
        var builder = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(3))
            .followRedirects(java.net.http.HttpClient.Redirect.NEVER);
        var factory = new JdkClientHttpRequestFactory(builder.build());
        factory.setReadTimeout(4000);
        return factory;
    }

    public static Set<String> scopes(String value) {
        return new HashSet<>(Arrays.asList(value.split(" ")));
    }

    public String active(TokenClaims token) {
        check(!secret.isBlank(),503);
        var fields = new LinkedMultiValueMap<String,String>();
        fields.add("token",token.tokenValue());
        try {
            var node = http.post().uri("/oauth2/introspect").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(fields).retrieve().body(JsonNode.class);
            return verify(token,node);
        } catch (RestClientException ex) { throw new Problem(503); }
    }

    public static String verify(TokenClaims token,JsonNode node) {
        check(node != null && node.path("active").isBoolean(),503);
        if (!node.get("active").booleanValue()) throw new Problem(node.size()==1 ? 401 : 503);
        check(token.issuer().equals(node.path("iss").textValue())
            && token.subject().equals(node.path("sub").textValue())
            && token.jti().equals(node.path("jti").textValue())
            && token.clientId().equals(node.path("client_id").textValue()),503);
        check(node.path("aud").isArray() && node.path("scope").isTextual() && node.path("exp").isIntegralNumber(),503);
        Set<String> aud = new HashSet<>();
        node.get("aud").forEach(a -> aud.add(a.textValue()));
        check(aud.equals(token.audience())
            && scopes(node.get("scope").textValue()).equals(token.scopes())
            && node.get("exp").longValue() == token.expiresAt().getEpochSecond(),503);
        var version=node.path("access_version");
        var role=node.path("system_role").textValue();
        check(version.isIntegralNumber() && version.canConvertToLong() && version.asLong()>=0
                && ("ADMIN".equals(role) || "DEFAULT".equals(role)),503);
        return role;
    }

    public boolean directory(TokenClaims token) {
        return directory && token.scopes().contains("directory.read");
    }

    public record Person(String id,String displayName) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Page(List<Person> items,String nextCursor) {}

    public Page people(TokenClaims token,String cursor,int limit) {
        check(limit > 0 && limit <= 100,400);
        return call(token,http.get().uri(u -> u.path("/api/v1/directory/users").queryParam("limit",limit)
            .queryParamIfPresent("cursor",Optional.ofNullable(cursor)).build()),Page.class);
    }

    public Map<String,String> names(TokenClaims token,Collection<String> subjects) {
        var ids = subjects.stream().distinct().toList();
        Map<String,String> names = new HashMap<>();
        for (int i=0; i<ids.size(); i+=100) {
            var batch = ids.subList(i,Math.min(ids.size(),i+100));
            var found = call(token,http.post().uri("/api/v1/directory/users/batch")
                .body(Map.of("userIds",batch)),Person[].class);
            for (var p : found) {
                check(p!=null && batch.contains(p.id()) && p.displayName()!=null,503);
                names.put(p.id(),p.displayName());
            }
        }
        return names;
    }

    private <T> T call(TokenClaims token,RestClient.RequestHeadersSpec<?> request,Class<T> type) {
        check(directory(token),403);
        return delegated(token,request,type);
    }

    public record RoleState(String userId,String role,long version,boolean blocked,String memberVersion) {}

    private static RoleState state(JsonNode item) {
        check(item!=null && item.path("userId").isTextual() && item.has("role")
                && (item.get("role").isNull() || "ADMIN".equals(item.get("role").textValue())
                    || "DEFAULT".equals(item.get("role").textValue()))
                && item.path("version").isIntegralNumber() && item.path("version").canConvertToLong()
                && item.path("version").asLong()>=0 && item.path("blocked").isBoolean()
                && item.path("memberVersion").isTextual() && item.path("memberVersion").asText().matches("0|[1-9][0-9]{0,18}"),503);
        return new RoleState(item.get("userId").textValue(),item.get("role").textValue(),item.get("version").asLong(),
                item.get("blocked").asBoolean(),item.get("memberVersion").textValue());
    }

    public Map<String,RoleState> roles(TokenClaims token,Collection<String> subjects) {
        var ids=subjects.stream().distinct().toList();
        var result=new HashMap<String,RoleState>();
        for (int i=0;i<ids.size();i+=100) {
            var batch=ids.subList(i,Math.min(ids.size(),i+100));
            var items=delegated(token,http.post().uri("/api/v1/directory/users/roles")
                    .body(Map.of("userIds",batch)),JsonNode.class);
            check(items.isArray(),503);
            for (var item:items) {
                var row=state(item);
                check(batch.contains(row.userId()) && result.put(row.userId(),row)==null,503);
            }
        }
        return result;
    }

    public void availability(TokenClaims token,String subject,boolean enabled,String revision) {
        var row=state(delegated(token,http.post().uri("/api/v1/directory/users/availability")
                .body(Map.of("userId",subject,"enabled",enabled,"memberVersion",revision)),JsonNode.class));
        check(subject.equals(row.userId()) && revision.equals(row.memberVersion()) && row.blocked()!=enabled,503);
    }

    private <T> T delegated(TokenClaims token,RestClient.RequestHeadersSpec<?> request,Class<T> type) {
        check(!secret.isBlank(),503);
        try {
            var req = request.header("X-User-Access-Token",token.tokenValue());
            String trace = currentTraceId();
            if (trace != null) req = req.header("X-Request-Id", trace);
            var result = req.retrieve().body(type);
            check(result!=null,503);
            return result;
        } catch (RestClientResponseException e) {
            int status=e.getStatusCode().value();
            if (status==401) {
                try {
                    JsonNode error=e.getResponseBodyAs(JsonNode.class);
                    if (error!=null && "INVALID_TOKEN".equals(error.path("code").textValue())) throw new Problem(401);
                } catch (RestClientException ignored) { throw new Problem(503); }
            }
            if (status==409) {
                try {
                    JsonNode error=e.getResponseBodyAs(JsonNode.class);
                    if (error!=null && "LAST_SYSTEM_ADMIN".equals(error.path("code").textValue()))
                        throw new Problem(409,"LAST_SYSTEM_ADMIN");
                } catch (RestClientException ignored) { /* 保留默认 409 STATE_CONFLICT */ }
            }
            throw new Problem(status==403 || status==400 || status==409 ? status : 503);
        } catch (RestClientException e) { throw new Problem(503); }
    }

    private static String currentTraceId() {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra) {
            Object trace = sra.getRequest().getAttribute("traceId");
            if (trace instanceof String value && !value.isBlank()) return value;
        }
        return null;
    }
}
