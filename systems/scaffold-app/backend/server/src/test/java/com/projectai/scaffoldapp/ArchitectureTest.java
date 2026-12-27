package com.projectai.scaffoldapp;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ArchitectureTest {
    @Test void checkClassReferencesAndTables() throws Exception {
        var base = Path.of("target/classes/com/projectai/scaffoldapp");
        try (var files=Files.walk(base)) {
            for (var file:files.filter(p -> p.toString().endsWith(".class")).toList()) {
                String path=base.relativize(file).toString().replace('\\','/');
                String bytes=Files.readString(file,StandardCharsets.ISO_8859_1);
                assertThat(bytes).as(path + " 不得使用默认 IdWorker").doesNotContain("com/baomidou/mybatisplus/core/toolkit/IdWorker");
                var refs=Pattern.compile("com/projectai/scaffoldapp/modules/([a-z0-9]+)/([a-z0-9]+)/").matcher(bytes);
                while (refs.find()) {
                    if (path.startsWith("platform/")) fail(path+" -> "+refs.group());
                    if (path.startsWith("modules/") && !path.startsWith("modules/"+refs.group(1)+"/"))
                        assertThat(refs.group(2)).as(path).isEqualTo("facade");
                }
                if (path.startsWith("modules/")) assertThat(bytes).as(path).doesNotContain("id_sequence");
                if (path.startsWith("modules/rbac/")) assertThat(bytes).doesNotContain("sys_audit");
                if (path.startsWith("modules/audit/")) assertThat(bytes).doesNotContain("sys_member","sys_role","sys_menu","sys_policy","sys_permission");
            }
        }
    }
}
