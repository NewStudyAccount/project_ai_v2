package com.projectai.scaffoldapp.module.oss.dal;

import com.projectai.scaffoldapp.common.mybatis.guard.SchemaRequirement;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class OssSchema implements SchemaRequirement {
    private static final Map<String,List<List<String>>> UNIQUE = Map.of(
        "oss_storage",List.of(List.of("name"),List.of("default_slot")),
        "oss_file",List.of(List.of("storage_id","object_key")),
        "oss_file_reference",List.of(List.of("file_id","module_code","business_type","business_id","field_code")));

    public Set<String> requiredTables() { return UNIQUE.keySet(); }
    public Map<String,List<List<String>>> requiredUniqueConstraints() { return UNIQUE; }
    public void verifyInvariants(JdbcTemplate db) {
        if (db.queryForObject("""
                SELECT COUNT(*) > 0 AND COUNT(CASE WHEN default_slot=1 AND enabled=1 THEN 1 END) <> 1
                FROM oss_storage
                """,Boolean.class)) throw new IllegalStateException("非空存储配置必须有一个启用的默认项");
    }
}
