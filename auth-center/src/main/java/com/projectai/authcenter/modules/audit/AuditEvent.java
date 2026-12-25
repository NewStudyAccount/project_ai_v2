package com.projectai.authcenter.modules.audit;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.util.Assert;

// 仅接收内部标识和受控枚举，不接受请求体、凭据、自由文本详情或异常消息。
public record AuditEvent(String eventId, Instant occurredAt, Actor actorType, String actorUserId,
                         String actorRef, Action action, Target targetType, String targetId,
                         Result result, String traceId) {
    public enum Actor { USER, CLIENT, OPERATOR, SYSTEM, ANONYMOUS }
    public enum Target { USER, SYSTEM, CLIENT, ACCESS, SESSION, AUTHORIZATION, SIGNING_KEY }
    public enum Result { SUCCESS, DENIED, FAILURE }
    public enum Action {
        LOGIN, ACTIVATE, USER_CREATE, USER_UPDATE, PASSWORD_CHANGE, PASSWORD_RESET, CODE_ISSUE,
        ADMIN_CHANGE, SYSTEM_CHANGE, CLIENT_CHANGE, ACCESS_CHANGE, SESSION_REVOKE, LOGOUT,
        AUTHORIZE, TOKEN_EXCHANGE, REFRESH, REFRESH_REUSE, REVOKE, KEY_ROTATE, KEY_DISABLE
    }

    public AuditEvent {
        Objects.requireNonNull(actorType);
        Objects.requireNonNull(targetType);
        Objects.requireNonNull(action);
        Objects.requireNonNull(result);
        Objects.requireNonNull(occurredAt);
        UUID.fromString(eventId);
        UUID.fromString(traceId);
        Assert.isTrue((actorType == Actor.USER) == (actorUserId != null), "审计主体与用户标识不匹配");
        Assert.isTrue(actorRef == null || actorRef.matches("[a-f0-9]{64}"), "仅允许脱敏主体指纹");
        validateId(actorUserId);
        validateId(targetId);
    }

    private static void validateId(String value) {
        Assert.isTrue(value == null || value.matches("[a-zA-Z0-9_-]{1,64}"), "审计仅接受内部标识");
    }

    @Override
    public String toString() {
        return "AuditEvent[eventId=" + eventId + ", action=" + action + ", traceId=" + traceId + "]";
    }
}
