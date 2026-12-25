package com.projectai.authcenter.modules.audit;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface AuditMapper {
    @Insert("""
            INSERT INTO ac_audit_event
                (event_id, occurred_at, actor_user_id, actor_type, actor_ref, action, target_type,
                 target_id, result, trace_id)
            VALUES
                (#{eventId}, #{occurredAt}, #{actorUserId}, #{actorType}, #{actorRef}, #{action},
                 #{targetType}, #{targetId}, #{result}, #{traceId})
            """)
    int insert(AuditEvent event);
}
