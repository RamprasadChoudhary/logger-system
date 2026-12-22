package com.example.loggersystem;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * The registry: one {@link Logger} per name, all writing to the sinks this manager owns.
 *
 * <pre>
 * var file = new AsyncSink(new FileLogSink(path), 8192, OverflowPolicy.DISCARD_BELOW_WARN);
 * try (var manager = new LoggerManager(LogLevel.INFO, List.of(file))) {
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
 *
 * <p><b>Failures.</b> A sink that throws never reaches the caller. Every logger reports it to the
 * manager's one error handler (by default printed to stderr, throttled) and carries on with the
 * other sinks.
 *
 * <p><b>Levels and the name hierarchy.</b> Names form a tree by their dots: {@code com.app} is the
 * parent of {@code com.app.payment}. A logger without its own level inherits the level of its
 * nearest ancestor that has one, and finally the root level. Levels can change at runtime.
 * The work happens when a level CHANGES (rare): the affected loggers get their new effective level
 * pushed into them. Checking a level (millions of times a second) stays a single field read.
 */
public final class LoggerManager implements AutoCloseable {
	/** Only set by the deprecated constructor; null means plain synchronous loggers. */
	@SuppressWarnings("removal")
	private final LoggingMode mode;
	private final List<LogSink> sinks;
	/** Counts the events logged per level, for metrics (FR-15). */
	private final EventCounter eventCounter = new EventCounter();
	/** What every logger writes to: the counter first, then the real sinks. Only {@code sinks} are closed. */
	private final List<LogSink> loggerSinks;
	/** Shared by all loggers, so the throttle sees every failure, not one budget per logger. */
	private final Consumer<RuntimeException> errorHandler;
	private final ConcurrentMap<String, AbstractLogger> loggers = new ConcurrentHashMap<>();
	/** Levels set explicitly with setLevel, by logger name. Everything else is inherited. */
	private final ConcurrentMap<String, LogLevel> configuredLevels = new ConcurrentHashMap<>();
	/** Guards logger creation, level changes and closing, so they never interleave. */
	private final Object lifecycleLock = new Object();
	private volatile LogLevel rootLevel;
	private volatile boolean closed;

	/**
	 * Wrap a sink in {@link AsyncSink} to keep it off the logging threads. Sink failures are printed
	 * to stderr by a {@link ThrottledErrorHandler}.
	 */
	public LoggerManager(LogLevel rootLevel, List<LogSink> sinks) {
		this(rootLevel, sinks, new ThrottledErrorHandler(System.err));
	}

	/** Every logger of this manager reports sink failures to {@code errorHandler}. */
	public LoggerManager(LogLevel rootLevel, List<LogSink> sinks, Consumer<RuntimeException> errorHandler) {
		this(rootLevel, sinks, errorHandler, null);
	}

	/** @deprecated Use {@link #LoggerManager(LogLevel, List)}; wrap sinks in {@link AsyncSink} for async. */
	@Deprecated(since = "0.0.1", forRemoval = true)
	@SuppressWarnings("removal")
	public LoggerManager(LoggingMode mode, LogLevel rootLevel, List<LogSink> sinks) {
		this(rootLevel, sinks, new ThrottledErrorHandler(System.err), Objects.requireNonNull(mode, "mode"));
	}

	/** Shared by the public constructors; {@code mode} is null except for the deprecated one. */
	@SuppressWarnings("removal")
	private LoggerManager(
			LogLevel rootLevel,
			List<LogSink> sinks,
			Consumer<RuntimeException> errorHandler,
			LoggingMode mode) {
		this.mode = mode;
		this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
		this.rootLevel = Objects.requireNonNull(rootLevel, "rootLevel");
		this.sinks = List.copyOf(sinks);
		if (this.sinks.isEmpty()) {
			throw new IllegalArgumentException("At least one log sink is required");
		}
		this.loggerSinks = Stream.concat(Stream.of(eventCounter), this.sinks.stream()).toList();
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

	@SuppressWarnings("removal")
	private AbstractLogger createLogger(String name) {
		LogLevel level = effectiveLevel(name);
		return mode == null
				? LoggerFactory.createManaged(name, level, loggerSinks, errorHandler)
				: LoggerFactory.createManaged(name, mode, level, loggerSinks, errorHandler);
	}

	/** Gives {@code name} and all its descendants this level, unless a descendant has its own. */
	public void setLevel(String name, LogLevel level) {
		requireLoggerName(name);
		Objects.requireNonNull(level, "level");
		synchronized (lifecycleLock) {
			ensureOpen();
			configuredLevels.put(name, level);
			refreshLevels(name);
		}
	}

	/** Removes the level set for {@code name}; it (and its descendants) inherit again. */
	public void clearLevel(String name) {
		requireLoggerName(name);
		synchronized (lifecycleLock) {
			ensureOpen();
			configuredLevels.remove(name);
			refreshLevels(name);
		}
	}

	/** The level of every logger that neither has nor inherits an explicit level. */
	public void setRootLevel(LogLevel level) {
		Objects.requireNonNull(level, "level");
		synchronized (lifecycleLock) {
			ensureOpen();
			rootLevel = level;
			loggers.forEach((name, logger) -> logger.setMinimumLevel(effectiveLevel(name)));
		}
	}

	/**
	 * The level a logger with this name has (or would have): its own level if one was set,
	 * otherwise the nearest ancestor's ("com.app.payment" → "com.app" → "com"), otherwise root.
	 */
	public LogLevel effectiveLevel(String name) {
		requireLoggerName(name);
		String current = name;
		while (true) {
			LogLevel configured = configuredLevels.get(current);
			if (configured != null) {
				return configured;
			}
			int lastDot = current.lastIndexOf('.');
			if (lastDot < 0) {
				return rootLevel;
			}
			current = current.substring(0, lastDot);
		}
	}

	/** Names of every logger created so far: a copy, for admin screens such as Actuator. */
	public Set<String> loggerNames() {
		return Set.copyOf(loggers.keySet());
	}

	/** The levels set on purpose with setLevel, by name; inherited levels are not in it. A copy. */
	public Map<String, LogLevel> configuredLevels() {
		return Map.copyOf(configuredLevels);
	}

	public LogLevel rootLevel() {
		return rootLevel;
	}

	/** How many events all loggers of this manager have logged at {@code level} so far (FR-15). */
	public long eventCount(LogLevel level) {
		return eventCounter.count(level);
	}

	/** True once close() has started. A closed manager hands out no loggers. */
	public boolean isClosed() {
		return closed;
	}

	/** Recomputes the level of {@code name} and its descendants. Called with the lock held. */
	private void refreshLevels(String name) {
		String childPrefix = name + ".";
		loggers.forEach((loggerName, logger) -> {
			if (loggerName.equals(name) || loggerName.startsWith(childPrefix)) {
				logger.setMinimumLevel(effectiveLevel(loggerName));
			}
		});
	}

	private static void requireLoggerName(String name) {
		Objects.requireNonNull(name, "name");
		if (name.isBlank()) {
			throw new IllegalArgumentException("Logger name must not be blank; use setRootLevel for the root");
		}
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
