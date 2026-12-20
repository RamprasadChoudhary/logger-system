package com.example.loggersystem;

/**
 * Destination of log events: decides WHERE an event goes (console, file, Kafka...).
 *
 * <p><b>Ownership:</b> whoever creates a sink closes it. A logger only uses its sinks and never
 * closes them, because the same sink may be shared by several loggers. Close the loggers first
 * (so asynchronous ones drain their queues), then the sinks.
 */
@FunctionalInterface
public interface LogSink extends AutoCloseable {

	void write(LogEvent event);

	/** Releases what this sink opened. Does nothing by default: most sinks hold no resource. */
	@Override
	default void close() {
	}
}
