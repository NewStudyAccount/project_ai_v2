package com.projectai.scaffoldapp.module.audit.dal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.scaffoldapp.module.audit.api.Audit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.mockito.Mockito.*;

class AuditStoreTest {
    @Test void persistsOutcomeAndOnlyAttachesPolicyOnSuccess() {
        var db = mock(JdbcTemplate.class);
        long id = 202612270905030042L;
        var store = new AuditStore(db, new ObjectMapper(), count -> new long[]{id});
        var event = new Audit.Event(null, "SYSTEM", "change", "role", "new", "trace", "reason", Map.of());
        store.success(event, 7L);
        store.failure(event, true);
        store.failure(event, false);
        for (String outcome : new String[]{"SUCCESS", "DENIED", "FAILED"}) {
            Long version = outcome.equals("SUCCESS") ? 7L : null;
            verify(db).update(contains("INSERT INTO sys_audit"), eq(id), isNull(), eq("SYSTEM"), eq(version),
                    eq("role"), eq("new"), eq("change"), eq("trace"), eq(outcome), eq("reason"), eq("{}"));
        }
    }
}
