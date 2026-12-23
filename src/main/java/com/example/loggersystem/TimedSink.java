package com.example.loggersystem;

import java.util.Objects;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Decorator that times every write of the sink it wraps (FR-15, write latency) and hands the duration,
 * in nanoseconds, to a recorder. The core keeps no statistics itself: a percentile cannot be rebuilt
 * from a sum, so each duration goes to whoever builds the histogram (Micrometer, in the Spring adapter).
 *
 * <p>Put it right around the sink that does the I/O, inside {@link AsyncSink}: then it measures the
 * destination (is the disk getting slow?) on the worker thread, and the callers pay nothing for it.
 * Every write is timed, not a sample: two clock reads cost tens of nanoseconds next to a write of
 * microseconds, and a sample of 1 in 100 would miss 99 of every 100 stalls, the very thing to see.
 *
 * <p>A failed write is timed too: it kept the worker busy just as long. The failure itself still
 * reaches the caller unchanged. The recorder must not throw (Micrometer's timers do not): if it did
 * after a failed write, its exception would replace the write's.
 */
public final class TimedSink implements LogSink {
	private final LogSink delegate;
	private final LongConsumer recorder;
	/** Monotonic: a wall clock (Instant.now, currentTimeMillis) can jump when NTP corrects it. */
	private final LongSupplier nanoTime;

	public TimedSink(LogSink delegate, LongConsumer recorder) {
		this(delegate, recorder, System::nanoTime);
	}

	/** @param nanoTime a monotonic clock in nanoseconds; tests pass a fake one */
	public TimedSink(LogSink delegate, LongConsumer recorder, LongSupplier nanoTime) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.recorder = Objects.requireNonNull(recorder, "recorder");
		this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
	}

	@Override
	public void write(LogEvent event) {
		long start = nanoTime.getAsLong();
		try {
			delegate.write(event);
		} finally {
			recorder.accept(nanoTime.getAsLong() - start);
		}
	}

	/** Decorators own what they wrap. */
	@Override
	public void close() {
		delegate.close();
	}
}
