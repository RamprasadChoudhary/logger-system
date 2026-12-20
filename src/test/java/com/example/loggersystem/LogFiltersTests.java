package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Each filter on its own: a decision when its rule matches, NEUTRAL otherwise. */
class LogFiltersTests {

	private static LogEvent.Builder event() {
		return new LogEvent.Builder().level(LogLevel.INFO).loggerName("com.app.Service").message("hello");
	}

	@Nested
	class LevelThreshold {
		private final LogFilter filter = new LevelThresholdFilter(LogLevel.WARN);

		@Test
		void deniesEventsBelowTheThreshold() {
			assertEquals(FilterDecision.DENY, filter.decide(event().level(LogLevel.INFO).build()));
		}

		@Test
		void isNeutralAtOrAboveTheThreshold() {
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().level(LogLevel.WARN).build()));
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().level(LogLevel.FATAL).build()));
		}
	}

	@Nested
	class LoggerName {
		private final LogFilter filter = new LoggerNameFilter("org.hibernate", FilterDecision.DENY);

		@Test
		void matchesTheLoggerItselfAndItsChildren() {
			assertEquals(FilterDecision.DENY, filter.decide(event().loggerName("org.hibernate").build()));
			assertEquals(FilterDecision.DENY, filter.decide(event().loggerName("org.hibernate.SQL").build()));
		}

		@Test
		void doesNotMatchANameThatOnlySharesThePrefixText() {
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().loggerName("org.hibernatex.Tool").build()));
		}

		@Test
		void isNeutralForOtherLoggers() {
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().loggerName("com.app.Service").build()));
		}
	}

	@Nested
	class MessageRegex {
		private final LogFilter filter =
				new MessageRegexFilter(Pattern.compile("/actuator/health"), FilterDecision.DENY);

		@Test
		void matchesWhenThePatternIsFoundAnywhereInTheMessage() {
			assertEquals(FilterDecision.DENY,
					filter.decide(event().message("GET /actuator/health 200 in 3ms").build()));
		}

		@Test
		void isNeutralWhenThePatternIsNotFound() {
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().message("GET /orders 200").build()));
		}
	}

	@Nested
	class ContextValue {
		private final LogFilter filter = new ContextValueFilter("userId", "VIP-42", FilterDecision.ACCEPT);

		@Test
		void matchesWhenTheKeyHasTheValue() {
			assertEquals(FilterDecision.ACCEPT,
					filter.decide(event().context(Map.of("userId", "VIP-42")).build()));
		}

		@Test
		void isNeutralForAnotherValueOrAMissingKey() {
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().context(Map.of("userId", "u7")).build()));
			assertEquals(FilterDecision.NEUTRAL, filter.decide(event().build()));
		}
	}
}
