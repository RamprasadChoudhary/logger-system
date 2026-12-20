package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Test sink that remembers every event it receives, so tests can assert on
 * what the logger produced instead of parsing console output.
 * Thread-safe, so it also works with the asynchronous logger.
 */
final class RecordingSink implements LogSink {
	private final Queue<LogEvent> events = new ConcurrentLinkedQueue<>();

	@Override
	public void write(LogEvent event) {
		events.add(event);
	}

	List<LogEvent> events() {
		return List.copyOf(events);
	}

	List<String> messages() {
		return events.stream().map(LogEvent::message).toList();
	}

	List<LogLevel> levels() {
		return events.stream().map(LogEvent::level).toList();
	}

	/** Returns the only recorded event, failing the test if there isn't exactly one. */
	LogEvent single() {
		assertEquals(1, events.size(), () -> "Expected exactly one event but got: " + messages());
		return events.peek();
	}
}
