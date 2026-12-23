package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Write latency (FR-15). The clock is a fake that each write moves forward, so every duration is
 * exact and no test has to wait.
 */
class TimedSinkTests {
	private final AtomicLong now = new AtomicLong(1_000);
	private final List<Long> recorded = new ArrayList<>();

	private static LogEvent event() {
		return new LogEvent.Builder().level(LogLevel.INFO).loggerName("app").message("order paid").build();
	}

	/** A sink whose write takes the given number of nanoseconds on the fake clock. */
	private LogSink taking(long nanos) {
		return event -> now.addAndGet(nanos);
	}

	@Test
	void recordsHowLongTheWriteTook() {
		var sink = new TimedSink(taking(250_000), recorded::add, now::get);

		sink.write(event());

		assertEquals(List.of(250_000L), recorded);
	}

	/** Each write is timed from its own start, not from the first one. */
	@Test
	void timesEachWriteOnItsOwn() {
		AtomicLong next = new AtomicLong(10);
		LogSink slowerEachTime = event -> now.addAndGet(next.getAndAdd(20));
		var sink = new TimedSink(slowerEachTime, recorded::add, now::get);

		sink.write(event());
		sink.write(event());

		assertEquals(List.of(10L, 30L), recorded);
	}

	@Test
	void passesTheSameEventOn() {
		AtomicReference<LogEvent> received = new AtomicReference<>();
		LogEvent event = event();

		new TimedSink(received::set, recorded::add, now::get).write(event);

		assertSame(event, received.get());
	}

	/**
	 * A write that fails after 5 ms still kept the worker busy for 5 ms, so it is timed too. The
	 * failure itself is not hidden: it reaches the caller (and so the error handler) unchanged.
	 */
	@Test
	void timesAFailedWriteTooAndStillThrowsIt() {
		IllegalStateException diskFull = new IllegalStateException("disk full");
		LogSink failing = event -> {
			now.addAndGet(5_000_000);
			throw diskFull;
		};
		var sink = new TimedSink(failing, recorded::add, now::get);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> sink.write(event()));

		assertSame(diskFull, thrown);
		assertEquals(List.of(5_000_000L), recorded);
	}

	/** Without a clock it uses the JVM's own, in nanoseconds: a 2 ms write records at least 2,000,000. */
	@Test
	void recordsNanosecondsWithTheSystemClockByDefault() {
		LogSink sleeping = event -> {
			try {
				Thread.sleep(2);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			}
		};

		new TimedSink(sleeping, recorded::add).write(event());

		assertEquals(1, recorded.size());
		assertTrue(recorded.get(0) >= 2_000_000, "recorded " + recorded.get(0) + " ns for a 2 ms write");
	}

	/** Like every decorator here: it owns what it wraps. */
	@Test
	void closesWhatItWraps() {
		AtomicBoolean closed = new AtomicBoolean();
		LogSink sink = new LogSink() {
			@Override
			public void write(LogEvent event) {
			}

			@Override
			public void close() {
				closed.set(true);
			}
		};

		new TimedSink(sink, recorded::add, now::get).close();

		assertTrue(closed.get());
	}
}
