package com.projectai.scaffoldapp.common.mybatis.id;

import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class IdGeneratorConfiguration {
    @Bean(destroyMethod = "close")
    IdSequenceStore idSequenceStore(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password:}") String password) {
        return new IdSequenceStore(url, username, password);
    }

    @Bean
    DateTimeIdGenerator dateTimeIdGenerator(IdSequenceStore store) {
        return new MySqlDateTimeIdGenerator(store);
    }
}
