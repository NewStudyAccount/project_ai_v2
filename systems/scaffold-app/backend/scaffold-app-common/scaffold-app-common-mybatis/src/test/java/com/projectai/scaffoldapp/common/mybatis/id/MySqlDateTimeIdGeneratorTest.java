package com.projectai.scaffoldapp.common.mybatis.id;

import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import com.projectai.scaffoldapp.common.mybatis.guard.DatabaseGuard;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "SCAFFOLD_TEST_DB", matches = "scaffold_app_test_[a-f0-9]{16}")
class MySqlDateTimeIdGeneratorTest {
    private static String jdbcUrl() {
        return "jdbc:mysql://192.168.99.100:3306/" + System.getenv("SCAFFOLD_TEST_DB")
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8";
    }

    private static IdSequenceStore pool() {
        return new IdSequenceStore(jdbcUrl(), "root", "123456");
    }

    // 模拟 SQL 客户端在发号更新后执行额外语句，使 ROW_COUNT() 失效。
    private static ByteArrayResource withClientStatement(String file) throws IOException {
        var script = new FileSystemResource("../../../../../docs/scaffold-app/backend/" + file)
                .getContentAsString(StandardCharsets.UTF_8);
        var interrupted = script.replaceFirst("(?i)UPDATE\\s+id_sequence\\b[^;]+;", "$0\nSET @client_step = 1;");
        assertThat(interrupted).as(file).isNotEqualTo(script);
        return new ByteArrayResource(interrupted.getBytes(StandardCharsets.UTF_8), file);
    }

    @Test
    void twoPoolsContentionRollbackRestartAndGuardValidation() throws Exception {
        var source = new DriverManagerDataSource(jdbcUrl(), "root", "123456");
        var db = new JdbcTemplate(source);
        assertThat(db.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(System.getenv("SCAFFOLD_TEST_DB"));
        var tx = new TransactionTemplate(new JdbcTransactionManager(source));
        var guard = new DatabaseGuard(db, java.util.List.of());

        // 按 schema.sql 与 init.sql 重建全部十五张表并写入种子
        for (String table : java.util.List.of("oss_file_reference", "oss_file", "oss_storage",
                "sys_dict_binding", "sys_dict_item", "sys_dict_type", "sys_member_role", "sys_role_rule", "sys_audit",
                "sys_menu", "sys_role", "sys_permission", "sys_policy", "sys_member", "id_sequence")) {
            db.execute("DROP TABLE IF EXISTS " + table);
        }
        var pop = new ResourceDatabasePopulator(
                new FileSystemResource("../../../../../docs/scaffold-app/backend/schema.sql"),
                withClientStatement("init.sql"));
        pop.setSqlScriptEncoding("UTF-8");
        pop.execute(source);

        assertThat(db.queryForObject("SELECT menu_version FROM sys_policy", Long.class)).isEqualTo(1L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_dict_item", Integer.class)).isEqualTo(13);
        guard.verify();
        long seedLast = db.queryForObject("SELECT last_id FROM id_sequence WHERE singleton = 1", Long.class);
        long last;

        try (var one = pool(); var two = pool(); var workers = Executors.newFixedThreadPool(6)) {
            var a = new MySqlDateTimeIdGenerator(one);
            var b = new MySqlDateTimeIdGenerator(two);
            var unique = new HashSet<Long>();
            long start = System.nanoTime();
            var pending = IntStream.range(0, 100).mapToObj(i ->
                    workers.submit(() -> (i % 2 == 0 ? a : b).nextIds(i % 3 == 0 ? 1 : 7))).toList();
            for (var future : pending) {
                long[] batch = future.get(15, TimeUnit.SECONDS);
                for (int i = 0; i < batch.length; i++) {
                    assertThat(batch[i]).isEqualTo(batch[0] + i).isGreaterThan(seedLast);
                    assertThat(unique.add(batch[i])).isTrue();
                }
            }
            System.out.printf("scaffold-app allocated %d unique IDs in %d ms%n",
                    unique.size(), (System.nanoTime() - start) / 1_000_000L);
            assertThat(unique).hasSize(496);

            // 业务回滚不回收已分配号码
            last = tx.execute(status -> {
                long key = a.nextId();
                db.update("INSERT INTO sys_member(id, issuer, subject, created_at, updated_at) VALUES (?, 'http://rb.test', 'rb', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))", key);
                status.setRollbackOnly();
                return key;
            });
            assertThat(db.queryForObject("SELECT COUNT(*) FROM sys_member WHERE subject='rb'", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT last_id FROM id_sequence WHERE singleton = 1", Long.class)).isEqualTo(last);
        }

        // 重建连接池模拟重启续号 + 锁超时 + 回拨 + 缺行 + 异常结构拒绝启动
        try (var restarted = pool()) {
            var ids = new MySqlDateTimeIdGenerator(restarted);
            long nextAfterRestart = ids.nextId();
            assertThat(nextAfterRestart).isGreaterThan(last);

            // 行锁超时
            try (var conn = source.getConnection(); var st = conn.createStatement()) {
                conn.setAutoCommit(false);
                st.executeQuery("SELECT last_id FROM id_sequence WHERE singleton = 1 FOR UPDATE").close();
                assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
                conn.rollback();
            }

            // 时钟回拨（末号在未来）
            db.update("UPDATE id_sequence SET last_id = 209912312359599999 WHERE singleton = 1");
            assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
            assertThat(db.queryForObject("SELECT last_id FROM id_sequence WHERE singleton = 1", Long.class))
                    .isEqualTo(209912312359599999L);

            // 发号行缺失拒绝发号且拒绝启动
            db.update("DELETE FROM id_sequence");
            assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
            assertThatThrownBy(guard::verify).isInstanceOf(IllegalStateException.class);
        } finally {
            // 恢复干净的 15 表 + 种子，不影响后续 ManagementIntegrationTest
            for (String table : java.util.List.of("oss_file_reference", "oss_file", "oss_storage",
                    "sys_dict_binding", "sys_dict_item", "sys_dict_type", "sys_member_role", "sys_role_rule", "sys_audit",
                    "sys_menu", "sys_role", "sys_permission", "sys_policy", "sys_member", "id_sequence")) {
                db.execute("DROP TABLE IF EXISTS " + table);
            }
            pop.execute(source);
        }
    }
}
