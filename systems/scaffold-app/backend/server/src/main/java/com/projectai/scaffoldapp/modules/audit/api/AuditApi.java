package com.projectai.scaffoldapp.modules.audit.api;

import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import com.projectai.scaffoldapp.modules.rbac.facade.*;
import com.projectai.scaffoldapp.platform.web.Problem;
import static com.projectai.scaffoldapp.platform.web.Pages.*;
import static com.projectai.scaffoldapp.platform.web.Problem.*;

@RestController
@RequestMapping("/api/scaffold-app/v1/system/audit")
public class AuditApi {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final DisplayNames names;

    public AuditApi(JdbcTemplate db,ObjectMapper json,DisplayNames names) {
        this.db=db; this.json=json; this.names=names;
    }

    @GetMapping @Guard("sys.audit.read")
    Object list(@RequestAttribute Actor actor,@RequestParam Map<String,String> filters,
                @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) String cursor) {
        return page(query(actor,filters,null,limit,cursor),limit,r -> (String)r.get("id"));
    }

    @GetMapping("/{id}") @Guard("sys.audit.read")
    Object detail(@RequestAttribute Actor actor,@PathVariable String id) {
        var items=query(actor,Map.of(),localId(id),1,null);
        check(!items.isEmpty(),404);
        return items.getFirst();
    }

    private List<Map<String,Object>> query(Actor actor,Map<String,String> filters,Long id,int limit,String cursor) {
        List<Object> args=new ArrayList<>();
        StringBuilder sql=new StringBuilder("SELECT * FROM sys_audit WHERE id<?");
        args.add(cursor==null?Long.MAX_VALUE:localId(cursor));
        if (id!=null) {sql.append(" AND id=?"); args.add(id);}
        Map.of("moduleCode","module_code","actorId","actor_id","targetId","target_id","requestId","request_id",
                "outcome","outcome").forEach((key,column) -> {
            if (filters.containsKey(key)) {
                sql.append(" AND ").append(column).append("=?");
                args.add(key.equals("actorId")?localId(filters.get(key)):filters.get(key));
            }
        });
        for (String field:List.of("from","to")) if (filters.containsKey(field)) {
            sql.append(field.equals("from")?" AND created_at>=?":" AND created_at<?");
            args.add(java.sql.Timestamp.from(Instant.parse(filters.get(field))));
        }
        args.add(size(limit)+1);
        var rows=db.query(sql+" ORDER BY id DESC LIMIT ?",(rs,n) -> {
            Map<String,Object> row=new LinkedHashMap<>();
            row.put("id",rs.getString("id")); row.put("moduleCode",rs.getString("module_code"));
            row.put("actorId",rs.getString("actor_id")); row.put("actorSource",rs.getString("actor_source"));
            row.put("targetType",rs.getString("target_type")); row.put("targetId",rs.getString("target_id"));
            row.put("actionCode",rs.getString("action_code")); row.put("requestId",rs.getString("request_id"));
            row.put("outcome",rs.getString("outcome")); row.put("createdAt",rs.getTimestamp("created_at").toInstant());
            row.put("reason",rs.getString("reason"));
            if (id!=null) {
                try { row.put("detail",json.readTree(rs.getString("detail"))); }
                catch (Exception ex) { throw new Problem(503); }
            }
            return row;
        },args.toArray());
        var display=names.display(actor,rows.stream().limit(limit).map(r -> (String)r.get("actorId"))
            .filter(Objects::nonNull).distinct().map(Long::valueOf).toList());
        for (var row:rows) if (row.get("actorId")!=null) {
            var name=display.get(localId((String)row.get("actorId")));
            if (name!=null) row.put("actorName",name);
        }
        return rows;
    }
}
