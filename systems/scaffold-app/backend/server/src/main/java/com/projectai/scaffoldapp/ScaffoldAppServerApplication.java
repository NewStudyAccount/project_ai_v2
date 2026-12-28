package com.projectai.scaffoldapp;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.projectai.scaffoldapp.module.*.dal")
public class ScaffoldAppServerApplication {
    public static void main(String[] args) {
        SpringApplication.run(ScaffoldAppServerApplication.class, args);
    }
}
