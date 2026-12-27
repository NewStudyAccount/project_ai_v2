package com.projectai.scaffoldapp.platform.persistence;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.*;

@Configuration
public class DatabaseConfig {
    @Bean MybatisPlusInterceptor pagination() {
        var interceptor = new MybatisPlusInterceptor();
        var page = new PaginationInnerInterceptor(DbType.MYSQL);
        page.setMaxLimit(100L);
        interceptor.addInnerInterceptor(page);
        return interceptor;
    }

    @Bean Jackson2ObjectMapperBuilderCustomizer strictStringIdentifiers() {
        return builder -> builder.postConfigurer(mapper -> mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
