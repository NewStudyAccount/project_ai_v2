package com.projectai.authcenter.modules.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
public class AuditTrail {
    private final AuditMapper events;
    private final ObjectMapper json;

    AuditTrail(AuditMapper events, ObjectMapper json) {
        this.events = events;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSuccess(AuditEvent event) {
        Assert.isTrue(event.result() == AuditEvent.Result.SUCCESS, "常规变更必须记录成功结果");
        save(event);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(AuditEvent event) {
        Assert.isTrue(event.result() != AuditEvent.Result.SUCCESS, "拒绝或失败记录不能标记成功");
        save(event);
    }

    private void save(AuditEvent event) {
        String details = null;
        if (event.safeDetails() != null && !event.safeDetails().isEmpty()) {
            try { details = json.writeValueAsString(event.safeDetails()); }
            catch (JsonProcessingException e) { throw new IllegalStateException("审计详情序列化失败", e); }
        }
        if (events.insert(event, details) != 1) throw new IllegalStateException("审计事件未写入");
    }
}
