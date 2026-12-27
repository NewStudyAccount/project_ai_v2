package com.projectai.authcenter.application;

import java.io.Console;
import java.util.Arrays;

import com.projectai.authcenter.config.Problem;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class OperatorCommand {
    private final Environment env;
    private final Operations operations;

    public OperatorCommand(Environment env, Operations operations) {
        this.env = env;
        this.operations = operations;
    }

    public void run(String command, Console console) {
        if (console == null) throw new IllegalStateException("运维命令需要独立交互终端");
        String operator = verify(console, "AUTH_OPERATOR");
        Problem.allowed(!env.getRequiredProperty("AUTH_OPERATOR_HASH")
                .equals(env.getRequiredProperty("AUTH_REVIEWER_HASH")));
        String reviewer = verify(console, "AUTH_REVIEWER");
        String ticket = console.readLine("核验单号 ");
        String login = console.readLine(command.equals("center") ? "中心 SPA 标识 " : "目标登录名 ");
        operations.execute(command, login, operator, reviewer, ticket);
        console.printf("运维操作已提交%n");
    }

    private String verify(Console console, String name) {
        String identity = env.getRequiredProperty(name + "_ID");
        String hash = env.getRequiredProperty(name + "_HASH");
        char[] proof = console.readPassword("核验 %s ", identity);
        try {
            Problem.allowed(Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().matches(java.nio.CharBuffer.wrap(proof), hash));
            return identity;
        } finally { Arrays.fill(proof, '\0'); }
    }
}
