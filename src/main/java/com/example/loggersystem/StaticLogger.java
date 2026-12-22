package com.example.loggersystem;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Proxy: the {@link Logger} a static field holds. The field is set once, when its class loads, often
 * before any LoggerManager exists, so this object keeps only a name and finds the real logger on
 * every call: from the bound manager while one is open, from the fallback otherwise.
 *
 * <p>Nothing is copied from the real logger, levels included, so a level changed at runtime (for
 * example through Actuator) applies at once.
 *
 * <p>Known gap: if the manager closes between finding the real logger and writing to it, that one
 * call fails like any call to a closed logger. Only possible during shutdown, for a few nanoseconds.
 */
final class StaticLogger implements Logger {
	private final String name;
	private final LoggerBindings bindings;

	/** The last manager used and its logger, so the common case does not look the name up again. */
	private volatile Target target;

	private record Target(LoggerManager manager, Logger logger) {
	}

	StaticLogger(String name, LoggerBindings bindings) {
		this.name = Objects.requireNonNull(name, "name");
		this.bindings = Objects.requireNonNull(bindings, "bindings");
	}

	private Logger delegate() {
		LoggerManager manager = bindings.manager();
		Target cached = target;
		if (cached == null || cached.manager() != manager) {
			cached = new Target(manager, manager.getLogger(name));
			target = cached;
		}
		return cached.logger();
	}

	@Override
	public void log(LogLevel level, String format, Object[] args, Throwable throwable) {
		delegate().log(level, format, args, throwable);
	}

	@Override
	public void log(LogLevel level, Supplier<String> message, Throwable throwable) {
		delegate().log(level, message, throwable);
	}

	@Override
	public boolean isEnabled(LogLevel level) {
		return delegate().isEnabled(level);
	}

	/** Does nothing: this proxy owns nothing, and the logger behind it is shared by every class with that name. */
	@Override
	public void close() {
	}
}
