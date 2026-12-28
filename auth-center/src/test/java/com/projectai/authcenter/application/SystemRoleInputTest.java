package com.projectai.authcenter.application;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.access.Access;
import com.projectai.authcenter.modules.audit.AuditEvent;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.Authorizations;
import com.projectai.authcenter.modules.protocol.Revocations;
import com.projectai.authcenter.modules.protocol.SigningKeys;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SystemRoleInputTest {
    private static final String ADMIN_A = "202612270606470001";
    private static final String ADMIN_B = "202612270606470002";
    private static final String USER_A = "202612270905030042";
    private static final String SYS_A = "202612270905030010";
    private static final String SYS_B = "202612270905030011";

    private final ObjectMapper mapper = new ObjectMapper();

    @Test void rolesAreExplicitAndExclusive() throws Exception {
        var grants=Inputs.only(mapper.readTree("""
                {"initialGrants":[{"systemKey":"a","role":"ADMIN"},{"systemKey":"b","role":"DEFAULT"}]}
                """),"initialGrants").initialGrants();
        assertThat(grants).containsEntry("a","ADMIN").containsEntry("b","DEFAULT");
        for(String body:List.of("""
                {"initialGrants":[{"systemKey":"a","role":"ADMIN"},{"systemKey":"a","role":"DEFAULT"}]}
                ""","""
                {"initialGrants":[{"systemKey":"a","role":"admin"}]}
                ""","""
                {"initialGrants":[{"systemKey":"a","role":null}]}
                """)) {
            assertThatThrownBy(()->Inputs.only(mapper.readTree(body),"initialGrants").initialGrants()).hasMessage("INVALID_REQUEST");
        }
        assertThatThrownBy(()->Inputs.only(mapper.readTree("""
                {"version":0,"granted":true}
                """),"version","role")).hasMessage("INVALID_REQUEST");
        assertThat(Inputs.only(mapper.readTree("""
                {"version":0,"role":null}
                """),"version","role").systemRole()).isNull();
        assertThatThrownBy(()->Inputs.only(mapper.readTree("""
                {"version":0,"role":true}
                """),"version","role").systemRole()).hasMessage("INVALID_REQUEST");
        assertThatThrownBy(()->Inputs.only(mapper.readTree("""
                {"firstAdminId":202612270905030042}
                """),"firstAdminId").text("firstAdminId")).hasMessage("INVALID_REQUEST");
        assertThatThrownBy(()->Inputs.only(mapper.readTree("""
                {"userIds":[202612270905030042]}
                """),"userIds").list("userIds")).hasMessage("INVALID_REQUEST");
    }

    @Test void onlyExplicitGrantCanConferAdmin() {
        var noAccess=new Access.Grant(null,false,0,null,false);
        assertThat(noAccess.resolve(false).granted()).isFalse();
        assertThat(noAccess.resolve(true).role()).isEqualTo("DEFAULT");
        assertThat(noAccess.resolve(true).implicit()).isTrue();
        var admin=new Access.Grant(null,true,3,"ADMIN",false);
        assertThat(admin.resolve(true)).isEqualTo(admin.resolve(false));
        assertThat(admin.resolve(true).implicit()).isFalse();
    }

    @Test void grantLocksAccountsInAscendingOrderAndProtectsCenterAdminFields() {
        var users = mock(Accounts.class);
        var access = mock(Access.class);
        var sessions = mock(Sessions.class);
        var revoke = mock(Revocations.class);
        var events = mock(Events.class);
        var rates = mock(RateLimits.class);
        var changes = new AccountChanges(users, access, sessions, revoke, events, rates);

        var adminA = new Accounts.Account(ADMIN_A, "admina", "管理甲", "ACTIVE", true, 1, null, null, null, 1);
        var adminB = new Accounts.Account(ADMIN_B, "adminb", "管理乙", "ACTIVE", true, 1, null, null, null, 1);
        var site = new Access.Site(SYS_A, "scaffold-app", "脚手架", "http://localhost:5174/", "ENABLED", 1, true, 1);
        when(users.lock(ADMIN_A)).thenReturn(adminA);
        when(users.lock(ADMIN_B)).thenReturn(adminB);
        when(access.byKey("scaffold-app")).thenReturn(site);
        when(access.change(ADMIN_A, site, "ADMIN", 0, ADMIN_B, true))
                .thenReturn(new Access.Change(SYS_A, "DEFAULT", "ADMIN"));

        changes.grant(ADMIN_B, ADMIN_A, "scaffold-app", "ADMIN", 0);

        InOrder order = inOrder(users, access, revoke, events);
        order.verify(users).lock(ADMIN_A);
        order.verify(users).lock(ADMIN_B);
        order.verify(access).byKey("scaffold-app");
        order.verify(revoke).access(ADMIN_A, SYS_A);
        order.verify(events).success(eq(ADMIN_B), eq(AuditEvent.Action.ACCESS_CHANGE), eq(AuditEvent.Target.ACCESS),
                eq(ADMIN_A), eq(Map.of("systemKey", "scaffold-app", "beforeRole", "DEFAULT", "afterRole", "ADMIN")));

        // 受保护字段修改路径（ordinary/status/password）仍拒绝操作中心管理员
        assertThatThrownBy(() -> changes.ordinary(ADMIN_A))
                .isInstanceOf(Problem.class).hasMessage("ACCESS_DENIED");
        assertThatThrownBy(() -> changes.status(ADMIN_B, ADMIN_A, "DISABLED", 1))
                .isInstanceOf(Problem.class).hasMessage("ACCESS_DENIED");
    }

    @Test void firstEnableRequiresCandidateAndRejectsRepeatedFirstAdmin() {
        var accounts = mock(Accounts.class);
        var access = mock(Access.class);
        var clients = mock(Clients.class);
        var events = mock(Events.class);
        var revoke = mock(Revocations.class);
        var registration = new Registration(accounts, access, clients, events, revoke);

        var candidate = new Accounts.Account(USER_A, "emp", "员工", "ACTIVE", false, 1, null, null, null, 1);
        var uninit = new Access.Site(SYS_A, "scaffold-app", "脚手架", "http://localhost:5174/", "DISABLED", 1, false, 1);
        var enabled = new Access.Site(SYS_A, "scaffold-app", "脚手架", "http://localhost:5174/", "ENABLED", 2, true, 2);

        when(accounts.lock(USER_A)).thenReturn(candidate);
        when(access.lock(SYS_A)).thenReturn(uninit);
        when(clients.ready(SYS_A, "")).thenReturn(true);
        when(access.change(USER_A, uninit, "ADMIN", 0, ADMIN_A, false))
                .thenReturn(new Access.Change(SYS_A, null, "ADMIN"));

        registration.siteStatus(ADMIN_A, SYS_A, 1, "ENABLED", USER_A);
        verify(access).ensureAdmin(SYS_A);
        verify(access).status(SYS_A, "ENABLED");

        // 已初始化且已启用的系统再次提交 firstAdminId 必须被拒绝，不能静默 204
        when(access.lock(SYS_A)).thenReturn(enabled);
        assertThatThrownBy(() -> registration.siteStatus(ADMIN_A, SYS_A, 2, "ENABLED", USER_A))
                .isInstanceOf(Problem.class).hasMessage("INVALID_REQUEST");
    }

    @Test void introspectRejectsWrongAudienceAndReturnsSystemRole() throws Exception {
        var live = mock(LiveGrants.class);
        var requests = mock(OAuthRequests.class);
        var keys = mock(SigningKeys.class);
        var endpoint = new IdentityEndpoint(live, requests, keys);

        when(live.transaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        var siteA = new Access.Site(SYS_A, "sys-a", "A", "http://a.test/", "ENABLED", 1, true, 1);
        var user = new Accounts.Account(USER_A, "emp", "员工", "ACTIVE", false, 1, null, null, null, 1);
        var spaA = new Clients.Client("spa-a", "sys-a-web", SYS_A, "SYSTEM_SPA", Set.of("http://a.test/cb"),
                Set.of("openid", "profile", "sys-a.api"), false, "ENABLED", 1, 1);
        var rsA = new Clients.Client("rs-a", "sys-a-rs", SYS_A, "RESOURCE_SERVER", Set.of(),
                Set.of(), false, "ENABLED", 1, 1);
        var rsB = new Clients.Client("rs-b", "sys-b-rs", SYS_B, "RESOURCE_SERVER", Set.of(),
                Set.of(), false, "ENABLED", 1, 1);
        var binding = new Authorizations.Binding("auth-1", USER_A, "spa-a", SYS_A, "sess-1", 1, 1, 1L, 3L, Instant.now().plusSeconds(600));
        var identity = new LiveGrants.Identity(binding, user, spaA, siteA, Set.of("openid", "profile", "sys-a.api"), "ADMIN");
        var claims = new JWTClaimsSet.Builder()
                .issuer("http://localhost:8443")
                .subject(USER_A)
                .audience(List.of("sys-a-api", "http://localhost:8443/userinfo"))
                .jwtID("jti-1")
                .claim("scope", "openid profile sys-a.api")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .build();

        when(live.bearer("tok-a")).thenReturn(identity);
        when(keys.verify(eq("tok-a"), any())).thenReturn(claims);

        MockHttpServletRequest okReq = new MockHttpServletRequest("POST", "/oauth2/introspect");
        okReq.addHeader("Authorization", "Basic dGVzdDpzZWNyZXQ=");
        okReq.setContentType("application/x-www-form-urlencoded");
        okReq.setParameter("token", "tok-a");
        when(requests.server(okReq)).thenReturn(rsA);

        Object active = endpoint.introspect(okReq);
        assertThat(active).isInstanceOf(IdentityEndpoint.Active.class);
        var activeRecord = (IdentityEndpoint.Active) active;
        assertThat(activeRecord.active()).isTrue();
        assertThat(activeRecord.system_role()).isEqualTo("ADMIN");
        assertThat(activeRecord.access_version()).isEqualTo(3L);

        // 跨受众资源服务器（rsB 校验 sys-a 令牌）返回 active=false
        when(requests.server(okReq)).thenReturn(rsB);
        assertThat(endpoint.introspect(okReq)).isEqualTo(Map.of("active", false));
    }

    @Test void directoryRolesAndAvailabilityEnforceBoundaryAndIdempotency() throws Exception {
        var live = mock(LiveGrants.class);
        var requests = mock(OAuthRequests.class);
        var users = mock(Accounts.class);
        var sites = mock(Access.class);
        var pages = mock(Pages.class);
        var events = mock(Events.class);
        var api = new DirectoryApi(live, requests, users, sites, pages, events);

        when(live.transaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        var siteA = new Access.Site(SYS_A, "sys-a", "A", "http://a.test/", "ENABLED", 1, true, 1);
        var user = new Accounts.Account(USER_A, "emp", "员工", "ACTIVE", false, 1, null, null, null, 1);
        var spaA = new Clients.Client("spa-a", "sys-a-web", SYS_A, "SYSTEM_SPA", Set.of("http://a.test/cb"),
                Set.of("openid", "profile", "sys-a.api"), false, "ENABLED", 1, 1);
        var rsA = new Clients.Client("rs-a", "sys-a-rs", SYS_A, "RESOURCE_SERVER", Set.of(),
                Set.of(), false, "ENABLED", 1, 1);
        var rsB = new Clients.Client("rs-b", "sys-b-rs", SYS_B, "RESOURCE_SERVER", Set.of(),
                Set.of(), false, "ENABLED", 1, 1);
        var binding = new Authorizations.Binding("auth-1", USER_A, "spa-a", SYS_A, "sess-1", 1, 1, 1L, 1L, Instant.now().plusSeconds(600));
        var adminId = new LiveGrants.Identity(binding, user, spaA, siteA, Set.of("openid", "sys-a.api"), "ADMIN");
        var defaultId = new LiveGrants.Identity(binding, user, spaA, siteA, Set.of("openid", "sys-a.api"), "DEFAULT");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/directory/users/availability");
        req.addHeader("Authorization", "Basic dGVzdDpzZWNyZXQ=");
        req.addHeader("X-User-Access-Token", "tok");
        var body = mapper.readTree("""
                {"userId":"202612270905030042","enabled":false,"memberVersion":"2"}
                """);

        // 1. DEFAULT 令牌越界拒绝 + 记拒绝审计
        when(live.bearer("tok")).thenReturn(defaultId);
        when(requests.server(req)).thenReturn(rsA);
        assertThatThrownBy(() -> api.availability(req, body))
                .isInstanceOf(Problem.class).hasMessage("ACCESS_DENIED");
        verify(events).rejectSafely(eq(USER_A), eq(AuditEvent.Action.ACCESS_CHANGE),
                eq(AuditEvent.Target.ACCESS), eq(USER_A), eq(AuditEvent.Result.DENIED), isNull());

        // 2. 跨系统资源服务器拒绝
        when(live.bearer("tok")).thenReturn(adminId);
        when(requests.server(req)).thenReturn(rsB);
        assertThatThrownBy(() -> api.availability(req, body))
                .isInstanceOf(Problem.class).hasMessage("ACCESS_DENIED");

        // 3. 合法调用幂等命中时不写重复审计；数字 memberVersion 拒绝 400
        when(requests.server(req)).thenReturn(rsA);
        var state = new Access.RoleState(USER_A, "DEFAULT", 1, true, "2");
        when(sites.availability(SYS_A, USER_A, false, 2L, USER_A)).thenReturn(new Access.Availability(state, false));
        assertThat(api.availability(req, body)).isEqualTo(state);
        verify(events, never()).success(any(), any(), any(), any(), any());

        var badVersion = mapper.readTree("""
                {"userId":"202612270905030042","enabled":false,"memberVersion":2}
                """);
        assertThatThrownBy(() -> api.availability(req, badVersion))
                .isInstanceOf(Problem.class).hasMessage("INVALID_REQUEST");
    }
}
