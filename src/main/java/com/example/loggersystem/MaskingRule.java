package com.example.loggersystem;

import java.util.Objects;

/**
 * Strategy: one way of hiding sensitive text (card numbers, emails, secrets...).
 * Built-in rules live in {@link MaskingRules}; any lambda works as a custom rule.
 */
@FunctionalInterface
public interface MaskingRule {

	/** The text with sensitive parts replaced. Implementations must be thread-safe. */
	String mask(String text);

	/** This rule first, then {@code next}: chaining builds one rule out of several. */
	default MaskingRule andThen(MaskingRule next) {
		Objects.requireNonNull(next, "next");
		return text -> next.mask(mask(text));
	}
}
