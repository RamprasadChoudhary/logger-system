package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Behaviour of the {} placeholder strategy. The tests talk to the
 * MessageFormatter interface; only the constructor call names the implementation.
 */
class PlaceholderMessageFormatterTests {

	private final MessageFormatter formatter = new PlaceholderMessageFormatter();

	@Test
	void formatsMultipleArguments() {
		assertEquals("User u1 paid 500", formatter.format("User {} paid {}", "u1", 500));
	}

	@Test
	void leavesMessageWithoutPlaceholdersUnchanged() {
		assertEquals("no placeholders", formatter.format("no placeholders"));
	}

	@Test
	void leavesUnmatchedPlaceholderWhenArgumentsRunOut() {
		assertEquals("a x b {}", formatter.format("a {} b {}", "x"));
	}

	@Test
	void ignoresExtraArguments() {
		assertEquals("a x", formatter.format("a {}", "x", "y"));
	}

	@Test
	void formatsNullArgumentAsNull() {
		assertEquals("a null", formatter.format("a {}", (Object) null));
	}

	@Test
	void usesFallbackWhenArgumentToStringThrows() {
		Object brokenArgument = new Object() {
			@Override
			public String toString() {
				throw new IllegalStateException("cannot format");
			}
		};

		assertEquals("a [toString failed]", formatter.format("a {}", brokenArgument));
	}

	@Test
	void replacesPlaceholdersAtStartAndEnd() {
		assertEquals("x middle y", formatter.format("{} middle {}", "x", "y"));
	}

	@Test
	void replacesAdjacentPlaceholders() {
		assertEquals("xy", formatter.format("{}{}", "x", "y"));
	}

	@Test
	void treatsLoneOrSpacedBracesAsText() {
		assertEquals("{ } and { and }", formatter.format("{ } and { and }", "unused"));
	}
}
