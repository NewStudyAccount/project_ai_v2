package com.projectai.authcenter.config;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("auth-center")
public record CenterProperties(
        @NotNull @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,31}") String environment,
        @NotNull URI issuer,
        @NotNull Duration sessionLifetime,
        @NotNull Duration flowLifetime) {

    @AssertTrue(message = "发行方必须是固定的 HTTPS 地址，不含用户信息、查询串或片段")
    public boolean isValidIssuer() {
        return issuer != null && "https".equalsIgnoreCase(issuer.getScheme())
                && issuer.getHost() != null && issuer.getUserInfo() == null
                && issuer.getQuery() == null && issuer.getFragment() == null && issuer.getRawPath().isEmpty();
    }

    @AssertTrue(message = "授权请求最长 5 分钟，会话最长 8 小时，授权请求不能超过会话期限")
    public boolean isValidLifetime() {
        return sessionLifetime != null && flowLifetime != null
                && flowLifetime.toMillis() > 0 && flowLifetime.compareTo(Duration.ofMinutes(5)) <= 0
                && sessionLifetime.compareTo(Duration.ofHours(8)) <= 0
                && sessionLifetime.toSeconds() > 0 && sessionLifetime.compareTo(flowLifetime) >= 0;
    }

    public String namespace(String purpose) {
        return environment + ":auth-center:" + purpose;
    }
}
