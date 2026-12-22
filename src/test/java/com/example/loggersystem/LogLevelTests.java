package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Reading a level from text: configuration files, environment variables, an admin endpoint. */
class LogLevelTests {

	private static final Map<String, LogLevel> BY_NAME = Map.of(
			"TRACE", LogLevel.TRACE, "DEBUG", LogLevel.DEBUG, "INFO", LogLevel.INFO,
			"WARN", LogLevel.WARN, "ERROR", LogLevel.ERROR, "FATAL", LogLevel.FATAL, "OFF", LogLevel.OFF);

	@ParameterizedTest
	@CsvSource({ "INFO, INFO", "info, INFO", "' Warn ', WARN", "fatal, FATAL", "trace, TRACE", "Debug, DEBUG", "ERROR, ERROR", "off, OFF" })
	void readsANameIgnoringCaseAndSurroundingSpaces(String text, String expected) {
		assertSame(BY_NAME.get(expected), LogLevel.valueOf(text));
	}

	@Test
	void anUnknownNameFailsAndListsTheValidOnes() {
		var failure = assertThrows(IllegalArgumentException.class, () -> LogLevel.valueOf("LOUD"));

		assertTrue(failure.getMessage().contains("'LOUD'"), failure.getMessage());
		assertTrue(failure.getMessage().contains("TRACE, DEBUG, INFO, WARN, ERROR, FATAL"), failure.getMessage());
	}

	/** OFF is above every level, so a logger set to OFF lets nothing through, FATAL included. */
	@Test
	void offIsAboveEveryLevel() {
		for (LogLevel level : BY_NAME.values()) {
			assertTrue(LogLevel.OFF.isAtLeast(level), level::getName);
		}
		assertFalse(LogLevel.FATAL.isAtLeast(LogLevel.OFF));
	}

	/** OFF is something you set a logger TO, never the level of an event. */
	@Test
	void noEventCanHaveTheLevelOff() {
		var builder = new LogEvent.Builder().level(LogLevel.OFF).loggerName("app").message("m");

		var failure = assertThrows(IllegalArgumentException.class, builder::build);
		assertTrue(failure.getMessage().contains("OFF"), failure.getMessage());
	}

	/** Like an enum's values(): every level from lowest to OFF, so metrics can list them without repeating them. */
	@Test
	void valuesListsEveryLevelFromLowestToOff() {
		assertEquals(List.of(LogLevel.TRACE, LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR, LogLevel.FATAL, LogLevel.OFF),
				LogLevel.values());
	}
}
