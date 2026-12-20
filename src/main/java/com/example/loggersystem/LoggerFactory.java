package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Builds standalone loggers. Most applications should use {@link LoggerManager} instead, which
 * hands out one shared logger per name.
 *
 * <p>A sink that fails never throws into the caller: the failure goes to an error handler. Unless
 * you pass one, that is a {@link ThrottledErrorHandler} printing to stderr.
 */
public final class LoggerFactory {
	private static final int DEFAULT_QUEUE_CAPACITY = 1024;
	/** Stateless, so every logger can share one instance. */
	private static final MessageFormatter DEFAULT_MESSAGE_FORMATTER = new PlaceholderMessageFormatter();

	private LoggerFactory() {
	}

	/** A logger writing to the console. */
	public static Logger create(String name, LogLevel minimumLevel) {
		return create(name, minimumLevel, List.of(new StdoutLogSink()));
	}

	/** A logger writing to the given sinks. Wrap a sink in {@link AsyncSink} to make it asynchronous. */
	public static Logger create(String name, LogLevel minimumLevel, List<LogSink> sinks) {
		return create(name, minimumLevel, sinks, defaultErrorHandler());
	}

	/** Like {@link #create(String, LogLevel, List)}, reporting sink failures to {@code errorHandler}. */
	public static Logger create(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			Consumer<RuntimeException> errorHandler) {
		return createManaged(name, minimumLevel, sinks, errorHandler);
	}

	/** For {@link LoggerManager}: typed as {@link AbstractLogger} so the manager can change its level. */
	static AbstractLogger createManaged(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			Consumer<RuntimeException> errorHandler) {
		return new SynchronousLogger(name, minimumLevel, sinks, DEFAULT_MESSAGE_FORMATTER, errorHandler);
	}

	/** A new one per call: the throttle keeps state, and sharing it globally would be a hidden Singleton. */
	private static Consumer<RuntimeException> defaultErrorHandler() {
		return new ThrottledErrorHandler(System.err);
	}

	// ---- Deprecated: kept working until removal, so existing callers don't break -----------------

	/** @deprecated Use {@link #create(String, LogLevel)}. */
	@Deprecated(since = "0.0.1", forRemoval = true)
	@SuppressWarnings("removal")
	public static Logger create(String name, LoggingMode mode, LogLevel minimumLevel) {
		return create(name, mode, minimumLevel, List.of(new StdoutLogSink()));
	}

	/** @deprecated Use {@link #create(String, LogLevel, List)}; wrap sinks in {@link AsyncSink} for async. */
	@Deprecated(since = "0.0.1", forRemoval = true)
	@SuppressWarnings("removal")
	public static Logger create(String name, LoggingMode mode, LogLevel minimumLevel, List<LogSink> sinks) {
		return create(name, mode, minimumLevel, sinks, DEFAULT_QUEUE_CAPACITY, defaultErrorHandler());
	}

	/**
	 * @deprecated Use {@link #create(String, LogLevel, List)} with
	 *             {@code new AsyncSink(sink, queueCapacity, policy, errorHandler)}.
	 */
	@Deprecated(since = "0.0.1", forRemoval = true)
	@SuppressWarnings("removal")
	public static Logger create(
			String name,
			LoggingMode mode,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			int queueCapacity,
			Consumer<RuntimeException> errorHandler) {
		return createManaged(name, mode, minimumLevel, sinks, queueCapacity, errorHandler);
	}

	/** @deprecated Only for the deprecated {@link LoggerManager} constructor. */
	@Deprecated(since = "0.0.1", forRemoval = true)
	@SuppressWarnings("removal")
	static AbstractLogger createManaged(
			String name,
			LoggingMode mode,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			Consumer<RuntimeException> errorHandler) {
		return createManaged(name, mode, minimumLevel, sinks, DEFAULT_QUEUE_CAPACITY, errorHandler);
	}

	@SuppressWarnings("removal")
	private static AbstractLogger createManaged(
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
			case SYNCHRONOUS -> createManaged(name, minimumLevel, sinks, errorHandler);
			case ASYNCHRONOUS -> new AsynchronousLogger(
					name, minimumLevel, sinks, queueCapacity, errorHandler, DEFAULT_MESSAGE_FORMATTER);
		};
	}
}
