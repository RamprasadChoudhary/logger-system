package com.example.loggersystem;

import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Decorator around an error handler: counts every failure, then passes it on (FR-15).
 *
 * <p>Put it outside {@link ThrottledErrorHandler}: the throttle limits what reaches System.err, so a
 * full disk prints a few reports instead of thousands; the count stays true, so a dashboard or an
 * alert sees the real failure rate.
 *
 * <p>LongAdder, because failures come in storms: when the disk is full, every write on every thread fails.
 */
public final class CountingErrorHandler implements Consumer<RuntimeException> {
	private final Consumer<RuntimeException> delegate;
	private final LongAdder failures = new LongAdder();

	public CountingErrorHandler(Consumer<RuntimeException> delegate) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
	}

	@Override
	public void accept(RuntimeException failure) {
		failures.increment();
		delegate.accept(failure);
	}

	/** Failures reported so far. */
	public long failures() {
		return failures.sum();
	}
}
