package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/** Decorator around an error handler: counts every failure, for metrics and alerts (FR-15). */
class CountingErrorHandlerTests {

	@Test
	void countsEveryFailureAndPassesItOn() {
		List<RuntimeException> passedOn = new ArrayList<>();
		var handler = new CountingErrorHandler(passedOn::add);
		var failure = new IllegalStateException("disk full");

		handler.accept(failure);
		handler.accept(failure);

		assertEquals(2, handler.failures());
		assertEquals(List.of(failure, failure), passedOn);
	}

	/**
	 * The throttle protects System.err from a flood: it prints 3 failures, then at most one a minute.
	 * The counter sits outside it, so the number a dashboard shows stays true.
	 */
	@Test
	void countsEvenTheFailuresTheThrottleDoesNotPrint() {
		var output = new ByteArrayOutputStream();
		Instant now = Instant.parse("2026-12-22T10:00:00Z");
		var throttled = new ThrottledErrorHandler(new PrintStream(output, true, StandardCharsets.UTF_8), 3,
				Duration.ofMinutes(1), () -> now);
		var handler = new CountingErrorHandler(throttled);

		for (int i = 0; i < 10; i++) {
			handler.accept(new IllegalStateException("disk full"));
		}

		assertEquals(10, handler.failures());
		assertEquals(3, output.toString(StandardCharsets.UTF_8).lines().filter(line -> line.contains("A log sink failed")).count());
	}

	@Test
	void hasNoLastFailureBeforeTheFirstOne() {
		assertEquals(Optional.empty(), new CountingErrorHandler(failure -> {
		}).lastFailure());
	}

	/** For health: not only how many failures, but when the last one happened and what it was. */
	@Test
	void remembersTheLastFailure() {
		var now = new AtomicReference<>(Instant.parse("2026-12-22T10:00:00Z"));
		var handler = new CountingErrorHandler(failure -> {
		}, now::get);

		handler.accept(new IllegalStateException("first"));
		now.set(Instant.parse("2026-12-22T10:05:00Z"));
		handler.accept(new UncheckedIOException(new IOException("No space left on device")));

		var last = handler.lastFailure().orElseThrow();
		assertEquals(Instant.parse("2026-12-22T10:05:00Z"), last.at());
		assertEquals("java.io.UncheckedIOException: java.io.IOException: No space left on device", last.description());
	}
}
