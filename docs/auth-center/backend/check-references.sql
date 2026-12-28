-- 只读巡检，迁移前后各项应为 0。中心客户端及中心授权不要求 system_id。
SELECT 'ac_user_profile.user_id -> ac_user' AS relation_name, COUNT(*) AS missing_count
FROM ac_user_profile c LEFT JOIN ac_user p ON p.user_id = c.user_id
WHERE c.user_id IS NOT NULL AND p.user_id IS NULL
UNION ALL
SELECT 'ac_user_credential.user_id -> ac_user' AS relation_name, COUNT(*) AS missing_count
FROM ac_user_credential c LEFT JOIN ac_user p ON p.user_id = c.user_id
WHERE c.user_id IS NOT NULL AND p.user_id IS NULL
UNION ALL
SELECT 'ac_user_system_access.user_id -> ac_user' AS relation_name, COUNT(*) AS missing_count
FROM ac_user_system_access c LEFT JOIN ac_user p ON p.user_id = c.user_id
WHERE c.user_id IS NOT NULL AND p.user_id IS NULL
UNION ALL
SELECT 'ac_user_system_access.system_id -> ac_system' AS relation_name, COUNT(*) AS missing_count
FROM ac_user_system_access c LEFT JOIN ac_system p ON p.system_id = c.system_id
WHERE c.system_id IS NOT NULL AND p.system_id IS NULL
UNION ALL
SELECT 'ac_client_binding.system_id -> ac_system' AS relation_name, COUNT(*) AS missing_count
FROM ac_client_binding c LEFT JOIN ac_system p ON p.system_id = c.system_id
WHERE c.system_id IS NOT NULL AND p.system_id IS NULL
UNION ALL
SELECT 'ac_client_binding.registered_client_id -> oauth2_registered_client' AS relation_name, COUNT(*) AS missing_count
FROM ac_client_binding c LEFT JOIN oauth2_registered_client p ON p.registered_client_id = c.registered_client_id
WHERE c.registered_client_id IS NOT NULL AND p.registered_client_id IS NULL
UNION ALL
SELECT 'oauth2_registered_client.registered_client_id -> ac_client_binding' AS relation_name, COUNT(*) AS missing_count
FROM oauth2_registered_client c LEFT JOIN ac_client_binding p ON p.registered_client_id = c.registered_client_id
WHERE c.registered_client_id IS NOT NULL AND p.registered_client_id IS NULL
UNION ALL
SELECT 'ac_sso_session.user_id -> ac_user' AS relation_name, COUNT(*) AS missing_count
FROM ac_sso_session c LEFT JOIN ac_user p ON p.user_id = c.user_id
WHERE c.user_id IS NOT NULL AND p.user_id IS NULL
UNION ALL
SELECT 'ac_session_cleanup.sso_session_id -> ac_sso_session' AS relation_name, COUNT(*) AS missing_count
FROM ac_session_cleanup c LEFT JOIN ac_sso_session p ON p.sso_session_id = c.sso_session_id
WHERE c.sso_session_id IS NOT NULL AND p.sso_session_id IS NULL
UNION ALL
SELECT 'oauth2_authorization.registered_client_id -> oauth2_registered_client' AS relation_name, COUNT(*) AS missing_count
FROM oauth2_authorization c LEFT JOIN oauth2_registered_client p ON p.registered_client_id = c.registered_client_id
WHERE c.registered_client_id IS NOT NULL AND p.registered_client_id IS NULL
UNION ALL
SELECT 'oauth2_authorization.authorization_id -> ac_authorization_binding' AS relation_name, COUNT(*) AS missing_count
FROM oauth2_authorization c LEFT JOIN ac_authorization_binding p ON p.authorization_id = c.authorization_id
WHERE c.authorization_id IS NOT NULL AND p.authorization_id IS NULL
UNION ALL
SELECT 'ac_authorization_binding.authorization_id -> oauth2_authorization' AS relation_name, COUNT(*) AS missing_count
FROM ac_authorization_binding c LEFT JOIN oauth2_authorization p ON p.authorization_id = c.authorization_id
WHERE c.authorization_id IS NOT NULL AND p.authorization_id IS NULL
UNION ALL
SELECT 'ac_authorization_binding.sso_session_id -> ac_sso_session' AS relation_name, COUNT(*) AS missing_count
FROM ac_authorization_binding c LEFT JOIN ac_sso_session p ON p.sso_session_id = c.sso_session_id
WHERE c.sso_session_id IS NOT NULL AND p.sso_session_id IS NULL
UNION ALL
SELECT 'ac_authorization_binding.user_id -> ac_user' AS relation_name, COUNT(*) AS missing_count
FROM ac_authorization_binding c LEFT JOIN ac_user p ON p.user_id = c.user_id
WHERE c.user_id IS NOT NULL AND p.user_id IS NULL
UNION ALL
SELECT 'ac_authorization_binding.registered_client_id -> ac_client_binding' AS relation_name, COUNT(*) AS missing_count
FROM ac_authorization_binding c LEFT JOIN ac_client_binding p ON p.registered_client_id = c.registered_client_id
WHERE c.registered_client_id IS NOT NULL AND p.registered_client_id IS NULL
UNION ALL
SELECT 'ac_authorization_binding.system_id -> ac_system' AS relation_name, COUNT(*) AS missing_count
FROM ac_authorization_binding c LEFT JOIN ac_system p ON p.system_id = c.system_id
WHERE c.system_id IS NOT NULL AND p.system_id IS NULL
UNION ALL
SELECT 'ac_token_fingerprint.authorization_id -> ac_authorization_binding' AS relation_name, COUNT(*) AS missing_count
FROM ac_token_fingerprint c LEFT JOIN ac_authorization_binding p ON p.authorization_id = c.authorization_id
WHERE c.authorization_id IS NOT NULL AND p.authorization_id IS NULL;
