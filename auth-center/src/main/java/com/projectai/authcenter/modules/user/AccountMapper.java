package com.projectai.authcenter.modules.user;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
interface AccountMapper {
    String FIELDS = """
            SELECT u.user_id id, u.login_normalized username, p.display_name displayName, u.status,
              u.is_admin isAdmin, u.row_version version, p.avatar_url avatarUrl, p.phone, p.email,
              u.security_version securityVersion
            FROM ac_user u JOIN ac_user_profile p ON p.user_id=u.user_id
            """;

    String ADMIN_FIELDS = """
            SELECT u.user_id id, u.login_normalized username, p.display_name displayName, u.status,
              u.is_admin isAdmin, u.row_version version, p.avatar_url avatarUrl, p.phone, p.email,
              CASE WHEN u.status != 'ACTIVE' THEN 0
                   WHEN u.is_admin = 1 THEN (SELECT COUNT(*) FROM ac_system s WHERE s.status='ENABLED')
                   ELSE (SELECT COUNT(*) FROM ac_user_system_access a JOIN ac_system s ON s.system_id=a.system_id WHERE a.user_id=u.user_id AND a.granted=1 AND s.status='ENABLED') END grantedSystemCount,
              (SELECT COUNT(*) FROM ac_sso_session s WHERE s.user_id=u.user_id AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(6)) activeSessionCount
            FROM ac_user u JOIN ac_user_profile p ON p.user_id=u.user_id
            """;

    @Select("""
            <script>
            SELECT u.user_id id, p.display_name displayName FROM ac_user u JOIN ac_user_profile p USING(user_id)
            WHERE u.status='ACTIVE' AND u.user_id IN
            <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY u.user_id
            </script>
            """)
    List<Accounts.Person> active(@Param("ids") List<String> ids);

    @Select(FIELDS + " WHERE u.user_id=#{id} FOR UPDATE")
    Accounts.Account lock(String id);

    @Select(FIELDS + " WHERE u.user_id=#{id}")
    Accounts.Account find(String id);

    @Select(ADMIN_FIELDS + " WHERE u.user_id=#{id}")
    Accounts.AdminAccount findAdminView(String id);

    @Select("""
            <script>
            SELECT u.user_id id, u.login_normalized username, p.display_name displayName, u.status,
              u.is_admin isAdmin, u.row_version version, p.avatar_url avatarUrl, p.phone, p.email,
              CASE WHEN u.status != 'ACTIVE' THEN 0
                   WHEN u.is_admin = 1 THEN (SELECT COUNT(*) FROM ac_system s WHERE s.status='ENABLED')
                   ELSE (SELECT COUNT(*) FROM ac_user_system_access a JOIN ac_system s ON s.system_id=a.system_id WHERE a.user_id=u.user_id AND a.granted=1 AND s.status='ENABLED') END grantedSystemCount,
              (SELECT COUNT(*) FROM ac_sso_session s WHERE s.user_id=u.user_id AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(6)) activeSessionCount
            FROM ac_user u JOIN ac_user_profile p ON p.user_id=u.user_id
            WHERE u.user_id &gt; #{after}
            <if test="status != null"> AND u.status = #{status}</if>
            <if test="isAdmin != null"> AND u.is_admin = #{isAdmin}</if>
            <if test="q != null">
              AND (u.user_id LIKE CONCAT('%', #{q}, '%')
                   OR u.login_normalized LIKE CONCAT('%', LOWER(#{q}), '%')
                   OR LOWER(p.display_name) LIKE CONCAT('%', LOWER(#{q}), '%'))
            </if>
            ORDER BY u.user_id LIMIT #{limit}
            </script>
            """)
    List<Accounts.AdminAccount> search(@Param("q") String q, @Param("status") String status,
                                       @Param("isAdmin") Boolean isAdmin, @Param("after") String after,
                                       @Param("limit") int limit);

    @Select("""
            SELECT
              (SELECT COUNT(*) FROM ac_user) total,
              (SELECT COUNT(*) FROM ac_user WHERE status='ACTIVE') active,
              (SELECT COUNT(*) FROM ac_user WHERE status='DISABLED') disabled,
              (SELECT COUNT(*) FROM ac_sso_session WHERE revoked_at IS NULL AND expires_at>UTC_TIMESTAMP(6)) activeSessions,
              (SELECT COUNT(*) FROM ac_system WHERE status='ENABLED') enabledSystems
            """)
    Accounts.UserSummary summary();

    @Select("SELECT user_id FROM ac_user WHERE login_normalized=#{login}")
    String identify(String login);

    @Select("SELECT password_hash FROM ac_user_credential WHERE user_id=#{id}")
    String hash(String id);

    @Insert("""
            INSERT INTO ac_user(id,user_id,login_normalized,status,is_admin,created_at,updated_at)
            VALUES(#{rowId},#{userId},#{login},'ACTIVE',#{admin},UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
            """)
    void create(@Param("rowId") long rowId, @Param("userId") String userId,
                @Param("login") String login, @Param("admin") boolean admin);

    @Insert("""
            INSERT INTO ac_user_profile(id,user_id,display_name,created_at,updated_at)
            VALUES(#{rowId},#{userId},#{name},UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
            """)
    void profile(@Param("rowId") long rowId, @Param("userId") String userId, @Param("name") String name);

    @Update("""
            UPDATE ac_user_profile SET display_name=#{name},avatar_url=#{avatar},phone=#{phone},
              email=#{email},updated_at=UTC_TIMESTAMP(6) WHERE user_id=#{id}
            """)
    void edit(String id, String name, String avatar, String phone, String email);

    @Update("""
            UPDATE ac_user SET status=#{status},is_admin=#{admin},
              row_version=row_version+1,security_version=security_version+#{increment},updated_at=UTC_TIMESTAMP(6)
            WHERE user_id=#{id}
            """)
    void transition(String id, String status, boolean admin, int increment);

    @Insert("INSERT INTO ac_user_credential(id,user_id,password_hash,changed_at) VALUES(#{rowId},#{userId},#{hash},UTC_TIMESTAMP(6))")
    void insertCredential(@Param("rowId") long rowId, @Param("userId") String userId, @Param("hash") String hash);

    @Update("UPDATE ac_user_credential SET password_hash=#{hash},changed_at=UTC_TIMESTAMP(6) WHERE user_id=#{id}")
    int updateCredential(@Param("id") String id, @Param("hash") String hash);

    @Select("SELECT user_id FROM ac_user WHERE is_admin=1 ORDER BY user_id FOR UPDATE")
    List<String> lockAdminIds();

    @Select("SELECT COUNT(*) FROM ac_user WHERE is_admin=1 AND status='ACTIVE'")
    long activeAdmins();
}
