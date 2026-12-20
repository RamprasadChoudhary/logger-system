package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class ThrottledErrorHandlerTests {
	private static final String HEADER = "[logger-system] A log sink failed";

	private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
	private final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
	/** A fake clock: tests move time forward instead of sleeping. */
	private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-20T10:00:00Z"));
	private final ThrottledErrorHandler handler =
			new ThrottledErrorHandler(out, 3, Duration.ofMinutes(1), now::get);

	private String output() {
		return bytes.toString(StandardCharsets.UTF_8);
	}

	private static long count(String text, String part) {
		return text.split(Pattern.quote(part), -1).length - 1;
	}

	private void advance(Duration duration) {
		now.updateAndGet(time -> time.plus(duration));
	}

	private void fail(int fromNumber, int toNumber) {
		for (int number = fromNumber; number <= toNumber; number++) {
			handler.accept(new UncheckedIOException(new IOException("disk full #" + number)));
		}
	}

	@Test
	void reportsTheFirstFailuresInFullWithTheirStackTraces() {
		fail(1, 3);

		String text = output();
		assertEquals(3, count(text, HEADER), text);
		assertTrue(text.contains("disk full #1") && text.contains("disk full #3"), text);
		assertTrue(text.contains("\tat "), "expected a stack trace: " + text);
	}

	/** Otherwise silence looks like recovery: say that throttling has started. */
	@Test
	void announcesWhenThrottlingStarts() {
		fail(1, 2);
		assertFalse(output().contains("at most once every"), output());

		fail(3, 3);
		assertTrue(output().contains("Further sink failures are reported at most once every 60 seconds"), output());
	}

	@Test
	void staysQuietAfterTheBurstUntilTheIntervalHasPassed() {
		fail(1, 103);
		advance(Duration.ofSeconds(59));
		fail(104, 104);

		assertEquals(3, count(output(), HEADER), output());
		assertFalse(output().contains("disk full #104"), output());
	}

	@Test
	void reportsAgainAfterTheIntervalWithHowManyWereSuppressed() {
		fail(1, 103); // 3 reported, 100 suppressed
		advance(Duration.ofMinutes(1));
		fail(104, 104);

		String text = output();
		assertEquals(4, count(text, HEADER), text);
		assertTrue(text.contains("100 more failures were suppressed since the last report"), text);
		assertTrue(text.contains("disk full #104"), text);
	}

	@Test
	void theSuppressedCountStartsOverAfterEachReport() {
		fail(1, 103);
		advance(Duration.ofMinutes(1));
		fail(104, 104); // reported: "100 more"
		fail(105, 109); // 5 suppressed
		advance(Duration.ofMinutes(1));
		fail(110, 110);

		assertEquals(5, count(output(), HEADER), output());
		assertTrue(output().contains("(5 more failures were suppressed"), output());
	}

	/** After a long quiet period the first new failure is reported straight away, without a count. */
	@Test
	void aFailureAfterAQuietPeriodIsReportedImmediately() {
		fail(1, 3);
		advance(Duration.ofHours(2));
		fail(4, 4);

		assertEquals(4, count(output(), HEADER), output());
		assertTrue(output().contains("disk full #4"), output());
		assertFalse(output().contains("more failures were suppressed"), output());
	}

	@Test
	void manyThreadsFailingAtOnceStillGetOnlyTheBurstReported() throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
			for (int thread = 0; thread < 8; thread++) {
				threads.submit(() -> {
					start.await();
					fail(1, 500);
					return null;
				});
			}
			start.countDown();
		} // close() waits for every task

		assertEquals(3, count(output(), HEADER), output());
	}

	@Test
	void rejectsInvalidSettings() {
		assertThrows(IllegalArgumentException.class,
				() -> new ThrottledErrorHandler(out, 0, Duration.ofMinutes(1), now::get));
		assertThrows(IllegalArgumentException.class,
				() -> new ThrottledErrorHandler(out, 3, Duration.ZERO, now::get));
		assertThrows(NullPointerException.class, () -> new ThrottledErrorHandler(null));
	}
}
