package com.example.loggersystem;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The MDC (Mapped Diagnostic Context): key/value pairs attached to every event logged by the
 * current thread, such as a request id, without passing them through every method.
 *
 * <pre>
 * try (var scope = LogContext.put("requestId", requestId)) {
 *     handle(request);              // every log line in here carries requestId
 * }                                 // removed again, even if handle() threw
 * </pre>
 *
 * <p><b>Why a ThreadLocal.</b> A server handles one request per thread at a time, so "the current
 * thread" is a good stand-in for "the current request". Each thread has its own map, so threads
 * never see each other's values.
 *
 * <p><b>Why scopes instead of put/remove.</b> Threads are pooled and reused. A value that is never
 * removed leaks into the next request served by that thread, which puts one user's id in another
 * user's log lines. {@code put} returns a {@link Scope}, and try-with-resources closes it even when
 * an exception is thrown. Closing restores the key's previous value, so nested scopes work.
 *
 * <p><b>Copy-on-write.</b> The map in the ThreadLocal is immutable and replaced on every change.
 * Changes are rare (a few per request); reads happen on every log call. So {@link #current()}
 * copies nothing, and {@link LogEvent} can keep the same instance: Map.copyOf returns an immutable
 * map as it is. Log4j2's default ThreadContext map works the same way.
 */
public final class LogContext {
	/** Holds no entry at all while the context is empty, so idle pooled threads keep nothing. */
	private static final ThreadLocal<Map<String, String>> CURRENT = new ThreadLocal<>();

	private LogContext() {
	}

	/** Adds or replaces {@code key} for the current thread until the returned scope is closed. */
	public static Scope put(String key, String value) {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(value, "value");
		if (key.isBlank()) {
			throw new IllegalArgumentException("key must not be blank");
		}
		String previous = current().get(key);
		replace(key, value);
		return new Scope(key, previous);
	}

	/** The current thread's context: an immutable snapshot that later changes never affect. */
	public static Map<String, String> current() {
		Map<String, String> context = CURRENT.get();
		return context == null ? Map.of() : context;
	}

	/** Builds the next immutable map. A null value removes the key. */
	private static void replace(String key, String valueOrNull) {
		Map<String, String> next = new HashMap<>(current());
		if (valueOrNull == null) {
			next.remove(key);
		} else {
			next.put(key, valueOrNull);
		}

		if (next.isEmpty()) {
			CURRENT.remove();
		} else {
			CURRENT.set(Map.copyOf(next));
		}
	}

	/** Undoes one {@link #put}. Must be closed on the thread that opened it. */
	public static final class Scope implements AutoCloseable {
		private final String key;
		private final String previousValue;
		private boolean closed;

		private Scope(String key, String previousValue) {
			this.key = key;
			this.previousValue = previousValue;
		}

		/** Restores the key's previous value, or removes it. Closing twice does nothing. */
		@Override
		public void close() {
			if (closed) {
				return;
			}
			closed = true;
			replace(key, previousValue);
		}
	}
}
