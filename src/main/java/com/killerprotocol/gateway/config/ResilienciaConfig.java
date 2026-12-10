package com.killerprotocol.gateway.config;

import java.time.Duration;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4jBulkheadProvider;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigurationProperties;
import org.springframework.cloud.client.circuitbreaker.ReactiveCircuitBreakerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ResilienciaConfig {

    @Bean
    @ConditionalOnMissingBean(ReactiveCircuitBreakerFactory.class)
    public ReactiveResilience4JCircuitBreakerFactory reactiveResilience4JCircuitBreakerFactory(
            ResilienciaProperties propiedades,
            ReactiveResilience4jBulkheadProvider bulkheadProvider,
            Resilience4JConfigurationProperties configuracion) {

        io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry circuitBreakerRegistry =
                io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.of(
                        CircuitBreakerConfig.custom()
                                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                                .slidingWindowSize(propiedades.slidingWindowSize())
                                .minimumNumberOfCalls(propiedades.minimumNumberOfCalls())
                                .failureRateThreshold(propiedades.failureRateThreshold())
                                .waitDurationInOpenState(propiedades.waitDurationInOpenState())
                                .permittedNumberOfCallsInHalfOpenState(
                                        propiedades.permittedNumberOfCallsInHalfOpenState())
                                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                                .build());

        io.github.resilience4j.timelimiter.TimeLimiterRegistry timeLimiterRegistry =
                io.github.resilience4j.timelimiter.TimeLimiterRegistry.of(
                        TimeLimiterConfig.custom()
                                .timeoutDuration(propiedades.timeout())
                                .build());
        configuracion.setDisableTimeLimiter(true);

        return new ReactiveResilience4JCircuitBreakerFactory(
                circuitBreakerRegistry,
                timeLimiterRegistry,
                bulkheadProvider,
                configuracion);
    }
}