package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Reading a level from text: configuration files, environment variables, an admin endpoint. */
class LogLevelTests {

	private static final Map<String, LogLevel> BY_NAME = Map.of(
			"TRACE", LogLevel.TRACE, "DEBUG", LogLevel.DEBUG, "INFO", LogLevel.INFO,
			"WARN", LogLevel.WARN, "ERROR", LogLevel.ERROR, "FATAL", LogLevel.FATAL);

	@ParameterizedTest
	@CsvSource({ "INFO, INFO", "info, INFO", "' Warn ', WARN", "fatal, FATAL", "trace, TRACE", "Debug, DEBUG", "ERROR, ERROR" })
	void readsANameIgnoringCaseAndSurroundingSpaces(String text, String expected) {
		assertSame(BY_NAME.get(expected), LogLevel.valueOf(text));
	}

	@Test
	void anUnknownNameFailsAndListsTheValidOnes() {
		var failure = assertThrows(IllegalArgumentException.class, () -> LogLevel.valueOf("LOUD"));

		assertTrue(failure.getMessage().contains("'LOUD'"), failure.getMessage());
		assertTrue(failure.getMessage().contains("TRACE, DEBUG, INFO, WARN, ERROR, FATAL"), failure.getMessage());
	}
}
