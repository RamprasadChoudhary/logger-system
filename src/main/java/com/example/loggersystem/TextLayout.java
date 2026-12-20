package com.example.loggersystem;

import java.util.Map;
import java.util.TreeMap;

/**
 * Human-readable, one line per event, followed by the full stack trace (including the
 * "Caused by:" chain) when the event carries an exception:
 *
 * <pre>
 * 2026-12-20T10:15:30Z [ERROR] [payment] [http-1] {requestId=abc-123} Payment failed
 * java.lang.IllegalStateException: card declined
 * 	at com.example.PaymentService.charge(PaymentService.java:42)
 * </pre>
 *
 * Stateless, so one instance can be shared.
 */
public final class TextLayout implements LogLayout {

	@Override
	public String render(LogEvent event) {
		String line = event.timestamp()
				+ " [" + event.level() + "]"
				+ " [" + event.loggerName() + "]"
				+ " [" + event.threadName() + "] "
				+ context(event.context())
				+ event.message();

		Throwable throwable = event.throwable();
		if (throwable == null) {
			return line;
		}
		return line + System.lineSeparator() + StackTraces.of(throwable);
	}

	/** "{requestId=abc-123, userId=42} ", sorted by key; nothing at all when the context is empty. */
	private static String context(Map<String, String> context) {
		return context.isEmpty() ? "" : new TreeMap<>(context) + " ";
	}
}
