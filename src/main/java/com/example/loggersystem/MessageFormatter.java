package com.example.loggersystem;

/**
 * Strategy for turning a message template and its arguments into the final log text.
 *
 * <p>The logger depends only on this interface, so a different syntax (for example
 * {@code String.format}-style {@code %s}) can be plugged in without touching the logger.
 * Implementations must be thread-safe: one instance is shared by every logger.
 *
 * <p>The formatter also decides whether a trailing Throwable is the event's exception, because
 * only the formatter knows which arguments its placeholder syntax actually used.
 */
interface MessageFormatter {

	FormattedMessage format(String template, Object... args);
}
