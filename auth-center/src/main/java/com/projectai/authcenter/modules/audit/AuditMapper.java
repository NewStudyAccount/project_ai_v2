package com.projectai.authcenter.modules.audit;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface AuditMapper {
    @Insert("""
            INSERT INTO ac_audit_event
                (id, event_id, occurred_at, actor_user_id, actor_type, actor_ref, action, target_type,
                 target_id, result, trace_id, safe_details)
            VALUES
                (#{event.eventId}, #{event.eventId}, #{event.occurredAt}, #{event.actorUserId}, #{event.actorType},
                 #{event.actorRef}, #{event.action}, #{event.targetType}, #{event.targetId}, #{event.result},
                 #{event.traceId}, #{safeDetailsJson})
            """)
    int insert(@Param("event") AuditEvent event, @Param("safeDetailsJson") String safeDetailsJson);
}
