package com.projectai.authcenter.modules.audit;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Repository
public class AuditSearch {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public AuditSearch(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public int purge() {
        return db.update("DELETE FROM ac_audit_event WHERE occurred_at<=UTC_TIMESTAMP(6)-INTERVAL 180 DAY ORDER BY occurred_at LIMIT 500");
    }

    public List<AuditEvent> search(Instant from, Instant to, String q, String user, String action, String result,
                                   Instant last, String id, int count) {
        String pattern = q == null ? null : "%" + q + "%";
        return db.query("""
                SELECT event_id, occurred_at, actor_type, actor_user_id, actor_ref, action, target_type, target_id,
                       result, trace_id, safe_details
                FROM ac_audit_event
                WHERE occurred_at >= ? AND occurred_at < ?
                  AND (? IS NULL OR actor_user_id = ?)
                  AND (? IS NULL OR action = ?)
                  AND (? IS NULL OR result = ?)
                  AND (? IS NULL OR actor_user_id LIKE ? OR actor_ref LIKE ? OR target_id LIKE ? OR trace_id LIKE ? OR action LIKE ?)
                  AND (occurred_at < ? OR (occurred_at = ? AND event_id < ?))
                ORDER BY occurred_at DESC, event_id DESC LIMIT ?
                """, (r, n) -> {
            String rawDetails = r.getString(11);
            Map<String, Object> details = null;
            if (rawDetails != null && !rawDetails.isBlank()) {
                try { details = json.readValue(rawDetails, MAP_TYPE); } catch (Exception ignored) { details = null; }
            }
            return new AuditEvent(r.getString(1), r.getTimestamp(2).toInstant(), Actor.valueOf(r.getString(3)),
                    r.getString(4), r.getString(5), Action.valueOf(r.getString(6)), Target.valueOf(r.getString(7)),
                    r.getString(8), Result.valueOf(r.getString(9)), r.getString(10), details);
        }, from, to, user, user, action, action, result, result,
                pattern, pattern, pattern, pattern, pattern, pattern, last, last, id, count);
    }
}
