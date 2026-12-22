package com.example.loggersystem;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Renders a {@link ThrowableInfo} in the format of {@link Throwable#printStackTrace()}: the same
 * "Caused by:", "Suppressed:" and "... n more" lines, so the output looks familiar.
 *
 * <p>Each header ("type: message") goes through {@code escapeHeader} first. That is where
 * {@link TextLayout} escapes line breaks in exception messages; {@link JsonLayout} passes the text
 * through unchanged and JSON-escapes the whole string later.
 */
final class StackTraces {
	private static final String NEW_LINE = System.lineSeparator();

	private StackTraces() {
	}

	/** For our own diagnostics (stderr), where no escaping is needed. */
	static String of(Throwable throwable) {
		return render(ThrowableInfo.of(throwable), UnaryOperator.identity());
	}

	/** The stack trace as text, without a trailing line separator. */
	static String render(ThrowableInfo info, UnaryOperator<String> escapeHeader) {
		StringBuilder text = new StringBuilder(escapeHeader.apply(info.header()));
		for (StackTraceElement frame : info.frames()) {
			text.append(NEW_LINE).append("\tat ").append(frame);
		}
		appendNested(text, info, escapeHeader, "");
		return text.toString();
	}

	/** Suppressed ones first (indented one more level), then the cause, like Java does. */
	private static void appendNested(StringBuilder text, ThrowableInfo info, UnaryOperator<String> escapeHeader,
			String prefix) {
		for (ThrowableInfo suppressed : info.suppressed()) {
			appendEnclosed(text, suppressed, info.frames(), "Suppressed: ", prefix + "\t", escapeHeader);
		}
		if (info.cause() != null) {
			appendEnclosed(text, info.cause(), info.frames(), "Caused by: ", prefix, escapeHeader);
		}
	}

	private static void appendEnclosed(StringBuilder text, ThrowableInfo info, List<StackTraceElement> enclosingFrames,
			String caption, String prefix, UnaryOperator<String> escapeHeader) {
		int inCommon = framesInCommon(info.frames(), enclosingFrames);

		text.append(NEW_LINE).append(prefix).append(caption).append(escapeHeader.apply(info.header()));
		for (int index = 0; index < info.frames().size() - inCommon; index++) {
			text.append(NEW_LINE).append(prefix).append("\tat ").append(info.frames().get(index));
		}
		if (inCommon > 0) {
			text.append(NEW_LINE).append(prefix).append("\t... ").append(inCommon).append(" more");
		}
		appendNested(text, info, escapeHeader, prefix);
	}

	/** How many frames at the bottom are identical to the enclosing exception's (printed as "... n more"). */
	private static int framesInCommon(List<StackTraceElement> frames, List<StackTraceElement> enclosingFrames) {
		int mine = frames.size() - 1;
		int theirs = enclosingFrames.size() - 1;
		while (mine >= 0 && theirs >= 0 && frames.get(mine).equals(enclosingFrames.get(theirs))) {
			mine--;
			theirs--;
		}
		return frames.size() - 1 - mine;
	}
}
