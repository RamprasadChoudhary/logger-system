package com.example.loggersystem;

import java.util.Objects;

/**
 * SLF4J-style formatting: each {@code {}} is replaced by the next argument.
 *
 * <ul>
 * <li>Fewer arguments than placeholders: the unused {@code {}} stay in the text.</li>
 * <li>More arguments than placeholders: the extra arguments are ignored.</li>
 * <li>An argument whose {@code toString()} throws is printed as {@code [toString failed]},
 * so a broken argument can never throw into the caller's code (NFR-6).</li>
 * </ul>
 *
 * Stateless, so one instance can safely be shared across threads.
 */
final class PlaceholderMessageFormatter implements MessageFormatter {
	private static final String PLACEHOLDER = "{}";
	private static final String TO_STRING_FAILURE = "[toString failed]";

	@Override
	public String format(String template, Object... args) {
		Objects.requireNonNull(template, "template");
		Objects.requireNonNull(args, "args");

		StringBuilder result = new StringBuilder();
		int searchFrom = 0;
		int argumentIndex = 0;

		while (true) {
			int placeholder = template.indexOf(PLACEHOLDER, searchFrom);
			if (placeholder < 0) {
				result.append(template, searchFrom, template.length());
				break;
			}

			result.append(template, searchFrom, placeholder);

			if (argumentIndex < args.length) {
				result.append(stringify(args[argumentIndex++]));
			} else {
				result.append(PLACEHOLDER);
			}

			searchFrom = placeholder + PLACEHOLDER.length();
		}

		return result.toString();
	}

	private static String stringify(Object argument) {
		try {
			return String.valueOf(argument);
		} catch (RuntimeException exception) {
			return TO_STRING_FAILURE;
		}
	}
}
