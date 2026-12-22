package com.example.loggersystem;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * Which {@link LoggerManager} static loggers use right now. The logic behind the static
 * {@link Loggers} facade, kept in an ordinary object so it can be tested without JVM-wide state.
 *
 * <ul>
 * <li>The most recently bound manager that is still open is used.</li>
 * <li>A closed manager is never used; it is dropped the next time it is looked at. So nothing has
 * to remember to unbind, and contexts may close in any order.</li>
 * <li>With no open manager, the fallback is used: an event is never lost, and a log call never throws.</li>
 * </ul>
 */
final class LoggerBindings {
	private final Supplier<LoggerManager> fallback;
	private final ConcurrentMap<String, StaticLogger> loggers = new ConcurrentHashMap<>();

	/** Newest first. Guarded by itself; changes only on bind and when a closed manager is dropped. */
	private final Deque<LoggerManager> bound = new ArrayDeque<>();

	/** The first entry of {@code bound}, read on every log call without a lock. Null when none is bound. */
	private volatile LoggerManager current;

	LoggerBindings(Supplier<LoggerManager> fallback) {
		this.fallback = Objects.requireNonNull(fallback, "fallback");
	}

	/** One logger per name, like the manager. */
	Logger getLogger(String name) {
		Objects.requireNonNull(name, "name");
		return loggers.computeIfAbsent(name, key -> new StaticLogger(key, this));
	}

	/** Makes {@code manager} the one static loggers use, until it closes or another one is bound. */
	void bind(LoggerManager manager) {
		Objects.requireNonNull(manager, "manager");
		synchronized (bound) {
			bound.remove(manager);
			bound.addFirst(manager);
			current = dropClosed();
		}
	}

	/** The manager to use now. The common case is one volatile read and one volatile flag check. */
	LoggerManager manager() {
		LoggerManager manager = current;
		if (manager != null && manager.isClosed()) {
			synchronized (bound) {
				current = dropClosed();
				manager = current;
			}
		}
		return manager != null ? manager : fallback.get();
	}

	/** Called with the lock held. Returns the newest open manager, or null. */
	private LoggerManager dropClosed() {
		bound.removeIf(LoggerManager::isClosed);
		return bound.peekFirst();
	}
}
