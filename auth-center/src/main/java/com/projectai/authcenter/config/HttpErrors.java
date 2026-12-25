package com.projectai.authcenter.config;

import java.io.IOException;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

@Component
class HttpErrors {
    private static final String TRACE = HttpErrors.class.getName() + ".trace";
    private final ObjectMapper mapper;

    HttpErrors(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    String traceId(HttpServletRequest request) {
        if (request.getAttribute(TRACE) == null) request.setAttribute(TRACE, UUID.randomUUID().toString());
        return (String) request.getAttribute(TRACE);
    }

    void business(HttpServletRequest request, HttpServletResponse response, int status, String code,
                  String message) throws IOException {
        json(response, status, new BusinessError(code, message, traceId(request)));
    }

    void protocol(HttpServletResponse response, int status, String error) throws IOException {
        json(response, status, new ProtocolError(error));
    }

    private void json(HttpServletResponse response, int status, Object error) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        mapper.writeValue(response.getOutputStream(), error);
    }

    private record BusinessError(String code, String message, String traceId) {}
    private record ProtocolError(String error) {}
}
