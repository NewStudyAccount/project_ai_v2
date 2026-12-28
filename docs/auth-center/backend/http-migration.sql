-- 仅在认证中心专属库、维护窗口安装。先预检，人工确认全部地址均可使用 HTTP。
-- CALL ac_http_addresses('preview', @plan) 后保存清单。用同一清单执行 'apply' 或 'rollback'。
DELIMITER $$
CREATE PROCEDURE ac_http_addresses(IN operation VARCHAR(12), INOUT manifest JSON)
SQL SECURITY INVOKER
main: BEGIN
    DECLARE i, changed, already, delta, pending INT DEFAULT 0;
    DECLARE pk, ver, current_ver, first_id, base_id, last_used BIGINT UNSIGNED;
    DECLARE kind VARCHAR(12);
    DECLARE before_url, after_url, before_logout, after_logout, actual_url, actual_logout TEXT;
    DECLARE item JSON;
    DECLARE stamp DATETIME(6);
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;

    IF operation='preview' THEN
        -- 只转换地址开头的协议。多个精确回调按原逗号边界处理。
        SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('kind',k,'id',CAST(pk_id AS CHAR),
            'version',v,'url',url_value,'logout',logout_value)), JSON_ARRAY()) INTO manifest
        FROM (
            SELECT 'avatar' k, u.id pk_id, u.row_version v, p.avatar_url url_value, NULL logout_value
            FROM ac_user u JOIN ac_user_profile p USING(user_id) WHERE p.avatar_url LIKE 'https://%'
            UNION ALL
            SELECT 'entry',id,row_version,entry_url,NULL FROM ac_system WHERE entry_url LIKE 'https://%'
            UNION ALL
            SELECT 'client',b.id,b.row_version,c.redirect_uris,c.post_logout_redirect_uris
            FROM ac_client_binding b JOIN oauth2_registered_client c USING(registered_client_id)
            WHERE CONCAT(',',c.redirect_uris) LIKE '%,https://%'
                OR CONCAT(',',c.post_logout_redirect_uris) LIKE '%,https://%'
        ) addresses;
        SELECT manifest AS reviewed_addresses;
        LEAVE main;
    END IF;
    IF operation IS NULL OR operation NOT IN ('apply','rollback')
        OR manifest IS NULL OR JSON_TYPE(manifest)<>'ARRAY' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='需要预检清单和明确的动作';
    END IF;
    SET delta=IF(operation='apply',0,1);
    START TRANSACTION;
    SET stamp=UTC_TIMESTAMP(6);
    WHILE i<JSON_LENGTH(manifest) DO
        SET item=JSON_EXTRACT(manifest,CONCAT('$[',i,']'));
        SET i=i+1, kind=item->>'$.kind', pk=item->>'$.id', ver=item->>'$.version';
        SET before_url=NULLIF(item->>'$.url','null'), before_logout=NULLIF(item->>'$.logout','null');
        SET after_url=SUBSTRING(REPLACE(CONCAT(',',before_url),',https://',',http://'),2);
        SET after_logout=SUBSTRING(REPLACE(CONCAT(',',before_logout),',https://',',http://'),2);
        IF kind IN ('avatar','entry') THEN
            SET after_url=CONCAT('http://',SUBSTRING(before_url,9));
        END IF;
        SET current_ver=NULL, actual_logout=NULL;
        IF kind='entry' THEN
            SELECT row_version,entry_url INTO current_ver,actual_url FROM ac_system WHERE id=pk FOR UPDATE;
        ELSEIF kind='client' THEN
            SELECT b.row_version,c.redirect_uris,c.post_logout_redirect_uris
                INTO current_ver,actual_url,actual_logout
            FROM ac_client_binding b JOIN oauth2_registered_client c USING(registered_client_id)
            WHERE b.id=pk FOR UPDATE;
        ELSEIF kind='avatar' THEN
            SELECT u.row_version,p.avatar_url INTO current_ver,actual_url
            FROM ac_user u JOIN ac_user_profile p USING(user_id) WHERE u.id=pk FOR UPDATE;
        ELSE
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='未知地址类型';
        END IF;
        IF current_ver IS NULL OR ver IS NULL OR ((before_url <=> after_url) AND (before_logout <=> after_logout)) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='清单缺少有效变更或记录不存在';
        END IF;
        IF current_ver=ver+delta+1 AND (BINARY actual_url <=> BINARY IF(delta=0,after_url,before_url))
            AND (BINARY actual_logout <=> BINARY IF(delta=0,after_logout,before_logout)) THEN
            SET already=already+1;
        ELSEIF current_ver=ver+delta AND (BINARY actual_url <=> BINARY IF(delta=0,before_url,after_url))
            AND (BINARY actual_logout <=> BINARY IF(delta=0,before_logout,after_logout)) THEN
            SET changed=changed+1;
            IF kind='entry' THEN
                UPDATE ac_system SET entry_url=IF(delta=0,after_url,before_url),
                    row_version=row_version+1,security_version=security_version+1,updated_at=stamp WHERE id=pk;
            ELSEIF kind='client' THEN
                UPDATE ac_client_binding b JOIN oauth2_registered_client c USING(registered_client_id)
                SET c.redirect_uris=IF(delta=0,after_url,before_url),
                    c.post_logout_redirect_uris=IF(delta=0,after_logout,before_logout),
                    b.row_version=b.row_version+1,b.security_version=b.security_version+1,b.updated_at=stamp
                WHERE b.id=pk;
            ELSE
                UPDATE ac_user u JOIN ac_user_profile p USING(user_id)
                SET p.avatar_url=IF(delta=0,after_url,before_url),p.updated_at=stamp,
                    u.row_version=u.row_version+1,u.updated_at=stamp WHERE u.id=pk;
            END IF;
        ELSE
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='地址或版本变化，整批回滚';
        END IF;
    END WHILE;
    IF changed>0 AND already>0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='清单含重复记录或部分已执行';
    END IF;
    IF delta=0 AND (EXISTS(SELECT 1 FROM ac_system WHERE entry_url LIKE 'https://%')
        OR EXISTS(SELECT 1 FROM ac_user_profile WHERE avatar_url LIKE 'https://%')
        OR EXISTS(SELECT 1 FROM oauth2_registered_client WHERE CONCAT(',',redirect_uris) LIKE '%,https://%'
            OR CONCAT(',',post_logout_redirect_uris) LIKE '%,https://%')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='仍有未核准的地址，停止切换';
    END IF;
    IF changed=0 THEN COMMIT; LEAVE main; END IF;

    -- 切换和回退均撤销旧凭据。按同库发号器预留清理行及一条审计事件。
    SELECT COUNT(*) INTO pending FROM ac_sso_session WHERE revoked_at IS NULL FOR UPDATE;
    SELECT last_id INTO last_used FROM id_sequence WHERE singleton=1 FOR UPDATE;
    SET base_id=CAST(DATE_FORMAT(UTC_TIMESTAMP(6),'%Y%m%d%H%i%s') AS UNSIGNED)*10000;
    SET first_id=GREATEST(base_id,last_used+1);
    IF first_id IS NULL OR first_id+pending>base_id+9999 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='本秒发号容量不足，先分批撤销会话或稍后重试';
    END IF;
    UPDATE id_sequence SET last_id=first_id+pending WHERE singleton=1;
    INSERT INTO ac_session_cleanup(id,sso_session_id,next_retry_at,created_at)
        SELECT first_id+ROW_NUMBER() OVER (ORDER BY id)-1,sso_session_id,stamp,stamp
        FROM ac_sso_session WHERE revoked_at IS NULL;
    UPDATE ac_sso_session SET revoked_at=stamp,row_version=row_version+1 WHERE revoked_at IS NULL;
    UPDATE oauth2_authorization SET code_consumed_at=stamp,updated_at=stamp WHERE code_consumed_at IS NULL;
    UPDATE ac_authorization_binding SET revoked_at=stamp,row_version=row_version+1 WHERE revoked_at IS NULL;
    UPDATE ac_token_fingerprint SET state='REVOKED',revoked_at=stamp WHERE state='ACTIVE';
    INSERT INTO ac_audit_event(id,event_id,occurred_at,actor_type,action,target_type,target_id,result,trace_id,safe_details)
        VALUES(first_id+pending,CAST(first_id+pending AS CHAR),stamp,'SYSTEM','SYSTEM_CHANGE','SYSTEM',
            'auth-center','SUCCESS',CONCAT('http-',first_id+pending),JSON_OBJECT('mode',operation));
    COMMIT;
END$$
DELIMITER ;
