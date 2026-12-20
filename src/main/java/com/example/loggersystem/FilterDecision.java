package com.example.loggersystem;

/** A filter's answer about one event. */
public enum FilterDecision {
	/** Keep the event, and stop asking the remaining filters. */
	ACCEPT,
	/** Drop the event, and stop asking the remaining filters. */
	DENY,
	/** No opinion: ask the next filter. */
	NEUTRAL
}
