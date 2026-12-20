package com.example.loggersystem;

import java.util.Objects;

/**
 * Matches a logger and all its children by dotted name: "org.hibernate" matches "org.hibernate"
 * and "org.hibernate.SQL", but not "org.hibernatex.Tool". Returns {@code onMatch} for a match,
 * NEUTRAL otherwise.
 */
public final class LoggerNameFilter implements LogFilter {
	private final String name;
	private final String childPrefix;
	private final FilterDecision onMatch;

	public LoggerNameFilter(String name, FilterDecision onMatch) {
		this.name = Objects.requireNonNull(name, "name");
		this.childPrefix = name + ".";
		this.onMatch = Objects.requireNonNull(onMatch, "onMatch");
	}

	@Override
	public FilterDecision decide(LogEvent event) {
		String loggerName = event.loggerName();
		boolean matches = loggerName.equals(name) || loggerName.startsWith(childPrefix);
		return matches ? onMatch : FilterDecision.NEUTRAL;
	}
}
