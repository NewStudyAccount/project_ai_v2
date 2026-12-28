package com.projectai.authcenter.modules.user.credential;

import java.io.IOException;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.config.CenterProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public final class Passwords {
    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 128;
    private static final String VERSION = "argon2id-v1";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String[] CHAR_SETS = {
        "ABCDEFGHJKLMNPQRSTUVWXYZ",
        "abcdefghijkmnopqrstuvwxyz",
        "23456789",
        "@#$%&*_-"
    };
    private static final String ALL_CHARS = String.join("", CHAR_SETS);

    public static PasswordEncoder encoder() {
        return new DelegatingPasswordEncoder(VERSION,
                Map.of(VERSION, new Argon2PasswordEncoder(16, 32, 1, 65536, 3)));
    }

    private static final Set<String> DEFAULT_BLOCKED = List.of(
            "12345678", "123456789", "1234567890", "password", "qwerty123", "admin123", "admin1234", "abc12345")
            .stream()
            .map(raw -> HexFormat.of().formatHex(Fingerprints.digest(raw)))
            .collect(Collectors.toUnmodifiableSet());

    private final PasswordEncoder encoder = encoder();
    private final String dummy = encoder.encode(Fingerprints.secret());
    private final Set<String> blocked;

    public Passwords(@Value("${AUTH_PASSWORD_BLOCKLIST:}") String path) throws IOException {
        if (path.isBlank()) {
            blocked = DEFAULT_BLOCKED;
            return;
        }
        try (var lines = Files.lines(CenterProperties.runtimeFile(path))) {
            blocked = lines.map(String::strip).filter(line -> !line.isEmpty()).map(line -> {
                if (!line.matches("[0-9A-Fa-f]{64}")) throw new IllegalArgumentException("禁用密码清单格式错误");
                return line.toLowerCase(java.util.Locale.ROOT);
            }).collect(Collectors.toUnmodifiableSet());
        }
    }

    public String encode(String raw) {
        if (blocked.isEmpty()) throw Problem.unavailable();
        int length = raw == null ? 0 : raw.codePointCount(0, raw.length());
        if (length < MIN_LENGTH || length > MAX_LENGTH || raw.isBlank()
                || blocked.contains(HexFormat.of().formatHex(Fingerprints.digest(raw)))) {
            throw new Problem(400, "PASSWORD_REJECTED");
        }
        return encoder.encode(raw);
    }

    /** 生成满足统一密码策略（14 位含大小写、数字与符号且不在禁用清单）的随机强密码。 */
    public String generate() {
        if (blocked.isEmpty()) throw Problem.unavailable();
        for (int attempt = 0; attempt < 16; attempt++) {
            char[] buf = new char[14];
            for (int i = 0; i < CHAR_SETS.length; i++) {
                String set = CHAR_SETS[i];
                buf[i] = set.charAt(RANDOM.nextInt(set.length()));
            }
            for (int i = CHAR_SETS.length; i < buf.length; i++) {
                buf[i] = ALL_CHARS.charAt(RANDOM.nextInt(ALL_CHARS.length()));
            }
            for (int i = buf.length - 1; i > 0; i--) {
                int j = RANDOM.nextInt(i + 1);
                char tmp = buf[i];
                buf[i] = buf[j];
                buf[j] = tmp;
            }
            String candidate = new String(buf);
            if (!blocked.contains(HexFormat.of().formatHex(Fingerprints.digest(candidate)))) {
                return candidate;
            }
        }
        throw Problem.unavailable();
    }

    public boolean matches(String raw, String hash) {
        boolean plausible = raw != null && raw.length() <= 256;
        boolean matches = encoder.matches(plausible ? raw : "", hash == null ? dummy : hash);
        return plausible && hash != null && matches;
    }
}
