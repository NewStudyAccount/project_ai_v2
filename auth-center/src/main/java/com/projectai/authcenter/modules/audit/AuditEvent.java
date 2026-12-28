package com.projectai.authcenter.modules.audit;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.util.Assert;

// 仅接收内部标识、受控枚举和白名单脱敏字段，不接受凭据、密钥、令牌或自由异常消息。
public record AuditEvent(String eventId, Instant occurredAt, Actor actorType, String actorUserId,
                         String actorRef, Action action, Target targetType, String targetId,
                         Result result, String traceId, Map<String, Object> safeDetails) {
    public enum Actor { USER, CLIENT, OPERATOR, SYSTEM, ANONYMOUS }
    public enum Target { USER, SYSTEM, CLIENT, ACCESS, SESSION, AUTHORIZATION, SIGNING_KEY }
    public enum Result { SUCCESS, DENIED, FAILURE }
    public enum Action {
        LOGIN, USER_CREATE, USER_UPDATE, PASSWORD_CHANGE, ADMIN_PASSWORD_SET, ADMIN_PREPROVISION,
        ADMIN_CHANGE, SYSTEM_CHANGE, CLIENT_CHANGE, ACCESS_CHANGE, SESSION_REVOKE, LOGOUT,
        AUTHORIZE, TOKEN_EXCHANGE, REFRESH, REFRESH_REUSE, REVOKE, KEY_ROTATE, KEY_DISABLE
    }

    private static final Set<String> SAFE_KEYS = Set.of(
            "initialStatus", "passwordMode", "initialGrants", "status", "credentialRetained",
            "beforeRole", "afterRole", "memberVersion", "enabled", "systemKey", "granted", "version", "self", "clientId", "purpose", "mode",
            "username", "centerClientId");

    public AuditEvent(String eventId, Instant occurredAt, Actor actorType, String actorUserId,
                      String actorRef, Action action, Target targetType, String targetId,
                      Result result, String traceId) {
        this(eventId, occurredAt, actorType, actorUserId, actorRef, action, targetType, targetId, result, traceId, null);
    }

    public AuditEvent {
        Objects.requireNonNull(actorType);
        Objects.requireNonNull(targetType);
        Objects.requireNonNull(action);
        Objects.requireNonNull(result);
        Objects.requireNonNull(occurredAt);
        Assert.isTrue(eventId != null && eventId.matches("[1-9][0-9]{17}"), "无效事件标识");
        if (traceId == null || !traceId.matches("[1-9][0-9]{17}")) UUID.fromString(traceId);
        Assert.isTrue((actorType == Actor.USER) == (actorUserId != null), "审计主体与用户标识不匹配");
        boolean allowedSystemRef = actorType == Actor.SYSTEM
                && ("init.sql".equals(actorRef) || "init-v3.sql".equals(actorRef));
        Assert.isTrue(actorRef == null || allowedSystemRef || actorRef.matches("[a-f0-9]{64}"), "仅允许脱敏主体指纹");
        validateId(actorUserId);
        validateId(targetId);
        if (safeDetails != null) {
            for (var entry : safeDetails.entrySet()) {
                Assert.isTrue(SAFE_KEYS.contains(entry.getKey()), "不允许的审计详情键: " + entry.getKey());
                Object v = entry.getValue();
                Assert.isTrue(v == null || v instanceof Boolean || v instanceof Number
                        || (v instanceof String s && s.length() <= 128), "不允许的审计详情值类型");
            }
            safeDetails = Map.copyOf(safeDetails);
        }
    }

    private static void validateId(String value) {
        Assert.isTrue(value == null || value.matches("[a-zA-Z0-9_-]{1,64}"), "审计仅接受内部标识");
    }

    @Override
    public String toString() {
        return "AuditEvent[eventId=" + eventId + ", action=" + action + ", traceId=" + traceId + "]";
    }
}
