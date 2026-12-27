package com.projectai.authcenter.modules.protocol;

import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.authcenter.config.CenterProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

@Component
public class AuthorizationFlowStore {
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final CenterProperties properties;

    public AuthorizationFlowStore(StringRedisTemplate redis, ObjectMapper mapper, CenterProperties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
    }

    // 仅保存已校验的授权码 + S256 请求字段。浏览器绑定在轮换会话 ID 后仍需保留。
    public record Request(String clientId, String redirectUri, String scope, String state,
                          String nonce, String codeChallenge) {}

    public UUID save(byte[] browserFingerprint, Request request) {
        UUID id = UUID.randomUUID();
        String key = key(browserFingerprint, id);
        try {
            Assert.notNull(request, "缺少授权请求");
            Boolean created = redis.opsForValue().setIfAbsent(key, mapper.writeValueAsString(request),
                    properties.flowLifetime());
            if (!Boolean.TRUE.equals(created)) {
                throw new IllegalStateException("无法创建独立授权请求");
            }
            return id;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("授权请求编码失败", e);
        }
    }

    public boolean exists(byte[] browserFingerprint, UUID id) {
        return Boolean.TRUE.equals(redis.hasKey(key(browserFingerprint,id)));
    }

    public Optional<Request> consume(byte[] browserFingerprint, UUID id) {
        String data = redis.opsForValue().getAndDelete(key(browserFingerprint, id));
        if (data == null) return Optional.empty();
        try {
            return Optional.of(mapper.readValue(data, Request.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("授权请求解析失败", e);
        }
    }

    private String key(byte[] fingerprint, UUID id) {
        Assert.isTrue(fingerprint != null && fingerprint.length == 32, "缺少浏览器绑定指纹");
        Assert.notNull(id, "缺少授权请求标识");
        return properties.namespace("flow") + ":" + HexFormat.of().formatHex(fingerprint) + ":" + id;
    }
}
