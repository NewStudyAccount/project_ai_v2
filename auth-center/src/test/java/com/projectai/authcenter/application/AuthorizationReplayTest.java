package com.projectai.authcenter.application;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.client.Clients;
import com.projectai.authcenter.modules.protocol.AuthorizationFlowStore;
import com.projectai.authcenter.modules.protocol.Authorizations;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorizationReplayTest {
    @Test
    void replayedRevokedSessionInvalidatesCookieAndRedirectsToLogin() {
        AuthorizationFlowStore flows = mock(AuthorizationFlowStore.class);
        Authorizations grants = mock(Authorizations.class);
        LiveGrants live = mock(LiveGrants.class);
        OAuthRequests requests = mock(OAuthRequests.class);
        Sessions sessions = mock(Sessions.class);
        Events events = mock(Events.class);

        var client = new Clients.Client("cid-1", "team-web", "sys-1", "SYSTEM_SPA",
                Set.of("https://team.example.test/cb"), Set.of("openid", "profile", "team.api"), false, "ENABLED", 1, 1);
        when(requests.spa("team-web", null)).thenReturn(client);
        UUID newFlow = UUID.randomUUID();
        when(flows.save(any(), any())).thenReturn(newFlow);
        // 第一次 live.transaction 查 client，第二次校验会话发现已撤销抛出 INVALID_TOKEN
        when(live.transaction(any())).thenAnswer(inv -> {
            java.util.function.Supplier<?> supplier = inv.getArgument(0);
            return supplier.get();
        });
        when(live.check(eq("user-1"), eq("revoked-session"), eq(client), eq(null), any()))
                .thenThrow(Problem.invalidToken());

        var endpoint = new AuthorizationEndpoint(flows, grants, live, requests, sessions, events);
        var req = new MockHttpServletRequest("GET", "/oauth2/authorize");
        req.setParameter("response_type", "code");
        req.setParameter("client_id", "team-web");
        req.setParameter("redirect_uri", "https://team.example.test/cb");
        req.setParameter("scope", "openid profile team.api");
        req.setParameter("state", "st1");
        req.setParameter("nonce", "nc1");
        req.setParameter("code_challenge", "a".repeat(43));
        req.setParameter("code_challenge_method", "S256");

        var oldSession = new MockHttpSession();
        oldSession.setAttribute("subject", "user-1");
        oldSession.setAttribute("logicalId", "revoked-session");
        req.setSession(oldSession);

        var response = endpoint.authorize(req);
        assertThat(oldSession.isInvalid()).isTrue();
        assertThat(response.getStatusCode().value()).isEqualTo(302);
        assertThat(response.getHeaders().getFirst("Location")).isEqualTo("/login?flowId=" + newFlow);
        verify(flows).save(any(), any());
    }

    @Test
    void activeSessionWithoutSystemGrantRedirectsAccessDeniedWithoutInvalidatingSession() {
        AuthorizationFlowStore flows = mock(AuthorizationFlowStore.class);
        Authorizations grants = mock(Authorizations.class);
        LiveGrants live = mock(LiveGrants.class);
        OAuthRequests requests = mock(OAuthRequests.class);
        Sessions sessions = mock(Sessions.class);
        Events events = mock(Events.class);

        var client = new Clients.Client("cid-1", "team-web", "sys-1", "SYSTEM_SPA",
                Set.of("https://team.example.test/cb"), Set.of("openid", "profile", "team.api"), false, "ENABLED", 1, 1);
        when(requests.spa("team-web", null)).thenReturn(client);
        when(live.transaction(any())).thenAnswer(inv -> {
            java.util.function.Supplier<?> supplier = inv.getArgument(0);
            return supplier.get();
        });
        when(live.check(eq("user-1"), eq("live-session"), eq(client), eq(null), any()))
                .thenThrow(new Problem(403, "ACCESS_DENIED"));

        var endpoint = new AuthorizationEndpoint(flows, grants, live, requests, sessions, events);
        var req = new MockHttpServletRequest("GET", "/oauth2/authorize");
        req.setParameter("response_type", "code");
        req.setParameter("client_id", "team-web");
        req.setParameter("redirect_uri", "https://team.example.test/cb");
        req.setParameter("scope", "openid profile team.api");
        req.setParameter("state", "st2");
        req.setParameter("nonce", "nc2");
        req.setParameter("code_challenge", "b".repeat(43));
        req.setParameter("code_challenge_method", "S256");

        var activeSession = new MockHttpSession();
        activeSession.setAttribute("subject", "user-1");
        activeSession.setAttribute("logicalId", "live-session");
        req.setSession(activeSession);

        var response = endpoint.authorize(req);
        assertThat(activeSession.isInvalid()).isFalse();
        assertThat(response.getStatusCode().value()).isEqualTo(302);
        assertThat(response.getHeaders().getFirst("Location"))
                .isEqualTo("https://team.example.test/cb?error=access_denied&state=st2");
    }
}
