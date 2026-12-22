package com.example.loggersystem.autoconfigure;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;

import com.example.loggersystem.LoggerManager;

/**
 * Adapter: makes our {@link LoggerManager} look like Spring Boot's {@link LoggingSystem}, the type
 * Actuator's {@code /actuator/loggers} endpoint talks to. Neither side changes: the core still knows
 * nothing about Spring, and Actuator still knows nothing about us. Only this class knows both.
 *
 * <p>Only level management is adapted. Spring Boot never initializes this system (it keeps Logback
 * for its own logs), so there is nothing to do before initialization.
 *
 * <p>In this file {@code LogLevel} is Spring's enum; ours is written out in full. The two have the
 * same names (TRACE ... FATAL, OFF), so converting is a lookup by name in either direction.
 */
final class LoggerManagerLoggingSystem extends LoggingSystem {
	private final LoggerManager manager;

	LoggerManagerLoggingSystem(LoggerManager manager) {
		this.manager = manager;
	}

	@Override
	public void beforeInitialize() {
		// Nothing to prepare: the auto-configuration built the manager from the properties.
	}

	@Override
	public Set<LogLevel> getSupportedLogLevels() {
		return EnumSet.allOf(LogLevel.class);
	}

	/** A null level means "inherit again". The root always has a level, so it can be changed but not cleared. */
	@Override
	public void setLogLevel(String loggerName, LogLevel level) {
		if (loggerName == null || ROOT_LOGGER_NAME.equals(loggerName)) {
			if (level == null) {
				throw new IllegalArgumentException("The root level can be changed, but not removed");
			}
			manager.setRootLevel(ours(level));
		} else if (level == null) {
			manager.clearLevel(loggerName);
		} else {
			manager.setLevel(loggerName, ours(level));
		}
	}

	/** ROOT first, then every logger that exists or has its own level, sorted by name. */
	@Override
	public List<LoggerConfiguration> getLoggerConfigurations() {
		Map<String, com.example.loggersystem.LogLevel> configured = manager.configuredLevels();
		Set<String> names = new TreeSet<>(manager.loggerNames());
		names.addAll(configured.keySet());

		List<LoggerConfiguration> configurations = new ArrayList<>();
		configurations.add(root());
		names.forEach(name -> configurations.add(configuration(name, configured)));
		return configurations;
	}

	/** Null for a name this manager has never seen, like Logback; the endpoint then answers 404. */
	@Override
	public LoggerConfiguration getLoggerConfiguration(String loggerName) {
		if (ROOT_LOGGER_NAME.equals(loggerName)) {
			return root();
		}
		Map<String, com.example.loggersystem.LogLevel> configured = manager.configuredLevels();
		if (!configured.containsKey(loggerName) && !manager.loggerNames().contains(loggerName)) {
			return null;
		}
		return configuration(loggerName, configured);
	}

	private LoggerConfiguration root() {
		LogLevel root = spring(manager.rootLevel());
		return new LoggerConfiguration(ROOT_LOGGER_NAME, root, root);
	}

	private LoggerConfiguration configuration(String name, Map<String, com.example.loggersystem.LogLevel> configured) {
		com.example.loggersystem.LogLevel own = configured.get(name);
		return new LoggerConfiguration(name, own != null ? spring(own) : null, spring(manager.effectiveLevel(name)));
	}

	private static com.example.loggersystem.LogLevel ours(LogLevel level) {
		return com.example.loggersystem.LogLevel.valueOf(level.name());
	}

	private static LogLevel spring(com.example.loggersystem.LogLevel level) {
		return LogLevel.valueOf(level.getName());
	}
}
