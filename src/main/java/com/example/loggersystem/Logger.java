package com.example.loggersystem;

import java.util.function.Supplier;

/**
 * The facade client code talks to.
 *
 * <p>Every level method below only <em>delegates</em> to one of the two central {@code log}
 * methods. Those are the only place where the level check happens, so a new overload can't
 * forget it, and a disabled call never formats arguments or runs a supplier (NFR-1).
 *
 * <p>Each level has the same four forms:
 * <pre>
 * info("Server started")                   plain message, used as-is
 * info("User {} paid {}", userId, amount)  {} placeholders, filled only if INFO is enabled
 * info("Payment failed", exception)        message plus the exception's stack trace
 * info(() -> expensiveDump())              lazy: the supplier runs only if INFO is enabled
 * </pre>
 */
public interface Logger extends AutoCloseable {

	/**
	 * Central method for text messages. If {@code args} is null the message is used exactly as
	 * given; otherwise its {} placeholders are filled from {@code args}.
	 *
	 * @param throwable may be null
	 */
	void log(LogLevel level, String format, Object[] args, Throwable throwable);

	/**
	 * Central method for lazy messages. {@code message.get()} runs only if the level is enabled.
	 *
	 * @param throwable may be null
	 */
	void log(LogLevel level, Supplier<String> message, Throwable throwable);

	boolean isEnabled(LogLevel level);

	default void log(LogLevel level, String message) {
		log(level, message, null, null);
	}

	// ---- TRACE ---------------------------------------------------------------

	default void trace(String message) {
		log(LogLevel.TRACE, message, null, null);
	}

	default void trace(String format, Object... args) {
		log(LogLevel.TRACE, format, args, null);
	}

	default void trace(String message, Throwable throwable) {
		log(LogLevel.TRACE, message, null, throwable);
	}

	default void trace(Supplier<String> message) {
		log(LogLevel.TRACE, message, null);
	}

	// ---- DEBUG ---------------------------------------------------------------

	default void debug(String message) {
		log(LogLevel.DEBUG, message, null, null);
	}

	default void debug(String format, Object... args) {
		log(LogLevel.DEBUG, format, args, null);
	}

	default void debug(String message, Throwable throwable) {
		log(LogLevel.DEBUG, message, null, throwable);
	}

	default void debug(Supplier<String> message) {
		log(LogLevel.DEBUG, message, null);
	}

	// ---- INFO ----------------------------------------------------------------

	default void info(String message) {
		log(LogLevel.INFO, message, null, null);
	}

	default void info(String format, Object... args) {
		log(LogLevel.INFO, format, args, null);
	}

	default void info(String message, Throwable throwable) {
		log(LogLevel.INFO, message, null, throwable);
	}

	default void info(Supplier<String> message) {
		log(LogLevel.INFO, message, null);
	}

	// ---- WARN ----------------------------------------------------------------

	default void warn(String message) {
		log(LogLevel.WARN, message, null, null);
	}

	default void warn(String format, Object... args) {
		log(LogLevel.WARN, format, args, null);
	}

	default void warn(String message, Throwable throwable) {
		log(LogLevel.WARN, message, null, throwable);
	}

	default void warn(Supplier<String> message) {
		log(LogLevel.WARN, message, null);
	}

	// ---- ERROR ---------------------------------------------------------------

	default void error(String message) {
		log(LogLevel.ERROR, message, null, null);
	}

	default void error(String format, Object... args) {
		log(LogLevel.ERROR, format, args, null);
	}

	default void error(String message, Throwable throwable) {
		log(LogLevel.ERROR, message, null, throwable);
	}

	default void error(Supplier<String> message) {
		log(LogLevel.ERROR, message, null);
	}

	// ---- FATAL ---------------------------------------------------------------

	default void fatal(String message) {
		log(LogLevel.FATAL, message, null, null);
	}

	default void fatal(String format, Object... args) {
		log(LogLevel.FATAL, format, args, null);
	}

	default void fatal(String message, Throwable throwable) {
		log(LogLevel.FATAL, message, null, throwable);
	}

	default void fatal(Supplier<String> message) {
		log(LogLevel.FATAL, message, null);
	}

	@Override
	void close();
}
