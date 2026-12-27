package com.projectai.scaffoldapp.modules.rbac.service;

import java.util.*;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DuplicateKeyException;
import com.projectai.scaffoldapp.modules.rbac.facade.*;
import com.projectai.scaffoldapp.modules.audit.facade.Audit;
import com.projectai.scaffoldapp.platform.persistence.id.IdGenerationException;
import com.projectai.scaffoldapp.platform.web.Problem;
import static com.projectai.scaffoldapp.platform.web.Problem.*;

@Service
public class Changes {
    private static final Logger log = LoggerFactory.getLogger(Changes.class);
    public record Changed<T>(T value,String target,Map<String,?> detail) {}
    public record PolicyChanged(long version) {}
    private final JdbcTemplate db;
    private final Access access;
    private final Audit audit;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    public Changes(JdbcTemplate db,Access access,Audit audit,ApplicationEventPublisher events,PlatformTransactionManager manager) {
        this.db=db; this.access=access; this.audit=audit; this.events=events;
        transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public long version() {
        return db.queryForObject("SELECT policy_version FROM sys_policy WHERE singleton=1",Long.class);
    }

    public long adminRoleId() {
        var rows=db.queryForList("""
            SELECT id FROM sys_role WHERE code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
            """,Long.class);
        check(rows.size()==1,409);
        return rows.getFirst();
    }

    public <T> T write(Actor actor,String permission,String action,String type,String target,String reason,
                       Supplier<Changed<T>> work) {
        return write(actor,permission,action,type,target,reason,List.of(),work);
    }

    public <T> T write(Actor actor,String permission,String action,String type,String target,String reason,
                       Collection<Long> extraRoleIds,Supplier<Changed<T>> work) {
        String why=required(reason,500);
        Changed<T> change;
        try {
            change=transaction.execute(status -> {
                // 按成员 -> 角色（含 ADMIN 合并按主键升序）-> 策略顺序锁定，避免跨角色死锁与撤权竞争。
                var memberIds=new TreeSet<Long>();
                memberIds.add(actor.id());
                if (type.equals("member") && target.matches("[1-9][0-9]{17}")) memberIds.add(localId(target));
                for (long memberId:memberIds)
                    db.queryForList("SELECT id FROM sys_member WHERE id=? FOR UPDATE",memberId);

                long adminId=adminRoleId();
                var roleIds=new TreeSet<Long>();
                roleIds.add(adminId);
                if (extraRoleIds!=null) roleIds.addAll(extraRoleIds);
                for (long roleId:roleIds)
                    db.queryForList("SELECT id FROM sys_role WHERE id=? FOR UPDATE",roleId);
                // 锁后复核内置 ADMIN 定义与操作者有效权限
                check(db.queryForObject("""
                    SELECT COUNT(*) FROM sys_role
                    WHERE id=? AND code='ADMIN' AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
                    """,Integer.class,adminId)==1,409);
                var current=access.current(actor.id());
                check(current.admin() && current.has(permission),403);
                var result=work.get();
                check(db.update("""
                    UPDATE sys_policy SET policy_version=policy_version+1,updated_at=UTC_TIMESTAMP(6)
                    WHERE singleton=1
                    """)==1,409);
                audit.success(new Audit.Event(actor.id(),"MEMBER",action,type,result.target(),actor.trace(),why,result.detail()),version());
                return result;
            });
        } catch (RuntimeException ex) {
            if (isIdGenerationFailure(ex)) {
                log.error("管理写入因发号失败中止，跳过审计递归，action={}，trace={}", action, actor.trace());
                throw ex;
            }
            try {
                audit.failure(new Audit.Event(actor.id(),"MEMBER",action,type,target,actor.trace(),why,Map.of()),
                    ex instanceof Problem p && p.status<500 || ex instanceof DuplicateKeyException);
            } catch (IdGenerationException auditIdEx) {
                log.error("失败审计因发号故障未落库，避免递归，action={}，trace={}", action, actor.trace());
            }
            throw ex;
        }
        notifyChange();
        return change.value();
    }

    private static boolean isIdGenerationFailure(Throwable ex) {
        for (Throwable t=ex; t!=null; t=t.getCause()) {
            if (t instanceof IdGenerationException) return true;
        }
        return false;
    }

    public void notifyChange() {
        try { events.publishEvent(new PolicyChanged(version())); }
        catch (RuntimeException ignored) {
            log.warn("授权已提交，策略刷新通知失败");
        }
    }
}
