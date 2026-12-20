package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Chain of Responsibility: filters are asked in order; the first ACCEPT or DENY decides and
 * stops the chain; NEUTRAL means "ask the next one"; if nobody decides, the event is accepted.
 */
class FilterChainTests {

	private static final LogFilter ACCEPTS = event -> FilterDecision.ACCEPT;
	private static final LogFilter DENIES = event -> FilterDecision.DENY;
	private static final LogFilter NEUTRAL = event -> FilterDecision.NEUTRAL;
	private static final LogFilter MUST_NOT_BE_ASKED = event -> {
		throw new AssertionError("the chain should have stopped before this filter");
	};

	private static LogEvent event(LogLevel level, Map<String, String> context) {
		return new LogEvent.Builder().level(level).loggerName("app").message("m").context(context).build();
	}

	private static LogEvent event(LogLevel level) {
		return event(level, Map.of());
	}

	@Test
	void anEmptyChainAcceptsEverything() {
		assertTrue(new FilterChain(List.of()).accepts(event(LogLevel.TRACE)));
	}

	@Test
	void whenEveryFilterIsNeutralTheEventIsAccepted() {
		assertTrue(new FilterChain(List.of(NEUTRAL, NEUTRAL)).accepts(event(LogLevel.INFO)));
	}

	@Test
	void theFirstDenyStopsTheChain() {
		assertFalse(new FilterChain(List.of(NEUTRAL, DENIES, MUST_NOT_BE_ASKED)).accepts(event(LogLevel.INFO)));
	}

	@Test
	void theFirstAcceptStopsTheChain() {
		assertTrue(new FilterChain(List.of(NEUTRAL, ACCEPTS, MUST_NOT_BE_ASKED)).accepts(event(LogLevel.INFO)));
	}

	/** The VIP rule: keep everything from VIP-42, otherwise only WARN and above. */
	@Test
	void anAcceptEarlyInTheChainOverridesALaterDeny() {
		var chain = new FilterChain(List.of(
				new ContextValueFilter("userId", "VIP-42", FilterDecision.ACCEPT),
				new LevelThresholdFilter(LogLevel.WARN)));

		assertTrue(chain.accepts(event(LogLevel.DEBUG, Map.of("userId", "VIP-42"))), "VIP debug event dropped");
		assertFalse(chain.accepts(event(LogLevel.DEBUG, Map.of("userId", "u7"))), "normal debug event kept");
		assertTrue(chain.accepts(event(LogLevel.WARN, Map.of("userId", "u7"))), "normal warning dropped");
	}

	/** Same two filters, opposite order: the level filter now denies before the VIP filter is asked. */
	@Test
	void orderMatters() {
		var chain = new FilterChain(List.of(
				new LevelThresholdFilter(LogLevel.WARN),
				new ContextValueFilter("userId", "VIP-42", FilterDecision.ACCEPT)));

		assertFalse(chain.accepts(event(LogLevel.DEBUG, Map.of("userId", "VIP-42"))));
	}
}
