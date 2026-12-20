package com.example.loggersystem;

/**
 * Strategy that decides what a log event LOOKS like (plain text, JSON...).
 * A {@link LogSink} decides WHERE it goes. Keeping the two apart means any sink can be
 * combined with any layout, without a subclass per combination.
 *
 * <p>Return the text without a trailing line separator; the sink adds it.
 * Implementations must be thread-safe: a sink may be called from many threads at once.
 */
@FunctionalInterface
public interface LogLayout {

	String render(LogEvent event);
}
