package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * AsyncSink: a queue plus one worker thread in front of any sink, with a choice of what happens
 * when the queue is full.
 *
 * The overflow tests use HoldingSink: the worker gets stuck on the event "hold" until the test
 * releases it, so the test can fill the queue to an exact size. No sleeps, no timing luck.
 */
class AsyncSinkTests {

	private static LogEvent event(String message) {
		return event(LogLevel.INFO, message);
	}

	private static LogEvent event(LogLevel level, String message) {
		return new LogEvent.Builder().level(level).loggerName("app").message(message).build();
	}

	/** Records what the worker delivers; stops the worker on "hold" until released. */
	private static final class HoldingSink implements LogSink {
		private final CountDownLatch holding = new CountDownLatch(1);
		private final CountDownLatch released = new CountDownLatch(1);
		final List<String> messages = Collections.synchronizedList(new ArrayList<>());
		final Set<String> threadNames = ConcurrentHashMap.newKeySet();
		volatile boolean closed;

		@Override
		public void write(LogEvent event) {
			threadNames.add(Thread.currentThread().getName());
			if (event.message().equals("hold")) {
				holding.countDown();
				await(released);
			}
			messages.add(event.message());
		}

		@Override
		public void close() {
			closed = true;
		}

		/** Sends "hold" and waits until the worker is stuck on it: the queue is now empty. */
		void holdWorkerOf(AsyncSink sink) throws InterruptedException {
			sink.write(event("hold"));
			assertTrue(holding.await(5, TimeUnit.SECONDS), "worker never picked up the hold event");
		}

		void release() {
			released.countDown();
		}

		private static void await(CountDownLatch latch) {
			try {
				latch.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			}
		}
	}

	@Test
	void deliversEventsInOrderOnABackgroundThread() {
		var delegate = new HoldingSink();

		try (var sink = new AsyncSink(delegate, 16, OverflowPolicy.BLOCK)) {
			IntStream.range(0, 50).forEach(i -> sink.write(event("event " + i)));
		}

		assertEquals(IntStream.range(0, 50).mapToObj(i -> "event " + i).toList(), delegate.messages);
		assertEquals(1, delegate.threadNames.size());
		assertNotEquals(Thread.currentThread().getName(), delegate.threadNames.iterator().next());
	}

	/** The point of moving async into a sink: many loggers, still ONE worker thread. */
	@Test
	void manyLoggersShareOneWorkerThread() {
		var delegate = new HoldingSink();

		try (var manager = new LoggerManager(LogLevel.INFO,
				List.of(new AsyncSink(delegate, 64, OverflowPolicy.BLOCK)))) {
			for (int i = 0; i < 30; i++) {
				manager.getLogger("com.app.Service" + (i % 10)).info("event {}", i);
			}
		}

		assertEquals(30, delegate.messages.size());
		assertEquals(1, delegate.threadNames.size(), () -> "worker threads used: " + delegate.threadNames);
		assertTrue(delegate.threadNames.iterator().next().startsWith("log-writer-"));
	}

	@Test
	void closeDeliversEverythingStillQueuedThenClosesTheWrappedSink() throws InterruptedException {
		var delegate = new HoldingSink();
		var sink = new AsyncSink(delegate, 16, OverflowPolicy.BLOCK);
		delegate.holdWorkerOf(sink);
		IntStream.range(0, 10).forEach(i -> sink.write(event("queued " + i)));

		delegate.release();
		sink.close();

		assertEquals(11, delegate.messages.size(), () -> "delivered: " + delegate.messages);
		assertTrue(delegate.closed, "wrapped sink was not closed");
	}

	@Test
	void writingAfterCloseFails() {
		var sink = new AsyncSink(new HoldingSink(), 4, OverflowPolicy.BLOCK);
		sink.close();

		assertThrows(IllegalStateException.class, () -> sink.write(event("late")));
	}

	/** A failing sink is reported, and the worker keeps going (NFR-6). */
	@Test
	void aFailingWrappedSinkDoesNotStopTheWorker() {
		List<String> delivered = Collections.synchronizedList(new ArrayList<>());
		List<RuntimeException> reported = Collections.synchronizedList(new ArrayList<>());
		LogSink flaky = event -> {
			if (event.message().equals("bad")) {
				throw new IllegalStateException("disk full");
			}
			delivered.add(event.message());
		};

		try (var sink = new AsyncSink(flaky, 8, OverflowPolicy.BLOCK, reported::add)) {
			sink.write(event("before"));
			sink.write(event("bad"));
			sink.write(event("after"));
		}

		assertEquals(List.of("before", "after"), delivered);
		assertEquals("disk full", reported.get(0).getMessage());
	}

	/**
	 * Regression: a handler that rethrows the same exception made the fallback call
	 * addSuppressed(itself), which throws, and that killed the worker thread.
	 */
	@Test
	void aHandlerThatRethrowsDoesNotKillTheWorker() {
		List<String> delivered = Collections.synchronizedList(new ArrayList<>());
		LogSink flaky = event -> {
			if (event.message().equals("bad")) {
				throw new IllegalStateException("disk full");
			}
			delivered.add(event.message());
		};

		String stderr = SynchronousLoggerTests.captureStderr(() -> {
			try (var sink = new AsyncSink(flaky, 8, OverflowPolicy.BLOCK, failure -> {
				throw failure;
			})) {
				sink.write(event("bad"));
				sink.write(event("after"));
			}
		});

		assertEquals(List.of("after"), delivered);
		assertTrue(stderr.contains("disk full"), stderr);
	}

	/** For metrics: how full the queue is now, and how full it can get. */
	@Test
	void reportsHowFullItsQueueIs() throws InterruptedException {
		var delegate = new HoldingSink();
		var sink = new AsyncSink(delegate, 4, OverflowPolicy.DROP_NEWEST);
		delegate.holdWorkerOf(sink);
		sink.write(event("a"));
		sink.write(event("b"));

		assertEquals(2, sink.queueSize());
		assertEquals(4, sink.capacity());

		delegate.release();
		sink.close();
		assertEquals(0, sink.queueSize());
	}

	@Test
	void needsAPositiveCapacity() {
		assertThrows(IllegalArgumentException.class, () -> new AsyncSink(new HoldingSink(), 0, OverflowPolicy.BLOCK));
	}

	/** Every test: capacity 2, worker held, queue filled with "a" and "b", then a third event arrives. */
	@Nested
	class WhenTheQueueIsFull {

		@Test
		void blockMakesTheCallerWaitUntilThereIsRoom() throws Exception {
			var delegate = new HoldingSink();
			var sink = new AsyncSink(delegate, 2, OverflowPolicy.BLOCK);
			delegate.holdWorkerOf(sink);
			sink.write(event("a"));
			sink.write(event("b"));

			var third = CompletableFuture.runAsync(() -> sink.write(event("c")));
			assertThrows(TimeoutException.class, () -> third.get(200, TimeUnit.MILLISECONDS),
					"the caller should still be waiting");

			delegate.release();
			third.get(5, TimeUnit.SECONDS);
			sink.close();

			assertEquals(List.of("hold", "a", "b", "c"), delegate.messages);
			assertEquals(0, sink.droppedEvents());
		}

		@Test
		void dropNewestDiscardsTheIncomingEvent() throws InterruptedException {
			var delegate = new HoldingSink();
			var sink = new AsyncSink(delegate, 2, OverflowPolicy.DROP_NEWEST);
			delegate.holdWorkerOf(sink);
			sink.write(event("a"));
			sink.write(event("b"));

			sink.write(event("c"));

			delegate.release();
			sink.close();
			assertEquals(List.of("hold", "a", "b"), delegate.messages);
			assertEquals(1, sink.droppedEvents());
		}

		@Test
		void dropOldestDiscardsTheOldestQueuedEvent() throws InterruptedException {
			var delegate = new HoldingSink();
			var sink = new AsyncSink(delegate, 2, OverflowPolicy.DROP_OLDEST);
			delegate.holdWorkerOf(sink);
			sink.write(event("a"));
			sink.write(event("b"));

			sink.write(event("c"));

			delegate.release();
			sink.close();
			assertEquals(List.of("hold", "b", "c"), delegate.messages);
			assertEquals(1, sink.droppedEvents());
		}
	}

	/**
	 * Capacity 5: the last 20% (1 slot) is reserved for WARN and above. INFO is dropped once only
	 * the reserved slot is left; WARN takes the reserved slot; ERROR waits instead of being lost.
	 */
	@Test
	void discardBelowWarnDropsLowLevelsEarlyAndNeverLosesErrors() throws Exception {
		var delegate = new HoldingSink();
		var sink = new AsyncSink(delegate, 5, OverflowPolicy.DISCARD_BELOW_WARN);
		delegate.holdWorkerOf(sink);
		IntStream.range(1, 5).forEach(i -> sink.write(event("info " + i)));

		sink.write(event("info 5 - only the reserved slot is left"));
		sink.write(event(LogLevel.WARN, "warn"));
		var error = CompletableFuture.runAsync(() -> sink.write(event(LogLevel.ERROR, "error")));
		assertThrows(TimeoutException.class, () -> error.get(200, TimeUnit.MILLISECONDS),
				"the error should wait for room, not be dropped");

		delegate.release();
		error.get(5, TimeUnit.SECONDS);
		sink.close();

		assertEquals(List.of("hold", "info 1", "info 2", "info 3", "info 4", "warn", "error"), delegate.messages);
		assertEquals(1, sink.droppedEvents());
	}
}
