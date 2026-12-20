package com.example.loggersystem;

import java.util.Objects;

/**
 * DENY below the threshold, NEUTRAL at or above it. It never ACCEPTs, so a filter later in the
 * chain can still drop an event that is above the threshold.
 * (For a sink that only needs a minimum level, {@link LevelFilteringSink} is the shortcut.)
 */
public final class LevelThresholdFilter implements LogFilter {
	private final LogLevel threshold;

	public LevelThresholdFilter(LogLevel threshold) {
		this.threshold = Objects.requireNonNull(threshold, "threshold");
	}

	@Override
	public FilterDecision decide(LogEvent event) {
		return event.level().isAtLeast(threshold) ? FilterDecision.NEUTRAL : FilterDecision.DENY;
	}
}
