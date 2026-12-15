package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MessageFormatterTests {

    @Test
    void formatsMultipleArguments() {
        assertEquals("User u1 paid 500",
                MessageFormatter.format("User {} paid {}", "u1", 500));
    }

    @Test
    void leavesMessageWithoutPlaceholdersUnchanged() {
        assertEquals("no placeholders",
                MessageFormatter.format("no placeholders"));
    }

    @Test
    void leavesUnmatchedPlaceholderWhenArgumentsRunOut() {
        assertEquals("a x b {}",
                MessageFormatter.format("a {} b {}", "x"));
    }

    @Test
    void ignoresExtraArguments() {
        assertEquals("a x",
                MessageFormatter.format("a {}", "x", "y"));
    }

    @Test
    void formatsNullArgumentAsNull() {
        assertEquals("a null",
                MessageFormatter.format("a {}", (Object) null));
    }

    @Test
    void usesFallbackWhenArgumentToStringThrows() {
        Object brokenArgument = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("cannot format");
            }
        };

        assertEquals("a [toString failed]",
                MessageFormatter.format("a {}", brokenArgument));
    }
}