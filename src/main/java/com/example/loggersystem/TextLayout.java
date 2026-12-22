package com.example.loggersystem;

import java.util.Map;
import java.util.StringJoiner;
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
 * <p><b>Log injection (NFR-11, CWE-117).</b> In a text log a line break means "new event", so text
 * from users must not contain real ones: a username like {@code "bob\n2026-... Login succeeded for
 * user admin"} would add a forged event to the file. Every field is escaped here, at output time,
 * because what counts as dangerous depends on the format: JSON has its own escaping, done by
 * {@link JsonLayout}. Escaping in the logger or a decorator would escape JSON output twice.
 *
 * <p>Escaped, not removed: {@code \n} stays visible, so the attempt itself is evidence.
 * Backslashes are not doubled, so Windows paths stay readable; the price is that a user who types
 * a literal backslash-n looks the same as an escaped line break.
 *
 * <p>Exception messages are escaped too, in every "Caused by:" and "Suppressed:" line: the
 * exception arrives as {@link ThrowableInfo} data, not as a Throwable that prints itself.
 * Stateless, so one instance can be shared.
 */
public final class TextLayout implements LogLayout {

	@Override
	public String render(LogEvent event) {
		String line = event.timestamp()
				+ " [" + event.level() + "]"
				+ " [" + escape(event.loggerName()) + "]"
				+ " [" + escape(event.threadName()) + "] "
				+ context(event.context())
				+ escape(event.message());

		ThrowableInfo exception = event.exception();
		if (exception == null) {
			return line;
		}
		// Every "type: message" header in the trace (causes, suppressed) is escaped like the message.
		return line + System.lineSeparator() + StackTraces.render(exception, TextLayout::escape);
	}

	/** "{requestId=abc-123, userId=42} ", sorted by key; nothing at all when the context is empty. */
	private static String context(Map<String, String> context) {
		if (context.isEmpty()) {
			return "";
		}
		StringJoiner entries = new StringJoiner(", ", "{", "} ");
		new TreeMap<>(context).forEach((key, value) -> entries.add(escape(key) + "=" + escape(value)));
		return entries.toString();
	}

	/**
	 * Line breaks, tabs, other control characters (such as the ESC that starts terminal escape
	 * sequences) and Unicode line/paragraph separators become visible escape codes.
	 */
	private static String escape(String text) {
		int first = firstUnsafeIndex(text);
		if (first < 0) {
			return text; // fast path: almost every message is plain, and nothing is copied
		}
		StringBuilder escaped = new StringBuilder(text.length() + 16).append(text, 0, first);
		for (int index = first; index < text.length(); index++) {
			char character = text.charAt(index);
			switch (character) {
				case '\n' -> escaped.append("\\n");
				case '\r' -> escaped.append("\\r");
				case '\t' -> escaped.append("\\t");
				default -> {
					if (isUnsafe(character)) {
						escaped.append(String.format("\\u%04x", (int) character));
					} else {
						escaped.append(character);
					}
				}
			}
		}
		return escaped.toString();
	}

	private static int firstUnsafeIndex(String text) {
		for (int index = 0; index < text.length(); index++) {
			if (isUnsafe(text.charAt(index))) {
				return index;
			}
		}
		return -1;
	}

	private static boolean isUnsafe(char character) {
		return Character.isISOControl(character) || character == ' ' || character == ' ';
	}
}
