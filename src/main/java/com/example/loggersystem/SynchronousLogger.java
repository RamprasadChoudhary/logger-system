package com.example.loggersystem;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Writes every event to every sink on the caller's thread.
 *
 * <p><b>Fault isolation (NFR-6).</b> Each sink is a separate compartment (the Bulkhead pattern):
 * a sink that throws is reported to the error handler and skipped, the remaining sinks still get
 * the event, and the caller never sees the exception. Logging must not turn a full disk into a
 * failed payment.
 *
 * <p>Only {@link RuntimeException}s are caught. An {@link Error} such as OutOfMemoryError means the
 * JVM itself is in trouble; hiding it inside a logger would only delay the crash and make it harder
 * to explain. Logback makes the same choice.
 */
final class SynchronousLogger extends AbstractLogger {
	private final Consumer<RuntimeException> errorHandler;

	SynchronousLogger(
			String name,
			LogLevel minimumLevel,
			List<LogSink> sinks,
			MessageFormatter messageFormatter,
			Consumer<RuntimeException> errorHandler) {
		super(name, minimumLevel, sinks, messageFormatter);
		this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
	}

	@Override
	protected void publish(LogEvent event) {
		for (LogSink sink : sinks) {
			try {
				sink.write(event);
			} catch (RuntimeException failure) {
				SinkFailures.report(errorHandler, failure);
			}
		}
	}

	@Override
	public void close() {
		closed.set(true);
	}
}
