package com.example.loggersystem;

import java.util.List;
import java.util.Objects;

/**
 * Decorator that puts a {@link FilterChain} in front of any sink: only events the chain accepts
 * reach the wrapped sink.
 *
 * <pre>
 * new FilteringSink(new FileLogSink(path), List.of(
 *         new ContextValueFilter("userId", "VIP-42", FilterDecision.ACCEPT),   // VIPs: everything
 *         new LevelThresholdFilter(LogLevel.WARN)))                            // everyone else: WARN+
 * </pre>
 *
 * Like the other decorators, it takes over the wrapped sink: closing this closes that.
 */
public final class FilteringSink implements LogSink {
	private final LogSink delegate;
	private final FilterChain chain;

	public FilteringSink(LogSink delegate, List<LogFilter> filters) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.chain = new FilterChain(filters);
	}

	@Override
	public void write(LogEvent event) {
		if (chain.accepts(event)) {
			delegate.write(event);
		}
	}

	@Override
	public void close() {
		delegate.close();
	}
}
