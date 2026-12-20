package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class SynchronousLoggerTests {

	@Test
	void writesEnabledLevelsToEverySink() {
		var firstSink = new RecordingSink();
		var secondSink = new RecordingSink();

		try (Logger logger = LoggerFactory.create(
				"sync-test", LoggingMode.SYNCHRONOUS, LogLevel.INFO, List.of(firstSink, secondSink))) {
			logger.debug("filtered");
			logger.info("accepted");

			assertFalse(logger.isEnabled(LogLevel.DEBUG));
			assertTrue(logger.isEnabled(LogLevel.ERROR));
		}

		assertEquals(List.of("accepted"), firstSink.messages());
		assertEquals(List.of("accepted"), secondSink.messages());
	}
}
