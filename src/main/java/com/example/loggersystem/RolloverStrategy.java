package com.example.loggersystem;

import java.io.IOException;

/**
 * Strategy that decides WHAT happens to a finished file: give it an archive name, compress it,
 * delete old archives. {@link TriggeringPolicy} decides WHEN.
 *
 * <p>The sink calls this under its lock, after closing the file, and afterwards opens whatever is at
 * the same path for appending. So if this fails before moving the file, nothing is lost: the sink
 * keeps writing to the same file and asks again on the next triggering event. Anything slow belongs
 * on a background thread, not here.
 *
 * <p>The sink that uses a strategy owns it and closes it, which lets a strategy with a background
 * thread finish its work first.
 */
@FunctionalInterface
public interface RolloverStrategy extends AutoCloseable {

	void rollOver(ActiveFile finished) throws IOException;

	/** Nothing to clean up by default. */
	@Override
	default void close() {
	}
}
