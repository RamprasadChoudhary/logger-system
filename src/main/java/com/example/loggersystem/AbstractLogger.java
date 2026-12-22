package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Template Method: the two central {@code log} methods are {@code final} and fix the steps
 * (open? → level enabled? → build the message → build the event → publish). Subclasses only
 * decide how an event is published: written right away, or queued for a worker thread.
 */
abstract class AbstractLogger implements Logger {
	private final String name;
	/**
	 * The effective level, already resolved through the name hierarchy by {@link LoggerManager}.
	 * volatile: written rarely by an admin thread, read by every logging thread; volatile makes
	 * each new value visible to all of them on their next read.
	 */
	private volatile LogLevel minimumLevel;
	private final MessageFormatter messageFormatter;
	protected final List<LogSink> sinks;
	protected final AtomicBoolean closed = new AtomicBoolean();

	AbstractLogger(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			MessageFormatter messageFormatter) {
		this.name = Objects.requireNonNull(name, "name");
		this.minimumLevel = Objects.requireNonNull(minimumLevel, "minimumLevel");
		this.messageFormatter = Objects.requireNonNull(messageFormatter, "messageFormatter");
		this.sinks = List.copyOf(sinks);
		if (this.sinks.isEmpty()) {
			throw new IllegalArgumentException("At least one log sink is required");
		}
	}

	@Override
	public final void log(LogLevel level, String format, Object[] args, Throwable throwable) {
		Objects.requireNonNull(format, "format");
		if (!shouldLog(level)) {
			return;
		}
		if (args == null) {
			publish(createEvent(level, format, throwable));
			return;
		}
		// Formatting happens here, on the caller's thread and only after the level check:
		// disabled calls stay cheap, and the async worker receives finished, immutable text.
		FormattedMessage formatted = messageFormatter.format(format, args);
		Throwable effectiveThrowable = throwable != null ? throwable : formatted.throwable();
		publish(createEvent(level, formatted.message(), effectiveThrowable));
	}

	@Override
	public final void log(LogLevel level, Supplier<String> message, Throwable throwable) {
		Objects.requireNonNull(message, "message");
		if (shouldLog(level)) {
			publish(createEvent(level, String.valueOf(message.get()), throwable));
		}
	}

	@Override
	public final boolean isEnabled(LogLevel level) {
		Objects.requireNonNull(level, "level");
		// OFF passes every threshold numerically, but nothing can be logged AT it: a silent no-op.
		return level != LogLevel.OFF && level.isAtLeast(minimumLevel);
	}

	/**
	 * Package-private on purpose: levels are changed through {@link LoggerManager}, which knows the
	 * hierarchy, never by application code holding a {@link Logger}.
	 */
	final void setMinimumLevel(LogLevel level) {
		this.minimumLevel = Objects.requireNonNull(level, "level");
	}

	/** The single gate every log call passes through. */
	private boolean shouldLog(LogLevel level) {
		Objects.requireNonNull(level, "level");
		ensureOpen();
		return isEnabled(level);
	}

	private LogEvent createEvent(LogLevel level, String message, Throwable throwable) {
		return new LogEvent.Builder()
				.level(level)
				.loggerName(name)
				.message(message)
				.throwable(throwable)
				// Captured now, on the caller's thread: an async worker has no context of its own.
				.context(LogContext.current())
				.build();
	}

	protected final void ensureOpen() {
		if (closed.get()) {
			throw new IllegalStateException("Logger is closed");
		}
	}

	protected abstract void publish(LogEvent event);
}
