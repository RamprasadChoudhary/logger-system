package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The plain-text layout. Events are built with a fixed timestamp and thread name,
 * so the expected output can be compared exactly.
 */
class TextLayoutTests {

	private final LogLayout layout = new TextLayout();

	private static LogEvent.Builder event() {
		return new LogEvent.Builder()
				.timestamp(Instant.parse("2026-12-20T10:15:30Z"))
				.threadName("main")
				.loggerName("app")
				.level(LogLevel.INFO)
				.message("Server started");
	}

	@Test
	void rendersTimestampLevelLoggerThreadAndMessage() {
		assertEquals("2026-12-20T10:15:30Z [INFO] [app] [main] Server started",
				layout.render(event().build()));
	}

	/** Sorted by key, so the same context always prints the same way and lines are easy to grep. */
	@Test
	void rendersTheContextSortedByKeyBeforeTheMessage() {
		LogEvent withContext = event().context(Map.of("userId", "42", "requestId", "abc-123")).build();

		assertEquals("2026-12-20T10:15:30Z [INFO] [app] [main] {requestId=abc-123, userId=42} Server started",
				layout.render(withContext));
	}

	@Test
	void rendersASingleLineWhenThereIsNoThrowable() {
		String text = layout.render(event().build());

		assertFalse(text.contains("\n"), () -> "Expected one line but got: " + text);
	}

	@Test
	void appendsTheStackTraceAfterTheMessageLine() {
		var failure = new IllegalStateException("card declined");

		String[] lines = layout.render(event().level(LogLevel.ERROR).message("Payment failed")
				.throwable(failure).build()).split("\\R");

		assertEquals("2026-12-20T10:15:30Z [ERROR] [app] [main] Payment failed", lines[0]);
		assertEquals("java.lang.IllegalStateException: card declined", lines[1]);
		assertTrue(lines[2].startsWith("\tat "), () -> "Expected a stack frame but got: " + lines[2]);
	}

	@Test
	void includesTheCauseChain() {
		var failure = new IllegalStateException("payment failed",
				new IllegalArgumentException("root cause"));

		String text = layout.render(event().throwable(failure).build());

		assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException: root cause"),
				() -> "Cause missing from: " + text);
	}

	@Test
	void doesNotEndWithALineSeparator() {
		String text = layout.render(event().throwable(new IllegalStateException("boom")).build());

		assertFalse(text.endsWith("\n"), "the sink adds the line separator, not the layout");
	}
}
