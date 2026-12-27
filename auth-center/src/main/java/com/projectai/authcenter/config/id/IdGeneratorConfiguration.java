package com.projectai.authcenter.config.id;

import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class IdGeneratorConfiguration {
    @Bean(destroyMethod = "close")
    IdSequenceStore idSequenceStore(DataSourceProperties settings) {
        return new IdSequenceStore(settings.determineUrl(), settings.determineUsername(), settings.determinePassword());
    }

    @Bean
    DateTimeIdGenerator dateTimeIdGenerator(IdSequenceStore store) {
        return new MySqlDateTimeIdGenerator(store);
    }
}
