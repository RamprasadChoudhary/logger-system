package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class LogContextTests {

	/** Every test must leave its thread clean: the same check a server needs after each request. */
	@AfterEach
	void theContextIsEmptyAfterEveryTest() {
		assertEquals(Map.of(), LogContext.current());
	}

	@Test
	void isEmptyByDefault() {
		assertEquals(Map.of(), LogContext.current());
	}

	@Test
	void aValueIsVisibleInsideItsScopeAndGoneAfterIt() {
		try (var scope = LogContext.put("requestId", "abc-123")) {
			assertEquals(Map.of("requestId", "abc-123"), LogContext.current());
		}
		assertEquals(Map.of(), LogContext.current());
	}

	@Test
	void closingAScopeRestoresThePreviousValueOfItsKey() {
		try (var outer = LogContext.put("requestId", "outer")) {
			try (var inner = LogContext.put("requestId", "inner")) {
				assertEquals("inner", LogContext.current().get("requestId"));
			}
			assertEquals("outer", LogContext.current().get("requestId"));
		}
	}

	@Test
	void scopesForDifferentKeysAreIndependentEvenIfClosedOutOfOrder() {
		var request = LogContext.put("requestId", "abc-123");
		var user = LogContext.put("userId", "42");

		request.close(); // closed before the scope opened after it
		assertEquals(Map.of("userId", "42"), LogContext.current());

		user.close();
		assertEquals(Map.of(), LogContext.current());
	}

	@Test
	void closingAScopeTwiceIsHarmless() {
		var first = LogContext.put("requestId", "abc-123");
		first.close();

		try (var second = LogContext.put("requestId", "def-456")) {
			first.close(); // must not remove the value the second scope set
			assertEquals("def-456", LogContext.current().get("requestId"));
		}
	}

	/** A snapshot is a value, not a view: later changes don't rewrite events already logged. */
	@Test
	void aSnapshotNeverChanges() {
		try (var request = LogContext.put("requestId", "abc-123")) {
			Map<String, String> snapshot = LogContext.current();

			try (var user = LogContext.put("userId", "42")) {
				assertEquals(Map.of("requestId", "abc-123"), snapshot);
			}
			assertThrows(UnsupportedOperationException.class, () -> snapshot.put("userId", "7"));
		}
	}

	/** Copy-on-write: reading the context (every log call) copies nothing. */
	@Test
	void readingTheContextReturnsTheSameInstanceUntilItChanges() {
		try (var scope = LogContext.put("requestId", "abc-123")) {
			assertSame(LogContext.current(), LogContext.current());
		}
	}

	@Test
	void otherThreadsDoNotSeeTheContext() throws Exception {
		try (var scope = LogContext.put("requestId", "abc-123");
				ExecutorService other = Executors.newSingleThreadExecutor()) {
			assertEquals(Map.of(), other.submit(LogContext::current).get());
		}
	}

	/** Q2: servers reuse threads. Request A's id must never show up in request B's logs. */
	@Test
	void aPooledThreadDoesNotCarryTheContextIntoTheNextTask() throws Exception {
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) { // one thread, reused
			pool.submit(() -> {
				try (var scope = LogContext.put("requestId", "request-A")) {
					throw new IllegalStateException("request A failed");
				}
			});

			assertEquals(Map.of(), pool.submit(LogContext::current).get());
		}
	}

	@Test
	void rejectsMissingKeysAndValues() {
		assertThrows(NullPointerException.class, () -> LogContext.put(null, "x"));
		assertThrows(IllegalArgumentException.class, () -> LogContext.put(" ", "x"));
		assertThrows(NullPointerException.class, () -> LogContext.put("requestId", null));
	}

	/** Q3: the context is copied into the event when it is CREATED, on the caller's thread. */
	@Nested
	class WhenLogging {
		private final RecordingSink sink = new RecordingSink();

		@Test
		void eventsCarryTheContextOfTheThreadThatLogged() {
			try (Logger logger = LoggerFactory.create("checkout", LogLevel.INFO, List.of(sink));
					var scope = LogContext.put("requestId", "abc-123")) {
				logger.info("payment received");
			}

			assertEquals(Map.of("requestId", "abc-123"), sink.single().context());
		}

		@Test
		void eachEventKeepsTheContextItWasLoggedWith() {
			try (Logger logger = LoggerFactory.create("checkout", LogLevel.INFO, List.of(sink))) {
				try (var scope = LogContext.put("requestId", "abc-123")) {
					logger.info("inside");
				}
				logger.info("outside");
			}

			List<LogEvent> events = sink.events();
			assertEquals(Map.of("requestId", "abc-123"), events.get(0).context());
			assertEquals(Map.of(), events.get(1).context());
		}

		/**
		 * The worker writes AFTER the request's scope has closed, on a thread that never had a
		 * context. The event still has the right requestId, because it was captured at log time.
		 */
		@Test
		void anAsyncSinkWritesTheContextFromLogTimeNotFromItsOwnThread() throws Exception {
			var release = new CountDownLatch(1);
			List<Map<String, String>> seenByTheWorker = Collections.synchronizedList(new ArrayList<>());
			LogSink gated = event -> {
				awaitQuietly(release);
				seenByTheWorker.add(LogContext.current());
				sink.write(event);
			};

			try (var async = new AsyncSink(gated, 8, OverflowPolicy.BLOCK);
					Logger logger = LoggerFactory.create("checkout", LogLevel.INFO, List.of(async))) {
				try (var scope = LogContext.put("requestId", "abc-123")) {
					logger.info("payment received");
				}
				release.countDown(); // only now may the worker write
			}

			assertEquals(Map.of("requestId", "abc-123"), sink.single().context());
			assertEquals(List.of(Map.of()), seenByTheWorker, "reading at write time would find nothing");
		}

		private static void awaitQuietly(CountDownLatch latch) {
			try {
				if (!latch.await(5, TimeUnit.SECONDS)) {
					throw new IllegalStateException("test gate was never released");
				}
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
		}
	}

	/** A task handed to another thread takes the context with it: captured when wrapped, restored after. */
	@Nested
	class AcrossThreads {
		private final ExecutorService pool = Executors.newSingleThreadExecutor(); // one thread, reused

		@AfterEach
		void stopThePool() {
			pool.close();
		}

		@Test
		void aWrappedTaskLogsWithTheContextOfTheThreadThatSubmittedIt() throws Exception {
			var sink = new RecordingSink();
			try (Logger logger = LoggerFactory.create("orders", LogLevel.INFO, List.of(sink));
					var scope = LogContext.put("requestId", "abc-123")) {
				pool.submit(LogContext.wrap(() -> logger.info("sending confirmation"))).get();
			}

			LogEvent event = sink.single();
			assertNotEquals(Thread.currentThread().getName(), event.threadName(), "ran on the pool thread");
			assertEquals(Map.of("requestId", "abc-123"), event.context());
		}

		/** Captured on the caller's thread when wrapping, not read later on the pool thread. */
		@Test
		void theContextIsCapturedWhenWrappingNotWhenRunning() throws Exception {
			Callable<Map<String, String>> task;
			try (var scope = LogContext.put("requestId", "abc-123")) {
				task = LogContext.wrap((Callable<Map<String, String>>) LogContext::current);
			} // the request's scope is closed before the task even starts

			assertEquals(Map.of("requestId", "abc-123"), pool.submit(task).get());
		}

		@Test
		void afterAWrappedTaskThePoolThreadIsCleanAgainEvenIfTheTaskFailed() throws Exception {
			try (var scope = LogContext.put("requestId", "abc-123")) {
				Future<?> failed = pool.submit(LogContext.wrap(() -> {
					throw new IllegalStateException("email server down");
				}));
				assertThrows(ExecutionException.class, failed::get);
			}

			assertEquals(Map.of(), pool.submit(LogContext::current).get());
		}

		/** The wrapper restores the whole context, so a scope the task forgot to close is undone too. */
		@Test
		void aTaskThatForgetsToCloseItsScopeCannotLeakIt() throws Exception {
			pool.submit(LogContext.wrap(() -> {
				LogContext.put("leaked", "yes"); // never closed: a bug in the task
			})).get();

			assertEquals(Map.of(), pool.submit(LogContext::current).get());
		}

		/**
		 * Some executors run the task on the CALLER's thread (CallerRunsPolicy, a direct executor).
		 * Clearing the context afterwards would wipe the caller's own values; restoring keeps them.
		 */
		@Test
		void runningOnTheCallersOwnThreadGivesTheCallerItsContextBack() {
			List<Map<String, String>> seen = new ArrayList<>();
			Runnable task;
			try (var scope = LogContext.put("requestId", "A")) {
				task = LogContext.wrap(() -> {
					seen.add(LogContext.current()); // a block body: a Runnable, not a Callable<Boolean>
				});
			}

			try (var scope = LogContext.put("requestId", "B")) {
				task.run(); // inline, on this thread
				assertEquals(Map.of("requestId", "B"), LogContext.current());
			}
			assertEquals(List.of(Map.of("requestId", "A")), seen);
		}

		/** Decorator: wrap the executor once, and every task submitted through it carries the context. */
		@Test
		void aWrappedExecutorPropagatesTheContextToEveryTask() throws Exception {
			Executor propagating = LogContext.wrap(pool);

			try (var scope = LogContext.put("requestId", "abc-123")) {
				var viaCompletableFuture = CompletableFuture.supplyAsync(LogContext::current, propagating);
				assertEquals(Map.of("requestId", "abc-123"), viaCompletableFuture.get());
			}
		}
	}
}
