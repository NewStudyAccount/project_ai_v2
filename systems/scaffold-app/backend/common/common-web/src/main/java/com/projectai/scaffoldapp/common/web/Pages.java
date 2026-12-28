package com.projectai.scaffoldapp.common.web;

import java.util.*;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import com.fasterxml.jackson.annotation.JsonInclude;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

public final class Pages {
    private Pages() {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Page<T>(List<T> items,String nextCursor) {}

    public static int size(int limit) {
        check(limit>=1 && limit<=100,400);
        return limit;
    }
    public static long after(String cursor) {
        return cursor==null ? 0 : localId(cursor);
    }
    public static <T> Page<T> page(List<T> rows,int limit,Function<T,String> key) {
        size(limit);
        return rows.size()<=limit ? new Page<>(rows,null) :
            new Page<>(List.copyOf(rows.subList(0,limit)),key.apply(rows.get(limit-1)));
    }
    public static ResponseEntity<?> tagged(Object value,Object version) {
        return ResponseEntity.ok().eTag("\""+version+"\"").body(value);
    }
    public static Map<String,Object> result(long id,long version) {
        return Map.of("id",String.valueOf(id),"version",String.valueOf(version));
    }
}
