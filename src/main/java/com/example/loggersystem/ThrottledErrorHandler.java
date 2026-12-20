package com.example.loggersystem;

import java.io.PrintStream;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * The default error handler: reports sink failures without flooding the output.
 *
 * <p>A full disk makes EVERY log call fail, possibly thousands per second. Printing each one would
 * bury the console and slow the app down even more. So:
 * <ul>
 * <li>the first {@code burst} failures are printed in full, with their stack traces;</li>
 * <li>after that, at most one per {@code interval}, together with how many were skipped since the
 * last report, so "still failing" stays visible and is never mistaken for "recovered".</li>
 * </ul>
 *
 * <p>Log4j2's DefaultErrorHandler works the same way (3 in full, then once every 5 minutes).
 * Logback reports the first 3 and then goes silent for good.
 *
 * <p>The clock is injected as an {@link InstantSource}, so tests move time forward instead of
 * sleeping (NFR-12).
 */
public final class ThrottledErrorHandler implements Consumer<RuntimeException> {
	private static final int DEFAULT_BURST = 3;
	private static final Duration DEFAULT_INTERVAL = Duration.ofMinutes(1);
	private static final String PREFIX = "[logger-system] ";

	private final PrintStream out;
	private final int burst;
	private final Duration interval;
	private final InstantSource clock;

	// Guarded by "this". The lock is only taken when something has already failed, never on the
	// normal logging path, so it costs nothing while everything works.
	private int reportedInBurst;
	private long suppressedSinceLastReport;
	private Instant lastReport;

	/** 3 failures in full, then at most one a minute. */
	public ThrottledErrorHandler(PrintStream out) {
		this(out, DEFAULT_BURST, DEFAULT_INTERVAL, InstantSource.system());
	}

	public ThrottledErrorHandler(PrintStream out, int burst, Duration interval, InstantSource clock) {
		this.out = Objects.requireNonNull(out, "out");
		this.interval = Objects.requireNonNull(interval, "interval");
		this.clock = Objects.requireNonNull(clock, "clock");
		if (burst < 1) {
			throw new IllegalArgumentException("burst must be positive");
		}
		if (interval.isZero() || interval.isNegative()) {
			throw new IllegalArgumentException("interval must be positive");
		}
		this.burst = burst;
	}

	@Override
	public synchronized void accept(RuntimeException failure) {
		Instant now = clock.instant();

		if (reportedInBurst < burst) {
			reportedInBurst++;
			lastReport = now;
			String notice = reportedInBurst == burst
					? System.lineSeparator() + PREFIX + "Further sink failures are reported at most once every "
							+ interval.toSeconds() + " seconds."
					: "";
			print("", failure, notice);
			return;
		}

		if (now.isBefore(lastReport.plus(interval))) {
			suppressedSinceLastReport++;
			return;
		}

		String skipped = suppressedSinceLastReport > 0
				? " (" + suppressedSinceLastReport + " more failures were suppressed since the last report)"
				: "";
		print(skipped, failure, "");
		suppressedSinceLastReport = 0;
		lastReport = now;
	}

	private void print(String detail, RuntimeException failure, String notice) {
		// One println, so another thread's output can't land in the middle of a report.
		out.println(PREFIX + "A log sink failed" + detail + ":" + System.lineSeparator()
				+ StackTraces.of(failure) + notice);
	}
}
