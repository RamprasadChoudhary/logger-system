package com.example.loggersystem;

import java.util.Objects;

final class MessageFormatter {
    private static final String TO_STRING_FAILURE = "[toString failed]";

    private MessageFormatter() {
    }

    static String format(String template, Object... args) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(args, "args");

        StringBuilder result = new StringBuilder();
        int searchFrom = 0;
        int argumentIndex = 0;

        while (true) {
            int placeholder = template.indexOf("{}", searchFrom);
            if (placeholder < 0) {
                result.append(template, searchFrom, template.length());
                break;
            }

            result.append(template, searchFrom, placeholder);

            if (argumentIndex < args.length) {
                result.append(stringify(args[argumentIndex++]));
            } else {
                result.append("{}");
            }

            searchFrom = placeholder + 2;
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