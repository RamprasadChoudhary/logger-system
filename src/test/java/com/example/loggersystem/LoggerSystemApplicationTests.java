package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class LoggerSystemApplicationTests {

	@Test
	void contextLoads() {
	}

	@Test
	void synchronousLoggerWritesEnabledLevelsToEverySink() {
		var firstSink = new ConcurrentLinkedQueue<LogEvent>();
		var secondSink = new ConcurrentLinkedQueue<LogEvent>();
		try (Logger logger = LoggerFactory.create(
				"test", LoggingMode.SYNCHRONOUS, LogLevel.INFO,
				List.of(firstSink::add, secondSink::add))) {
			logger.debug("filtered");
			logger.info("accepted");

			assertFalse(logger.isEnabled(LogLevel.DEBUG));
			assertTrue(logger.isEnabled(LogLevel.ERROR));
			assertEquals(1, firstSink.size());
			assertEquals(1, secondSink.size());
			assertEquals("accepted", firstSink.peek().message());
		}
	}

	@Test
	void asynchronousLoggerDrainsQueuedEventsOnClose() {
		var events = new ConcurrentLinkedQueue<LogEvent>();
		Logger logger = LoggerFactory.create(
				"async-test", LoggingMode.ASYNCHRONOUS, LogLevel.DEBUG,
				List.of(events::add), 8, exception -> {
					throw new AssertionError(exception);
				});

		IntStream.range(0, 4).parallel().forEach(
				worker -> IntStream.range(0, 100).forEach(index -> logger.info("message-" + worker + "-" + index)));
		logger.close();

		assertEquals(400, events.size());
		assertThrows(IllegalStateException.class, () -> logger.info("after-close"));
	}

	@Test
	void stdoutSinkWritesLogLevel() {
		var buffer = new ByteArrayOutputStream();

		try (var printStream = new PrintStream(buffer);
				Logger logger = LoggerFactory.create(
						"stdout-test",
						LoggingMode.SYNCHRONOUS,
						LogLevel.DEBUG,
						List.of(new StdoutLogSink(printStream)))) {
			logger.info("test message");
		}

		assertTrue(buffer.toString().contains("[INFO]"));
	}
}
