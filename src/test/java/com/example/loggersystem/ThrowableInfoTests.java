package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

class ThrowableInfoTests {

	private static IllegalStateException paymentFailure() {
		var failure = new IllegalStateException("payment failed", new IllegalArgumentException("root cause"));
		failure.addSuppressed(new RuntimeException("cleanup failed"));
		return failure;
	}

	@Test
	void capturesTypeMessageAndFrames() {
		var failure = new IllegalStateException("boom");

		ThrowableInfo info = ThrowableInfo.of(failure);

		assertEquals("java.lang.IllegalStateException", info.type());
		assertEquals("boom", info.message());
		assertEquals(List.of(failure.getStackTrace()), info.frames());
	}

	@Test
	void anExceptionWithoutMessageHasANullMessage() {
		assertNull(ThrowableInfo.of(new NullPointerException()).message());
	}

	/** Q3: a secret can hide in any "Caused by:" or "Suppressed:" entry, so the whole tree is copied. */
	@Test
	void capturesTheCauseChainAndSuppressedExceptions() {
		ThrowableInfo info = ThrowableInfo.of(paymentFailure());

		assertEquals("root cause", info.cause().message());
		assertEquals("cleanup failed", info.suppressed().get(0).message());
	}

	/** A Throwable is mutable; the event's copy must not change after it was logged. */
	@Test
	void isASnapshotThatLaterChangesToTheThrowableDoNotAffect() {
		var failure = new IllegalStateException("boom");
		int frameCount = failure.getStackTrace().length;
		ThrowableInfo info = ThrowableInfo.of(failure);

		failure.addSuppressed(new RuntimeException("added later"));
		failure.setStackTrace(new StackTraceElement[0]);

		assertEquals(List.of(), info.suppressed());
		assertEquals(frameCount, info.frames().size());
		assertThrows(UnsupportedOperationException.class, () -> info.frames().clear());
	}

	/** Cause chains can loop (a caused by b caused by a); Java prints "[CIRCULAR REFERENCE]" there. */
	@Test
	void aCircularCauseChainDoesNotLoopForever() {
		var first = new IllegalStateException("first");
		var second = new IllegalArgumentException("second");
		first.initCause(second);
		second.initCause(first);
		first.addSuppressed(second);

		ThrowableInfo info = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> ThrowableInfo.of(first));

		assertEquals("second", info.cause().message());
		assertNull(info.cause().cause(), "the loop back to 'first' is cut");
		assertEquals(List.of(), info.suppressed(), "'second' was already included as the cause");
	}

	@Test
	void withMessagesChangesEveryMessageInTheTree() {
		ThrowableInfo masked = ThrowableInfo.of(paymentFailure()).withMessages(String::toUpperCase);

		assertEquals("PAYMENT FAILED", masked.message());
		assertEquals("ROOT CAUSE", masked.cause().message());
		assertEquals("CLEANUP FAILED", masked.suppressed().get(0).message());
		assertEquals("java.lang.IllegalStateException", masked.type(), "only messages change");
	}

	/** Nothing to change means no copy: MaskingSink relies on this to pass events on untouched. */
	@Test
	void withMessagesReturnsTheSameInstanceWhenNothingChanges() {
		ThrowableInfo info = ThrowableInfo.of(paymentFailure());

		assertSame(info, info.withMessages(UnaryOperator.identity()));
	}

	/** Rendering the data gives exactly what Java prints, "Caused by:", "Suppressed:" and "... n more" included. */
	@Test
	void rendersExactlyLikePrintStackTrace() {
		IllegalStateException failure = paymentFailure();
		var printed = new StringWriter();
		failure.printStackTrace(new PrintWriter(printed));

		assertEquals(printed.toString().stripTrailing(),
				StackTraces.render(ThrowableInfo.of(failure), UnaryOperator.identity()));
	}
}
