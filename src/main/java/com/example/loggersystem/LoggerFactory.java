package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public final class LoggerFactory {
	private static final int DEFAULT_QUEUE_CAPACITY = 1024;
	private static final Consumer<RuntimeException> DEFAULT_ERROR_HANDLER =
			exception -> exception.printStackTrace(System.err);
	/** Stateless, so every logger can share one instance. */
	private static final MessageFormatter DEFAULT_MESSAGE_FORMATTER = new PlaceholderMessageFormatter();

	private LoggerFactory() {
	}

	public static Logger create(String name, LoggingMode mode, LogLevel minimumLevel) {
		return create(name, mode, minimumLevel, List.of(new StdoutLogSink()));
	}

	public static Logger create(String name, LoggingMode mode, LogLevel minimumLevel, List<LogSink> sinks) {
		return create(name, mode, minimumLevel, sinks, DEFAULT_QUEUE_CAPACITY, DEFAULT_ERROR_HANDLER);
	}

	public static Logger create(
			String name,
			LoggingMode mode,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			int queueCapacity,
			Consumer<RuntimeException> errorHandler) {
		return build(name, mode, minimumLevel, sinks, queueCapacity, errorHandler);
	}

	/**
	 * For {@link LoggerManager}: same as {@code create}, but typed as {@link AbstractLogger} so the
	 * manager can change the logger's level later. Not public: application code never needs it.
	 */
	static AbstractLogger createManaged(String name, LoggingMode mode, LogLevel minimumLevel, List<LogSink> sinks) {
		return build(name, mode, minimumLevel, sinks, DEFAULT_QUEUE_CAPACITY, DEFAULT_ERROR_HANDLER);
	}

	private static AbstractLogger build(
			String name,
			LoggingMode mode,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			int queueCapacity,
			Consumer<RuntimeException> errorHandler) {
		Objects.requireNonNull(mode, "mode");
		Objects.requireNonNull(errorHandler, "errorHandler");
		if (queueCapacity < 1) {
			throw new IllegalArgumentException("queueCapacity must be positive");
		}

		return switch (mode) {
			case SYNCHRONOUS ->
					new SynchronousLogger(name, minimumLevel, sinks, DEFAULT_MESSAGE_FORMATTER);
			case ASYNCHRONOUS -> new AsynchronousLogger(
					name, minimumLevel, sinks, queueCapacity, errorHandler, DEFAULT_MESSAGE_FORMATTER);
		};
	}
}
