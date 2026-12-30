package com.projectai.scaffoldapp.common.mybatis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.scaffoldapp.common.web.HttpErrors;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.annotation.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PersistenceErrorsTest {
    @RestController
    static class Endpoint {
        @GetMapping("/{kind}")
        void fail(@PathVariable String kind) {
            throw switch (kind) {
                case "duplicate" -> new DuplicateKeyException("duplicate");
                case "transaction" -> new TransactionSystemException("transaction");
                default -> new DataAccessResourceFailureException("database");
            };
        }
    }

    @Test void persistenceAdvicePrecedesFallback() throws Exception {
        var errors = new HttpErrors(new ObjectMapper());
        var mvc = MockMvcBuilders.standaloneSetup(new Endpoint()).addFilters(errors)
                .setControllerAdvice(errors, new PersistenceErrors(errors)).build();
        mvc.perform(get("/duplicate").header("X-Request-Id", "trace"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STATE_CONFLICT"))
                .andExpect(jsonPath("$.traceId").value("trace")).andExpect(jsonPath("$.message").isNotEmpty());
        for (String path : new String[]{"/transaction", "/database"}) {
            mvc.perform(get(path)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        }
    }
}
