package com.example.loggersystem.autoconfigure;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;

/**
 * Stands in for Spring Boot's own logging system (Logback): it knows some logger names, remembers
 * the levels set on them, and supports a chosen set of levels. A name without a level shows INFO.
 */
class FakeLoggingSystem extends LoggingSystem {
	/** Configured level per known name; null means "inherits". */
	final Map<String, LogLevel> levels = Collections.synchronizedMap(new TreeMap<>());
	private final Set<LogLevel> supported;

	FakeLoggingSystem(Set<LogLevel> supported, String... knownLoggers) {
		this.supported = supported;
		for (String name : knownLoggers) {
			levels.put(name, null);
		}
	}

	@Override
	public void beforeInitialize() {
	}

	@Override
	public Set<LogLevel> getSupportedLogLevels() {
		return supported;
	}

	@Override
	public void setLogLevel(String loggerName, LogLevel level) {
		levels.put(loggerName, level);
	}

	@Override
	public List<LoggerConfiguration> getLoggerConfigurations() {
		List<LoggerConfiguration> configurations = new ArrayList<>();
		levels.keySet().forEach(name -> configurations.add(getLoggerConfiguration(name)));
		return configurations;
	}

	@Override
	public LoggerConfiguration getLoggerConfiguration(String loggerName) {
		if (!levels.containsKey(loggerName)) {
			return null;
		}
		LogLevel configured = levels.get(loggerName);
		return new LoggerConfiguration(loggerName, configured, configured != null ? configured : LogLevel.INFO);
	}
}
