package com.projectai.authcenter.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.projectai.authcenter.config.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
class Pages {
    private final Fingerprints fingerprints;
    Pages(Fingerprints fingerprints) { this.fingerprints=fingerprints; }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Page<T>(List<T> items,String nextCursor) {}

    final class Cursor {
        final String context,after;
        final int limit;
        Cursor(String context,String after,int limit) {
            this.context=context;
            this.after=after;
            this.limit=limit;
        }

        <T> Page<T> page(List<T> rows,Function<T,String> position) {
            if (rows.size()<=limit) return new Page<>(rows,null);
            String next=Base64.getUrlEncoder().withoutPadding().encodeToString(
                    position.apply(rows.get(limit-1)).getBytes(StandardCharsets.UTF_8));
            return new Page<>(rows.subList(0,limit),next+"."+fingerprints.tag(context,next));
        }
    }

    Cursor read(HttpServletRequest req,String caller,String... filters) {
        Set<String> names=new HashSet<>(List.of(filters));
        names.addAll(List.of("cursor","limit"));
        var context=new StringBuilder(req.getRequestURI()).append('|').append(caller);
        for(String field:filters) {
            String value=req.getParameter(field);
            context.append('|').append(value==null?-1:value.length()).append(':').append(value);
        }
        String binding=context.toString();
        req.getParameterMap().forEach((k,v)->Problem.require(names.contains(k) && v.length==1 && !v[0].isBlank()));
        String size=req.getParameter("limit");
        Problem.require(size==null || size.matches("[1-9][0-9]?|100"));
        String cursor=req.getParameter("cursor");
        String position="";
        if (cursor!=null) {
            Problem.require(cursor.length()<=512 && cursor.matches("[a-zA-Z0-9_-]+[.][a-f0-9]{64}"));
            String data=cursor.substring(0,cursor.indexOf('.'));
            Problem.require(MessageDigest.isEqual(fingerprints.tag(binding,data).getBytes(StandardCharsets.US_ASCII),
                    cursor.substring(data.length()+1).getBytes(StandardCharsets.US_ASCII)));
            position=new String(Base64.getUrlDecoder().decode(data),StandardCharsets.UTF_8);
        }
        return new Cursor(binding,position,size==null?20:Integer.parseInt(size));
    }
}
