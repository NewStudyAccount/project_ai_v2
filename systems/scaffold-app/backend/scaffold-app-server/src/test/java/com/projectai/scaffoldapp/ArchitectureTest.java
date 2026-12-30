package com.projectai.scaffoldapp;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathNodes;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ArchitectureTest {
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final String MODULE_PREFIX = "scaffold-app-";
    private static final String PREFIX = "com/projectai/scaffoldapp/";
    private static final String NACOS = "spring-cloud-starter-alibaba-nacos-";
    // 逐项核对直接依赖。矩阵按拓扑顺序排列，聚合 POM 不得向子模块注入依赖。
    private static final Map<String, Set<String>> DEPENDENCIES = Map.ofEntries(
            Map.entry("common-core", Set.of()),
            Map.entry("common-web", Set.of("common-core", "spring-boot-starter-web", "spring-boot-starter-validation")),
            Map.entry("common-security", Set.of("common-core", "common-web", "spring-boot-starter-security",
                    "spring-boot-starter-oauth2-resource-server")),
            Map.entry("common-mybatis", Set.of("common-core", "common-web", "mybatis-plus-spring-boot3-starter",
                    "mybatis-plus-jsqlparser", "mysql-connector-j")),
            Map.entry("module-system-api", Set.of("common-core")),
            Map.entry("module-audit-api", Set.of("common-core")),
            Map.entry("module-system-biz", Set.of("module-system-api", "module-audit-api", "common-core",
                    "common-web", "common-mybatis", "common-security")),
            Map.entry("module-audit-biz", Set.of("module-audit-api", "module-system-api", "common-core",
                    "common-web", "common-mybatis")),
            Map.entry("common-oss", Set.of("s3", "apache5-client")),
            Map.entry("module-oss-api", Set.of("common-core")),
            Map.entry("module-oss-biz", Set.of("module-oss-api", "module-system-api", "module-audit-api",
                    "common-core", "common-web", "common-mybatis", "common-oss")),
            Map.entry("gateway", Set.of(NACOS + "discovery", NACOS + "config", "spring-cloud-starter-gateway-server-webflux",
                    "spring-cloud-starter-loadbalancer", "spring-boot-starter-data-redis-reactive")),
            Map.entry("server", Set.of(NACOS + "discovery", NACOS + "config", "module-system-biz", "module-audit-biz", "module-oss-biz")));

    private final Map<String, Path> modules = new HashMap<>();
    private final Set<Path> reactorPoms = new HashSet<>();

    @org.junit.jupiter.api.BeforeEach
    void loadReactor() throws Exception {
        inspectPom(ROOT);
    }

    @Test void reactorMatchesDependencyMatrix() throws Exception {
        assertThat(modules.keySet()).containsExactlyInAnyOrderElementsOf(DEPENDENCIES.keySet());
        try (var paths = Files.walk(ROOT)) {
            var poms = paths.filter(p -> p.endsWith("pom.xml"))
                    .filter(p -> !ROOT.relativize(p).toString().contains("target" + java.io.File.separator)).toList();
            assertThat(poms).containsExactlyInAnyOrderElementsOf(reactorPoms);
        }
    }

    private void inspectPom(Path dir) throws Exception {
        assertThat(reactorPoms.add(dir.resolve("pom.xml"))).as("重复或循环聚合 %s", dir).isTrue();
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var pom = factory.newDocumentBuilder().parse(dir.resolve("pom.xml").toFile());
        var xpath = XPathFactory.newInstance().newXPath();
        var children = xpath.evaluateExpression("/project/modules/module", pom, XPathNodes.class);
        var directory = dir.getFileName().toString();
        if (!dir.equals(ROOT)) {
            assertThat(directory).startsWith(MODULE_PREFIX).isEqualTo(xpath.evaluate("/project/artifactId", pom));
        }
        var direct = new HashSet<String>();
        for (var dep : xpath.evaluateExpression("/project/dependencies/dependency", pom, XPathNodes.class)) {
            String artifact = xpath.evaluate("artifactId", dep);
            if ("test".equals(xpath.evaluate("scope", dep))) {
                assertThat(artifact).isIn("spring-boot-starter-test", "spring-security-test", "junit-jupiter");
            } else if ("com.projectai".equals(xpath.evaluate("groupId", dep))) {
                assertThat(artifact).startsWith(MODULE_PREFIX);
                direct.add(artifact.substring(MODULE_PREFIX.length()));
            } else {
                direct.add(artifact);
            }
        }
        if (children.size() > 0) {
            assertThat(direct).as(directory).isEmpty();
            for (var child : children) inspectPom(dir.resolve(child.getTextContent()).normalize());
        } else {
            var name = directory.substring(MODULE_PREFIX.length());
            assertThat(modules.put(name, dir)).as(name).isNull();
            assertThat(direct).as(name).isEqualTo(DEPENDENCIES.get(name));
        }
    }

    @Test void serverOnlyBootstrapsApplication() throws Exception {
        try (var main = Files.walk(Path.of("src/main"))) {
            assertThat(main.filter(Files::isRegularFile)).containsExactlyInAnyOrder(
                    Path.of("src/main/java/" + PREFIX + "ScaffoldAppServerApplication.java"),
                    Path.of("src/main/resources/application.yaml"));
        }
        try (var output = Files.walk(Path.of("target/classes"))) {
            assertThat(output.filter(p -> p.toString().endsWith(".class")))
                    .containsExactly(Path.of("target/classes/" + PREFIX + "ScaffoldAppServerApplication.class"));
        }
    }

    private static final Pattern TABLE = Pattern.compile("sys_[a-z_]+|oss_(?:storage|file_reference|file)\\b|id_sequence", Pattern.CASE_INSENSITIVE);
    private static final Map<String, Set<String>> TABLES = Map.of(
            "common-mybatis", Set.of("id_sequence"),
            "module-oss-biz", Set.of("oss_storage", "oss_file", "oss_file_reference"),
            "module-system-biz", Set.of("sys_member", "sys_role", "sys_menu", "sys_policy",
                    "sys_permission", "sys_member_role", "sys_role_rule",
                    "sys_dict_type", "sys_dict_item", "sys_dict_binding"),
            "module-audit-biz", Set.of("sys_audit"));

    @Test void bytecodeRespectsOwnership() throws Exception {
        for (var module : modules.entrySet()) {
            var name = module.getKey();
            var classes = module.getValue().resolve("target/classes");
            try (var files = Files.walk(classes)) {
                var compiled = files.filter(p -> p.toString().endsWith(".class")).toList();
                assertThat(compiled).as(name).isNotEmpty();
                for (var file : compiled) {
                    String bytes = Files.readString(file, StandardCharsets.ISO_8859_1);
                    assertThat(bytes).as(file.toString()).doesNotContain("com/baomidou/mybatisplus/core/toolkit/IdWorker");
                    var matcher = TABLE.matcher(bytes);
                    while (matcher.find()) {
                        assertThat(TABLES.getOrDefault(name, Set.of())).as(file.toString())
                                .contains(matcher.group().toLowerCase(Locale.ROOT));
                    }
                    checkPackages(name, file, bytes);
                }
            }
        }
    }

    private void checkPackages(String name, Path file, String bytes) {
        var references = assertThat(bytes).as(file.toString());
        if (name.endsWith("-api") || name.equals("common-core")) {
            references.doesNotContain("org/springframework/", "jakarta/servlet/", "org/apache/ibatis/",
                    "com/baomidou/", "java/sql/", "javax/sql/");
        }
        if (name.startsWith("common-") || name.equals("gateway")) {
            references.doesNotContain(PREFIX + "module/", PREFIX + "ScaffoldAppServerApplication");
        }
        if (name.equals("common-web")) {
            references.doesNotContain("org/springframework/security/", "org/springframework/jdbc/",
                    "org/apache/ibatis/", "com/baomidou/", PREFIX + "common/security/", PREFIX + "common/mybatis/");
        }
        if (name.equals("gateway")) {
            references.doesNotContain(PREFIX + "common/", "jakarta/servlet/", "org/springframework/web/servlet/",
                    "org/springframework/jdbc/", "java/sql/", "javax/sql/", "com/mysql/");
        }
        for (String domain : List.of("system", "audit", "oss")) {
            if (name.endsWith("-api") && !name.equals("module-" + domain + "-api")) {
                references.doesNotContain(PREFIX + "module/" + domain + "/");
            }
            if (!name.equals("module-" + domain + "-biz")) {
                String base = PREFIX + "module/" + domain + "/";
                references.doesNotContain(base + "controller/", base + "service/", base + "dal/");
            }
        }
    }
}
