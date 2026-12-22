package com.example.loggersystem;

import java.io.PrintStream;
import java.util.List;

/**
 * Static access to loggers (FR-14), for code that cannot be injected: static helpers, main() before
 * Spring starts, entities, other libraries.
 *
 * <pre>{@code
 * private static final Logger log = Loggers.getLogger(OrderMapper.class);
 * }</pre>
 *
 * <p>A Facade over one JVM-wide {@link LoggerBindings}. The Spring auto-configuration binds every
 * LoggerManager it sees; a plain Java app calls {@link #bind} itself. Before a manager is bound, and
 * after it closes, events go to the fallback: System.err, masked, INFO and above. Logback does the
 * same with a default console configuration when it finds none.
 *
 * <p>In Spring beans, prefer injecting {@link Logger}. A static field hides the dependency from
 * Spring, so Spring cannot keep the manager open until the bean has finished shutting down (its last
 * lines then go to the fallback). And with several Spring contexts in one JVM, as in tests, static
 * loggers can follow only one of them: the newest one still open.
 */
public final class Loggers {
	private static final LoggerBindings BINDINGS = new LoggerBindings(() -> Fallback.MANAGER);

	private Loggers() {
	}

	public static Logger getLogger(Class<?> type) {
		return getLogger(type.getName());
	}

	public static Logger getLogger(String name) {
		return BINDINGS.getLogger(name);
	}

	/** Makes {@code manager} the one static loggers use, until it closes or another one is bound. */
	public static void bind(LoggerManager manager) {
		BINDINGS.bind(manager);
	}

	/** Package-private so tests can point it at their own stream instead of System.err. */
	static LoggerManager fallback(PrintStream output) {
		return new LoggerManager(LogLevel.INFO,
				List.of(new MaskingSink(new StdoutLogSink(output), MaskingRules.defaults())));
	}

	/**
	 * Holder: built only when first needed (a nested class is initialized on first use), and never
	 * closed, because it lives as long as the JVM. StdoutLogSink never closes System.err anyway.
	 */
	private static final class Fallback {
		static final LoggerManager MANAGER = fallback(System.err);
	}
}
