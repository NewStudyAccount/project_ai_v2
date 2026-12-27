package com.projectai.scaffoldapp.modules.audit.persistence;

import com.projectai.scaffoldapp.modules.audit.facade.Audit;
import com.projectai.scaffoldapp.platform.persistence.id.DateTimeIdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
public class AuditStore implements Audit {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final DateTimeIdGenerator ids;
    public AuditStore(JdbcTemplate db,ObjectMapper json,DateTimeIdGenerator ids) {
        this.db = db; this.json = json; this.ids = ids;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void success(Event e,long policy) { append(e,policy,"SUCCESS"); }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void failure(Event e,boolean denied) { append(e,null,denied ? "DENIED" : "FAILED"); }

    private void append(Event e,Long version,String result) {
        try {
            db.update("""
                INSERT INTO sys_audit(id,actor_id,actor_source,policy_version,target_type,target_id,action_code,
                  request_id,outcome,module_code,reason,detail,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,'sys',?,?,UTC_TIMESTAMP(6))
                """,ids.nextId(),e.actor(),e.source(),version,e.targetType(),e.target(),e.action(),
                e.requestId(),result,e.reason(),json.writeValueAsString(e.detail()));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("审计序列化失败",ex);
        }
    }
}
