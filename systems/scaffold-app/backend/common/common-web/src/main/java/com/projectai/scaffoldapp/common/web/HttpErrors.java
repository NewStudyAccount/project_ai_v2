package com.projectai.scaffoldapp.common.web;

import java.io.IOException;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.scaffoldapp.common.core.id.IdGenerationException;

@RestControllerAdvice
@Order(org.springframework.core.Ordered.LOWEST_PRECEDENCE)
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
        chain.doFilter(req,res);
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
            case 413 -> "文件超过上传大小限制";
            case 415 -> "文件格式不支持或内容不符";
            case 428 -> "缺少编辑版本";
            default -> "依赖暂时不可用，请稍后重试";
        });
        if (!e.conflicts.isEmpty()) result.put("conflicts",e.conflicts);
        return result;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handle(HttpServletRequest req,Exception ex) {
        if (ex instanceof org.springframework.web.multipart.MaxUploadSizeExceededException)
            return response(req,new Problem(413,"FILE_TOO_LARGE"));
        if (ex instanceof org.springframework.web.HttpMediaTypeNotSupportedException)
            return response(req,new Problem(415,"UNSUPPORTED_FILE_TYPE"));
        Problem p=ex instanceof Problem problem ? problem : new Problem(
            ex instanceof IdGenerationException ? 503 :
            ex instanceof org.springframework.web.servlet.resource.NoResourceFoundException ? 404 :
            ex instanceof IllegalArgumentException || ex instanceof java.time.DateTimeException ||
            ex instanceof org.springframework.web.bind.ServletRequestBindingException ||
            ex instanceof org.springframework.http.converter.HttpMessageNotReadableException ||
            ex instanceof org.springframework.beans.TypeMismatchException ? 400 : 503);
        return response(req,p);
    }

    public ResponseEntity<?> response(HttpServletRequest req,Problem p) {
        return ResponseEntity.status(p.status).body(body(req,p));
    }
}
