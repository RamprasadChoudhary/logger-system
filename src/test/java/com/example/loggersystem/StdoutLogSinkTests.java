package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import org.junit.jupiter.api.Test;

class StdoutLogSinkTests {

	@Test
	void writesLevelLoggerNameAndMessage() {
		var buffer = new ByteArrayOutputStream();

		try (var printStream = new PrintStream(buffer);
				Logger logger = LoggerFactory.create(
						"stdout-test", LoggingMode.SYNCHRONOUS, LogLevel.DEBUG,
						List.of(new StdoutLogSink(printStream)))) {
			logger.info("test message");
		}

		String output = buffer.toString();
		assertTrue(output.contains("[INFO]"), () -> "Unexpected log output: " + output);
		assertTrue(output.contains("[stdout-test]"), () -> "Unexpected log output: " + output);
		assertTrue(output.contains("test message"), () -> "Unexpected log output: " + output);
	}
}
