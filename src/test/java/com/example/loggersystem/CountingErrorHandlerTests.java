package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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
}
