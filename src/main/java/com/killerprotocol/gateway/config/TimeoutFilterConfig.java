package com.killerprotocol.gateway.config;

import com.killerprotocol.gateway.filter.TimeoutFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@Configuration
@EnableConfigurationProperties(ResilienciaProperties.class)
public class TimeoutFilterConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 20)
    public TimeoutFilter timeoutFilter(ResilienciaProperties propiedades) {
        return new TimeoutFilter(propiedades);
    }
}