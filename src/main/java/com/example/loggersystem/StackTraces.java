package com.example.loggersystem;

import java.io.PrintWriter;
import java.io.StringWriter;

/** Shared by the layouts: a Throwable's full stack trace, "Caused by:" chain included. */
final class StackTraces {

	private StackTraces() {
	}

	/** The stack trace as text, without a trailing line separator. */
	static String of(Throwable throwable) {
		StringWriter text = new StringWriter();
		throwable.printStackTrace(new PrintWriter(text));
		return text.toString().stripTrailing();
	}
}
