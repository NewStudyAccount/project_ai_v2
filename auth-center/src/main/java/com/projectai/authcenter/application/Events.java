package com.projectai.authcenter.application;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.time.Instant;
import java.util.Map;
import com.projectai.authcenter.config.RequestTrace;
import com.projectai.authcenter.modules.audit.AuditEvent;
import com.projectai.authcenter.modules.audit.AuditTrail;
import org.springframework.stereotype.Component;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Component
public class Events {
    private final DateTimeIdGenerator generator;
    private final AuditTrail audit;
    public Events(AuditTrail audit, DateTimeIdGenerator generator) {
        this.generator = generator;
        this.audit = audit;
    }

    public AuditEvent event(Actor actor, String user, String ref, Action action, Target target, String id, Result result) {
        return event(actor, user, ref, action, target, id, result, null);
    }

    public AuditEvent event(Actor actor, String user, String ref, Action action, Target target, String id,
                            Result result, Map<String, Object> safeDetails) {
        return new AuditEvent(generator.nextIdStr(), Instant.now(), actor, user, ref, action, target, id, result,
                RequestTrace.current(), safeDetails);
    }

    public void success(String actor, Action action, Target target, String id) {
        success(actor, action, target, id, null);
    }

    public void success(String actor, Action action, Target target, String id, Map<String, Object> safeDetails) {
        audit.recordSuccess(event(actor == null ? Actor.ANONYMOUS : Actor.USER, actor, null, action, target, id, Result.SUCCESS, safeDetails));
    }

    public void reject(String actor, Action action, Target target, String id, Result result) {
        reject(actor, action, target, id, result, null);
    }

    public void reject(String actor, Action action, Target target, String id, Result result, Map<String, Object> safeDetails) {
        audit.recordFailure(event(actor == null ? Actor.ANONYMOUS : Actor.USER, actor, null, action, target, id, result, safeDetails));
    }

    public void rejectSafely(String actor, Action action, Target target, String id, Result result, Map<String, Object> safeDetails) {
        try {
            reject(actor, action, target, id, result, safeDetails);
        } catch (RuntimeException ignored) {
            // 保留原始拒绝异常，不因发号或审计存储故障覆盖业务错误。
        }
    }
}
