package com.projectai.authcenter.modules.client;

import java.util.ArrayList;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository.RegisteredClientParametersMapper;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository.RegisteredClientRowMapper;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

/** 保留 SAS 原有设置映射，显式区分库内行号、SAS 注册号和协议 client_id。 */
final class CenterClientRepository implements RegisteredClientRepository {
    private static final String FIELDS = """
            client_id, client_id_issued_at, client_secret, client_secret_expires_at, client_name,
            client_authentication_methods, authorization_grant_types, redirect_uris, post_logout_redirect_uris,
            scopes, client_settings, token_settings
            """;
    private static final String SELECT = "SELECT registered_client_id AS id," + FIELDS +
            " FROM oauth2_registered_client WHERE ";
    private final RegisteredClientRowMapper rows = new RegisteredClientRowMapper();
    private final RegisteredClientParametersMapper parameters = new RegisteredClientParametersMapper();
    private final JdbcTemplate db;

    CenterClientRepository(JdbcTemplate db) { this.db = db; }

    @Override public RegisteredClient findById(String id) {
        return db.query(SELECT + "registered_client_id=?", rows, id).stream().findFirst().orElse(null);
    }

    @Override public RegisteredClient findByClientId(String clientId) {
        return db.query(SELECT + "client_id=?", rows, clientId).stream().findFirst().orElse(null);
    }

    @Override public void save(RegisteredClient client) {
        var values = parameters.apply(client);
        if (values.size() != 13) throw new IllegalStateException("SAS 客户端字段映射不兼容");
        var current = findById(client.getId());
        if (current == null) {
            var args = new ArrayList<Object>();
            args.add(Long.parseLong(client.getId()));
            args.addAll(values);
            db.update("INSERT INTO oauth2_registered_client(id,registered_client_id," + FIELDS +
                    ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", args.toArray());
        } else {
            if (!current.getClientId().equals(client.getClientId()))
                throw new IllegalArgumentException("不能更改协议客户端标识");
            // SAS 映射前三列为注册号、协议标识和初次登记时间，更新时保持不变。
            var args = new ArrayList<Object>(values.subList(3, values.size()));
            args.add(client.getId());
            db.update("""
                    UPDATE oauth2_registered_client SET client_secret=?,client_secret_expires_at=?,client_name=?,
                        client_authentication_methods=?,authorization_grant_types=?,redirect_uris=?,
                        post_logout_redirect_uris=?,scopes=?,client_settings=?,token_settings=?
                    WHERE registered_client_id=?
                    """, args.toArray());
        }
    }
}
