package com.projectai.scaffoldapp.common.web;

import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.bind.annotation.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HttpErrorsTest {
    record Input(String id) {}

    @RestController
    static class Endpoint {
        @PostMapping("/ids")
        Input accept(@RequestBody Input input) {
            if (input.id() == null) throw new IdGenerationException("unavailable");
            return input;
        }
    }

    @Test void rejectsNumericIdsAndPreservesTraceAndCacheHeaders() throws Exception {
        var builder = new Jackson2ObjectMapperBuilder();
        new WebConfig().strictStringIdentifiers().customize(builder);
        var mapper = builder.build();
        var errors = new HttpErrors(mapper);
        var mvc = MockMvcBuilders.standaloneSetup(new Endpoint()).setControllerAdvice(errors)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).addFilters(errors).build();
        for (var id : new String[]{"202612270905030042", "2e17", "true"}) {
            mvc.perform(post("/ids").header("X-Request-Id", "trace").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"id\":" + id + "}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("X-Request-Id", "trace"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.traceId").value("trace")).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        }
        mvc.perform(post("/ids").contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"202612270905030042\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").isString());
        mvc.perform(post("/ids").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }
}
