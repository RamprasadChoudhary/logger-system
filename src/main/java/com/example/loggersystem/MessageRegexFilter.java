package com.example.loggersystem;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Returns {@code onMatch} when the pattern is found anywhere in the message, NEUTRAL otherwise.
 *
 * <p>Thread-safety: a compiled {@link Pattern} is immutable and can be shared; the {@code Matcher}
 * it creates is not, so a fresh one is made for every event.
 */
public final class MessageRegexFilter implements LogFilter {
	private final Pattern pattern;
	private final FilterDecision onMatch;

	public MessageRegexFilter(Pattern pattern, FilterDecision onMatch) {
		this.pattern = Objects.requireNonNull(pattern, "pattern");
		this.onMatch = Objects.requireNonNull(onMatch, "onMatch");
	}

	@Override
	public FilterDecision decide(LogEvent event) {
		return pattern.matcher(event.message()).find() ? onMatch : FilterDecision.NEUTRAL;
	}
}
