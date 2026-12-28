package com.projectai.authcenter.modules.client;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import com.projectai.authcenter.modules.access.Access;
import java.net.URI;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.authcenter.config.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Clients {
    private final DateTimeIdGenerator generator;
    public record Client(String id,String clientId,String systemId,String purpose,Set<String> redirectUris,
                         Set<String> scopes,boolean directoryEnabled,String status,long version,
                         @JsonIgnore long securityVersion) {
        public boolean resource() { return purpose.equals("RESOURCE_SERVER"); }
        public boolean center() { return purpose.equals("CENTER_SPA"); }
        public boolean enabled() { return status.equals("ENABLED"); }
        public boolean origin(String value) {
            return value!=null && redirectUris.stream().anyMatch(raw -> {
                URI uri = URI.create(raw);
                return CenterProperties.isHttpUrl(uri) && value.equals("http://" + uri.getRawAuthority());
            });
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Created(Client client,String clientSecret) {
        @Override public String toString() { return "Created[redacted]"; }
    }
    private static final String SELECT="""
            SELECT b.*,c.client_id,c.redirect_uris,c.scopes FROM ac_client_binding b
            JOIN oauth2_registered_client c ON c.registered_client_id=b.registered_client_id
            """;
    private final JdbcTemplate db;
    private final RegisteredClientRepository registry;
    private final CenterProperties props;
    private final Argon2PasswordEncoder hashes=Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    private final Access access;

    public Clients(JdbcTemplate db, CenterProperties props, DateTimeIdGenerator generator, Access access) {
        this.access = access;
        this.generator = generator;
        this.db=db;
        this.props=props;
        registry=new CenterClientRepository(db);
    }

    private static Set<String> csv(String s) { return s==null || s.isEmpty()?Set.of():Set.of(s.split(",")); }

    private List<Client> query(String suffix,Object... args) {
        return db.query(SELECT+suffix,(r,i)->new Client(r.getString("registered_client_id"),r.getString("client_id"),
                r.getString("system_id"),r.getString("client_purpose"),csv(r.getString("redirect_uris")),
                csv(r.getString("scopes")),r.getBoolean("directory_enabled"),r.getString("status"),
                r.getLong("row_version"),r.getLong("security_version")),args);
    }
    public RegisteredClient registration(String id) {
        return registry.findById(id);
    }

    public void verifyCode(String client,String code,String verifier,
            org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService service) {
        var provider=new org.springframework.security.oauth2.server.authorization.authentication.PublicClientAuthenticationProvider(
                registry,service);
        try {
            provider.authenticate(new org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken(
                    client, ClientAuthenticationMethod.NONE,null,
                    Map.of("grant_type","authorization_code","code",code,"code_verifier",verifier)));
        } catch (OAuth2AuthenticationException e) { throw new Problem(400,"invalid_grant"); }
    }

    public Client byId(String id) {
        return query(" WHERE c.registered_client_id=?",id).stream().findFirst().orElseThrow(Problem::missing);
    }

    public Client lock(String id) {
        return query(" WHERE b.registered_client_id=? FOR UPDATE",id).stream().findFirst().orElseThrow(Problem::missing);
    }
    public Client external(String client) {
        return query(" WHERE c.client_id=?",client).stream().findFirst().orElseThrow(Problem::missing);
    }
    public List<Client> page(String after, int limit) {
        return search(null, null, null, null, after, limit);
    }

    public List<Client> search(String q, String purpose, String systemId, String status, String after, int limit) {
        String pattern = q == null ? null : "%" + q.toLowerCase(Locale.ROOT) + "%";
        return query("""
                 WHERE b.system_id IS NOT NULL AND c.registered_client_id > ?
                   AND (? IS NULL OR b.client_purpose = ?)
                   AND (? IS NULL OR b.system_id = ?)
                   AND (? IS NULL OR b.status = ?)
                   AND (? IS NULL OR c.registered_client_id LIKE ? OR LOWER(c.client_id) LIKE ?)
                 ORDER BY c.registered_client_id LIMIT ?
                """, after, purpose, purpose, systemId, systemId, status, status, pattern, pattern, pattern, limit);
    }
    public boolean ready(String system,String excluding) {
        return db.queryForObject("""
                SELECT COUNT(DISTINCT client_purpose) FROM ac_client_binding WHERE status='ENABLED'
                AND system_id=? AND registered_client_id<>?
                """,Integer.class,system,excluding)==2;
    }

    public Client resource(String clientId,String raw) {
        Client client=lock(external(clientId).id());
        if (!client.resource() || !client.enabled() || !hashes.matches(raw,registry.findById(client.id()).getClientSecret()))
            throw new Problem(401,"AUTHENTICATION_FAILED");
        return client;
    }

    private void validate(String key, Collection<String> urls,Collection<String> scopes) {
        require(urls!=null && !urls.isEmpty() && urls.size()<=10 && new HashSet<>(urls).size()==urls.size());
        for (String raw:urls) {
            require(raw!=null && raw.length()<=512 && raw.matches("http://[^/?#*,@]+(/[^?#*,]*)?"));
            try {
                URI uri=URI.create(raw);
                require(CenterProperties.isHttpUrl(uri)
                        && uri.normalize().equals(uri));
            } catch (IllegalArgumentException ex) { throw new Problem(400,"INVALID_REQUEST"); }
        }
        var expected=Set.of("openid","profile",key+".api");
        require(scopes!=null && scopes.containsAll(expected) && new HashSet<>(scopes).size()==scopes.size()
                && scopes.stream().allMatch(s -> s!=null && (expected.contains(s) || "directory.read".equals(s))));
    }

    public Client center(String clientId) {
        var current=query(" WHERE client_purpose='CENTER_SPA' FOR UPDATE");
        if (!current.isEmpty()) {
            state(current.getFirst().clientId().equals(clientId));
            return current.getFirst();
        }
        return register(null,null,clientId,"CENTER_SPA",List.of(props.issuer()+"/oauth/callback"),
                Set.of("openid","profile","center.api","center.admin"),false).client();
    }

    public String systemOf(String id) {
        return query(" WHERE c.registered_client_id=?",id).stream().filter(c -> !c.center()).map(Client::systemId)
                .findFirst().orElseThrow(Problem::missing);
    }

    public Created register(String system,String key,String clientId,String purpose,Collection<String> urls,
                            Collection<String> scopes,Boolean directory) {
        require(clientId!=null && !clientId.isBlank() && clientId.length()<=100 && !clientId.contains(":"));
        boolean resource="RESOURCE_SERVER".equals(purpose);
        boolean center=system==null;
        if (!center) state(access.lock(system).systemKey().equals(key));
        require(center ? "CENTER_SPA".equals(purpose) : resource || "SYSTEM_SPA".equals(purpose));
        if (!query(" WHERE c.client_id=?",clientId).isEmpty()) throw new Problem(409,"DUPLICATE_KEY");
        var app=RegisteredClient.withId(generator.nextIdStr()).clientId(clientId)
                .clientIdIssuedAt(Instant.now()).clientName(clientId);
        String secret=null;
        if (resource) {
            require(urls==null && scopes==null);
            secret=Fingerprints.secret();
            app.clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .clientSecret(hashes.encode(secret)).authorizationGrantType(new AuthorizationGrantType("urn:auth-center:resource-only"));
        } else {
            if (!center) { require(directory==null); validate(key,urls,scopes); }
            app.clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                    .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                    .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(Duration.ofMinutes(10))
                            .authorizationCodeTimeToLive(Duration.ofSeconds(60)).refreshTokenTimeToLive(props.sessionLifetime())
                            .reuseRefreshTokens(false).build());
            urls.forEach(app::redirectUri);
            scopes.forEach(app::scope);
        }
        var registration=app.build();
        registry.save(registration);
        db.update("""
                INSERT INTO ac_client_binding(id,registered_client_id,system_id,client_purpose,status,directory_enabled,
                 created_at,updated_at) VALUES(?,?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,generator.nextId(),registration.getId(),system,purpose,center?"ENABLED":"DISABLED",Boolean.TRUE.equals(directory));
        return new Created(lock(registration.getId()),secret);
    }

    public Created edit(Client client,String key,List<String> urls,List<String> scopes,Boolean directory,boolean rotate) {
        RegisteredClient prior=registry.findById(client.id());
        var builder=RegisteredClient.from(prior);
        String secret=null;
        if (client.resource()) {
            require(urls==null && scopes==null && (rotate == (directory==null)));
            if (rotate) {
                secret=Fingerprints.secret();
                builder.clientSecret(hashes.encode(secret));
            }
        } else {
            require(!rotate && directory==null && (urls!=null || scopes!=null));
            validate(key,urls==null ? client.redirectUris():urls,scopes==null ? client.scopes():scopes);
            if (urls!=null) builder.redirectUris(set -> { set.clear(); set.addAll(urls); });
            if (scopes!=null) builder.scopes(set -> { set.clear(); set.addAll(scopes); });
        }
        registry.save(builder.build());
        update(client.id(),client.status(),directory==null?client.directoryEnabled():directory);
        return new Created(lock(client.id()),secret);
    }

    public void update(String id,String status,boolean directory) {
        require("ENABLED".equals(status) || "DISABLED".equals(status));
        db.update("""
                UPDATE ac_client_binding SET status=?,directory_enabled=?,row_version=row_version+1,
                    security_version=security_version+1,updated_at=UTC_TIMESTAMP(6) WHERE registered_client_id=?
                """,status,directory,id);
    }
}
