package com.projectai.authcenter.modules.user;

import com.projectai.authcenter.config.id.DateTimeIdGenerator;
import com.projectai.authcenter.config.CenterProperties;
import java.net.URI;
import java.util.*;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.user.credential.Passwords;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.projectai.authcenter.config.Problem.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Accounts {
    private final DateTimeIdGenerator generator;
    public record Account(String id, String username, String displayName, String status, boolean isAdmin,
                          long version, String avatarUrl, String phone, String email,
                          @JsonIgnore long securityVersion) {
        public boolean active() { return status.equals("ACTIVE"); }
    }
    public record AdminAccount(String id, String username, String displayName, String status, boolean isAdmin,
                               long version, String avatarUrl, String phone, String email,
                               long grantedSystemCount, long activeSessionCount) {}
    public record UserSummary(long total, long active, long disabled, long activeSessions, long enabledSystems) {}
    public record Person(String id, String displayName) {}

    private final AccountMapper db;
    private final Passwords passwords;
    private final Set<String> avatars;

    Accounts(AccountMapper db, Passwords passwords, @Value("${AUTH_AVATAR_ORIGINS:}") String origins,
             DateTimeIdGenerator generator) {
        this.generator = generator;
        this.db = db;
        this.passwords = passwords;
        avatars = new HashSet<>(Arrays.asList(origins.split(",")));
    }

    public static String normalize(String login) {
        return login == null ? "" : login.strip().toLowerCase(Locale.ROOT);
    }

    public List<Person> active(List<String> ids) { return ids.isEmpty() ? List.of() : db.active(ids); }

    public Account lock(String id) {
        return Optional.ofNullable(db.lock(id)).orElseThrow(Problem::missing);
    }

    public Account get(String id) {
        return Optional.ofNullable(db.find(id)).orElseThrow(Problem::missing);
    }

    public AdminAccount adminView(String id) {
        return Optional.ofNullable(db.findAdminView(id)).orElseThrow(Problem::missing);
    }

    public List<AdminAccount> search(String q, String status, Boolean isAdmin, String after, int limit) {
        return db.search(q, status, isAdmin, after, limit);
    }

    public UserSummary summary() { return db.summary(); }

    public String generatePassword() { return passwords.generate(); }

    private String name(String raw) {
        require(raw != null && !raw.isBlank() && raw.strip().length() <= 100);
        return raw.strip();
    }

    /** 创建立即可用（ACTIVE）的普通员工账号并同事务写入资料与密码凭据。 */
    public Account create(String username, String displayName, String rawPassword) {
        require(username != null && username.strip().matches("[a-zA-Z0-9._-]{3,64}"));
        String validName = name(displayName);
        String hash = passwords.encode(rawPassword);
        long[] keys = generator.nextIds(3);
        String id = Long.toString(keys[0]);
        db.create(keys[0], id, normalize(username), false);
        db.profile(keys[1], id, validName);
        db.insertCredential(keys[2], id, hash);
        return lock(id);
    }

    public Account authenticate(String username, String raw) {
        String id = db.identify(normalize(username));
        Account user = id == null ? null : db.lock(id);
        if (!passwords.matches(raw, user != null && user.active() ? db.hash(id) : null)) {
            throw new Problem(401, "AUTHENTICATION_FAILED");
        }
        return user;
    }

    public Account edit(String id, long requested, JsonNode patch) {
        Account user = lock(id);
        version(user.version(), requested);
        require(patch.size() >= 2);
        patch.fieldNames().forEachRemaining(k -> require(Set.of("version", "displayName", "avatarUrl", "email", "phone").contains(k)));
        String display = name(field(patch, "displayName", user.displayName(), 100));
        String avatar = field(patch, "avatarUrl", user.avatarUrl(), 512);
        if (avatar != null) {
            URI url;
            try { url = URI.create(avatar); } catch (IllegalArgumentException ex) { throw new Problem(400, "INVALID_REQUEST"); }
            require(CenterProperties.isHttpUrl(url)
                    && avatars.contains("http://" + url.getRawAuthority()));
        }
        String email = field(patch, "email", user.email(), 254);
        require(email == null || email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"));
        db.edit(id, display, avatar, field(patch, "phone", user.phone(), 32), email);
        db.transition(id, user.status(), user.isAdmin(), 0);
        return lock(id);
    }

    private String field(JsonNode patch, String key, String old, int max) {
        if (!patch.has(key)) return old;
        if (patch.get(key).isNull()) return null;
        String value = patch.get(key).textValue();
        require(value != null && !value.isBlank() && value.length() <= max);
        return value;
    }

    /** 本人验证当前密码后修改密码。 */
    public void password(String id, String current, String nextPassword) {
        Account user = lock(id);
        if (!user.active() || !passwords.matches(current, db.hash(id))) throw new Problem(400, "PASSWORD_REJECTED");
        String hash = passwords.encode(nextPassword);
        if (db.updateCredential(id, hash) != 1) throw Problem.unavailable();
        db.transition(id, "ACTIVE", user.isAdmin(), 1);
    }

    /** 中心管理员直接为普通员工设置新密码。 */
    public Account setPassword(String id, long requested, String nextPassword) {
        Account user = lock(id);
        version(user.version(), requested);
        allowed(!user.isAdmin());
        String hash = passwords.encode(nextPassword);
        if (db.updateCredential(id, hash) != 1) throw Problem.unavailable();
        db.transition(id, user.status(), false, 1);
        return lock(id);
    }

    /** 停用（保留密码凭据）或恢复为 ACTIVE。 */
    public boolean status(String id, long requested, String status) {
        Account user = lock(id);
        version(user.version(), requested);
        allowed(!user.isAdmin());
        require("ACTIVE".equals(status) || "DISABLED".equals(status));
        if (status.equals(user.status())) return false;
        db.transition(id, status, false, 1);
        return true;
    }

    public Account operatorTarget(String login, String command) {
        require("grant".equals(command) || "remove".equals(command));
        db.lockAdminIds();
        String id = db.identify(normalize(login));
        if (id == null) throw Problem.missing();
        Account target = lock(id);
        state(target.active());
        boolean grant = "grant".equals(command);
        state(grant != target.isAdmin() && (grant || db.activeAdmins() > 1));
        db.transition(id, "ACTIVE", grant, 1);
        return lock(id);
    }
}
