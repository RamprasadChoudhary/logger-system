package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

import org.junit.jupiter.api.Test;

import com.example.loggersystem.AsyncSink;
import com.example.loggersystem.CountingErrorHandler;
import com.example.loggersystem.LogEvent;
import com.example.loggersystem.LogLevel;
import com.example.loggersystem.LogSink;
import com.example.loggersystem.LoggerManager;
import com.example.loggersystem.OverflowPolicy;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * The binder on its own, with exact numbers: the worker is held on its first event, so the queue
 * size, the drops and the capacity are all different, and each meter must read its own one.
 */
class LoggerSystemMeterBinderTests {

	private static LogEvent event(String message) {
		return new LogEvent.Builder().level(LogLevel.INFO).loggerName("app").message(message).build();
	}

	@Test
	void eachMeterReadsItsOwnNumber() throws InterruptedException {
		CountDownLatch holding = new CountDownLatch(1);
		CountDownLatch released = new CountDownLatch(1);
		LogSink stuck = event -> {
			holding.countDown();
			try {
				released.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			}
		};
		var errorHandler = new CountingErrorHandler(failure -> {
		});
		var queue = new AsyncSink(stuck, 3, OverflowPolicy.DROP_NEWEST, errorHandler);

		try (var manager = new LoggerManager(LogLevel.INFO, List.of(event -> {
		}))) {
			MeterRegistry registry = new SimpleMeterRegistry();
			new LoggerSystemMeterBinder(manager, new LoggerSystemSinks(List.of(queue), Map.of("file", queue), Map.of(), errorHandler))
					.bindTo(registry);

			queue.write(event("hold"));
			assertTrue(holding.await(5, TimeUnit.SECONDS), "the worker never took the first event");
			for (int i = 0; i < 5; i++) {
				queue.write(event("queued or dropped")); // 3 fit, 2 are dropped
			}
			errorHandler.accept(new IllegalStateException("disk full"));
			manager.getLogger("app").warn("one");

			assertEquals(3, registry.get("logger.system.async.queue.size").tag("sink", "file").gauge().value());
			assertEquals(2, registry.get("logger.system.async.dropped").tag("sink", "file").functionCounter().count());
			assertEquals(3, registry.get("logger.system.async.queue.capacity").tag("sink", "file").gauge().value());
			assertEquals(1, registry.get("logger.system.failures").functionCounter().count());
			assertEquals(1, registry.get("logger.system.events").tag("level", "warn").functionCounter().count());
		} finally {
			released.countDown();
			queue.close();
		}
	}

	/**
	 * The sinks exist before any registry does, so each registry subscribes to the write times when it
	 * is bound (Observer). With two registries (say Prometheus and Datadog) both must see every write,
	 * in the right unit.
	 */
	@Test
	void everyRegistryGetsEveryWriteTime() {
		var writeTimes = new WriteTimeListeners();
		var errorHandler = new CountingErrorHandler(failure -> {
		});
		try (var manager = new LoggerManager(LogLevel.INFO, List.of(event -> {
		}))) {
			var binder = new LoggerSystemMeterBinder(manager,
					new LoggerSystemSinks(List.of(), Map.of(), Map.of("file", writeTimes), errorHandler));
			MeterRegistry first = new SimpleMeterRegistry();
			MeterRegistry second = new SimpleMeterRegistry();
			binder.bindTo(first);
			binder.bindTo(second);

			LongConsumer recorder = writeTimes; // what the TimedSink of the "file" sink calls
			recorder.accept(1_500_000); // a 1.5 ms write

			for (MeterRegistry registry : List.of(first, second)) {
				Timer timer = registry.get("logger.system.write").tag("sink", "file").timer();
				assertEquals(1, timer.count());
				assertEquals(1.5, timer.totalTime(TimeUnit.MILLISECONDS));
			}
		}
	}

	/** OFF is a threshold, not a level an event can have: no meter for it. */
	@Test
	void hasOneEventCounterPerLevelThatCanBeLogged() {
		try (var manager = new LoggerManager(LogLevel.INFO, List.of(event -> {
		}))) {
			MeterRegistry registry = new SimpleMeterRegistry();
			new LoggerSystemMeterBinder(manager, null).bindTo(registry);

			List<String> levels = registry.find("logger.system.events").functionCounters().stream()
					.map(counter -> counter.getId().getTag("level")).sorted().toList();
			assertEquals(List.of("debug", "error", "fatal", "info", "trace", "warn"), levels);
		}
	}
}
