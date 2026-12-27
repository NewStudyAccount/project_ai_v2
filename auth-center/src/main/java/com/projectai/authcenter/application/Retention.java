package com.projectai.authcenter.application;

import com.projectai.authcenter.modules.audit.AuditSearch;
import com.projectai.authcenter.modules.protocol.Authorizations;
import com.projectai.authcenter.modules.session.Sessions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Retention {
    private final TransactionTemplate tx;
    private final Authorizations grants;
    private final Sessions sessions;
    private final AuditSearch audit;

    public Retention(TransactionTemplate tx, Authorizations grants, Sessions sessions, AuditSearch audit) {
        this.tx = tx;
        this.grants = grants;
        this.sessions = sessions;
        this.audit = audit;
    }

    public int batch() {
        return tx.execute(status -> grants.purge() + sessions.purge() + audit.purge());
    }

    @Scheduled(cron = "0 15 2 * * *", zone = "UTC")
    public void daily() {
        while (!Thread.currentThread().isInterrupted() && batch() > 0) {
            // 按截止时间重新扫描，不使用会因删除漂移的页码。每一轮独立提交。
        }
    }
}
