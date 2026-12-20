package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * The registry: one {@link Logger} per name, all writing to the sinks this manager owns.
 *
 * <pre>
 * try (var manager = new LoggerManager(LoggingMode.ASYNCHRONOUS, LogLevel.INFO, sinks)) {
 *     Logger log = manager.getLogger(PaymentService.class);   // same instance on every call
 * }
 * </pre>
 *
 * <p><b>A plain class, not a global Singleton.</b> Create one per application (in {@code main}, or
 * let Spring create it as a bean) and pass it to whoever needs it. Every test can create its own,
 * so tests never leak state into each other.
 *
 * <p><b>Registry vs factory.</b> {@link LoggerFactory} knows HOW to build a logger; this class knows
 * WHETHER one was already built for a name, and hands out that same instance.
 *
 * <p><b>Ownership.</b> The manager owns the sinks it is given (like Logback's LoggerContext).
 * {@link #close()} closes every logger first, so asynchronous ones drain into still-open sinks,
 * and then every sink.
 */
public final class LoggerManager implements AutoCloseable {
	private final LoggingMode mode;
	private final LogLevel defaultLevel;
	private final List<LogSink> sinks;
	private final ConcurrentMap<String, Logger> loggers = new ConcurrentHashMap<>();
	private final Object lifecycleLock = new Object();
	private volatile boolean closed;

	public LoggerManager(LoggingMode mode, LogLevel defaultLevel, List<LogSink> sinks) {
		this.mode = Objects.requireNonNull(mode, "mode");
		this.defaultLevel = Objects.requireNonNull(defaultLevel, "defaultLevel");
		this.sinks = List.copyOf(sinks);
		if (this.sinks.isEmpty()) {
			throw new IllegalArgumentException("At least one log sink is required");
		}
	}

	public Logger getLogger(Class<?> type) {
		return getLogger(type.getName());
	}

	public Logger getLogger(String name) {
		Objects.requireNonNull(name, "name");
		ensureOpen();

		// Fast path, no lock: after the first call for a name, every lookup is a plain map read.
		Logger existing = loggers.get(name);
		if (existing != null) {
			return existing;
		}

		// Slow path, only when a logger is created. The lock makes "check closed, then create"
		// one atomic step, so close() can never miss a logger created at the same moment.
		// computeIfAbsent guarantees the logger for a name is created exactly once.
		synchronized (lifecycleLock) {
			ensureOpen();
			return loggers.computeIfAbsent(name, this::createLogger);
		}
	}

	private Logger createLogger(String name) {
		return LoggerFactory.create(name, mode, defaultLevel, sinks);
	}

	/**
	 * Closes every logger, then every sink. A failure while closing one of them doesn't stop the
	 * others from being closed; the first failure is rethrown at the end, the rest are attached
	 * to it as suppressed exceptions.
	 */
	@Override
	public void close() {
		synchronized (lifecycleLock) {
			if (closed) {
				return;
			}
			closed = true;
		}

		RuntimeException failure = null;
		for (Logger logger : loggers.values()) {
			failure = closeQuietly(logger, failure);
		}
		for (LogSink sink : sinks) {
			failure = closeQuietly(sink, failure);
		}
		if (failure != null) {
			throw failure;
		}
	}

	private static RuntimeException closeQuietly(AutoCloseable resource, RuntimeException earlierFailure) {
		try {
			resource.close();
			return earlierFailure;
		} catch (Exception exception) {
			RuntimeException failure = exception instanceof RuntimeException runtime
					? runtime
					: new IllegalStateException("Failed to close " + resource, exception);
			if (earlierFailure == null) {
				return failure;
			}
			earlierFailure.addSuppressed(failure);
			return earlierFailure;
		}
	}

	private void ensureOpen() {
		if (closed) {
			throw new IllegalStateException("LoggerManager is closed");
		}
	}
}
