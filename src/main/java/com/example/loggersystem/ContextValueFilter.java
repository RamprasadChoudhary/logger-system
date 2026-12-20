package com.example.loggersystem;

import java.util.Objects;

/**
 * Returns {@code onMatch} when the event's context holds {@code key = value}, NEUTRAL otherwise
 * (including when the key is missing). Typical use: ACCEPT everything for one user or trace id
 * while debugging in production.
 */
public final class ContextValueFilter implements LogFilter {
	private final String key;
	private final String value;
	private final FilterDecision onMatch;

	public ContextValueFilter(String key, String value, FilterDecision onMatch) {
		this.key = Objects.requireNonNull(key, "key");
		this.value = Objects.requireNonNull(value, "value");
		this.onMatch = Objects.requireNonNull(onMatch, "onMatch");
	}

	@Override
	public FilterDecision decide(LogEvent event) {
		return value.equals(event.context().get(key)) ? onMatch : FilterDecision.NEUTRAL;
	}
}
