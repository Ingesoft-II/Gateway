package com.killerprotocol.gateway.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gateway.resiliencia")
public record ResilienciaProperties(
        Duration timeout,
        int slidingWindowSize,
        int minimumNumberOfCalls,
        float failureRateThreshold,
        Duration waitDurationInOpenState,
        int permittedNumberOfCallsInHalfOpenState) {

    public ResilienciaProperties {
        timeout = timeout == null ? Duration.ofSeconds(5) : timeout;
        slidingWindowSize = slidingWindowSize <= 0 ? 100 : slidingWindowSize;
        minimumNumberOfCalls = minimumNumberOfCalls <= 0 ? 100 : minimumNumberOfCalls;
        failureRateThreshold = failureRateThreshold <= 0 ? 50 : failureRateThreshold;
        waitDurationInOpenState = waitDurationInOpenState == null
                ? Duration.ofSeconds(60) : waitDurationInOpenState;
        permittedNumberOfCallsInHalfOpenState = permittedNumberOfCallsInHalfOpenState <= 0
                ? 10 : permittedNumberOfCallsInHalfOpenState;
    }
}