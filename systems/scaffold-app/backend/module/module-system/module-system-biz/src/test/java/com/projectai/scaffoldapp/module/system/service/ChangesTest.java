package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.module.audit.api.Audit;
import com.projectai.scaffoldapp.module.system.api.Access;
import com.projectai.scaffoldapp.module.system.api.Actor;
import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import java.util.List;
import com.projectai.scaffoldapp.common.security.Center;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChangesTest {
    @Test void lostNotificationDoesNotRestoreGrants() {
        var publisher=mock(ApplicationEventPublisher.class);
        var db=mock(JdbcTemplate.class);
        var changes=new Changes(db,mock(Access.class),mock(Audit.class),publisher,mock(PlatformTransactionManager.class),mock(Center.class));
        doThrow(new IllegalStateException()).when(publisher).publishEvent(any(Changes.PolicyChanged.class));
        assertThatCode(changes::notifyChange).doesNotThrowAnyException();
        verify(db,never()).update(anyString());
    }

    @Test void idGenerationFailureDoesNotRecurseIntoFailureAudit() {
        var db=mock(JdbcTemplate.class);
        var access=mock(Access.class);
        var audit=mock(Audit.class);
        var publisher=mock(ApplicationEventPublisher.class);
        var tx=mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(db.queryForList(contains("code='ADMIN'"), eq(Long.class))).thenReturn(List.of(202612270905030002L));
        when(db.queryForObject(contains("SELECT COUNT(*) FROM sys_role"), eq(Integer.class), anyLong())).thenReturn(1);
        var identity=new Access.Identity(202612270905030042L, Set.of("ADMIN"),
                List.of(new Access.Grant("sys.role.write", "202612270905030002", "ADMIN", new Access.Scope("ALL", ""))));
        when(access.current(202612270905030042L,"ADMIN")).thenReturn(identity);

        var center=mock(Center.class);
        when(center.active(null)).thenReturn("ADMIN");
        var changes=new Changes(db, access, audit, publisher, tx,center);
        var actor=new Actor(null, identity, "trace-id-fail");
        assertThatThrownBy(() -> changes.write(actor, "sys.role.write", "role.create", "role", "new", "测试", () -> {
            throw new IdGenerationException("发号依赖不可用");
        })).isInstanceOf(IdGenerationException.class);
        verify(audit, never()).failure(any(), anyBoolean());
        verify(audit, never()).success(any(), anyLong());
        verify(tx).rollback(any(TransactionStatus.class));
    }
}
