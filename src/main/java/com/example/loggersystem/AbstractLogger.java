package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

abstract class AbstractLogger implements Logger {
	private final String name;
	private final LogLevel minimumLevel;
	protected final List<LogSink> sinks;
	protected final AtomicBoolean closed = new AtomicBoolean();

	AbstractLogger(String name, LogLevel minimumLevel, List<LogSink> sinks) {
		this.name = Objects.requireNonNull(name, "name");
		this.minimumLevel = Objects.requireNonNull(minimumLevel, "minimumLevel");
		this.sinks = List.copyOf(sinks);
		if (this.sinks.isEmpty()) {
			throw new IllegalArgumentException("At least one log sink is required");
		}
	}

	@Override
	public final void log(LogLevel level, String message) {
		Objects.requireNonNull(level, "level");
		Objects.requireNonNull(message, "message");
		ensureOpen();
		if (isEnabled(level)) {
			publish(new LogEvent.Builder()
					.level(level)
					.loggerName(name)
					.message(message)
					.build());
		}
	}

	@Override
	public final boolean isEnabled(LogLevel level) {
		Objects.requireNonNull(level, "level");
		return level.isAtLeast(minimumLevel);
	}

	protected final void ensureOpen() {
		if (closed.get()) {
			throw new IllegalStateException("Logger is closed");
		}
	}

	protected abstract void publish(LogEvent event);
}
