package com.projectai.authcenter.config;

import java.net.URI;
import java.nio.file.Path;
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

    @AssertTrue(message = "发行方必须是固定的 HTTP 地址，不含用户信息、查询串或片段")
    public boolean isValidIssuer() {
        return isHttpUrl(issuer)
                && issuer.getQuery() == null && issuer.getFragment() == null && issuer.getRawPath().isEmpty();
    }

    @AssertTrue(message = "授权请求最长 5 分钟，会话最长 8 小时，授权请求不能超过会话期限")
    public boolean isValidLifetime() {
        return sessionLifetime != null && flowLifetime != null
                && flowLifetime.toMillis() > 0 && flowLifetime.compareTo(Duration.ofMinutes(5)) <= 0
                && sessionLifetime.compareTo(Duration.ofHours(8)) <= 0
                && sessionLifetime.toSeconds() > 0 && sessionLifetime.compareTo(flowLifetime) >= 0;
    }

    public static boolean isHttpUrl(URI uri) {
        return uri != null && "http".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getRawUserInfo() == null && !uri.getRawAuthority().endsWith(":")
                && uri.getPort() != 0 && uri.getPort() <= 65535;
    }

    // 本机文件放在用户目录下，IDE 与可执行 JAR 不依赖相同的工作目录。
    public static Path runtimeFile(String path) {
        return path.startsWith("~/") ? Path.of(System.getProperty("user.home")).resolve(path.substring(2)) : Path.of(path);
    }

    public String namespace(String purpose) {
        return environment + ":auth-center:" + purpose;
    }
}
