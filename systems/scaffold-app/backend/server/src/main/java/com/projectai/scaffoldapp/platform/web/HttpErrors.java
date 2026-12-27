package com.projectai.scaffoldapp.platform.web;

import java.io.IOException;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.annotation.Order;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.scaffoldapp.platform.persistence.id.IdGenerationException;

@RestControllerAdvice
@Order(Integer.MIN_VALUE+10)
public class HttpErrors extends OncePerRequestFilter {
    private final ObjectMapper json;

    public HttpErrors(ObjectMapper json) { this.json=json; }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws ServletException, IOException {
        String supplied=req.getHeader("X-Request-Id");
        String id=supplied!=null && supplied.matches("[a-zA-Z0-9._-]{1,100}") ? supplied : UUID.randomUUID().toString();
        req.setAttribute("traceId",id);
        res.setHeader("X-Request-Id",id);
        res.setHeader("Cache-Control","no-store");
        try {
            chain.doFilter(req,res);
        } catch (AuthenticationServiceException ex) {
            if (!res.isCommitted()) send(req,res,503);
        }
    }

    public void send(HttpServletRequest req,HttpServletResponse res,int status) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(res.getOutputStream(),body(req,new Problem(status)));
    }

    private Map<String,Object> body(HttpServletRequest req,Problem e) {
        var result=new LinkedHashMap<String,Object>();
        result.put("traceId",req.getAttribute("traceId"));
        result.put("code",e.getMessage());
        result.put("message",switch(e.status) {
            case 400 -> "请核对输入内容";
            case 401 -> "登录已失效";
            case 403 -> "没有访问权限";
            case 404 -> "记录不存在";
            case 409 -> "存在引用、重复值或状态冲突，请检查后重试";
            case 412 -> "数据已变更，请重新核对";
            case 428 -> "缺少编辑版本";
            default -> "依赖暂时不可用，请稍后重试";
        });
        if (!e.conflicts.isEmpty()) result.put("conflicts",e.conflicts);
        return result;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handle(HttpServletRequest req,Exception ex) {
        Problem p=ex instanceof Problem problem ? problem : new Problem(
            ex instanceof IdGenerationException ? 503 :
            ex instanceof DuplicateKeyException ? 409 :
            ex instanceof DataAccessException || ex instanceof org.springframework.transaction.TransactionException ? 503 :
            ex instanceof org.springframework.web.servlet.resource.NoResourceFoundException ? 404 :
            ex instanceof IllegalArgumentException || ex instanceof java.time.DateTimeException ||
            ex instanceof org.springframework.web.bind.ServletRequestBindingException ||
            ex instanceof org.springframework.http.converter.HttpMessageNotReadableException ||
            ex instanceof org.springframework.beans.TypeMismatchException ? 400 : 503);
        return ResponseEntity.status(p.status).body(body(req,p));
    }
}
