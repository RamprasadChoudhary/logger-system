package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MaskingRulesTests {

	@Nested
	class CardNumbers {
		private final MaskingRule rule = MaskingRules.cardNumbers();

		/** Only the last 4 digits stay visible (PCI DSS); separators are kept so the shape stays readable. */
		@ParameterizedTest
		@CsvSource(delimiter = '|', value = {
				"paid with 4111 1111 1111 1111 today | paid with **** **** **** 1111 today",
				"paid with 4111-1111-1111-1111 today | paid with ****-****-****-1111 today",
				"paid with 4111111111111111 today    | paid with ************1111 today",
				"amex 378282246310005                | amex ***********0005",
		})
		void masksEverythingButTheLastFourDigits(String input, String expected) {
			assertEquals(expected, rule.mask(input));
		}

		/**
		 * A number right next to the card must not hide it. A greedy regex grabs "2026 4111 1111 1111",
		 * which fails Luhn, then skips past it, and the real card leaks.
		 */
		@ParameterizedTest
		@CsvSource(delimiter = '|', value = {
				"ref 2026 4111 1111 1111 1111   | ref 2026 **** **** **** 1111",
				"amex 3782 822463 10005 2026    | amex **** ****** *0005 2026",
		})
		void findsACardEvenWhenAnotherNumberTouchesIt(String input, String expected) {
			assertEquals(expected, rule.mask(input));
		}

		/** 16 digits but not a card: the Luhn checksum fails, so the order id stays readable. */
		@Test
		void leavesNumbersThatFailTheLuhnCheckAlone() {
			assertEquals("order 2026122100000042 shipped", rule.mask("order 2026122100000042 shipped"));
		}

		@ParameterizedTest
		@ValueSource(strings = {
				"call +91 98765 43210",          // a phone number: too few digits for a card
				"amount 1500 for 3 items",
				"no digits at all"})
		void leavesShortNumbersAlone(String text) {
			assertEquals(text, rule.mask(text));
		}

		@Test
		void luhnAcceptsRealTestCardsAndRejectsTypos() {
			assertTrue(MaskingRules.passesLuhn("4111111111111111"));
			assertTrue(MaskingRules.passesLuhn("5500005555555559"));
			assertFalse(MaskingRules.passesLuhn("4111111111111112")); // last digit mistyped
			assertFalse(MaskingRules.passesLuhn("2026122100000042"));
		}
	}

	@Nested
	class Emails {
		private final MaskingRule rule = MaskingRules.emails();

		/** The domain stays: "is it a gmail or a corporate account?" helps debugging and is rarely personal. */
		@Test
		void keepsTheFirstLetterAndTheDomain() {
			assertEquals("user r***@example.com logged in", rule.mask("user ram@example.com logged in"));
		}

		@Test
		void masksEveryEmailInTheText() {
			assertEquals("from a***@x.io to b***@y.org", rule.mask("from alice@x.io to bob.smith+tag@y.org"));
		}

		/** Fast path: no '@' means no email, so the regex never runs and nothing is copied. */
		@Test
		void returnsTheSameStringWhenThereIsNoAtSign() {
			String text = "order 42 shipped";
			assertSame(text, rule.mask(text));
		}
	}

	@Nested
	class Secrets {
		private final MaskingRule rule = MaskingRules.secrets("password", "token");

		@ParameterizedTest
		@CsvSource(delimiter = '|', value = {
				"login password=hunter2 ok     | login password=*** ok",
				"login Password: hunter2       | login Password: ***",
				"body {\"token\":\"abc.def\"}  | body {\"token\":***}",
				"retry token=abc&user=42       | retry token=***&user=42",
		})
		void masksTheValueAfterAKnownKey(String input, String expected) {
			assertEquals(expected, rule.mask(input));
		}

		/** Whole words only: "passwordHint" is a different field. */
		@Test
		void doesNotMatchKeysThatOnlyStartWithASecretName() {
			assertEquals("passwordHint=pet name", rule.mask("passwordHint=pet name"));
		}

		@Test
		void needsAtLeastOneKey() {
			assertThrows(IllegalArgumentException.class, MaskingRules::secrets);
		}
	}

	/** Open-Closed: phone formats differ per country, so users add their own pattern without changing ours. */
	@Test
	void aCustomRegexRuleCoversFormatsWeDoNotShip() {
		MaskingRule indianMobile = MaskingRules.regex("\\+91[ -]?\\d{5}[ -]?(\\d{5})", "+91 *****$1");

		assertEquals("call +91 *****43210", indianMobile.mask("call +91 98765 43210"));
	}

	/** Secrets run before cards, so a card-shaped password is still masked as a whole. */
	@Test
	void theDefaultsMaskCardsEmailsAndCommonSecrets() {
		MaskingRule defaults = MaskingRules.defaults();

		assertEquals("r***@example.com paid with **** **** **** 1111, password=***",
				defaults.mask("ram@example.com paid with 4111 1111 1111 1111, password=4111111111111111"));
	}

	/** "Bearer" is part of the value: stopping at the first space would leak the token itself. */
	@Test
	void theDefaultsMaskTheWholeAuthorizationHeader() {
		assertEquals("header Authorization: ***",
				MaskingRules.defaults().mask("header Authorization: Bearer eyJhbGciOi.abc.def"));
	}

	@Test
	void rulesCanBeChained() {
		MaskingRule chained = MaskingRules.emails().andThen(MaskingRules.secrets("pin"));

		assertEquals("r***@example.com pin=***", chained.mask("ram@example.com pin=1234"));
	}
}
