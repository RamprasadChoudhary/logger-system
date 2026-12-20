package com.example.loggersystem;

/**
 * One link of a {@link FilterChain}: looks at an event and answers ACCEPT, DENY or NEUTRAL.
 * Return NEUTRAL whenever the filter's own rule does not apply, so later filters get their say.
 *
 * <p>Implementations must be thread-safe: they are called from every logging thread.
 */
@FunctionalInterface
public interface LogFilter {

	FilterDecision decide(LogEvent event);
}
