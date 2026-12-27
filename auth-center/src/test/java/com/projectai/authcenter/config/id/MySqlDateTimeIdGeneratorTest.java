package com.projectai.authcenter.config.id;

import com.projectai.authcenter.IsolatedDatabase;
import java.util.HashSet;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="AC_TEST_IDS_URL", matches="jdbc:mysql://.+")
class MySqlDateTimeIdGeneratorTest {
    private IdSequenceStore pool() {
        return new IdSequenceStore(System.getenv("AC_TEST_IDS_URL"), System.getenv("AC_TEST_MYSQL_USER"),
                System.getenv("AC_TEST_MYSQL_PASSWORD"));
    }

    @Test void sharedSequenceSurvivesRollbackRestartAndContention() throws Exception {
        var source = IsolatedDatabase.install("AC_TEST_IDS_URL");
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new JdbcTransactionManager(source));
        long initial = db.queryForObject("SELECT last_id FROM id_sequence", Long.class);
        long last;
        try (var one = pool(); var two = pool(); var workers = Executors.newFixedThreadPool(6)) {
            var a = new MySqlDateTimeIdGenerator(one);
            var b = new MySqlDateTimeIdGenerator(two);
            var unique = new HashSet<Long>();
            long start = System.nanoTime();
            var pending = IntStream.range(0,100).mapToObj(i ->
                workers.submit(() -> (i%2==0 ? a : b).nextIds(i%3==0 ? 1 : 7))).toList();
            for (var future : pending) {
                long[] batch = future.get(10,TimeUnit.SECONDS);
                for (int i=0;i<batch.length;i++) {
                    assertThat(batch[i]).isEqualTo(batch[0]+i).isGreaterThan(initial);
                    assertThat(unique.add(batch[i])).isTrue();
                }
            }
            System.out.printf("Allocated %d unique IDs in %d ms%n",unique.size(),(System.nanoTime()-start)/1_000_000);
            assertThat(unique).hasSize(496);
            last = tx.execute(status -> {
                long key = a.nextId();
                db.update("UPDATE ac_user_profile SET display_name='rolled' WHERE user_id=(SELECT user_id FROM ac_user LIMIT 1)");
                status.setRollbackOnly();
                return key;
            });
            assertThat(db.queryForObject("SELECT display_name FROM ac_user_profile LIMIT 1", String.class)).isEqualTo("系统管理员");
            assertThat(db.queryForObject("SELECT last_id FROM id_sequence",Long.class)).isEqualTo(last);
        }
        try (var restarted = pool()) {
            var ids = new MySqlDateTimeIdGenerator(restarted);
            assertThat(ids.nextId()).isGreaterThan(last);
            try (var connection = source.getConnection(); var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.executeQuery("SELECT last_id FROM id_sequence FOR UPDATE").close();
                assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
                connection.rollback();
            }
            assertThat(ids.nextId()).isGreaterThan(last);
            db.update("UPDATE id_sequence SET last_id=209912312359599999");
            assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
            assertThat(db.queryForObject("SELECT last_id FROM id_sequence",Long.class)).isEqualTo(209912312359599999L);
            db.update("DELETE FROM id_sequence");
            assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
        }
    }
}
