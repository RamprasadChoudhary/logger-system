package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Behaviour of the {} placeholder strategy. The tests talk to the
 * MessageFormatter interface; only the constructor call names the implementation.
 */
class PlaceholderMessageFormatterTests {

	private final MessageFormatter formatter = new PlaceholderMessageFormatter();

	private String text(String template, Object... args) {
		return formatter.format(template, args).message();
	}

	@Nested
	class Placeholders {

		@Test
		void formatsMultipleArguments() {
			assertEquals("User u1 paid 500", text("User {} paid {}", "u1", 500));
		}

		@Test
		void leavesMessageWithoutPlaceholdersUnchanged() {
			assertEquals("no placeholders", text("no placeholders"));
		}

		@Test
		void leavesUnmatchedPlaceholderWhenArgumentsRunOut() {
			assertEquals("a x b {}", text("a {} b {}", "x"));
		}

		@Test
		void ignoresExtraArguments() {
			assertEquals("a x", text("a {}", "x", "y"));
		}

		@Test
		void formatsNullArgumentAsNull() {
			assertEquals("a null", text("a {}", (Object) null));
		}

		@Test
		void usesFallbackWhenArgumentToStringThrows() {
			Object brokenArgument = new Object() {
				@Override
				public String toString() {
					throw new IllegalStateException("cannot format");
				}
			};

			assertEquals("a [toString failed]", text("a {}", brokenArgument));
		}

		@Test
		void replacesPlaceholdersAtStartAndEnd() {
			assertEquals("x middle y", text("{} middle {}", "x", "y"));
		}

		@Test
		void replacesAdjacentPlaceholders() {
			assertEquals("xy", text("{}{}", "x", "y"));
		}

		@Test
		void treatsLoneOrSpacedBracesAsText() {
			assertEquals("{ } and { and }", text("{ } and { and }", "unused"));
		}
	}

	/**
	 * Rule (same as Log4j2's ParameterizedMessage): if the LAST argument is a Throwable and
	 * no {} was left for it, it is the event's exception, not a message argument.
	 */
	@Nested
	class TrailingThrowable {

		private final IllegalStateException failure = new IllegalStateException("boom");

		@Test
		void trailingThrowableWithoutPlaceholderBecomesTheThrowable() {
			FormattedMessage result = formatter.format("Payment failed for user {}", "u1", failure);

			assertEquals("Payment failed for user u1", result.message());
			assertSame(failure, result.throwable());
		}

		@Test
		void throwableFilledIntoAPlaceholderStaysAnArgument() {
			FormattedMessage result = formatter.format("Failed: {}", new Object[] { failure });

			assertEquals("Failed: java.lang.IllegalStateException: boom", result.message());
			assertNull(result.throwable());
		}

		@Test
		void onlyTheLastArgumentIsConsidered() {
			FormattedMessage result = formatter.format("a {}", "x", failure, "y");

			assertEquals("a x", result.message());
			assertNull(result.throwable());
		}

		@Test
		void extraArgumentThatIsNotAThrowableIsJustIgnored() {
			assertNull(formatter.format("a {}", "x", "y").throwable());
		}
	}
}
