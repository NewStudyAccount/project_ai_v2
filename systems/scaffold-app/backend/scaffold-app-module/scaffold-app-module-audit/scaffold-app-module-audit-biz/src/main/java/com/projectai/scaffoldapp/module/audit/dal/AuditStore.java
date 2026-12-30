package com.projectai.scaffoldapp.module.audit.dal;

import com.projectai.scaffoldapp.module.audit.api.Audit;
import com.projectai.scaffoldapp.module.audit.api.AuditHistory;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.time.Instant;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static com.projectai.scaffoldapp.common.core.exception.Problem.localId;
import static com.projectai.scaffoldapp.common.web.Pages.size;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
public class AuditStore implements Audit, AuditHistory {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final DateTimeIdGenerator ids;
    public AuditStore(JdbcTemplate db,ObjectMapper json,DateTimeIdGenerator ids) {
        this.db = db; this.json = json; this.ids = ids;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void success(Event e,long policy) { append(e,policy,"SUCCESS"); }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void failure(Event e,boolean denied) { append(e,null,denied ? "DENIED" : "FAILED"); }

    private void append(Event e,Long version,String result) {
        try {
            db.update("""
                INSERT INTO sys_audit(id,actor_id,actor_source,policy_version,target_type,target_id,action_code,
                  request_id,outcome,module_code,reason,detail,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,'%s',?,?,UTC_TIMESTAMP(6))
                """.formatted(e.action().startsWith("oss.") ? "oss" : "sys"),
                ids.nextId(),e.actor(),e.source(),version,e.targetType(),e.target(),e.action(),
                e.requestId(),result,e.reason(),json.writeValueAsString(e.detail()));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("审计序列化失败",ex);
        }
    }

    public List<Map<String,Object>> query(Map<String,String> filters, Long id, int limit, String cursor) {
        return query(filters,id,limit,cursor,null);
    }

    @Override
    public List<Map<String,Object>> forTarget(String type,String target,int limit,String cursor) {
        return query(Map.of("targetId",target),null,limit,cursor,Objects.requireNonNull(type));
    }

    private List<Map<String,Object>> query(Map<String,String> filters,Long id,int limit,String cursor,String targetType) {
        List<Object> args=new ArrayList<>();
        StringBuilder sql=new StringBuilder("SELECT * FROM sys_audit WHERE id<?");
        args.add(cursor==null?Long.MAX_VALUE:localId(cursor));
        if (targetType!=null) {sql.append(" AND target_type=?"); args.add(targetType);}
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
        return db.query(sql+" ORDER BY id DESC LIMIT ?",(rs,n) -> {
            Map<String,Object> row=new LinkedHashMap<>();
            row.put("id",rs.getString("id")); row.put("moduleCode",rs.getString("module_code"));
            row.put("actorId",rs.getString("actor_id")); row.put("actorSource",rs.getString("actor_source"));
            row.put("targetType",rs.getString("target_type")); row.put("targetId",rs.getString("target_id"));
            row.put("actionCode",rs.getString("action_code")); row.put("requestId",rs.getString("request_id"));
            row.put("outcome",rs.getString("outcome")); row.put("createdAt",rs.getTimestamp("created_at").toInstant());
            row.put("reason",rs.getString("reason"));
            if (id!=null || targetType!=null) {
                try { row.put("detail",json.readTree(rs.getString("detail"))); }
                catch (Exception ex) { throw new Problem(503); }
            }
            return row;
        },args.toArray());
    }
}
