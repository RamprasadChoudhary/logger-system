package com.example.loggersystem;

import java.time.Instant;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Decorator around an error handler: counts every failure and remembers the last one, then passes
 * it on (FR-15). The count feeds metrics; the last failure feeds the health check.
 *
 * <p>Put it outside {@link ThrottledErrorHandler}: the throttle limits what reaches System.err, so a
 * full disk prints a few reports instead of thousands; the count stays true, so a dashboard or an
 * alert sees the real failure rate.
 *
 * <p>LongAdder, because failures come in storms: when the disk is full, every write on every thread fails.
 */
public final class CountingErrorHandler implements Consumer<RuntimeException> {
	private final Consumer<RuntimeException> delegate;
	private final InstantSource clock;
	private final LongAdder failures = new LongAdder();
	/** Replaced as a whole, so a reader never sees the time of one failure with the text of another. */
	private volatile LastFailure lastFailure;

	/** When the last failure happened, and what it was ({@code Throwable.toString()}: type and message). */
	public record LastFailure(Instant at, String description) {
	}

	public CountingErrorHandler(Consumer<RuntimeException> delegate) {
		this(delegate, InstantSource.system());
	}

	/** {@code clock} lets tests move time forward. */
	public CountingErrorHandler(Consumer<RuntimeException> delegate, InstantSource clock) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	@Override
	public void accept(RuntimeException failure) {
		failures.increment();
		lastFailure = new LastFailure(clock.instant(), String.valueOf(failure));
		delegate.accept(failure);
	}

	/** Failures reported so far. */
	public long failures() {
		return failures.sum();
	}

	/** Empty until the first failure. */
	public Optional<LastFailure> lastFailure() {
		return Optional.ofNullable(lastFailure);
	}
}
