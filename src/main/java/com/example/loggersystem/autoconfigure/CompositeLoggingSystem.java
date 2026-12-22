package com.example.loggersystem.autoconfigure;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.boot.actuate.endpoint.InvalidEndpointRequestException;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;

/**
 * Composite: several logging systems that look like one, because Actuator talks to exactly one.
 * In practice: ours, and Spring Boot's own (Logback, for Spring's internal logs), so
 * {@code /actuator/loggers} can see and change both.
 *
 * <ul>
 * <li>A level change goes to every system: the same name means the same thing everywhere.</li>
 * <li>All or nothing: a level is offered, and accepted, only if every system can apply it.</li>
 * <li>A name known to several systems is listed once; the first system's view wins.</li>
 * </ul>
 *
 * <p>This class exists only to sit behind the endpoint (it is package-private), so it rejects a bad
 * request in the endpoint's own terms: {@link InvalidEndpointRequestException} becomes 400 Bad Request.
 * A plain IllegalArgumentException would become 500, which says "the server is broken" and logs a
 * stack trace at ERROR for what is only a caller's mistake.
 */
final class CompositeLoggingSystem extends LoggingSystem {
	private static final Comparator<String> ROOT_FIRST = Comparator
			.comparing((String name) -> !ROOT_LOGGER_NAME.equals(name))
			.thenComparing(Comparator.naturalOrder());

	private final List<LoggingSystem> systems;

	CompositeLoggingSystem(List<LoggingSystem> systems) {
		this.systems = List.copyOf(systems);
		if (this.systems.isEmpty()) {
			throw new IllegalArgumentException("A composite needs at least one logging system");
		}
	}

	@Override
	public void beforeInitialize() {
		// Never initialized: Spring Boot initializes its own system directly, not this view of it.
	}

	@Override
	public Set<LogLevel> getSupportedLogLevels() {
		Set<LogLevel> supported = EnumSet.allOf(LogLevel.class);
		systems.forEach(system -> supported.retainAll(system.getSupportedLogLevels()));
		return supported;
	}

	@Override
	public void setLogLevel(String loggerName, LogLevel level) {
		// Check first, change second: a request one system would refuse must not leave the others changed.
		if (level == null && (loggerName == null || ROOT_LOGGER_NAME.equals(loggerName))) {
			throw badRequest("The root level can be changed, but not removed");
		}
		if (level != null && !getSupportedLogLevels().contains(level)) {
			throw badRequest("Level " + level + " is not supported here; use one of " + getSupportedLogLevels());
		}
		systems.forEach(system -> system.setLogLevel(loggerName, level));
	}

	private static InvalidEndpointRequestException badRequest(String reason) {
		return new InvalidEndpointRequestException(reason, reason);
	}

	@Override
	public List<LoggerConfiguration> getLoggerConfigurations() {
		Map<String, LoggerConfiguration> byName = new LinkedHashMap<>();
		for (LoggingSystem system : systems) {
			system.getLoggerConfigurations().forEach(configuration -> byName.putIfAbsent(configuration.getName(), configuration));
		}
		List<LoggerConfiguration> configurations = new ArrayList<>(byName.values());
		configurations.sort(Comparator.comparing(LoggerConfiguration::getName, ROOT_FIRST));
		return configurations;
	}

	@Override
	public LoggerConfiguration getLoggerConfiguration(String loggerName) {
		return systems.stream()
				.map(system -> system.getLoggerConfiguration(loggerName))
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null);
	}
}
