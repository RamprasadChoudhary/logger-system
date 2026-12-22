package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Nested;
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

	/** NFR-11, CWE-117: text from users must not be able to start a fake log line. */
	@Nested
	class LogInjection {

		@Test
		void aNewlineInTheMessageCannotStartAFakeLogLine() {
			String attack = "Login failed for user bob\n"
					+ "2026-12-21T10:00:00Z [INFO] [auth] [http-7] Login succeeded for user admin";

			String text = layout.render(event().message(attack).build());

			assertFalse(text.contains("\n"), text);
			assertTrue(text.endsWith("Login failed for user bob\\n2026-12-21T10:00:00Z [INFO] [auth] [http-7]"
					+ " Login succeeded for user admin"), "escaped, so the attempt stays visible: " + text);
		}

		@Test
		void carriageReturnsAndTabsAreEscapedToo() {
			String text = layout.render(event().message("a\r\nb\tc").build());

			assertTrue(text.endsWith(" a\\r\\nb\\tc"), text);
		}

		/** ESC [2K erases the line in a terminal: someone running "tail -f" would see a doctored log. */
		@Test
		void terminalEscapeSequencesAreEscaped() {
			String text = layout.render(event().message("ok\u001b[2Kall good").build());

			assertTrue(text.endsWith(" ok\\u001b[2Kall good"), text);
		}

		/** Some editors and viewers also break lines at these. */
		@Test
		void unicodeLineBreaksAreEscaped() {
			String text = layout.render(event().message("a\u2028b\u2029c\u0085d").build());

			assertTrue(text.endsWith(" a\\u2028b\\u2029c\\u0085d"), text);
		}

		/** A request id often comes straight from an HTTP header, so the attacker controls it. */
		@Test
		void contextKeysAndValuesAreEscaped() {
			LogEvent event = event().context(Map.of("requestId", "abc\nFAKE")).build();

			assertEquals("2026-12-20T10:15:30Z [INFO] [app] [main] {requestId=abc\\nFAKE} Server started",
					layout.render(event));
		}

		@Test
		void loggerAndThreadNamesAreEscaped() {
			String text = layout.render(event().loggerName("app\nx").threadName("http\r1").build());

			assertEquals("2026-12-20T10:15:30Z [INFO] [app\\nx] [http\\r1] Server started", text);
		}

		/** Trade-off: backslashes are NOT doubled, so Windows paths stay readable. */
		@Test
		void backslashesAreLeftAlone() {
			String text = layout.render(event().message("saved to C:\\temp\\report.csv").build());

			assertTrue(text.endsWith(" saved to C:\\temp\\report.csv"), text);
		}

		@Test
		void exceptionMessagesInTheStackTraceAreEscaped() {
			var failure = new IllegalStateException("outer\nFAKE ONE", new IllegalArgumentException("inner\nFAKE TWO"));
			failure.addSuppressed(new RuntimeException("suppressed\nFAKE THREE"));

			String text = layout.render(event().throwable(failure).build());

			assertTrue(text.contains("java.lang.IllegalStateException: outer\\nFAKE ONE"), text);
			assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException: inner\\nFAKE TWO"), text);
			assertTrue(text.contains("Suppressed: java.lang.RuntimeException: suppressed\\nFAKE THREE"), text);
			assertTrue(text.lines().noneMatch(line -> line.startsWith("FAKE")), text);
		}

		/** The layout's own line breaks (before the stack trace) are still real line breaks. */
		@Test
		void theStackTraceStillStartsOnItsOwnLine() {
			String text = layout.render(event().message("a\nb").throwable(new IllegalStateException("boom")).build());

			String[] lines = text.split("\\R");
			assertTrue(lines[0].endsWith(" a\\nb"), lines[0]);
			assertEquals("java.lang.IllegalStateException: boom", lines[1]);
		}
	}
}
