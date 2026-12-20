package com.example.loggersystem;

import java.util.Objects;

/**
 * Result of formatting: the final text plus, if the formatter found one, the Throwable
 * that was passed as the last argument without a {} placeholder for it.
 *
 * @param throwable may be null
 */
record FormattedMessage(String message, Throwable throwable) {

	FormattedMessage {
		Objects.requireNonNull(message, "message");
	}
}
