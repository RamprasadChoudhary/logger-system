package com.example.loggersystem;

import java.util.Objects;

/**
 * Decorator: gives any sink its own minimum level, without touching that sink's code.
 *
 * <pre>
 * new LevelFilteringSink(new FileLogSink(path), LogLevel.WARN)   // file keeps WARN and above only
 * </pre>
 *
 * It IS a {@link LogSink} (same interface) and HAS a {@link LogSink} (the one it wraps): it adds
 * one behaviour, the level check, and passes everything else through.
 *
 * <p>Note: the logger's own minimum level is checked first, before the message is even built.
 * This sink is a second, later gate. A sink can only narrow what its logger lets through, never widen it.
 *
 * <p>Ownership: like java.io wrappers, this decorator takes over the sink it is given, so closing
 * the decorator closes the wrapped sink.
 */
public final class LevelFilteringSink implements LogSink {
	private final LogSink delegate;
	private final LogLevel minimumLevel;

	public LevelFilteringSink(LogSink delegate, LogLevel minimumLevel) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.minimumLevel = Objects.requireNonNull(minimumLevel, "minimumLevel");
	}

	@Override
	public void write(LogEvent event) {
		if (event.level().isAtLeast(minimumLevel)) {
			delegate.write(event);
		}
	}

	@Override
	public void close() {
		delegate.close();
	}
}
