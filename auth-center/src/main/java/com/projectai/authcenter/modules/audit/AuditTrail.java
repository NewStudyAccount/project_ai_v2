package com.projectai.authcenter.modules.audit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
public class AuditTrail {
    private final AuditMapper events;

    AuditTrail(AuditMapper events) {
        this.events = events;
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
        if (events.insert(event) != 1) throw new IllegalStateException("审计事件未写入");
    }
}
