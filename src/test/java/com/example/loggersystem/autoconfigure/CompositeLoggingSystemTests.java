package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.endpoint.InvalidEndpointRequestException;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;

/** Composite: Actuator talks to exactly one LoggingSystem, so several have to look like one. */
class CompositeLoggingSystemTests {

	private static final Set<LogLevel> ALL = EnumSet.allOf(LogLevel.class);
	private static final Set<LogLevel> ALL_BUT_FATAL = EnumSet.complementOf(EnumSet.of(LogLevel.FATAL));

	@Test
	void aLevelChangeReachesEverySystem() {
		var ours = new FakeLoggingSystem(ALL);
		var springs = new FakeLoggingSystem(ALL);

		new CompositeLoggingSystem(List.of(ours, springs)).setLogLevel("com.example", LogLevel.DEBUG);

		assertSame(LogLevel.DEBUG, ours.levels.get("com.example"));
		assertSame(LogLevel.DEBUG, springs.levels.get("com.example"));
	}

	@Test
	void resettingALevelReachesEverySystem() {
		var ours = new FakeLoggingSystem(ALL);
		var springs = new FakeLoggingSystem(ALL_BUT_FATAL);
		var both = new CompositeLoggingSystem(List.of(ours, springs));
		both.setLogLevel("com.example", LogLevel.DEBUG);

		both.setLogLevel("com.example", null);

		assertNull(ours.levels.get("com.example"));
		assertNull(springs.levels.get("com.example"));
	}

	/** The endpoint offers a level only if every system behind it can apply it. */
	@Test
	void offersOnlyTheLevelsEverySystemCanApply() {
		var both = new CompositeLoggingSystem(List.of(new FakeLoggingSystem(ALL), new FakeLoggingSystem(ALL_BUT_FATAL)));

		assertEquals(ALL_BUT_FATAL, both.getSupportedLogLevels());
	}

	/**
	 * All or nothing: if one system cannot apply a level, no system changes. And it is the caller's
	 * mistake, so the endpoint must answer 400 Bad Request (InvalidEndpointRequestException), not 500.
	 */
	@Test
	void aLevelOneSystemCannotApplyChangesNothing() {
		var ours = new FakeLoggingSystem(ALL);
		var springs = new FakeLoggingSystem(ALL_BUT_FATAL);

		var rejected = assertThrows(InvalidEndpointRequestException.class,
				() -> new CompositeLoggingSystem(List.of(ours, springs)).setLogLevel("com.example", LogLevel.FATAL));

		assertTrue(rejected.getReason().contains("FATAL"), rejected.getReason());
		assertFalse(ours.levels.containsKey("com.example"), "the first system must not have been changed");
	}

	/** The root always needs a level; clearing it is a bad request, refused before any system changes. */
	@Test
	void theRootLevelCannotBeCleared() {
		var ours = new FakeLoggingSystem(ALL);
		var springs = new FakeLoggingSystem(ALL);

		assertThrows(InvalidEndpointRequestException.class,
				() -> new CompositeLoggingSystem(List.of(ours, springs)).setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, null));

		assertFalse(ours.levels.containsKey(LoggingSystem.ROOT_LOGGER_NAME), "the first system must not have been changed");
	}

	/** The endpoint builds a map by name, so each name may appear only once. ROOT comes first, the rest sorted. */
	@Test
	void listsEveryNameOnceRootFirstAndTheFirstSystemWins() {
		var ours = new FakeLoggingSystem(ALL, LoggingSystem.ROOT_LOGGER_NAME, "com.example");
		ours.setLogLevel("com.example", LogLevel.DEBUG);
		var springs = new FakeLoggingSystem(ALL, LoggingSystem.ROOT_LOGGER_NAME, "com.example", "org.springframework");
		springs.setLogLevel("com.example", LogLevel.ERROR);

		List<LoggerConfiguration> configurations = new CompositeLoggingSystem(List.of(ours, springs)).getLoggerConfigurations();

		assertEquals(List.of(LoggingSystem.ROOT_LOGGER_NAME, "com.example", "org.springframework"),
				configurations.stream().map(LoggerConfiguration::getName).toList());
		assertSame(LogLevel.DEBUG, configurations.get(1).getConfiguredLevel(), "the first system's view wins");
	}

	@Test
	void looksUpANameInTheFirstSystemThatKnowsIt() {
		var both = new CompositeLoggingSystem(List.of(new FakeLoggingSystem(ALL, "com.example"),
				new FakeLoggingSystem(ALL, "org.springframework")));

		assertEquals("org.springframework", both.getLoggerConfiguration("org.springframework").getName());
		assertNull(both.getLoggerConfiguration("never.used"), "unknown everywhere: the endpoint answers 404");
	}

	@Test
	void needsAtLeastOneSystem() {
		assertThrows(IllegalArgumentException.class, () -> new CompositeLoggingSystem(List.of()));
	}
}
