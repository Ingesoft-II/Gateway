package com.killerprotocol.gateway.config;

import com.killerprotocol.gateway.filter.CubetasTokens;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimitFilterConfig {

    @Bean
    public CubetasTokens cubetasTokens(RateLimitProperties propiedades) {
        return new CubetasTokens(propiedades);
    }
}
