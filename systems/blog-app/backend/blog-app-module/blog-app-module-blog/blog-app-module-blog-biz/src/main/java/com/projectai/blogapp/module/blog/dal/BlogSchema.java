package com.projectai.blogapp.module.blog.dal;

import com.projectai.blogapp.common.mybatis.guard.SchemaRequirement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class BlogSchema implements SchemaRequirement {
    private static final Set<String> TABLES = Set.of(
            "blog_category", "blog_tag", "blog_post", "blog_post_tag"
    );
    private static final Map<String, List<List<String>>> UNIQUE = Map.of(
            "blog_category", List.of(List.of("code")),
            "blog_tag", List.of(List.of("code"), List.of("name")),
            "blog_post_tag", List.of(List.of("post_id", "tag_id"))
    );

    @Override
    public Set<String> requiredTables() {
        return TABLES;
    }

    @Override
    public Map<String, List<List<String>>> requiredUniqueConstraints() {
        return UNIQUE;
    }

    @Override
    public void verifyInvariants(JdbcTemplate db) {
        // 表级 CHECK 约束与主键范围已由 DDL 保障。
    }
}
