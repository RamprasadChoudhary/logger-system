package com.example.loggersystem.autoconfigure;

import java.time.InstantSource;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;

/**
 * Adds the logging system to /actuator/health (FR-14, FR-15). A separate auto-configuration that runs
 * after ours, so "do our sinks exist?" can be answered: when the app built its own LoggerManager,
 * there are no sinks of ours to watch, and no indicator.
 *
 * <p>Turned off like Spring Boot's own indicators: {@code management.health.loggersystem.enabled=false}.
 * Not part of the liveness or readiness groups: a restart does not empty a full disk, and taking every
 * pod out of service because logging fails would turn a logging problem into an outage.
 */
@AutoConfiguration(after = LoggerSystemAutoConfiguration.class)
@ConditionalOnClass(HealthIndicator.class)
public class LoggerSystemHealthAutoConfiguration {

	@Bean
	@ConditionalOnBean(LoggerSystemSinks.class)
	@ConditionalOnEnabledHealthIndicator("loggersystem")
	LoggerSystemHealthIndicator loggerSystemHealthIndicator(LoggerSystemSinks sinks, LoggerSystemProperties properties) {
		return new LoggerSystemHealthIndicator(sinks.errorHandler(), properties.health().failureWindow(),
				InstantSource.system());
	}
}
