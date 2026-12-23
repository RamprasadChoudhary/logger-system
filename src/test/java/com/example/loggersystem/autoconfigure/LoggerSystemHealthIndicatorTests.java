package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import com.example.loggersystem.CountingErrorHandler;

/**
 * The health of the logging system, judged on recent failures only. A test clock moves time
 * forward, so a 5-minute window is tested without waiting.
 */
class LoggerSystemHealthIndicatorTests {
	private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-22T10:00:00Z"));
	private final CountingErrorHandler failures = new CountingErrorHandler(failure -> {
	}, now::get);
	private final LoggerSystemHealthIndicator indicator = new LoggerSystemHealthIndicator(failures, Duration.ofMinutes(5), now::get);

	private void wait(Duration duration) {
		now.set(now.get().plus(duration));
	}

	@Test
	void upWhenNothingHasFailed() {
		Health health = indicator.health();

		assertEquals(Status.UP, health.getStatus());
		assertEquals(0L, health.getDetails().get("failures"));
		assertFalse(health.getDetails().containsKey("lastFailure"));
	}

	/** DEGRADED, not DOWN: logging is failing, but the app itself may be serving customers just fine. */
	@Test
	void degradedWhileFailuresAreRecent() {
		failures.accept(new UncheckedIOException(new IOException("No space left on device")));
		wait(Duration.ofMinutes(4));

		Health health = indicator.health();

		assertEquals(LoggerSystemHealthIndicator.DEGRADED, health.getStatus());
		assertEquals(1L, health.getDetails().get("failures"));
		assertEquals("2026-12-22T10:00:00Z", health.getDetails().get("lastFailure"));
		assertTrue(health.getDetails().get("lastFailureReason").toString().contains("No space left on device"));
	}

	/**
	 * Someone cleaned up the disk. With "ever failed" the status would stay bad until a restart, and
	 * people would learn to ignore it. With a window it heals by itself; the details keep the history.
	 */
	@Test
	void upAgainOnceNothingFailedForAWholeWindow() {
		failures.accept(new IllegalStateException("disk full"));
		wait(Duration.ofMinutes(5).plusSeconds(1));

		Health health = indicator.health();

		assertEquals(Status.UP, health.getStatus());
		assertEquals(1L, health.getDetails().get("failures"));
		assertEquals("2026-12-22T10:00:00Z", health.getDetails().get("lastFailure"));
	}

	@Test
	void aNewFailureMakesItDegradedAgain() {
		failures.accept(new IllegalStateException("disk full"));
		wait(Duration.ofHours(1));
		failures.accept(new IllegalStateException("disk full again"));

		assertEquals(LoggerSystemHealthIndicator.DEGRADED, indicator.health().getStatus());
	}
}
