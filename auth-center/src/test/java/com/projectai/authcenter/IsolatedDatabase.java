package com.projectai.authcenter;

import com.projectai.authcenter.modules.user.credential.Passwords;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.charset.StandardCharsets;

public final class IsolatedDatabase {
    public static final String TEST_ADMIN_PASSWORD = "AdminTest@2026";
    private static final String TEST_ADMIN_HASH = Passwords.encoder().encode(TEST_ADMIN_PASSWORD);

    private IsolatedDatabase() {}

    public static DriverManagerDataSource install(String urlVariable) {
        var source = new DriverManagerDataSource(System.getenv(urlVariable),
                System.getenv("AC_TEST_MYSQL_USER"), System.getenv("AC_TEST_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(source);
        String name = db.queryForObject("SELECT DATABASE()", String.class);
        if (name == null || !name.matches("ac_it_[a-z0-9_]+") ||
                db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",
                        Integer.class) != 0) throw new IllegalStateException("需要独立 ac_it_ 空库");
        script(source, "schema-v3.sql");
        runInit(source);
        return source;
    }

    static void script(javax.sql.DataSource source, String file) {
        var scripts = new ResourceDatabasePopulator(new FileSystemResource("../docs/auth-center/backend/" + file));
        scripts.setSqlScriptEncoding("UTF-8");
        scripts.execute(source);
    }

    static void runInit(javax.sql.DataSource source) {
        try (var conn = source.getConnection()) {
            try (var ps = conn.prepareStatement("""
                    SET @init_admin_login='admin', @init_admin_display_name='系统管理员',
                        @init_admin_password_hash=?, @init_center_client_id='center-web',
                        @init_center_redirect_uri='http://auth.example.test/oauth/callback'
                    """)) {
                ps.setString(1, TEST_ADMIN_HASH);
                ps.execute();
            }
            ScriptUtils.executeSqlScript(conn, new EncodedResource(
                    new FileSystemResource("../docs/auth-center/backend/init-v3.sql"), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("执行 init-v3.sql 失败", e);
        }
    }
}
