package com.example.loggersystem;

import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Counts events per level. The LoggerManager gives it to every logger as one more sink, so each
 * event is counted exactly once, where it is published, without changing any logger class. (Log4j2's
 * Micrometer support works the same way: a filter attached to the configuration, not code in Logger.)
 *
 * <p>LongAdder, not AtomicLong: every log call on every thread increments, and a metrics scrape reads
 * the sum only every 15-60 seconds. AtomicLong would make all threads fight over one memory location.
 */
final class EventCounter implements LogSink {
	/** Fixed when built, never changed, so reading it needs no lock. OFF is a threshold: no event has it. */
	private final Map<LogLevel, LongAdder> counts = LogLevel.values().stream()
			.filter(level -> level != LogLevel.OFF)
			.collect(Collectors.toUnmodifiableMap(Function.identity(), level -> new LongAdder()));

	@Override
	public void write(LogEvent event) {
		counts.get(event.level()).increment();
	}

	/** A sum at the moment of reading, not an atomic snapshot: right for metrics. */
	long count(LogLevel level) {
		LongAdder count = counts.get(level);
		return count == null ? 0 : count.sum();
	}
}
