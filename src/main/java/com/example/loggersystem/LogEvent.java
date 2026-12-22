package com.example.loggersystem;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * One log call, as immutable data. The exception is kept as a {@link ThrowableInfo}, not as the
 * Throwable itself, so masking and escaping can reach its messages and it cannot change later.
 */
public record LogEvent(
		Instant timestamp,
		LogLevel level,
		String loggerName,
		String message,
		String threadName,
		ThrowableInfo exception,
		Map<String, String> context) {

	public LogEvent {
		Objects.requireNonNull(timestamp, "timestamp");
		Objects.requireNonNull(level, "level");
		if (level == LogLevel.OFF) {
			throw new IllegalArgumentException("OFF turns a logger off; it is not a level an event can have");
		}
		Objects.requireNonNull(loggerName, "loggerName");
		Objects.requireNonNull(message, "message");
		Objects.requireNonNull(threadName, "threadName");
		context = context == null ? Map.of() : Map.copyOf(context);
	}

	public static final class Builder {
		private Instant timestamp = Instant.now();
		private LogLevel level;
		private String loggerName;
		private String message;
		private String threadName = Thread.currentThread().getName();
		private ThrowableInfo exception;
		private Map<String, String> context = Map.of();

		public Builder timestamp(Instant timestamp) {
			this.timestamp = timestamp;
			return this;
		}

		public Builder level(LogLevel level) {
			this.level = level;
			return this;
		}

		public Builder loggerName(String loggerName) {
			this.loggerName = loggerName;
			return this;
		}

		public Builder message(String message) {
			this.message = message;
			return this;
		}

		public Builder threadName(String threadName) {
			this.threadName = threadName;
			return this;
		}

		/** Copied into a {@link ThrowableInfo} right away, on the calling thread. */
		public Builder throwable(Throwable throwable) {
			this.exception = ThrowableInfo.of(throwable);
			return this;
		}

		public Builder exception(ThrowableInfo exception) {
			this.exception = exception;
			return this;
		}

		public Builder context(Map<String, String> context) {
			this.context = context;
			return this;
		}

		public static Builder builder() {
			return new Builder();
		}

		public static LogEvent.Builder from(LogEvent event) {
			return new LogEvent.Builder()
					.timestamp(event.timestamp())
					.level(event.level())
					.loggerName(event.loggerName())
					.message(event.message())
					.threadName(event.threadName())
					.exception(event.exception())
					.context(event.context());
		}

		public LogEvent build() {
			return new LogEvent(timestamp, level, loggerName, message, threadName, exception, context);
		}
	}

}
