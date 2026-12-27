package com.projectai.authcenter;

import com.projectai.authcenter.application.Operations;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
@EnableScheduling
public class AuthCenterApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].startsWith("ops:")) {
            if (args.length != 1 || !Operations.supports(args[0].substring(4)))
                throw new IllegalArgumentException("不支持的运维命令");
            try (var app=SpringApplication.run(AuthCenterApplication.class,"--server.port=-1")) {
                app.getBean(com.projectai.authcenter.application.OperatorCommand.class)
                        .run(args[0].substring(4),System.console());
            }
        } else {
            SpringApplication.run(AuthCenterApplication.class, args);
        }
    }
}
