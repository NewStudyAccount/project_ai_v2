package com.projectai.authcenter;

import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.user.Accounts;
import com.projectai.authcenter.modules.user.credential.Passwords;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@EnabledIfEnvironmentVariable(named = "AC_TEST_CENTER_URL", matches = "jdbc:mysql://.+")
@SpringBootTest(properties = {
        "auth-center.issuer=http://auth.example.test", "AUTH_AVATAR_ORIGINS=http://avatar.test",
        "spring.sql.init.mode=never",
        "spring.datasource.url=${AC_TEST_CENTER_URL}", "spring.datasource.username=${AC_TEST_MYSQL_USER}",
        "spring.datasource.password=${AC_TEST_MYSQL_PASSWORD:}", "spring.data.redis.host=${AC_TEST_REDIS_HOST}",
        "spring.data.redis.port=${AC_TEST_REDIS_PORT}", "spring.data.redis.username=${AC_TEST_REDIS_USER:}",
        "spring.data.redis.password=${AC_TEST_REDIS_PASSWORD:}"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CenterIntegrationTest {
    private static final String BLOCKED = Fingerprints.secret();
    @Autowired JdbcTemplate sql;
    @Autowired com.projectai.authcenter.config.id.DateTimeIdGenerator generator;
    @Autowired TransactionTemplate tx;
    @Autowired Accounts users;
    @Autowired ObjectMapper json;
    @Autowired Passwords passwords;
    @Autowired com.projectai.authcenter.application.Operations operations;
    @Autowired com.projectai.authcenter.application.AccountChanges changes;
    @Autowired com.projectai.authcenter.modules.access.Access access;
    @Autowired com.projectai.authcenter.modules.client.Clients clients;
    @Autowired com.projectai.authcenter.application.Registration registration;
    @Autowired MockMvc mvc;

    private String adminPassword = IsolatedDatabase.TEST_ADMIN_PASSWORD;
    private String serverSecret;
    private Cookie readerCookie;
    private String readerPassword;
    private String readerId;
    private String adminJwt, readerJwt, teamJwt;

    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String CALLBACK = "http://team.example.test/cb";
    private static final String SCOPES = "openid profile team.api directory.read";
    private static final String API = "/api/v1", ADMIN = API + "/admin", ME = API + "/me", USERS = ADMIN + "/users";
    private final String verifier = Fingerprints.secret();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        IsolatedDatabase.install("AC_TEST_CENTER_URL");
        var list = Files.createTempFile("ac-it-", ".txt");
        list.toFile().deleteOnExit();
        Files.writeString(list, HexFormat.of().formatHex(Fingerprints.digest(BLOCKED)));
        registry.add("AUTH_PASSWORD_BLOCKLIST", list::toString);
        var file = Files.createTempFile("ac-keys-", ".json");
        file.toFile().deleteOnExit();
        var keyPair = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("test").generate();
        Files.writeString(file, new com.nimbusds.jose.jwk.JWKSet(keyPair).toString(false));
        registry.add("AUTH_JWKS_FILE", file::toString);
        registry.add("AUTH_SIGNING_KID", () -> "test");
        String env = "it-" + UUID.randomUUID().toString().substring(0, 12);
        String key = Base64.getEncoder().encodeToString(Fingerprints.digest(Fingerprints.secret()));
        registry.add("AUTH_HMAC_KEY", () -> key);
        registry.add("auth-center.environment", () -> env);
    }

    <T> T run(Supplier<T> operation) { return tx.execute(s -> operation.get()); }

    void race(Runnable operation, String expected) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            Callable<String> task = () -> {
                start.await(5, TimeUnit.SECONDS);
                try { operation.run(); return "ok"; }
                catch (Problem error) { return error.code; }
            };
            var first = pool.submit(task);
            var second = pool.submit(task);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("ok", expected);
        }
    }

    private void op(String command, String login) {
        operations.execute(command, login, "op", "reviewer", "test2");
    }

    @Test @Order(1) void passwordPolicyAndWorkFactor() {
        for (String invalid : List.of("x".repeat(7), "x".repeat(129), " ".repeat(16), BLOCKED)) {
            assertThatThrownBy(() -> passwords.encode(invalid)).hasMessage("PASSWORD_REJECTED");
        }
        String sample = " 密".repeat(64);
        long start = System.nanoTime();
        for (int i = 0; i < 3; i++) {
            String encoded = passwords.encode(sample);
            assertThat(encoded).startsWith("{argon2id-v1}$argon2id$");
            assertThat(passwords.matches(sample, encoded)).isTrue();
        }
        String generated = passwords.generate();
        assertThat(passwords.matches(generated, passwords.encode(generated))).isTrue();
        System.out.println("Argon2id mean encode/verify ms = " + (System.nanoTime() - start) / 6000000);
    }

    @Test @Order(2) void preprovisionedAdminAndAccountCreation() throws Exception {
        // 激活路径已彻底移除
        send(get("/activate"), 403);
        send(post("/api/v1/activate"), 403);
        // 预置管理员与中心 SPA 启动即可用
        run(() -> users.authenticate("ADMIN", adminPassword));
        String initPwd = passwords.generate();
        var user = run(() -> users.create("Example", "测试用户", initPwd));
        assertThat(user.status()).isEqualTo("ACTIVE");
        run(() -> users.authenticate("example", initPwd));
        assertThatThrownBy(() -> run(() -> users.create("example", "重复", initPwd)))
                .isInstanceOf(DuplicateKeyException.class);
        var patch = json.createObjectNode().put("displayName", "更新").put("version", 1);
        race(() -> run(() -> users.edit(user.id(), 1, patch)), "VERSION_CONFLICT");
        assertThatThrownBy(() -> run(() -> users.edit(user.id(), 2, patch.put("isAdmin", true))))
                .hasMessage("INVALID_REQUEST");
        assertThat(run(() -> users.get(user.id())).securityVersion()).isOne();
    }

    @Test @Order(3) void bootstrapAndReissueRemovedAndLastAdminProtected() {
        assertThatThrownBy(() -> op("remove", "admin")).hasMessage("STATE_CONFLICT");
        assertThatThrownBy(() -> op("recover", "admin")).hasMessage("INVALID_REQUEST");
        assertThatThrownBy(() -> op("reissue", "admin")).hasMessage("INVALID_REQUEST");
        assertThatThrownBy(() -> op("bootstrap", "new")).hasMessage("INVALID_REQUEST");
        run(() -> users.authenticate("admin", adminPassword));
    }

    @Test @Order(4) void twoStateLifecycleAndAdminSetPassword() {
        String actor = run(() -> users.search(null, null, true, "", 10).getFirst()).id();
        var site = run(() -> access.create("sample", "示例", "http://sample.example.test/"));
        run(() -> { access.status(site.id(),"ENABLED"); access.status(site.id(),"DISABLED"); return true; });
        var created = changes.create(actor, "employee", "测试员工", "GENERATED", null, Map.of("sample","DEFAULT"));
        String id = created.user().id();
        String initialPwd = created.initialPassword();
        assertThat(initialPwd).isNotBlank();
        assertThat(created.user().status()).isEqualTo("ACTIVE");
        assertThat(run(() -> access.lockGrant(id, site)).granted()).isTrue();
        assertThatThrownBy(() -> changes.ordinary(actor)).hasMessage("ACCESS_DENIED");
        run(() -> users.authenticate("employee", initialPwd));

        // 运维授予与撤销管理员资格
        op("grant", "employee");
        assertThatThrownBy(() -> changes.ordinary(id)).hasMessage("ACCESS_DENIED");
        op("remove", "employee");

        // 本人改密
        String selfNext = passwords.generate();
        changes.password(id, initialPwd, selfNext);
        assertThatThrownBy(() -> run(() -> users.authenticate("employee", initialPwd))).hasMessage("AUTHENTICATION_FAILED");
        assertThat(run(() -> users.authenticate("employee", selfNext)).id()).isEqualTo(id);

        // 管理员直接改密（无重置码流程）
        long ver = run(() -> users.get(id)).version();
        var adminSet = changes.setPassword(actor, id, ver, "GENERATED", null);
        assertThat(adminSet.generatedPassword()).isNotBlank();
        assertThatThrownBy(() -> run(() -> users.authenticate("employee", selfNext))).hasMessage("AUTHENTICATION_FAILED");
        assertThat(run(() -> users.authenticate("employee", adminSet.generatedPassword())).id()).isEqualTo(id);
        assertThat(run(() -> access.lockGrant(id, site)).granted()).isTrue();

        // 停用保留凭据并撤销准入；恢复直转 ACTIVE 可凭原密码登录但准入不自动恢复
        changes.status(actor, id, "DISABLED", adminSet.version());
        assertThatThrownBy(() -> run(() -> users.authenticate("employee", adminSet.generatedPassword())))
                .hasMessage("AUTHENTICATION_FAILED");
        assertThatThrownBy(() -> changes.grant(actor, id, "sample", "DEFAULT", 2)).hasMessage("STATE_CONFLICT");
        assertThat(run(() -> access.lockGrant(id, site)).granted()).isFalse();

        changes.status(actor, id, "ACTIVE", adminSet.version() + 1);
        assertThat(run(() -> users.get(id)).status()).isEqualTo("ACTIVE");
        assertThat(run(() -> users.authenticate("employee", adminSet.generatedPassword())).id()).isEqualTo(id);
        assertThat(run(() -> access.lockGrant(id, site)).granted()).isFalse();
    }

    @Test @Order(5) void clientsAndGrants() {
        op("center", "center-web");
        var admin = run(() -> users.search(null, null, true, "", 10).getFirst());
        String actor = admin.id();
        String site = run(() -> access.create("team", "团队", "http://team.example.test")).id();
        assertThatThrownBy(() -> registration.siteStatus(actor, site, 1, "ENABLED", actor)).hasMessage("STATE_CONFLICT");
        List<String> urls = List.of("http://team.example.test/cb");
        List<String> scopes = List.of("openid", "profile", "team.api", "directory.read");
        assertThatThrownBy(() -> registration.create(actor, site, "a", "SYSTEM_SPA", List.of("http://bad.test/*"), scopes, null))
                .hasMessage("INVALID_REQUEST");
        assertThatThrownBy(() -> registration.create(actor, site, "a", "SYSTEM_SPA", urls, List.of("openid", "profile", "bad.api"), null))
                .hasMessage("INVALID_REQUEST");
        assertThatThrownBy(() -> registration.create(actor, site, "a", "SYSTEM_SPA", List.of("https://team.example.test/cb"), scopes, null))
                .hasMessage("INVALID_REQUEST");
        var spa = registration.create(actor, site, "team-web", "SYSTEM_SPA", urls, scopes, null);
        assertThat(spa.client().enabled()).isFalse();
        assertThat(spa.client().origin("http://team.example.test")).isTrue();
        assertThat(spa.client().origin("https://team.example.test")).isFalse();
        assertThat(spa.client().origin("http://team.example.test:9999")).isFalse();
        assertThatThrownBy(() -> registration.create(actor, site, "team-web", "SYSTEM_SPA", urls, scopes, null)).hasMessage("DUPLICATE_KEY");
        assertThatThrownBy(() -> registration.create(actor, site, "other", "SYSTEM_SPA", urls, scopes, null)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> run(() -> clients.external("other"))).hasMessage("NOT_FOUND");
        var server = registration.create(actor, site, "team-service", "RESOURCE_SERVER", null, null, true);
        for (var app : List.of(spa, server)) registration.change(actor, app.client().id(), 1, "ENABLED", null, null, null, false);
        assertThatThrownBy(() -> registration.siteStatus(actor,site,1,"ENABLED",null)).hasMessage("INVALID_REQUEST");
        registration.siteStatus(actor, site, 1, "ENABLED", actor);
        assertThatThrownBy(() -> changes.grant(actor,actor,"team","DEFAULT",1)).hasMessage("LAST_SYSTEM_ADMIN");
        String id = server.client().id();
        assertThatThrownBy(() -> registration.change(actor, id, 2, "DISABLED", null, null, null, false)).hasMessage("STATE_CONFLICT");
        var fresh = registration.change(actor, id, 2, null, null, null, null, true);
        serverSecret = fresh.clientSecret();
        assertThatThrownBy(() -> registration.change(actor, id, 2, null, null, null, null, true)).hasMessage("VERSION_CONFLICT");
        assertThatThrownBy(() -> run(() -> clients.resource("team-service", server.clientSecret()))).hasMessage("AUTHENTICATION_FAILED");
        assertThat(run(() -> clients.resource("team-service", fresh.clientSecret())).directoryEnabled()).isTrue();
        assertThat(json.valueToTree(run(() -> clients.page("", 10))).toString()).doesNotContain("clientSecret", "securityVersion", "center-web");

        readerPassword = passwords.generate();
        var reader = changes.create(actor, "Reader", "读者", "MANUAL", readerPassword, Map.of("team","DEFAULT")).user();
        readerId = reader.id();
        changes.grant(actor, readerId, "team", "DEFAULT", 1);
        assertThatThrownBy(() -> changes.grant(actor, readerId, "team", "DEFAULT", 0)).hasMessage("VERSION_CONFLICT");
        changes.grant(actor, readerId, "team", null, 1);
        changes.grant(actor, readerId, "team", "DEFAULT", 2);
        assertThat(run(() -> access.lockGrant(readerId, access.lock(site))).version()).isEqualTo(3);
    }

    @Test @Order(6) void keys(@Autowired com.projectai.authcenter.modules.protocol.SigningKeys keys) throws Exception {
        var now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertThat(keys.issuer()).isEqualTo("http://auth.example.test");
        var audience = List.of("team-api", keys.issuer() + "/userinfo");
        String jwt = keys.sign("sample", audience, now, now.plusSeconds(600), "team-web", "team.api", null);
        assertThat(keys.verify(jwt, now).getIssuer()).isEqualTo(keys.issuer());
        assertThat(keys.verify(jwt, now.plusSeconds(599)).getAudience()).isEqualTo(audience);
        assertThatThrownBy(() -> keys.verify(jwt, now.plusSeconds(600))).hasMessage("INVALID_TOKEN");
        assertThatThrownBy(() -> keys.verify(jwt, now.minusSeconds(1))).hasMessage("INVALID_TOKEN");
        String id = keys.sign("sample", List.of("team-web"), now, now.plusSeconds(300), null, null, "nonce");
        assertThatThrownBy(() -> keys.verify(id, now)).hasMessage("INVALID_TOKEN");
        assertThat(json.valueToTree(keys.publicKeys()).path("keys").get(0).properties())
                .extracting(Map.Entry::getKey).contains("kid", "n", "e").doesNotContain("d", "p", "q", "dp", "dq", "qi");
        assertThat(mvc.perform(get("/.well-known/openid-configuration")).andReturn().getResponse().getContentAsString())
                .contains("http://auth.example.test/oauth2/jwks", "S256");
    }

    MockHttpServletResponse send(MockHttpServletRequestBuilder request, int expected) throws Exception {
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
    }

    Cookie cookie(MockHttpServletResponse response) {
        String header = response.getHeader("Set-Cookie");
        assertThat(header != null && header.startsWith("ac-session=")).isTrue();
        return new Cookie("ac-session", header.substring("ac-session=".length(), header.indexOf(';')));
    }

    Cookie login(String user, String password) throws Exception {
        var csrf = send(get("/api/v1/csrf"), 200);
        var initial = cookie(csrf);
        var response = send(post("/login").cookie(initial).contentType(FORM)
                .param("_csrf", json.readTree(csrf.getContentAsString()).get("token").asText())
                .param("username", user).param("password", password), 303);
        var current = cookie(response);
        assertThat(current.getValue().equals(initial.getValue())).isFalse();
        return current;
    }

    @Test @Order(7) void browserLogin() throws Exception {
        var csrf = send(get("/api/v1/csrf"), 200);
        for (int i = 0; i < 6; i++) {
            var result = send(post("/login").contentType(FORM).cookie(cookie(csrf)).param("username", "unknown")
                    .param("password", Fingerprints.secret()).param("_csrf", json.readTree(csrf.getContentAsString())
                            .get("token").asText()), i < 5 ? 401 : 429);
            if (i == 5) assertThat(result.getHeader("Retry-After")).isNotEmpty();
        }
        // 会话到期由 JVM 计算，数据库的 UTC_TIMESTAMP 可能来自另一台主机。
        long earliest = java.time.Instant.now().getEpochSecond() + 28800;
        readerCookie = login("reader", readerPassword);
        long latest = java.time.Instant.now().getEpochSecond() + 28800;
        assertThat(sql.queryForObject("SELECT UNIX_TIMESTAMP(expires_at) FROM ac_sso_session WHERE user_id=?",
                Long.class, readerId)).isBetween(earliest, latest);
    }

    MockHttpServletRequestBuilder authorize(String state, String callback) {
        return get("/oauth2/authorize").param("client_id", "team-web").param("redirect_uri", callback)
                .param("response_type", "code").param("scope", SCOPES).param("state", state).param("nonce", Fingerprints.secret())
                .param("code_challenge_method", "S256")
                .param("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(Fingerprints.digest(verifier)));
    }

    String code(Cookie session) throws Exception {
        var location = send(authorize("state", CALLBACK).cookie(session), 302).getHeader("Location");
        assertThat(location.startsWith(CALLBACK + "?code=")).isTrue();
        return location.split("code=")[1].split("&")[0];
    }

    MockHttpServletRequestBuilder exchange(String code, String verifier) {
        return post("/oauth2/token").contentType(FORM).param("client_id", "team-web")
                .param("grant_type", "authorization_code").param("redirect_uri", CALLBACK)
                .param("code_verifier", verifier).param("code", code);
    }

    MockHttpServletRequestBuilder refresh(String token) {
        return post("/oauth2/token").contentType(FORM).param("client_id", "team-web")
                .param("grant_type", "refresh_token").param("refresh_token", token);
    }

    com.fasterxml.jackson.databind.JsonNode body(MockHttpServletRequestBuilder request, int status) throws Exception {
        return json.readTree(send(request, status).getContentAsByteArray());
    }

    boolean active(String jwt) throws Exception {
        return body(post("/oauth2/introspect").contentType(FORM).param("token", jwt)
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(("team-service:" + serverSecret)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))), 200).get("active").asBoolean();
    }

    @Test @Order(8) void flows() throws Exception {
        var first = send(authorize("first", CALLBACK), 302);
        var before = cookie(first);
        var second = send(authorize("second", CALLBACK).cookie(before), 302);
        var csrf = body(get("/api/v1/csrf").cookie(before), 200).get("token").asText();
        String one = first.getHeader("Location").split("=")[1];
        String two = second.getHeader("Location").split("=")[1];
        send(get("/oauth2/authorize").param("flowId", one).cookie(readerCookie), 400);
        var login = send(post("/login").cookie(before).contentType(FORM).param("_csrf", csrf)
                .param("username", "reader").param("password", readerPassword).param("flowId", one), 303);
        var after = cookie(login);
        assertThat(send(get(login.getHeader("Location")).cookie(after), 302).getHeader("Location").endsWith("state=first")).isTrue();
        assertThat(send(get("/oauth2/authorize").param("flowId", two).cookie(after), 302)
                .getHeader("Location").endsWith("state=second")).isTrue();
        send(get("/oauth2/authorize").param("flowId", one).cookie(after), 400);
        assertThat(send(authorize("bad", "http://invalid.test/"), 400).getHeader("Location")).isNull();
    }

    @Test @Order(9) void tokens() throws Exception {
        String code = code(readerCookie);
        assertThat(body(exchange(code, Fingerprints.secret()), 400).path("error").asText()).isEqualTo("invalid_grant");
        var pair = body(exchange(code, verifier), 200);
        send(exchange(code, verifier), 400);
        var jwt = pair.get("access_token").asText();
        String old = pair.get("refresh_token").asText();
        assertThat(active(jwt)).isTrue();
        send(get("/userinfo").header("Authorization", "Bearer " + pair.get("id_token").asText()), 401);
        for (var req : List.of(get("/userinfo"), post("/userinfo"))) {
            var info = body(req.header("Authorization", "Bearer " + jwt), 200);
            assertThat(info.get("sub").asText()).isEqualTo(readerId);
            assertThat(info.size()).isEqualTo(3);
        }
        send(refresh(old).param("scope", SCOPES + " center.admin"), 400);
        var next = body(refresh(old), 200);
        assertThat(active(jwt)).isTrue();
        assertThat(active(next.get("access_token").asText())).isTrue();
        send(refresh(old), 400);
        assertThat(active(jwt)).isFalse();
        assertThat(active(next.get("access_token").asText())).isFalse();
        send(refresh(next.get("refresh_token").asText()), 400);
    }

    @Test @Order(10) void rollbackAndConcurrency() throws Exception {
        String pending = code(readerCookie);
        sql.execute("CREATE TRIGGER fail_pair BEFORE INSERT ON ac_token_fingerprint FOR EACH ROW SIGNAL SQLSTATE '45000'");
        try { send(exchange(pending, verifier), 503); }
        finally { sql.execute("DROP TRIGGER fail_pair"); }
        var pair = body(exchange(pending, verifier), 200);
        String jwt = pair.get("access_token").asText(), raw = pair.get("refresh_token").asText();
        assertThat(sql.queryForObject("""
                SELECT COUNT(*) FROM oauth2_authorization WHERE LOCATE(?,attributes)>0 OR LOCATE(?,attributes)>0
                OR LOCATE(?,attributes)>0 OR LOCATE(?,attributes)>0
                """, Integer.class, jwt, raw, pending, verifier)).isZero();
        var other = body(exchange(code(readerCookie), verifier), 200);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new CyclicBarrier(2);
            Callable<MockHttpServletResponse> call = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(refresh(raw)).andReturn().getResponse();
            };
            var a = pool.submit(call);
            var b = pool.submit(call);
            var replies = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertThat(replies).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 400);
            for (var response : replies) if (response.getStatus() == 200) {
                var fresh = json.readTree(response.getContentAsByteArray());
                send(refresh(fresh.get("refresh_token").asText()), 400);
            }
        }
        assertThat(active(jwt)).isFalse();
        assertThat(active(other.get("access_token").asText())).isTrue();
        String used = other.get("refresh_token").asText(), current = used;
        for (int i = 0; i < 12; i++) current = body(refresh(current), 200).get("refresh_token").asText();
        send(refresh(current), 429);
        send(refresh(used), 400);
        send(refresh(current), 400);
    }

    @Test @Order(11) void revokeScope() throws Exception {
        var a = body(exchange(code(readerCookie), verifier), 200);
        var b = body(exchange(code(readerCookie), verifier), 200);
        var third = login("reader", readerPassword);
        var c = body(exchange(code(third), verifier), 200);
        for (int i = 0; i < 2; i++) send(post("/oauth2/revoke").contentType(FORM).param("client_id", "team-web")
                .param("token", a.get("refresh_token").asText()), 200);
        assertThat(active(a.get("access_token").asText())).isFalse();
        assertThat(active(b.get("access_token").asText())).isFalse();
        assertThat(active(c.get("access_token").asText())).isTrue();
        var csrf = body(get("/api/v1/csrf").cookie(third), 200).get("token").asText();
        var logout = send(post("/api/v1/logout").cookie(third).header("X-CSRF-TOKEN", csrf), 204);
        assertThat(logout.getHeader("Set-Cookie")).startsWith("ac-session=").contains("Max-Age=0").doesNotContain("Secure");
        assertThat(active(c.get("access_token").asText())).isFalse();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_session_cleanup", Integer.class)).isZero();
    }

    @Test @Order(12) void missingSessionAndRollback(@Autowired com.projectai.authcenter.modules.session.Sessions sessions,
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired com.projectai.authcenter.config.CenterProperties props) throws Exception {
        var session = login("reader", readerPassword);
        var pair = body(exchange(code(session), verifier), 200);
        var logical = sql.queryForObject("SELECT sso_session_id FROM ac_authorization_binding JOIN ac_token_fingerprint USING(authorization_id) WHERE token_fingerprint=?",
                String.class, Fingerprints.digest(pair.get("access_token").asText()));
        var key = props.namespace("session") + ":index:" + logical;
        String cached = redis.opsForValue().get(key);
        redis.delete(key);
        assertThat(active(pair.get("access_token").asText())).isFalse();
        redis.opsForValue().set(key, cached, java.time.Duration.ofSeconds(30));
        assertThat(active(pair.get("access_token").asText())).isFalse();
        var replayed = send(authorize("replay", CALLBACK).cookie(session), 302);
        assertThat(replayed.getHeader("Location")).startsWith("/login?flowId=");
        redis.delete(key);
        assertThat(sql.queryForObject("SELECT revoked_at IS NOT NULL FROM ac_sso_session WHERE sso_session_id=?", Boolean.class, logical)).isTrue();
        sql.update("INSERT INTO ac_session_cleanup(id,sso_session_id,attempts,next_retry_at,created_at) VALUES(?,?,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))", generator.nextId(), logical);
        redis.opsForValue().set(key, cached, java.time.Duration.ofSeconds(30));
        sessions.clean();
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_session_cleanup WHERE sso_session_id=?", Integer.class, logical)).isZero();
        var rolled = tx.execute(status -> {
            var login = sessions.create(readerId, users.get(readerId).securityVersion(), Fingerprints.secret(), "test");
            status.setRollbackOnly();
            return login.sessionId();
        });
        assertThat(redis.hasKey(props.namespace("session") + ":index:" + rolled)).isFalse();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_sso_session WHERE sso_session_id=?", Integer.class, rolled)).isZero();
        String pending = code(readerCookie);
        send(post("/oauth2/token").contentType(FORM).param("client_id", "center-web").param("grant_type", "authorization_code")
                .param("redirect_uri", CALLBACK).param("code_verifier", verifier).param("code", pending), 400);
        sql.update("UPDATE oauth2_authorization SET code_expires_at=UTC_TIMESTAMP(6) WHERE code_fingerprint=?", Fingerprints.digest(pending));
        send(exchange(pending, verifier), 400);
    }

    String center(Cookie session) throws Exception {
        String callback = "http://auth.example.test/oauth/callback";
        var response = send(get("/oauth2/authorize").cookie(session).param("client_id", "center-web")
                .param("redirect_uri", callback).param("response_type", "code").param("scope", "openid profile center.api center.admin")
                .param("state", "state").param("nonce", Fingerprints.secret()).param("code_challenge_method", "S256")
                .param("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(Fingerprints.digest(verifier))), 302);
        String value = response.getHeader("Location").split("code=")[1].split("&")[0];
        return body(post("/oauth2/token").contentType(FORM).param("client_id", "center-web")
                .param("grant_type", "authorization_code").param("redirect_uri", callback).param("code", value)
                .param("code_verifier", verifier), 200).get("access_token").asText();
    }

    com.fasterxml.jackson.databind.JsonNode api(String jwt, MockHttpServletRequestBuilder req, int status, Object... data) throws Exception {
        req.header("Authorization", "Bearer " + jwt);
        if (data.length > 0) req.contentType("application/json").content(json.writeValueAsBytes(data[0]));
        var exchange = mvc.perform(req).andExpect(status().is(status)).andReturn();
        var res = exchange.getResponse();
        if (status == 204 && Set.of(ME + "/password", ME + "/sessions").contains(exchange.getRequest().getRequestURI())) {
            assertThat(res.getHeader("Set-Cookie")).startsWith("ac-session=").contains("Max-Age=0", "HttpOnly", "SameSite=Lax", "Path=/")
                    .doesNotContain("Secure", "Domain=");
        }
        if (status == 204) assertThat(res.getContentAsByteArray()).isEmpty();
        var result = json.readTree(res.getContentAsByteArray());
        if (status >= 400) assertThat(result.path("traceId").asText()).isEqualTo(res.getHeader("X-Request-Id"));
        return result;
    }

    @Test @Order(13) void accountsApi() throws Exception {
        var adminSession = login("admin", adminPassword);
        adminJwt = center(adminSession);
        // 中心管理员默认可进入所有已启用的业务系统（无需单独在 ac_user_system_access 授权）
        var adminMe = api(adminJwt, get(ME), 200);
        assertThat(adminMe.get("systems").size()).isOne();
        assertThat(adminMe.get("systems").get(0).get("systemKey").asText()).isEqualTo("team");
        var adminTeamPair = body(exchange(code(adminSession), verifier), 200);
        assertThat(active(adminTeamPair.get("access_token").asText())).isTrue();
        readerJwt = center(readerCookie);
        teamJwt = body(exchange(code(readerCookie), verifier), 200).get("access_token").asText();
        api(teamJwt, get(ME), 401);
        api(readerJwt, get(USERS), 403);
        var me = api(readerJwt, get(ME), 200);
        assertThat(me.get("systems").size()).isOne();
        assertThat(me.get("user").has("isAdmin")).isTrue();
        assertThat(me.get("user").has("pendingPurpose")).isFalse();
        assertThat(me.get("user").has("securityVersion")).isFalse();
        long version = me.get("user").get("version").asLong();
        api(readerJwt, patch(ME), 400, Map.of("version", version, "isAdmin", true));
        var update = Map.of("version", version, "displayName", "新读者");
        for (var invalid : List.of("https://avatar.test/a", "http://avatar.test.evil/a")) {
            api(readerJwt, patch(ME), 400, Map.of("version", version, "avatarUrl", invalid));
        }
        api(readerJwt, patch(ME), 200, Map.of("version", version, "displayName", "新读者", "avatarUrl", "http://avatar.test/a"));
        api(readerJwt, patch(ME), 409, update);
        assertThat(body(get("/userinfo").header("Authorization", "Bearer " + teamJwt), 200).get("name").asText()).isEqualTo("新读者");

        // 筛选与汇总计数
        var page = api(adminJwt, get(USERS).param("limit", "1"), 200);
        assertThat(page.get("summary").get("total").asLong()).isGreaterThanOrEqualTo(3);
        String cursor = page.get("nextCursor").asText();
        api(adminJwt, get(USERS).param("cursor", cursor), 200);
        api(adminJwt, get(USERS).param("cursor", cursor + "1"), 400);
        api(adminJwt, get(USERS).param("limit", "101"), 400);
        assertThat(api(adminJwt, get(USERS).param("q", "reader").param("status", "ACTIVE").param("isAdmin", "false"), 200)
                .get("items").size()).isOne();

        // 建号即 ACTIVE + 一次性初始密码 + 初始准入
        var profile = Map.of("username", "newperson", "displayName", "新员工",
                "passwordMode", "GENERATED", "initialGrants", List.of(Map.of("systemKey","team","role","DEFAULT")));
        var created = api(adminJwt, post(USERS), 201, profile);
        String id = created.get("user").get("id").asText();
        String generatedInitial = created.get("initialPassword").asText();
        assertThat(created.get("user").get("status").asText()).isEqualTo("ACTIVE");
        assertThat(generatedInitial.length()).isGreaterThanOrEqualTo(8);
        api(adminJwt, post(USERS), 409, profile);

        // 新建账号无需激活直接登录
        var newSession = login("newperson", generatedInitial);
        String newJwt = center(newSession);
        assertThat(api(newJwt, get(ME), 200).get("systems").size()).isOne();

        String base = USERS + "/" + id;
        var detail = api(adminJwt, get(base), 200);
        assertThat(detail.get("grantedSystemCount").asLong()).isOne();
        assertThat(detail.get("activeSessionCount").asLong()).isOne();
        api(adminJwt, patch(base), 200, Map.of("version", 1, "displayName", "普通员工"));
        api(adminJwt, get(base + "/access"), 200);

        // 管理员直接改密 -> 新密码可用且旧会话立即失效
        var resetRes = api(adminJwt, put(base + "/password"), 200, Map.of("version", 2, "passwordMode", "GENERATED"));
        assertThat(resetRes.get("generatedPassword").asText()).isNotBlank();
        api(newJwt, get(ME), 401);
        var relogin = login("newperson", resetRes.get("generatedPassword").asText());
        assertThat(relogin).isNotNull();

        // 停用保留凭据 + 恢复直用原密码登录
        api(adminJwt, put(base + "/status"), 204, Map.of("version", 3, "status", "DISABLED"));
        api(adminJwt, put(base + "/status"), 204, Map.of("version", 4, "status", "ACTIVE"));
        assertThat(login("newperson", resetRes.get("generatedPassword").asText())).isNotNull();

        // 不能通过普通管理接口操作管理员
        String adminId = api(adminJwt, get(ME), 200).get("user").get("id").asText();
        api(adminJwt, patch(USERS + "/" + adminId), 403, update);
        api(adminJwt, put(USERS + "/" + adminId + "/password"), 403, Map.of("version", 1, "passwordMode", "GENERATED"));
    }

    @Test @Order(14) void auditApi() throws Exception {
        String url = ADMIN + "/audit-events";
        api(readerJwt, get(url), 403);
        api(adminJwt, get(url).param("from", "2020-01-01T00:00:00Z").param("to", "2020-02-02T00:00:00Z"), 400);
        var page = api(adminJwt, get(url).param("limit", "2").param("result", "SUCCESS"), 200);
        var items = page.get("items");
        assertThat(items.size()).isEqualTo(2);
        String cursor = page.get("nextCursor").asText();
        api(adminJwt, get(url).param("cursor", cursor), 400);
        api(adminJwt, get(url).param("cursor", cursor).param("result", "SUCCESS"), 200);
        api(adminJwt, get(url).param("cursor", cursor + "A").param("result", "SUCCESS"), 400);
        var pwdEvents = api(adminJwt, get(url).param("action", "ADMIN_PASSWORD_SET"), 200).get("items");
        assertThat(pwdEvents.size()).isGreaterThanOrEqualTo(1);
        assertThat(pwdEvents.get(0).path("safeDetails").path("passwordMode").asText()).isEqualTo("GENERATED");
    }

    MockHttpServletRequestBuilder directory(MockHttpServletRequestBuilder req) {
        return req.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(("team-service:" + serverSecret)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8))).header("X-User-Access-Token", teamJwt);
    }

    @Test @Order(15) void directoryApi() throws Exception {
        String url = API + "/directory/users";
        var items = body(directory(get(url)), 200).get("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).size()).isEqualTo(2);
        assertThat(body(directory(get(url + "/" + readerId)), 200).get("id").asText()).isEqualTo(readerId);
        send(directory(get(url + "/202612270905030042")), 404);
        send(directory(get(url).param("systemId", "another")), 400);
        send(directory(get(url + "/unavailable")), 400);
        for (Object bad : List.of(202612270905030042L, "2.0261227090503e17", "123")) {
            send(directory(post(url + "/batch")).contentType("application/json")
                    .content(json.writeValueAsBytes(Map.of("userIds", List.of(readerId, bad)))), 400);
        }
        for (var ids : List.of(List.of("202612270905030042", readerId), List.of(readerId, readerId),
                java.util.stream.IntStream.range(0, 101).mapToObj(Integer::toString).toList())) {
            var response = body(directory(post(url + "/batch")).contentType("application/json")
                    .content(json.writeValueAsBytes(Map.of("userIds", ids))), ids.contains("202612270905030042") ? 200 : 400);
            if (ids.contains("202612270905030042")) assertThat(response.size()).isOne();
        }
    }

    @Test @Order(16) void registrationApi() throws Exception {
        String systems = ADMIN + "/systems", apps = ADMIN + "/clients";
        var site = api(adminJwt, post(systems), 201, Map.of("systemKey", "desk", "name", "办公", "entryUrl", "http://desk.test/"));
        String id = site.get("id").asText(), base = systems + "/" + id;
        assertThat(api(adminJwt, get(systems).param("q", "desk").param("status", "DISABLED"), 200).get("items").size()).isOne();
        api(adminJwt, get(base), 200);
        api(adminJwt, patch(base), 200, Map.of("name", "办公系统", "version", 1));
        api(adminJwt, post(apps), 400, Map.of("clientId", "invalid-input", "purpose", "RESOURCE_SERVER",
                "systemId", Long.parseLong(id)));
        var spa = api(adminJwt, post(apps), 201, Map.of("clientId", "desk-ui", "purpose", "SYSTEM_SPA", "systemId", id,
                "redirectUris", List.of("http://desk.test/cb"), "scopes", List.of("openid", "profile", "desk.api")));
        var server = api(adminJwt, post(apps), 201, Map.of("clientId", "desk-server", "purpose", "RESOURCE_SERVER", "systemId", id));
        assertThat(server.has("clientSecret")).isTrue();
        String item = apps + "/" + server.get("client").get("id").asText();
        assertThat(api(adminJwt, get(apps).param("systemId", id).param("purpose", "RESOURCE_SERVER"), 200).get("items").size()).isOne();
        api(adminJwt, get(item), 200);
        api(adminJwt, patch(item), 200, Map.of("version", 1, "directoryEnabled", true));
        var rotated = api(adminJwt, post(item + "/secret-rotation"), 200, Map.of("version", 2));
        assertThat(rotated.has("clientSecret")).isTrue();
        api(adminJwt, put(item + "/status"), 204, Map.of("version", 3, "status", "ENABLED"));
        api(adminJwt, put(apps + "/" + spa.get("client").get("id").asText() + "/status"), 204, Map.of("version", 1, "status", "ENABLED"));
        api(adminJwt, put(base + "/status"), 204, Map.of("version", 2, "status", "ENABLED", "firstAdminId", api(adminJwt,get(ME),200).path("user").path("id").asText()));
        String basic = "Basic " + Base64.getEncoder().encodeToString(("desk-server:" + rotated.get("clientSecret").asText())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(body(post("/oauth2/introspect").contentType(FORM).param("token", teamJwt)
                .header("Authorization", basic), 200).toString()).isEqualTo("{\"active\":false}");
        send(get(API + "/directory/users").header("Authorization", basic).header("X-User-Access-Token", teamJwt), 403);
        String dir = API + "/directory/users";
        String service = run(() -> clients.external("team-service")).id();
        api(adminJwt, patch(apps + "/" + service), 200, Map.of("version", 3, "directoryEnabled", false));
        send(directory(get(dir)), 403);
        api(adminJwt, patch(apps + "/" + service), 200, Map.of("version", 4, "directoryEnabled", true));
    }

    @Test @Order(17) void sessionApi() throws Exception {
        String url = ME + "/sessions", admin = USERS + "/" + readerId + "/sessions";
        var adminDevice = api(adminJwt, get(url), 200).get("items").get(0).get("sessionId").asText();
        api(readerJwt, delete(url + "/" + adminDevice), 404);
        var devices = api(adminJwt, get(admin), 200).get("items");
        assertThat(devices.size()).isGreaterThan(1);
        for (var item : api(readerJwt, get(url), 200).get("items")) {
            if (!item.get("current").asBoolean()) {
                String id = item.get("sessionId").asText();
                api(readerJwt, delete(url + "/" + id), 204);
                api(readerJwt, delete(url + "/" + id), 204);
                api(adminJwt, delete(admin + "/" + id), 204);
            }
        }
        api(readerJwt, get(ME), 200);
        api(adminJwt, delete(admin), 204);
        api(readerJwt, get(ME), 401);
        assertThat(active(teamJwt)).isFalse();
        readerJwt = center(login("reader", readerPassword));
        api(readerJwt, delete(url), 204);
        api(readerJwt, get(ME), 401);
        readerJwt = center(login("reader", readerPassword));
        String next = passwords.generate();
        api(readerJwt, put(ME + "/password"), 204, Map.of("currentPassword", readerPassword, "newPassword", next));
        readerPassword = next;
        api(readerJwt, get(ME), 401);
    }

    @Test @Order(18) void retentionAndAuditOrdering(@Autowired com.projectai.authcenter.application.Retention cleanup) throws Exception {
        var ids = sql.queryForList("SELECT event_id FROM ac_audit_event ORDER BY event_id DESC LIMIT 3", String.class);
        for (String id : ids) sql.update("UPDATE ac_audit_event SET occurred_at='2022-01-01 00:00:00' WHERE event_id=?", id);
        String url = ADMIN + "/audit-events";
        var page = api(adminJwt, get(url).param("from", "2022-01-01T00:00:00Z").param("to", "2022-01-02T00:00:00Z"), 200);
        assertThat(page.get("items").findValuesAsText("eventId")).containsExactlyElementsOf(ids);
        var prev = api(adminJwt, get(url).param("from", "2021-12-31T00:00:00Z").param("to", "2022-01-01T00:00:00Z"), 200);
        assertThat(prev.get("items").size()).isZero();
        String chain = sql.queryForObject("SELECT authorization_id FROM ac_token_fingerprint WHERE state='USED' LIMIT 1", String.class);
        sql.update("UPDATE ac_token_fingerprint SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 23 HOUR WHERE authorization_id=?", chain);
        cleanup.daily();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_token_fingerprint WHERE authorization_id=? AND state='USED'",
                Integer.class, chain)).isPositive();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_audit_event WHERE occurred_at<'2022-01-02'", Integer.class)).isZero();
        sql.update("UPDATE ac_token_fingerprint SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 31 DAY WHERE authorization_id=?", chain);
        sql.update("UPDATE ac_authorization_binding SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 31 DAY WHERE authorization_id=?", chain);
        String retryEvent = generator.nextIdStr();
        sql.update("INSERT INTO ac_audit_retry(id,event_id,occurred_at,actor_type,action,target_type,target_id,result,trace_id) VALUES(?,?,UTC_TIMESTAMP(6)-INTERVAL 200 DAY,'SYSTEM','SESSION_REVOKE','SESSION','s','SUCCESS','t')", generator.nextId(), retryEvent);
        long[] expiredEvents = generator.nextIds(505);
        for (int i = 0; i < 505; i++) {
            sql.update("INSERT INTO ac_audit_event(id,event_id,occurred_at,actor_type,action,target_type,target_id,result,trace_id) VALUES(?,?,UTC_TIMESTAMP(6)-INTERVAL 181 DAY,'SYSTEM','LOGIN','SESSION','old','SUCCESS','t')",
                    expiredEvents[i], Long.toString(expiredEvents[i]));
        }
        cleanup.batch();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_audit_event WHERE target_id='old'", Integer.class)).isEqualTo(5);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_audit_retry WHERE event_id=?", Integer.class, retryEvent)).isOne();
        cleanup.daily();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ac_audit_event WHERE target_id='old'", Integer.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM oauth2_authorization WHERE authorization_id=?", Integer.class, chain)).isZero();
        sql.update("DELETE FROM ac_audit_retry WHERE event_id=?", retryEvent);
        api(adminJwt, get(ME), 200);
    }

    @Test @Order(19) void revocationRace() throws Exception {
        readerCookie = login("reader", readerPassword);
        var current = body(exchange(code(readerCookie), verifier), 200);
        String raw = current.get("refresh_token").asText(), pending = code(readerCookie);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var start = new CyclicBarrier(3);
            var exchange = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return mvc.perform(exchange(pending, verifier)).andReturn().getResponse(); });
            var refresh = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return mvc.perform(refresh(raw)).andReturn().getResponse(); });
            var deny = pool.submit(() -> { start.await(5, TimeUnit.SECONDS); return api(adminJwt, put(USERS + "/" + readerId + "/access/team"),
                    204, json.createObjectNode().put("version",3).putNull("role")); });
            deny.get(10, TimeUnit.SECONDS);
            for (var reply : List.of(exchange.get(10, TimeUnit.SECONDS), refresh.get(10, TimeUnit.SECONDS))) {
                assertThat(reply.getStatus()).isIn(400, 200);
                if (reply.getStatus() == 200) assertThat(active(json.readTree(reply.getContentAsByteArray()).get("access_token").asText())).isFalse();
            }
        }
        api(adminJwt, put(USERS + "/" + readerId + "/access/team"), 204, Map.of("version", 4, "role", "DEFAULT"));
        send(exchange(pending, verifier), 400);
        send(refresh(raw), 400);
        assertThat(active(current.get("access_token").asText())).isFalse();
    }

    @Test @Order(20) void verifyLogicalReferencesAndRowIds() throws Exception {
        String checks = Files.readString(java.nio.file.Path.of("../docs/auth-center/backend/check-references.sql"));
        var missing = sql.queryForList(checks);
        assertThat(missing).hasSize(17).allSatisfy(row ->
                assertThat(((Number) row.get("missing_count")).longValue()).isZero());
        var tables = sql.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()", String.class);
        assertThat(tables).hasSize(15);
        var seen = new HashSet<String>();
        for (String table : tables) {
            assertThat(table).matches("[a-z0-9_]+");
            for (String id : sql.queryForList("SELECT id FROM " + table, String.class)) {
                assertThat(id).matches("[1-9][0-9]{17}");
                assertThat(seen.add(id)).as(table).isTrue();
            }
        }
        assertThatThrownBy(() -> changes.grant("202612270905030042", readerId, "team", "DEFAULT", 1))
                .isInstanceOf(Problem.class);
    }
}
