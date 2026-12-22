package com.example.loggersystem.autoconfigure;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint;
import org.springframework.boot.actuate.autoconfigure.logging.LoggersEndpointAutoConfiguration;
import org.springframework.boot.actuate.logging.LoggersEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.logging.LoggerGroups;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.annotation.Bean;

import com.example.loggersystem.LoggerManager;

/**
 * Lets Actuator's {@code /actuator/loggers} show and change our levels at runtime (FR-12, FR-14),
 * next to Spring Boot's own loggers.
 *
 * <p>Runs before Spring Boot's own endpoint configuration, which backs off when a LoggersEndpoint
 * already exists: so there is one endpoint, not two. Only active when Actuator is on the classpath
 * and the endpoint is exposed on purpose ({@code management.endpoints.web.exposure.include}).
 */
@AutoConfiguration(after = LoggerSystemAutoConfiguration.class, before = LoggersEndpointAutoConfiguration.class)
@ConditionalOnClass(LoggersEndpoint.class)
public class LoggerSystemActuatorAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	@ConditionalOnBean(LoggerManager.class)
	@ConditionalOnAvailableEndpoint(LoggersEndpoint.class)
	public LoggersEndpoint loggersEndpoint(LoggerManager manager, ObjectProvider<LoggingSystem> springLoggingSystem,
			ObjectProvider<LoggerGroups> loggerGroups) {
		List<LoggingSystem> systems = new ArrayList<>();
		systems.add(new LoggerManagerLoggingSystem(manager));
		LoggingSystem spring = springLoggingSystem.getIfAvailable();
		// With logging.system=none, Spring's system supports no levels; keeping it would veto every change.
		if (spring != null && !spring.getSupportedLogLevels().isEmpty()) {
			systems.add(spring);
		}
		return new LoggersEndpoint(new CompositeLoggingSystem(systems), loggerGroups.getIfAvailable(LoggerGroups::new));
	}
}
