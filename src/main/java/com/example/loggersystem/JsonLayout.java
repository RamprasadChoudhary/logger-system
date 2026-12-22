package com.example.loggersystem;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * One JSON object per event, on a single line ("JSON Lines"), ready for log tools such as
 * ELK, Loki or Google Cloud Logging:
 *
 * <pre>
 * {"timestamp":"2026-12-20T10:15:30Z","level":"ERROR","logger":"payment","thread":"http-1",
 *  "message":"Payment failed","context":{"traceId":"abc"},
 *  "exception":{"type":"java.lang.IllegalStateException","message":"card declined","stackTrace":"..."}}
 * </pre>
 *
 * "context" and "exception" are only written when present. Context keys are sorted, so the same
 * event always produces the same text.
 *
 * <p>Written by hand on purpose: a logging library sits at the bottom of every dependency tree,
 * so it should not force a JSON library (and its version) onto every application. The escaping
 * rules of RFC 8259 are small and fully covered by tests that parse the output with Jackson.
 *
 * Stateless, so one instance can be shared.
 */
public final class JsonLayout implements LogLayout {

	@Override
	public String render(LogEvent event) {
		StringBuilder json = new StringBuilder(256).append('{');
		appendField(json, "timestamp", event.timestamp().toString());
		json.append(',');
		appendField(json, "level", event.level().toString());
		json.append(',');
		appendField(json, "logger", event.loggerName());
		json.append(',');
		appendField(json, "thread", event.threadName());
		json.append(',');
		appendField(json, "message", event.message());

		if (!event.context().isEmpty()) {
			json.append(',');
			appendContext(json, event.context());
		}
		if (event.exception() != null) {
			json.append(',');
			appendException(json, event.exception());
		}
		return json.append('}').toString();
	}

	private static void appendContext(StringBuilder json, Map<String, String> context) {
		appendString(json, "context");
		json.append(":{");
		boolean first = true;
		for (Map.Entry<String, String> entry : new TreeMap<>(context).entrySet()) {
			if (!first) {
				json.append(',');
			}
			appendField(json, entry.getKey(), entry.getValue());
			first = false;
		}
		json.append('}');
	}

	private static void appendException(StringBuilder json, ThrowableInfo exception) {
		appendString(json, "exception");
		json.append(":{");
		appendField(json, "type", exception.type());
		json.append(',');
		appendField(json, "message", exception.message());
		json.append(',');
		// No escaping here: appendField JSON-escapes the whole stack trace string.
		appendField(json, "stackTrace", StackTraces.render(exception, UnaryOperator.identity()));
		json.append('}');
	}

	/** Writes "name":"value", or "name":null when the value is null. */
	private static void appendField(StringBuilder json, String name, String value) {
		appendString(json, name);
		json.append(':');
		if (value == null) {
			json.append("null");
		} else {
			appendString(json, value);
		}
	}

	/**
	 * Writes a JSON string with the escaping RFC 8259 requires: quote, backslash and every control
	 * character below U+0020. Everything else, including non-ASCII text, is written as-is.
	 */
	private static void appendString(StringBuilder json, String value) {
		json.append('"');
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '"' -> json.append("\\\"");
				case '\\' -> json.append("\\\\");
				case '\n' -> json.append("\\n");
				case '\r' -> json.append("\\r");
				case '\t' -> json.append("\\t");
				case '\b' -> json.append("\\b");
				case '\f' -> json.append("\\f");
				default -> {
					if (c < 0x20) {
						json.append(String.format("\\u%04x", (int) c));
					} else {
						json.append(c);
					}
				}
			}
		}
		json.append('"');
	}
}
