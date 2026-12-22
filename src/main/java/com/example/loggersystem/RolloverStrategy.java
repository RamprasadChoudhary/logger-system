package com.example.loggersystem;

import java.io.IOException;

/**
 * Strategy that decides WHAT happens to a finished file: give it an archive name and, later, delete
 * or compress old archives. {@link TriggeringPolicy} decides WHEN.
 *
 * <p>The sink calls this under its lock, after closing the file, and afterwards opens whatever is at
 * the same path for appending. So if this fails before moving the file, nothing is lost: the sink
 * keeps writing to the same file and asks again on the next triggering event.
 */
@FunctionalInterface
public interface RolloverStrategy {

	void rollOver(ActiveFile finished) throws IOException;
}
