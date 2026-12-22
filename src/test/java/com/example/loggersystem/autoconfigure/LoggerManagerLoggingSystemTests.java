package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;

import com.example.loggersystem.LogEvent;
import com.example.loggersystem.LoggerManager;

/**
 * Adapter: Spring's LoggingSystem calls in, our LoggerManager does the work. In this file
 * {@code LogLevel} is Spring's enum; ours is written out in full.
 */
class LoggerManagerLoggingSystemTests {

	private final List<String> written = new CopyOnWriteArrayList<>();
	private final LoggerManager manager = new LoggerManager(com.example.loggersystem.LogLevel.INFO,
			List.of((LogEvent event) -> written.add(event.message())));
	private final LoggingSystem system = new LoggerManagerLoggingSystem(manager);

	@AfterEach
	void closeManager() {
		manager.close();
	}

	@Test
	void supportsEveryLevelSpringKnowsIncludingOff() {
		assertEquals(EnumSet.allOf(LogLevel.class), system.getSupportedLogLevels());
	}

	@Test
	void setsAndClearsTheLevelOfANameAndItsChildren() {
		system.setLogLevel("com.example", LogLevel.DEBUG);
		assertSame(com.example.loggersystem.LogLevel.DEBUG, manager.effectiveLevel("com.example.orders.Service"));

		system.setLogLevel("com.example", null);
		assertSame(com.example.loggersystem.LogLevel.INFO, manager.effectiveLevel("com.example.orders.Service"));
	}

	@Test
	void theRootNameChangesTheRootLevelButCannotBeCleared() {
		system.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.WARN);
		assertSame(com.example.loggersystem.LogLevel.WARN, manager.rootLevel());

		assertThrows(IllegalArgumentException.class, () -> system.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, null));
	}

	@Test
	void offSilencesALogger() {
		system.setLogLevel("com.noisy", LogLevel.OFF);

		manager.getLogger("com.noisy.Library").fatal("disk full");
		manager.getLogger("com.app").info("kept");

		assertEquals(List.of("kept"), written);
	}

	/** ROOT first, then every logger that exists or has its own level, sorted. Configured is null when inherited. */
	@Test
	void listsRootThenEveryKnownNameWithItsLevels() {
		manager.getLogger("com.example.orders.Service");
		system.setLogLevel("com.example", LogLevel.DEBUG);

		List<LoggerConfiguration> configurations = system.getLoggerConfigurations();

		assertEquals(List.of(LoggingSystem.ROOT_LOGGER_NAME, "com.example", "com.example.orders.Service"),
				configurations.stream().map(LoggerConfiguration::getName).toList());
		assertEquals(new LoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.INFO, LogLevel.INFO), configurations.get(0));
		assertEquals(new LoggerConfiguration("com.example", LogLevel.DEBUG, LogLevel.DEBUG), configurations.get(1));
		assertEquals(new LoggerConfiguration("com.example.orders.Service", null, LogLevel.DEBUG), configurations.get(2));
	}

	@Test
	void describesOneLoggerOrNoneIfTheNameIsUnknown() {
		manager.getLogger("com.example.Orders");

		assertEquals(new LoggerConfiguration("com.example.Orders", null, LogLevel.INFO),
				system.getLoggerConfiguration("com.example.Orders"));
		assertNull(system.getLoggerConfiguration("never.used"));
	}
}
