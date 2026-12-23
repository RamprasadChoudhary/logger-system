package com.example.loggersystem.autoconfigure;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import com.example.loggersystem.AsyncSink;
import com.example.loggersystem.CountingErrorHandler;
import com.example.loggersystem.LogLevel;
import com.example.loggersystem.LoggerManager;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.MeterBinder;

/**
 * Adapter from our plain counters to Micrometer (FR-15), like the Actuator adapter: the core has no
 * Micrometer dependency (NFR-14), only this class knows both sides.
 *
 * <p>Nothing is pushed and nothing is counted twice: FunctionCounter and Gauge read our counters
 * when Micrometer is scraped, so a log call pays only for its own LongAdder increment.
 *
 * <ul>
 * <li>{@code logger.system.events{level}}: events logged per level (like Micrometer's logback.events)</li>
 * <li>{@code logger.system.failures}: sink and archive failures, also those the throttle did not print</li>
 * <li>{@code logger.system.async.dropped{sink}}: events the overflow policy dropped</li>
 * <li>{@code logger.system.async.queue.size{sink}} and {@code .capacity{sink}}: how full each queue is</li>
 * <li>{@code logger.system.write{sink}}: how long one write to the destination takes, as a histogram</li>
 * </ul>
 *
 * <p>The write timer is the exception to "read on scrape": a distribution cannot be read from a
 * counter, so every duration is pushed into the timer. The sinks exist before the registry does, so
 * the timer subscribes to the sink's {@link WriteTimeListeners} here (Observer).
 *
 * <p>Micrometer keeps only weak references to the objects it reads; the manager and the sinks are
 * held by the Spring context, so they stay readable as long as the app runs.
 */
final class LoggerSystemMeterBinder implements MeterBinder {
	private final LoggerManager manager;
	/** Null when the app built its own manager: its sinks are not ours to see. */
	private final LoggerSystemSinks sinks;

	LoggerSystemMeterBinder(LoggerManager manager, LoggerSystemSinks sinks) {
		this.manager = manager;
		this.sinks = sinks;
	}

	@Override
	public void bindTo(MeterRegistry registry) {
		for (LogLevel level : LogLevel.values()) {
			if (level == LogLevel.OFF) {
				continue; // a threshold: no event can have it
			}
			FunctionCounter.builder("logger.system.events", manager, counted -> counted.eventCount(level))
					.tag("level", level.getName().toLowerCase(Locale.ROOT))
					.description("Events logged, per level")
					.register(registry);
		}
		if (sinks == null) {
			return;
		}
		FunctionCounter.builder("logger.system.failures", sinks.errorHandler(), CountingErrorHandler::failures)
				.description("Failures reported by sinks and archive housekeeping")
				.register(registry);
		sinks.queues().forEach((name, queue) -> {
			FunctionCounter.builder("logger.system.async.dropped", queue, AsyncSink::droppedEvents)
					.tag("sink", name)
					.description("Events the overflow policy dropped")
					.register(registry);
			Gauge.builder("logger.system.async.queue.size", queue, AsyncSink::queueSize)
					.tag("sink", name)
					.description("Events waiting for the worker")
					.register(registry);
			Gauge.builder("logger.system.async.queue.capacity", queue, AsyncSink::capacity)
					.tag("sink", name)
					.description("Most events the queue can hold")
					.register(registry);
		});
		sinks.writeTimes().forEach((name, times) -> {
			// Buckets, not percentiles computed here: Prometheus can add buckets up across pods and then
			// take p99; a p99 per pod cannot be averaged. From 1 µs (a buffered write) to 10 s (a stuck
			// disk). An app can turn the buckets off with management.metrics.distribution.percentiles-histogram.
			Timer timer = Timer.builder("logger.system.write")
					.tag("sink", name)
					.description("Time to write one event to the sink's destination (file, console)")
					.publishPercentileHistogram()
					.minimumExpectedValue(Duration.ofNanos(1_000))
					.maximumExpectedValue(Duration.ofSeconds(10))
					.register(registry);
			times.add(nanos -> timer.record(nanos, TimeUnit.NANOSECONDS));
		});
	}
}
