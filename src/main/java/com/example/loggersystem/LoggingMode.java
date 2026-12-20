package com.example.loggersystem;

/**
 * @deprecated Loggers are always synchronous now. To keep slow sinks off the caller's thread, wrap
 *             the sink instead: {@code new AsyncSink(sink, capacity, policy)}. That gives one worker
 *             thread per sink (not per logger) and a choice of {@link OverflowPolicy}.
 *             Use the factory and manager methods that take no mode. Will be removed.
 */
@Deprecated(since = "0.0.1", forRemoval = true)
public enum LoggingMode {
	SYNCHRONOUS,
	ASYNCHRONOUS
}
