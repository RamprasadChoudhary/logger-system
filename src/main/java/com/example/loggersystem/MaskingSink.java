package com.example.loggersystem;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Decorator: hides sensitive data before the wrapped sink sees the event (FR-10).
 *
 * <pre>
 * // the request thread only enqueues; the worker masks, then writes
 * new AsyncSink(new MaskingSink(new FileLogSink(path), MaskingRules.defaults()), 8192, policy)
 * </pre>
 *
 * <ul>
 * <li><b>Per sink.</b> Wrap the sinks that need it: the app log is masked, a locked-down audit sink
 * can keep everything. Masking in the logger would hit every sink; masking in each layout would
 * have to be repeated in every layout.</li>
 * <li><b>Order matters.</b> Inside an {@link AsyncSink}, the regexes run on the worker thread.
 * Outside it, every request thread pays for them.</li>
 * <li><b>Fail closed.</b> If a rule throws, nothing is written: the exception goes to the logger's
 * error handler instead of the unmasked text going to the file.</li>
 * </ul>
 *
 * <p>Masks the message, the context values, and every exception message (causes and suppressed
 * included). Type names and stack frames are code locations, so they are left alone.
 */
public final class MaskingSink implements LogSink {
	private final LogSink delegate;
	private final MaskingRule rule;

	public MaskingSink(LogSink delegate, MaskingRule rule) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.rule = Objects.requireNonNull(rule, "rule");
	}

	@Override
	public void write(LogEvent event) {
		String message = rule.mask(event.message());
		Map<String, String> context = maskValues(event.context());
		ThrowableInfo exception = event.exception() == null ? null : event.exception().withMessages(rule::mask);

		// Most events hold nothing sensitive: pass them on as they are, without building a copy.
		if (message.equals(event.message()) && context == event.context() && exception == event.exception()) {
			delegate.write(event);
			return;
		}
		delegate.write(LogEvent.Builder.from(event)
				.message(message)
				.context(context)
				.exception(exception)
				.build());
	}

	/** The same map when no value changed; otherwise a masked copy. */
	private Map<String, String> maskValues(Map<String, String> context) {
		Map<String, String> masked = null;
		for (Map.Entry<String, String> entry : context.entrySet()) {
			String value = rule.mask(entry.getValue());
			if (!value.equals(entry.getValue())) {
				if (masked == null) {
					masked = new HashMap<>(context);
				}
				masked.put(entry.getKey(), value);
			}
		}
		return masked == null ? context : Map.copyOf(masked);
	}

	/** A decorator owns what it wraps. */
	@Override
	public void close() {
		delegate.close();
	}
}
