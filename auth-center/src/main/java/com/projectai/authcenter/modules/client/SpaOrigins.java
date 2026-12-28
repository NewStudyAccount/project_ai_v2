package com.projectai.authcenter.modules.client;

import com.projectai.authcenter.config.CenterProperties;
import java.net.URI;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class SpaOrigins {
    private final JdbcClient jdbc;

    public SpaOrigins(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 回调禁止未编码的逗号，按 SAS 集合边界匹配。不能用字符串前缀匹配域名。
    public boolean isRegistered(String origin) {
        if (origin == null || origin.length() > 512) return false;
        try {
            URI uri = URI.create(origin);
            if (!CenterProperties.isHttpUrl(uri)
                    || !origin.equals("http://" + uri.getRawAuthority())) return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM oauth2_registered_client c
                    JOIN ac_client_binding b ON b.registered_client_id = c.registered_client_id
                    WHERE b.status = 'ENABLED' AND b.client_purpose IN ('CENTER_SPA', 'SYSTEM_SPA')
                    AND (LOCATE(CONCAT(',', :origin, '/'), CONCAT(',', c.redirect_uris)) > 0
                        OR FIND_IN_SET(:origin, c.redirect_uris) > 0)
                )
                """).param("origin", origin).query(Boolean.class).single();
    }
}
