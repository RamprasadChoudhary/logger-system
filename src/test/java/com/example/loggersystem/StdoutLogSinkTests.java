package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import org.junit.jupiter.api.Test;

class StdoutLogSinkTests {

	private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

	private Logger loggerWritingTo(LogSink sink) {
		return LoggerFactory.create("stdout-test", LoggingMode.SYNCHRONOUS, LogLevel.DEBUG, List.of(sink));
	}

	@Test
	void writesLevelLoggerNameAndMessage() {
		try (var printStream = new PrintStream(buffer);
				Logger logger = loggerWritingTo(new StdoutLogSink(printStream))) {
			logger.info("test message");
		}

		String output = buffer.toString();
		assertTrue(output.contains("[INFO]"), () -> "Unexpected log output: " + output);
		assertTrue(output.contains("[stdout-test]"), () -> "Unexpected log output: " + output);
		assertTrue(output.contains("test message"), () -> "Unexpected log output: " + output);
	}

	@Test
	void printsTheStackTraceOfALoggedException() {
		try (var printStream = new PrintStream(buffer);
				Logger logger = loggerWritingTo(new StdoutLogSink(printStream))) {
			logger.error("Payment failed", new IllegalStateException("card declined"));
		}

		String output = buffer.toString();
		assertTrue(output.contains("java.lang.IllegalStateException: card declined"),
				() -> "Exception missing from: " + output);
		assertTrue(output.contains("\tat "), () -> "Stack frames missing from: " + output);
	}

	/** Strategy in action: the sink writes whatever the injected layout produces. */
	@Test
	void usesTheInjectedLayout() {
		LogLayout shoutingLayout = event -> event.level() + ": " + event.message().toUpperCase();

		try (var printStream = new PrintStream(buffer);
				Logger logger = loggerWritingTo(new StdoutLogSink(printStream, shoutingLayout))) {
			logger.warn("disk almost full");
			logger.info("cleanup done");
		}

		String newline = System.lineSeparator();
		assertEquals("WARN: DISK ALMOST FULL" + newline + "INFO: CLEANUP DONE" + newline, buffer.toString());
	}
}
