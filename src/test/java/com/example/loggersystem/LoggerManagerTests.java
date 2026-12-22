package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The registry: one logger per name, shared sinks, one place that shuts everything down.
 * Every test creates its own manager, which is exactly why it is a plain class and not a
 * global Singleton: nothing one test does can leak into another.
 */
class LoggerManagerTests {

	private final RecordingSink sink = new RecordingSink();

	private LoggerManager manager(LogSink... sinks) {
		return new LoggerManager(LogLevel.DEBUG, List.of(sinks));
	}

	@Test
	void theSameNameAlwaysReturnsTheSameLogger() {
		try (var manager = manager(sink)) {
			assertSame(manager.getLogger("payment"), manager.getLogger("payment"));
		}
	}

	@Test
	void differentNamesGetDifferentLoggers() {
		try (var manager = manager(sink)) {
			assertNotSame(manager.getLogger("payment"), manager.getLogger("orders"));
		}
	}

	@Test
	void aClassIsLookedUpByItsFullyQualifiedName() {
		try (var manager = manager(sink)) {
			Logger byClass = manager.getLogger(LoggerManagerTests.class);

			assertSame(manager.getLogger("com.example.loggersystem.LoggerManagerTests"), byClass);
			byClass.info("hello");
		}
		assertEquals("com.example.loggersystem.LoggerManagerTests", sink.single().loggerName());
	}

	/** 16 threads ask for the same name at the same moment: exactly one logger may be created. */
	@Test
	void concurrentCallersGetOneSharedInstance() throws Exception {
		int threads = 16;
		var startTogether = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(threads);

		try (var manager = manager(sink)) {
			List<Future<Logger>> results = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				results.add(pool.submit(() -> {
					startTogether.await();
					return manager.getLogger("payment");
				}));
			}
			startTogether.countDown();

			Set<Logger> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
			for (Future<Logger> result : results) {
				distinct.add(result.get());
			}
			assertEquals(1, distinct.size(), "more than one logger was created for the same name");
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void allLoggersWriteToTheManagersSinks() {
		try (var manager = manager(sink)) {
			manager.getLogger("orders").info("order placed");
			manager.getLogger("payment").info("payment received");
		}

		assertEquals(List.of("order placed", "payment received"), sink.messages());
	}

	/** One error handler per manager: all its loggers report there, so throttling sees every failure. */
	@Test
	void everyLoggerReportsSinkFailuresToTheManagersErrorHandler() {
		List<RuntimeException> reported = Collections.synchronizedList(new ArrayList<>());
		LogSink failing = event -> {
			throw new IllegalStateException("sink down");
		};

		try (var manager = new LoggerManager(LogLevel.INFO, List.of(failing, sink), reported::add)) {
			assertDoesNotThrow(() -> manager.getLogger("orders").info("order placed"));
			assertDoesNotThrow(() -> manager.getLogger("payment").info("payment received"));
		}

		assertEquals(2, reported.size());
		assertEquals(List.of("order placed", "payment received"), sink.messages());
	}

	/** Isolation: two managers never share loggers, so tests (or tenants) can't affect each other. */
	@Test
	void separateManagersAreCompletelyIndependent() {
		try (var first = manager(sink);
				var second = manager(new RecordingSink())) {
			assertNotSame(first.getLogger("payment"), second.getLogger("payment"));
		}
	}

	@Nested
	class Shutdown {

		/** An async sink gets to write everything still queued before the sink behind it is closed. */
		@Test
		void closeDeliversEveryQueuedEventBeforeClosingTheSinks() {
			List<String> calls = Collections.synchronizedList(new ArrayList<>());
			LogSink orderRecording = new LogSink() {
				@Override
				public void write(LogEvent event) {
					calls.add("write");
				}

				@Override
				public void close() {
					calls.add("close");
				}
			};

			try (var manager = manager(new AsyncSink(orderRecording, 16, OverflowPolicy.BLOCK))) {
				for (int i = 0; i < 100; i++) {
					manager.getLogger("logger-" + (i % 5)).info("event {}", i);
				}
			}

			assertEquals(101, calls.size(), () -> "unexpected calls: " + calls);
			assertEquals("close", calls.get(100), "the sink was closed before every event was written");
		}

		@Test
		void loggersStopWorkingOnceTheManagerIsClosed() {
			var manager = manager(sink);
			Logger logger = manager.getLogger("payment");
			manager.close();

			assertThrows(IllegalStateException.class, () -> logger.info("too late"));
			assertThrows(IllegalStateException.class, () -> manager.getLogger("orders"));
		}

		@Test
		void closingTwiceIsHarmless() {
			var manager = manager(sink);
			manager.close();

			assertDoesNotThrow(manager::close);
		}

		/** One broken sink must not leave the other files open. */
		@Test
		void aSinkThatFailsToCloseDoesNotStopTheOthersFromClosing() {
			var secondClosed = new AtomicBoolean();
			LogSink failsToClose = new LogSink() {
				@Override
				public void write(LogEvent event) {
				}

				@Override
				public void close() {
					throw new IllegalStateException("disk unplugged");
				}
			};
			LogSink tracksClose = new LogSink() {
				@Override
				public void write(LogEvent event) {
				}

				@Override
				public void close() {
					secondClosed.set(true);
				}
			};

			var manager = manager(failsToClose, tracksClose);
			var failure = assertThrows(IllegalStateException.class, manager::close);

			assertTrue(secondClosed.get(), "the second sink was never closed");
			assertEquals("disk unplugged", failure.getMessage());
		}
	}

	@Test
	void needsAtLeastOneSink() {
		assertThrows(IllegalArgumentException.class,
				() -> new LoggerManager(LogLevel.INFO, List.of()));
	}

	/** FR-15: events logged per level, for metrics. Counted once per event, where the logger publishes it. */
	@Nested
	class EventCounts {

		@Test
		void countsEventsPerLevelAcrossAllLoggers() {
			try (var manager = new LoggerManager(LogLevel.INFO, List.of(sink))) {
				manager.getLogger("orders").info("one");
				manager.getLogger("payment").info("two");
				manager.getLogger("payment").warn("three");

				assertEquals(2, manager.eventCount(LogLevel.INFO));
				assertEquals(1, manager.eventCount(LogLevel.WARN));
				assertEquals(0, manager.eventCount(LogLevel.ERROR));
			}
		}

		/** A level that is off costs nothing: no event is built, so there is nothing to count. */
		@Test
		void eventsBelowTheLevelAreNotCounted() {
			try (var manager = new LoggerManager(LogLevel.INFO, List.of(sink))) {
				manager.getLogger("orders").debug("not logged");

				assertEquals(0, manager.eventCount(LogLevel.DEBUG));
			}
		}

		@Test
		void eachEventIsCountedOnceWhateverTheNumberOfSinks() {
			try (var manager = manager(sink, new RecordingSink(), new RecordingSink())) {
				manager.getLogger("orders").info("one event, three sinks");

				assertEquals(1, manager.eventCount(LogLevel.INFO));
			}
		}

		/** Logged and written are different questions: failures have their own counter. */
		@Test
		void anEventIsCountedEvenWhenASinkFails() {
			LogSink failing = event -> {
				throw new IllegalStateException("sink down");
			};

			try (var manager = new LoggerManager(LogLevel.INFO, List.of(failing), failure -> {
			})) {
				manager.getLogger("orders").error("payment failed");

				assertEquals(1, manager.eventCount(LogLevel.ERROR));
			}
		}
	}
}
