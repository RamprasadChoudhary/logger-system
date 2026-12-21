package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Writes real files into a temporary directory that JUnit deletes afterwards.
 *
 * Note the try-with-resources order used throughout: (sink, logger). Java closes resources
 * in REVERSE order, so the logger closes first (an async logger drains its queue into the
 * still-open file), then the sink closes the file.
 */
class FileLogSinkTests {

	@TempDir
	Path directory;

	private static Logger syncLogger(LogSink sink) {
		return LoggerFactory.create("file-test", LogLevel.DEBUG, List.of(sink));
	}

	@Test
	void writesOneLinePerEvent() throws IOException {
		Path file = directory.resolve("app.log");

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.info("first");
			logger.warn("second");
		}

		List<String> lines = Files.readAllLines(file);
		assertEquals(2, lines.size(), () -> "Unexpected file content: " + lines);
		assertTrue(lines.get(0).endsWith("[INFO] [file-test] [main] first"), lines.get(0));
		assertTrue(lines.get(1).endsWith("[WARN] [file-test] [main] second"), lines.get(1));
	}

	/** Q1 end to end: an attacker-chosen username must not add a forged second line to the file. */
	@Test
	void anInjectedNewlineCannotForgeASecondLine() throws IOException {
		Path file = directory.resolve("auth.log");
		String username = "bob\n2026-12-21T10:00:00Z [INFO] [auth] [http-7] Login succeeded for user admin";

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.warn("Login failed for user {}", username);
		}

		List<String> lines = Files.readAllLines(file);
		assertEquals(1, lines.size(), () -> "Forged lines in: " + lines);
		assertTrue(lines.get(0).contains("Login failed for user bob\\n2026-12-21T10:00:00Z"), lines.get(0));
	}

	@Test
	void appendsToAnExistingFileInsteadOfOverwritingIt() throws IOException {
		Path file = directory.resolve("app.log");
		Files.writeString(file, "line from yesterday" + System.lineSeparator());

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.info("line from today");
		}

		List<String> lines = Files.readAllLines(file);
		assertEquals("line from yesterday", lines.get(0));
		assertTrue(lines.get(1).endsWith("line from today"), lines.get(1));
	}

	@Test
	void createsMissingParentDirectories() {
		Path file = directory.resolve("logs/payment/app.log");

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.info("hello");
		}

		assertTrue(Files.exists(file));
	}

	/** Durability: if the process crashed right now, the event would already be in the file. */
	@Test
	void eventIsInTheFileRightAfterItIsLogged() throws IOException {
		Path file = directory.resolve("app.log");

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.error("written before close");

			assertTrue(Files.readString(file).contains("written before close"),
					"event was still sitting in a buffer");
		}
	}

	@Test
	void writesTheStackTraceOfALoggedException() throws IOException {
		Path file = directory.resolve("app.log");

		try (var sink = new FileLogSink(file); Logger logger = syncLogger(sink)) {
			logger.error("Payment failed", new IllegalStateException("card declined"));
		}

		String content = Files.readString(file);
		assertTrue(content.contains("java.lang.IllegalStateException: card declined"), content);
		assertTrue(content.contains("\tat "), content);
	}

	@Test
	void usesTheInjectedLayout() throws IOException {
		Path file = directory.resolve("app.log");
		LogLayout layout = event -> event.level() + "|" + event.message();

		try (var sink = new FileLogSink(file, layout); Logger logger = syncLogger(sink)) {
			logger.info("plain");
		}

		assertEquals(List.of("INFO|plain"), Files.readAllLines(file));
	}

	@Test
	void writingAfterCloseFails() {
		var sink = new FileLogSink(directory.resolve("app.log"));
		sink.close();

		LogEvent event = new LogEvent.Builder().level(LogLevel.INFO).loggerName("x").message("late").build();
		assertThrows(IllegalStateException.class, () -> sink.write(event));
	}

	@Test
	void closingTwiceIsHarmless() {
		var sink = new FileLogSink(directory.resolve("app.log"));
		sink.close();

		assertDoesNotThrow(sink::close);
	}

	/** Ownership: the logger uses the sink but does not own it, so it must not close it. */
	@Test
	void closingOneLoggerDoesNotCloseASharedSink() throws IOException {
		Path file = directory.resolve("shared.log");

		try (var sink = new FileLogSink(file)) {
			Logger orders = LoggerFactory.create("orders", LogLevel.INFO, List.of(sink));
			Logger payments = LoggerFactory.create("payments", LogLevel.INFO, List.of(sink));

			orders.info("order placed");
			orders.close();
			assertDoesNotThrow(() -> payments.info("payment received"));
			payments.close();
		}

		List<String> lines = Files.readAllLines(file);
		assertTrue(lines.get(0).endsWith("[orders] [main] order placed"), lines.get(0));
		assertTrue(lines.get(1).endsWith("[payments] [main] payment received"), lines.get(1));
	}

	/** AsyncSink owns the file sink it wraps: closing it writes everything queued, then closes the file. */
	@Test
	void anAsyncFileSinkWritesEverythingBeforeTheFileIsClosed() throws IOException {
		Path file = directory.resolve("async.log");

		try (var sink = new AsyncSink(new FileLogSink(file), 64, OverflowPolicy.BLOCK);
				Logger logger = LoggerFactory.create("async-file", LogLevel.INFO, List.of(sink))) {
			IntStream.range(0, 200).forEach(index -> logger.info("event {}", index));
		}

		List<String> lines = Files.readAllLines(file);
		assertEquals(200, lines.size());
		assertTrue(lines.get(199).endsWith("event 199"), lines.get(199));
	}
}
