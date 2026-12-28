-- 仅在 scaffold-app 专属库、维护窗口执行。安装过程不会修改成员。
-- 先 CALL scaffold_http_members('preview', @members)，保存并核准清单。
-- 同一连接 CALL scaffold_http_members('apply', @members) 或用原清单执行 'rollback'。
DELIMITER $$
CREATE PROCEDURE scaffold_http_members(IN operation VARCHAR(12), INOUT manifest JSON)
SQL SECURITY INVOKER
main: BEGIN
    DECLARE old_issuer VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT 'https://localhost:8443';
    DECLARE new_issuer VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT 'http://localhost:8443';
    DECLARE source_issuer, target_issuer VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
    DECLARE expected, matched, offset_version BIGINT UNSIGNED;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;

    IF operation = 'preview' THEN
        SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('id',CAST(id AS CHAR),'version',row_version,
            'subject',subject)), JSON_ARRAY()) INTO manifest FROM sys_member WHERE issuer=old_issuer;
        SELECT manifest AS reviewed_members;
    ELSEIF operation NOT IN ('apply','rollback') OR operation IS NULL
        OR manifest IS NULL OR JSON_TYPE(manifest)<>'ARRAY' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='需要预检清单和明确的动作';
    END IF;

    IF EXISTS (SELECT 1 FROM sys_member a JOIN sys_member b ON a.subject=b.subject
               WHERE a.issuer=old_issuer AND b.issuer=new_issuer) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='同一主体已在两个发行方建档，停止切换';
    END IF;
    IF operation='preview' THEN LEAVE main; END IF;
    SET source_issuer=IF(operation='apply',old_issuer,new_issuer);
    SET target_issuer=IF(operation='apply',new_issuer,old_issuer);
    SET offset_version=IF(operation='apply',0,1);
    SET expected=JSON_LENGTH(manifest);

    START TRANSACTION;
    SELECT COUNT(*) INTO matched FROM sys_member WHERE issuer=old_issuer FOR UPDATE;
    IF matched=0 AND operation='apply' AND expected=0 THEN COMMIT; LEAVE main; END IF;
    -- 只依据原清单判断重跑，不能把新建的 HTTP 成员带回旧发行方。
    IF (operation='apply' AND matched=0) OR (operation='rollback' AND matched=expected) THEN
        SELECT COUNT(DISTINCT m.id) INTO matched
        FROM sys_member m JOIN JSON_TABLE(manifest,'$[*]' COLUMNS(
            id BIGINT UNSIGNED PATH '$.id', ver BIGINT UNSIGNED PATH '$.version',
            sub VARCHAR(255) PATH '$.subject')) p ON p.id=m.id
        WHERE m.issuer=target_issuer AND BINARY m.subject=BINARY p.sub
            AND m.row_version=p.ver+offset_version+1;
        IF matched=expected THEN COMMIT; LEAVE main; END IF;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='目标成员或版本与清单不符';
    END IF;
    IF matched<>IF(operation='apply',expected,0) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='原发行方成员数量变化，请重新核对';
    END IF;
    UPDATE sys_member m JOIN JSON_TABLE(manifest,'$[*]' COLUMNS(
        id BIGINT UNSIGNED PATH '$.id', ver BIGINT UNSIGNED PATH '$.version',
        sub VARCHAR(255) PATH '$.subject')) p ON p.id=m.id
    SET m.issuer=target_issuer, m.row_version=m.row_version+1, m.updated_at=UTC_TIMESTAMP(6)
    WHERE m.issuer=source_issuer AND BINARY m.subject=BINARY p.sub AND m.row_version=p.ver+offset_version;
    IF ROW_COUNT()<>expected THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='身份或版本冲突，整批回滚';
    END IF;
    COMMIT;
END$$
DELIMITER ;
