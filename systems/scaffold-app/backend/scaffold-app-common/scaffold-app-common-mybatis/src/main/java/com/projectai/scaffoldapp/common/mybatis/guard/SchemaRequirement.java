package com.projectai.scaffoldapp.common.mybatis.guard;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

public interface SchemaRequirement {
    Set<String> requiredTables();

    /** 表名映射到多组唯一索引，每组按索引列序声明。 */
    Map<String, List<List<String>>> requiredUniqueConstraints();

    default void verifyInvariants(JdbcTemplate db) {}
}
