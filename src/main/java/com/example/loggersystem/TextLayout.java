package com.example.loggersystem;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Human-readable, one line per event, followed by the full stack trace (including the
 * "Caused by:" chain) when the event carries an exception:
 *
 * <pre>
 * 2026-12-20T10:15:30Z [ERROR] [payment] [http-1] Payment failed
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
				+ event.message();

		Throwable throwable = event.throwable();
		if (throwable == null) {
			return line;
		}
		return line + System.lineSeparator() + stackTraceOf(throwable);
	}

	private static String stackTraceOf(Throwable throwable) {
		StringWriter text = new StringWriter();
		throwable.printStackTrace(new PrintWriter(text));
		return text.toString().stripTrailing();
	}
}
