package com.projectai.authcenter.config;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

@Component
public final class ClientAddress {
    private final List<IpAddressMatcher> proxies;

    public ClientAddress(@Value("${AUTH_TRUSTED_PROXIES:}") String networks) {
        proxies = Arrays.stream(networks.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(IpAddressMatcher::new).toList();
    }

    public String resolve(HttpServletRequest request) {
        String peer = numeric(request.getRemoteAddr());
        if (!trusted(peer)) return peer;
        String chain = String.join(",", Collections.list(request.getHeaders("X-Forwarded-For")));
        if (chain.isBlank()) return peer;
        String[] hops = chain.split(",", -1);
        Problem.require(hops.length <= 32);
        for (int i = hops.length - 1; i >= 0 && trusted(peer); i--) peer = numeric(hops[i].trim());
        return peer;
    }

    private boolean trusted(String address) {
        return proxies.stream().anyMatch(proxy -> proxy.matches(address));
    }

    private String numeric(String raw) {
        Problem.require(raw != null && raw.length() <= 45 &&
                (raw.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || raw.contains(":") && raw.matches("[0-9a-fA-F:.]+")));
        try {
            return InetAddress.getByName(raw).getHostAddress();
        } catch (java.net.UnknownHostException e) {
            throw new Problem(400, "INVALID_REQUEST");
        }
    }
}
