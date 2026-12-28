package com.projectai.authcenter.config;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 只读核对 15 表空库安装与预置状态，在 Web 入口及定时任务启动之前失败。 */
@Component
public final class DatabaseGuard implements InitializingBean {
    private static final Set<String> UNIQUE = Set.of(
        "id_sequence.singleton", "ac_user.user_id", "ac_user.login_normalized",
        "ac_user_profile.user_id", "ac_user_credential.user_id",
        "ac_system.system_id", "ac_system.system_key", "ac_user_system_access.user_id,system_id",
        "oauth2_registered_client.registered_client_id", "oauth2_registered_client.client_id",
        "ac_client_binding.registered_client_id", "ac_client_binding.spa_system_id",
        "ac_sso_session.sso_session_id", "ac_sso_session.session_id_fingerprint",
        "ac_session_cleanup.sso_session_id", "oauth2_authorization.authorization_id",
        "oauth2_authorization.code_fingerprint", "ac_authorization_binding.authorization_id",
        "ac_token_fingerprint.token_fingerprint", "ac_audit_event.event_id", "ac_audit_retry.event_id");
    private final JdbcTemplate db;

    public DatabaseGuard(JdbcTemplate db) { this.db = db; }

    @Override public void afterPropertiesSet() {
        var missing = new HashSet<>(UNIQUE);
        var tables = new HashSet<String>();
        for (String key : UNIQUE) tables.add(key.substring(0, key.indexOf('.')));
        var expected = Set.copyOf(tables);
        var actual = db.queryForList("""
            SELECT s.table_name, s.index_name,
                   GROUP_CONCAT(s.column_name ORDER BY s.seq_in_index) AS cols
            FROM information_schema.statistics s
            WHERE s.table_schema=DATABASE() AND s.non_unique=0 AND s.sub_part IS NULL
            GROUP BY s.table_name, s.index_name
            """);
        for (var index : actual) {
            String table = index.get("table_name").toString();
            if ("PRIMARY".equals(index.get("index_name"))) {
                if ("id".equals(index.get("cols"))) tables.remove(table);
            } else missing.remove(table + "." + index.get("cols"));
        }
        require(tables.isEmpty() && missing.isEmpty(), "主键或唯一约束缺失 " + tables + missing);
        List<String> valid = db.queryForList("""
            SELECT table_name FROM information_schema.columns
            WHERE table_schema=DATABASE() AND column_name='id' AND column_key='PRI'
              AND column_type='bigint unsigned' AND extra NOT LIKE '%auto_increment%'
            """, String.class);
        require(valid.containsAll(expected), "主键类型不匹配");
        require(count("SELECT COUNT(*) FROM information_schema.referential_constraints WHERE constraint_schema=DATABASE()")
                == 0, "发现物理外键");
        require(count("SELECT COUNT(*) FROM id_sequence") == 1
                && count("SELECT COUNT(*) FROM id_sequence WHERE singleton=1 AND last_id>=id") == 1, "发号器单例未初始化");
        require(count("""
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND
                ((table_name='ac_user_system_access' AND column_name IN ('role_code','local_blocked','member_version'))
                OR (table_name='ac_system' AND column_name='first_enabled_at'))
                """)==4, "需要全新系统角色结构 schema-v3.sql");
        require(count("SELECT COUNT(*) FROM ac_user WHERE is_admin=1 AND status='ACTIVE'") >= 1, "缺少预置有效中心管理员");
        require(count("SELECT COUNT(*) FROM ac_client_binding WHERE client_purpose='CENTER_SPA' AND status='ENABLED'") == 1,
                "中心 SPA 未预置或未启用");
    }

    private int count(String sql) { return db.queryForObject(sql, Integer.class); }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException("认证中心数据库检查失败，请核对受控 SQL 安装结果：" + reason);
    }
}
