package com.projectai.authcenter.modules.audit;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import java.util.Set;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class EmergencyRevocation {
    private final DateTimeIdGenerator generator;
    private static final Logger LOG = LoggerFactory.getLogger(EmergencyRevocation.class);
    private static final Set<AuditEvent.Action> ALLOWED = Set.of(AuditEvent.Action.REFRESH_REUSE,
            AuditEvent.Action.KEY_DISABLE, AuditEvent.Action.SESSION_REVOKE, AuditEvent.Action.REVOKE,
            AuditEvent.Action.LOGOUT);
    private final TransactionTemplate tx;
    private final AuditTrail audit;
    private final JdbcTemplate jdbc;

    public EmergencyRevocation(PlatformTransactionManager manager, AuditTrail audit, JdbcTemplate jdbc, DateTimeIdGenerator generator) {
        this.generator = generator;
        this.tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.audit = audit;
        this.jdbc = jdbc;
    }

    // 仅接收锁内重新核验并撤销的操作。已经失效的目标返回 null，不得在回调中发送响应或执行外部写入。
    public void execute(Supplier<AuditEvent> recheckAndRevoke) {
        try {
            tx.executeWithoutResult(status -> {
                AuditEvent event = checked(recheckAndRevoke);
                if (event == null) return;
                try {
                    audit.recordSuccess(event);
                } catch (RuntimeException failure) {
                    throw new AuditUnavailable(event.traceId(), failure);
                }
            });
        } catch (AuditUnavailable failure) {
            LOG.error("紧急撤销审计不可写，启动独立核验。追踪号 {}", failure.trace);
            tx.executeWithoutResult(status -> {
                AuditEvent event = checked(recheckAndRevoke);
                if (event == null) return;
                jdbc.update("""
                        INSERT INTO ac_audit_retry(id,event_id,occurred_at,actor_user_id,actor_type,actor_ref,
                            action,target_type,target_id,result,trace_id) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                        """, generator.nextId(), event.eventId(), event.occurredAt(), event.actorUserId(), event.actorType().name(),
                        event.actorRef(), event.action().name(), event.targetType().name(), event.targetId(),
                        event.result().name(), event.traceId());
            });
        }
    }

    private AuditEvent checked(Supplier<AuditEvent> operation) {
        AuditEvent event = operation.get();
        if (event != null && (!ALLOWED.contains(event.action()) || event.result() != AuditEvent.Result.SUCCESS)) {
            throw new IllegalArgumentException("非法紧急撤销事件");
        }
        return event;
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void retry() {
        try {
            tx.executeWithoutResult(status -> {
                var ids = jdbc.queryForList("""
                        SELECT event_id FROM ac_audit_retry ORDER BY occurred_at,event_id
                        LIMIT 100 FOR UPDATE SKIP LOCKED
                        """, String.class);
                for (String id : ids) {
                    jdbc.update("""
                            INSERT INTO ac_audit_event (id,event_id,occurred_at,actor_user_id,actor_type,actor_ref,
                                action,target_type,target_id,result,trace_id)
                            SELECT event_id,event_id,occurred_at,actor_user_id,actor_type,actor_ref,
                                action,target_type,target_id,result,trace_id FROM ac_audit_retry WHERE event_id=?
                            """, id);
                    jdbc.update("DELETE FROM ac_audit_retry WHERE event_id=?", id);
                }
            });
        } catch (RuntimeException ex) {
            LOG.error("审计补记失败，保留队列下次重试。异常类型 {}", ex.getClass().getSimpleName());
        }
    }

    private static final class AuditUnavailable extends RuntimeException {
        private final String trace;
        AuditUnavailable(String trace, Throwable cause) {
            super(cause);
            this.trace = trace;
        }
    }
}
