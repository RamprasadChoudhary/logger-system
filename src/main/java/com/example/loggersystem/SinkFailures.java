package com.example.loggersystem;

import java.util.function.Consumer;

/** Hands a sink failure to an error handler, making sure the handler can't make things worse. */
final class SinkFailures {

	private SinkFailures() {
	}

	/**
	 * Never throws a RuntimeException. If the handler itself fails, the original failure is printed
	 * to stderr with the handler's failure attached: the last resort, since both would be lost
	 * otherwise.
	 */
	static void report(Consumer<RuntimeException> errorHandler, RuntimeException failure) {
		try {
			errorHandler.accept(failure);
		} catch (RuntimeException handlerFailure) {
			// A handler that rethrows the same exception is common ("failure -> { throw failure; }").
			// addSuppressed(itself) throws IllegalArgumentException, so that case needs a guard.
			if (handlerFailure != failure) {
				failure.addSuppressed(handlerFailure);
			}
			failure.printStackTrace(System.err);
		}
	}
}
