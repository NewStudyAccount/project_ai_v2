package com.projectai.authcenter.modules.protocol;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.time.Instant;
import java.util.*;
import com.projectai.authcenter.config.*;
import com.projectai.authcenter.modules.client.Clients;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

import static com.projectai.authcenter.config.Fingerprints.digest;

@Repository
@Transactional(propagation=Propagation.MANDATORY)
public class Authorizations implements OAuth2AuthorizationService {
    private final DateTimeIdGenerator generator;
    private static final String REQUEST=OAuth2AuthorizationRequest.class.getName();
    private final JdbcTemplate db;
    private final Clients clients;
    private final SigningKeys keys;
    private final Revocations revoke;

    public Authorizations(JdbcTemplate db,Clients clients,SigningKeys keys,Revocations revoke, DateTimeIdGenerator generator) {
        this.generator = generator;
        this.db=db;
        this.clients=clients;
        this.keys=keys;
        this.revoke=revoke;
    }

    public record Binding(String id,String user,String client,String system,String session,long userVersion,
                          long clientVersion,Long siteVersion,Long grantVersion,Instant expires) {}
    public record Token(String state,int generation) {}

    private OAuth2Authorization build(String id,String client,String user,String redirect,String scope,
                                      String challenge,String nonce,OAuth2AuthorizationCode code) {
        var registered=clients.registration(client);
        Set<String> scopes=new LinkedHashSet<>(List.of(scope.split(" ")));
        var request=OAuth2AuthorizationRequest.authorizationCode().authorizationUri(keys.issuer()+"/oauth2/authorize")
                .clientId(registered.getClientId()).redirectUri(redirect).scopes(scopes)
                .additionalParameters(Map.of("code_challenge",challenge,"code_challenge_method","S256","nonce",nonce)).build();
        var builder=OAuth2Authorization.withRegisteredClient(registered).id(id).principalName(user)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizedScopes(scopes).attribute(REQUEST,request);
        if (code!=null) builder.token(code);
        return builder.build();
    }

    public String issue(Binding b,AuthorizationFlowStore.Request request,String scope) {
        Instant now=Instant.now();
        var code=new OAuth2AuthorizationCode(Fingerprints.secret(),now,earlier(now.plusSeconds(60),b.expires()));
        save(build(b.id(),b.client(),b.user(),request.redirectUri(),scope,request.codeChallenge(),request.nonce(),code));
        db.update("""
                INSERT INTO ac_authorization_binding(id,authorization_id,sso_session_id,registered_client_id,user_id,
                system_id,user_security_version,client_security_version,system_security_version,access_version,
                created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,generator.nextId(),b.id(),b.session(),b.client(),b.user(),b.system(),b.userVersion(),b.clientVersion(),b.siteVersion(),
                b.grantVersion(),now,b.expires());
        return code.getTokenValue();
    }

    static Instant earlier(Instant a,Instant b) { return a.isBefore(b)?a:b; }

    // SAS 只保存发码所需的白名单字段。换码与续期使用下方独立的条件更新，禁止覆盖历史代次。
    @Override public void save(OAuth2Authorization authorization) {
        OAuth2AuthorizationRequest request=authorization.getAttribute(REQUEST);
        var code=authorization.getToken(OAuth2AuthorizationCode.class).getToken();
        var params=request.getAdditionalParameters();
        db.update("""
                INSERT INTO oauth2_authorization(id,authorization_id,registered_client_id,principal_name,grant_type,authorized_scopes,
                attributes,code_fingerprint,code_issued_at,code_expires_at,created_at,updated_at)
                VALUES(?,?,?,?,'authorization_code',JSON_OBJECT('scope',?),JSON_OBJECT('redirect',?,'challenge',?,'nonce',?),
                ?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,Long.parseLong(authorization.getId()),authorization.getId(),authorization.getRegisteredClientId(),authorization.getPrincipalName(),
                String.join(" ",authorization.getAuthorizedScopes()),request.getRedirectUri(),params.get("code_challenge"),
                params.get("nonce"),digest(code.getTokenValue()),code.getIssuedAt(),code.getExpiresAt());
    }

    @Override public void remove(OAuth2Authorization authorization) { revoke.chain(authorization.getId()); }

    @Override public OAuth2Authorization findById(String id) { return read("authorization_id=?",id,null); }

    @Override public OAuth2Authorization findByToken(String raw,OAuth2TokenType type) {
        if (type==null || type.getValue().equals("code")) {
            var result=read("code_fingerprint=? AND code_consumed_at IS NULL AND code_expires_at>UTC_TIMESTAMP(6)",
                    digest(raw),raw);
            if (result!=null || type!=null) return result;
        }
        if (type!=null && !type.equals(OAuth2TokenType.ACCESS_TOKEN) && !type.equals(OAuth2TokenType.REFRESH_TOKEN)) return null;
        String tokenType=type==null?null:type.equals(OAuth2TokenType.ACCESS_TOKEN)?"ACCESS":"REFRESH";
        var b=locate(raw,tokenType);
        return b==null?null:findById(b.id());
    }

    private OAuth2Authorization read(String condition,Object arg,String raw) {
        return db.query("""
                SELECT authorization_id,registered_client_id,principal_name,attributes->>'$.redirect',authorized_scopes->>'$.scope',
                attributes->>'$.challenge',attributes->>'$.nonce',code_issued_at,code_expires_at
                FROM oauth2_authorization WHERE
                """+condition,(rs,i)->build(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7),raw==null?null:new OAuth2AuthorizationCode(raw,
                        rs.getTimestamp(8).toInstant(),rs.getTimestamp(9).toInstant())),arg).stream().findFirst().orElse(null);
    }

    public Binding locate(String raw,String type) {
        if ("CODE".equals(type)) return binding("authorization_id IN (SELECT authorization_id FROM oauth2_authorization WHERE code_fingerprint=?)",digest(raw));
        return binding("""
                authorization_id IN (SELECT authorization_id FROM ac_token_fingerprint WHERE token_fingerprint=?
                AND (? IS NULL OR token_type=?))
                """,digest(raw),type,type);
    }

    public Binding lock(String id) {
        return binding("authorization_id=? AND revoked_at IS NULL AND expires_at>UTC_TIMESTAMP(6) FOR UPDATE",id);
    }

    private Binding binding(String where,Object... args) {
        return db.query("SELECT * FROM ac_authorization_binding WHERE "+where,(r,i)->new Binding(
                r.getString("authorization_id"),r.getString("user_id"),r.getString("registered_client_id"),
                r.getString("system_id"),r.getString("sso_session_id"),r.getLong("user_security_version"),
                r.getLong("client_security_version"),r.getObject("system_security_version",Long.class),
                r.getObject("access_version",Long.class),r.getTimestamp("expires_at").toInstant()),args)
                .stream().findFirst().orElse(null);
    }

    public Token lockToken(String id,String raw,String type) {
        return db.query("""
                SELECT state,generation FROM ac_token_fingerprint WHERE token_fingerprint=? AND authorization_id=?
                AND token_type=? AND expires_at>UTC_TIMESTAMP(6) FOR UPDATE
                """,(r,i)->new Token(r.getString(1),r.getInt(2)),digest(raw),id,type).stream().findFirst().orElse(null);
    }

    public void consume(String id,String code) {
        if (db.update("""
                UPDATE oauth2_authorization SET code_consumed_at=UTC_TIMESTAMP(6),updated_at=UTC_TIMESTAMP(6)
                WHERE authorization_id=? AND code_fingerprint=? AND code_consumed_at IS NULL AND code_expires_at>UTC_TIMESTAMP(6)
                """,id,digest(code))!=1) throw new Problem(400,"invalid_grant");
    }

    public void rotate(String id,String raw) {
        if (db.update("""
                UPDATE ac_token_fingerprint SET state='USED',consumed_at=UTC_TIMESTAMP(6)
                WHERE authorization_id=? AND token_fingerprint=? AND token_type='REFRESH' AND state='ACTIVE'
                """,id,digest(raw))!=1) throw new Problem(400,"invalid_grant");
        db.update("UPDATE oauth2_authorization SET updated_at=UTC_TIMESTAMP(6) WHERE authorization_id=?",id);
    }

    public int purge() {
        int changed=db.update("""
                DELETE FROM ac_token_fingerprint WHERE expires_at<=UTC_TIMESTAMP(6)-INTERVAL 1 DAY
                ORDER BY expires_at LIMIT 500
                """);
        changed+=db.update("""
                UPDATE oauth2_authorization SET code_fingerprint=NULL
                WHERE code_fingerprint IS NOT NULL AND code_expires_at<=UTC_TIMESTAMP(6)-INTERVAL 1 DAY
                ORDER BY code_expires_at LIMIT 500
                """);
        var ids=db.queryForList("""
                SELECT authorization_id FROM ac_authorization_binding b
                WHERE expires_at<=UTC_TIMESTAMP(6)-INTERVAL 30 DAY
                AND NOT EXISTS(SELECT 1 FROM ac_token_fingerprint t WHERE t.authorization_id=b.authorization_id)
                ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED
                """,String.class);
        if (!ids.isEmpty()) {
            var params=Map.of("ids",ids);
            var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
            sql.update("DELETE FROM ac_authorization_binding WHERE authorization_id IN (:ids)",params);
            sql.update("DELETE FROM oauth2_authorization WHERE authorization_id IN (:ids)",params);
        }
        return changed+ids.size();
    }

    public void pair(Binding b,String jwt,String refresh,int generation,Instant now,Instant end) {
        if (!b.equals(lock(b.id()))) throw new Problem(400, "invalid_grant");
        long[] keysForPair = generator.nextIds(2);
        db.update("""
                INSERT INTO ac_token_fingerprint(id,token_fingerprint,authorization_id,token_type,generation,
                signing_kid,issued_at,expires_at) VALUES (?,?,?,'ACCESS',0,?,?,?),(?,?,?,'REFRESH',?,NULL,?,?)
                """,keysForPair[0],digest(jwt),b.id(),keys.kid(),now,end,keysForPair[1],digest(refresh),b.id(),generation,now,b.expires());
    }
}
