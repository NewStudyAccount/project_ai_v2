package com.projectai.scaffoldapp;

import com.projectai.scaffoldapp.common.security.Center;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;

@SpringBootApplication
@MapperScan("com.projectai.scaffoldapp.module.*.dal")
public class ScaffoldAppServerApplication {
    private static final String CLIENT = "app.introspection-client";
    private static final String SECRET = "app.introspection-secret";
    // 当前 Spring Cloud Alibaba 的 ConfigData 加载器使用 group@dataId 命名配置源。
    private static final String NACOS_SOURCE = "SCAFFOLD_APP_GROUP@scaffold-app-server.yaml";
    private final ConfigurableEnvironment environment;

    public ScaffoldAppServerApplication(ConfigurableEnvironment environment) {
        this.environment = environment;
    }

    public static void main(String[] args) {
        SpringApplication.run(ScaffoldAppServerApplication.class, args);
    }

    @Bean
    public Center center() {
        var center = new Center(environment.getRequiredProperty("app.issuer"),
                environment.getRequiredProperty("app.directory", Boolean.class));
        loadCredentials(center, true);
        return center;
    }

    @EventListener(EnvironmentChangeEvent.class)
    public void refreshCredentials() {
        loadCredentials(center(), false);
    }

    private synchronized void loadCredentials(Center center, boolean startup) {
        PropertySource<?> local = null;
        for (var source : environment.getPropertySources()) {
            String name = source.getName();
            boolean remote = name.equals(NACOS_SOURCE) || name.startsWith(NACOS_SOURCE + " (document #");
            if (!remote && !(startup && local == null && source instanceof OriginTrackedMapPropertySource)) continue;
            if (!source.containsProperty(CLIENT) && !source.containsProperty(SECRET)) continue;
            // 任一项由远端提供时，禁止用本地配置补齐另一项。
            if (remote) {
                applyCredentials(center, source, NACOS_SOURCE);
                return;
            }
            local = source;
        }
        applyCredentials(center, local, startup ? "local" : NACOS_SOURCE);
    }

    private void applyCredentials(Center center, PropertySource<?> source, String name) {
        Object client = source == null ? null : source.getProperty(CLIENT);
        Object secret = source == null ? null : source.getProperty(SECRET);
        String instance = environment.getProperty("spring.cloud.nacos.discovery.ip") + ":" + environment.getProperty("server.port");
        center.updateCredentials(client instanceof String id ? id : null,
                secret instanceof String value ? value : null, name + "@" + instance);
    }
}
