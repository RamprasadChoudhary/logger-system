package com.example.loggersystem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * An exception turned into plain, immutable data when the event is created: its type, message,
 * stack frames, cause and suppressed exceptions.
 *
 * <p><b>Why not keep the Throwable?</b>
 * <ul>
 * <li>A Throwable only becomes text when a layout prints it, so decorators such as
 * {@link MaskingSink} cannot reach its messages, and {@link TextLayout} could not escape them.
 * As data, its messages are treated exactly like the event's message.</li>
 * <li>A Throwable is mutable (addSuppressed, setStackTrace...). An event waiting in an async queue
 * could change after it was logged; this copy cannot.</li>
 * <li>Data can later be serialized (a network or Kafka sink); a live Throwable is awkward to.</li>
 * </ul>
 * Logback's ThrowableProxy and Log4j2's ThrowableProxy exist for the same reasons.
 *
 * @param message  null when the exception has none, as with {@code new NullPointerException()}
 * @param cause    null when there is none
 */
public record ThrowableInfo(
		String type,
		String message,
		List<StackTraceElement> frames,
		ThrowableInfo cause,
		List<ThrowableInfo> suppressed) {

	public ThrowableInfo {
		Objects.requireNonNull(type, "type");
		frames = List.copyOf(frames);
		suppressed = suppressed == null ? List.of() : List.copyOf(suppressed);
	}

	/** Copies the whole tree. Null in, null out. */
	public static ThrowableInfo of(Throwable throwable) {
		if (throwable == null) {
			return null;
		}
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		return copy(throwable, seen);
	}

	/**
	 * Cause chains can loop, and one exception can appear twice. Java prints "[CIRCULAR REFERENCE]"
	 * for a repeat; we leave the repeat out, so copying always ends. The cause is copied before the
	 * suppressed ones, so if something must be left out it is never the cause.
	 */
	private static ThrowableInfo copy(Throwable throwable, Set<Throwable> seen) {
		seen.add(throwable);

		Throwable rawCause = throwable.getCause();
		ThrowableInfo cause = rawCause == null || seen.contains(rawCause) ? null : copy(rawCause, seen);

		List<ThrowableInfo> suppressed = new ArrayList<>();
		for (Throwable each : throwable.getSuppressed()) {
			if (!seen.contains(each)) {
				suppressed.add(copy(each, seen));
			}
		}

		return new ThrowableInfo(
				throwable.getClass().getName(),
				throwable.getLocalizedMessage(), // what Throwable.toString() and printStackTrace use
				List.of(throwable.getStackTrace()),
				cause,
				suppressed);
	}

	/**
	 * The same tree with {@code change} applied to every message, causes and suppressed included.
	 * Returns this very instance when no message changed, so callers can detect "nothing to do".
	 */
	public ThrowableInfo withMessages(UnaryOperator<String> change) {
		String newMessage = message == null ? null : change.apply(message);
		ThrowableInfo newCause = cause == null ? null : cause.withMessages(change);
		List<ThrowableInfo> newSuppressed = suppressed.stream().map(each -> each.withMessages(change)).toList();

		boolean unchanged = Objects.equals(newMessage, message)
				&& newCause == cause
				&& sameInstances(newSuppressed, suppressed);
		return unchanged ? this : new ThrowableInfo(type, newMessage, frames, newCause, newSuppressed);
	}

	/** "java.lang.IllegalStateException: card declined", exactly like Throwable.toString(). */
	String header() {
		return message == null ? type : type + ": " + message;
	}

	private static boolean sameInstances(List<ThrowableInfo> first, List<ThrowableInfo> second) {
		for (int index = 0; index < first.size(); index++) {
			if (first.get(index) != second.get(index)) {
				return false;
			}
		}
		return true;
	}
}
