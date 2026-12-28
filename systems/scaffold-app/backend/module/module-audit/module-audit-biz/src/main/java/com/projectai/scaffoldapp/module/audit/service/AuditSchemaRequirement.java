package com.projectai.scaffoldapp.module.audit.service;

import com.projectai.scaffoldapp.common.mybatis.guard.SchemaRequirement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class AuditSchemaRequirement implements SchemaRequirement {
    @Override public Set<String> requiredTables() { return Set.of("sys_audit"); }

    @Override public Map<String, List<List<String>>> requiredUniqueConstraints() { return Map.of(); }
}
