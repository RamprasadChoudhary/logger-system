package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/**
 * Tests for the deprecated per-logger async mode. A deprecated feature keeps its tests until the
 * day it is removed: users still depend on it. Delete this class together with LoggingMode.
 */
@SuppressWarnings("removal")
class AsynchronousLoggerTests {

	private static Logger asyncLogger(String name, LogSink sink) {
		return LoggerFactory.create(
				name, LoggingMode.ASYNCHRONOUS, LogLevel.DEBUG, List.of(sink), 8,
				exception -> {
					throw new AssertionError(exception);
				});
	}

	@Test
	void drainsQueuedEventsOnClose() {
		var sink = new RecordingSink();
		Logger logger = asyncLogger("async-drain", sink);

		IntStream.range(0, 4).parallel().forEach(worker -> IntStream.range(0, 100)
				.forEach(index -> logger.info("message-" + worker + "-" + index)));
		logger.close();

		assertEquals(400, sink.events().size());
		assertThrows(IllegalStateException.class, () -> logger.info("after-close"));
	}

	/**
	 * The immutability lesson from Phase 1: the message must be built on the caller's
	 * thread, at log time. If formatting moved to the worker thread, the worker would
	 * read the argument after the caller had already changed it.
	 *
	 * The sink holds the worker on the first event, so the second event is guaranteed
	 * to sit in the queue while the caller mutates its argument. No timing luck involved.
	 */
	@Test
	void formatsMessageAtLogTimeNotWhenTheWorkerWritesIt() throws InterruptedException {
		var workerIsHeld = new CountDownLatch(1);
		var releaseWorker = new CountDownLatch(1);
		var sink = new RecordingSink();
		LogSink holdingSink = event -> {
			if (event.message().equals("hold the worker")) {
				workerIsHeld.countDown();
				awaitQuietly(releaseWorker);
			}
			sink.write(event);
		};
		Logger logger = asyncLogger("async-format", holdingSink);
		var cart = new StringBuilder("1 item");

		try {
			logger.info("hold the worker");
			assertTrue(workerIsHeld.await(5, TimeUnit.SECONDS), "worker never picked up the first event");

			logger.info("cart: {}", cart);
			cart.replace(0, cart.length(), "changed after logging");
		} finally {
			releaseWorker.countDown();
			logger.close();
		}

		assertEquals(List.of("hold the worker", "cart: 1 item"), sink.messages());
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(5, TimeUnit.SECONDS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}
}
