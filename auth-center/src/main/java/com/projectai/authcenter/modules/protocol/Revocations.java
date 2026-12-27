package com.projectai.authcenter.modules.protocol;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Revocations {
    private final JdbcTemplate db;

    public Revocations(JdbcTemplate db) { this.db = db; }

    public void user(String id) { revoke("user_id=?", id); }
    public void system(String id) { revoke("system_id=?", id); }
    public void client(String id) { revoke("registered_client_id=?", id); }
    public void access(String user, String system) { revoke("user_id=? AND system_id=?", user, system); }
    public void session(String id) { revoke("sso_session_id=?", id); }
    public void site(String session, String client) {
        revoke("sso_session_id=? AND registered_client_id=?",session,client);
    }
    public void chain(String id) { revoke("authorization_id=?",id); }

    // 调用方持有对应上层记录的锁，按授权 ID 排序，保留已消费的刷新指纹。
    private void revoke(String condition, Object... params) {
        while (true) {
            var ids = db.queryForList("SELECT authorization_id FROM ac_authorization_binding WHERE revoked_at IS NULL AND "
                    + condition + " ORDER BY authorization_id LIMIT 200 FOR UPDATE",String.class,params);
            for (String id : ids) {
                db.update("""
                        UPDATE ac_authorization_binding SET revoked_at=UTC_TIMESTAMP(6),row_version=row_version+1
                        WHERE authorization_id=?
                        """,id);
                db.update("""
                        UPDATE ac_token_fingerprint SET state='REVOKED',revoked_at=UTC_TIMESTAMP(6)
                        WHERE authorization_id=? AND state='ACTIVE'
                        """,id);
                db.update("""
                        UPDATE oauth2_authorization SET updated_at=UTC_TIMESTAMP(6),
                        code_consumed_at=COALESCE(code_consumed_at,UTC_TIMESTAMP(6)) WHERE authorization_id=?
                        """,id);
            }
            if (ids.size()<200) break;
        }
    }
}
