package com.projectai.authcenter.modules.user.credential;

import java.nio.file.Files;
import java.util.HexFormat;
import java.util.List;

import com.projectai.authcenter.config.Fingerprints;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordsTest {
    @Test
    void enforcesUnifiedEightToOneTwentyEightPolicyAndGeneratesStrongPasswords() throws Exception {
        String blocked = "Blocked@2026";
        var file = Files.createTempFile("ac-block-", ".txt");
        file.toFile().deleteOnExit();
        Files.writeString(file, HexFormat.of().formatHex(Fingerprints.digest(blocked)));
        var passwords = new Passwords(file.toString());

        // 7 码点、129 码点、全空白、禁用清单均拒绝
        for (String bad : List.of("a".repeat(7), "a".repeat(129), " ".repeat(12), blocked)) {
            assertThatThrownBy(() -> passwords.encode(bad)).hasMessage("PASSWORD_REJECTED");
        }
        // 8 码点（含非 BMP 字符）与 128 码点均接受
        String eightAscii = "Abcd1234";
        String eightEmoji = "\uD83D\uDE80".repeat(8); // 8 个码点（16 个 char）
        String maxLen = " 密".repeat(64); // 128 个码点
        for (String ok : List.of(eightAscii, eightEmoji, maxLen)) {
            String hash = passwords.encode(ok);
            assertThat(hash).startsWith("{argon2id-v1}$argon2id$");
            assertThat(passwords.matches(ok, hash)).isTrue();
        }
        // 随机生成的强密码必须通过统一策略校验
        String generated = passwords.generate();
        assertThat(generated.codePointCount(0, generated.length())).isEqualTo(14);
        assertThat(passwords.matches(generated, passwords.encode(generated))).isTrue();
    }
}
