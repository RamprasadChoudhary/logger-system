package com.example.loggersystem;

import java.util.Objects;

public final class LogLevel {
	public static final LogLevel TRACE = new LogLevel(100, "TRACE");
	public static final LogLevel DEBUG = new LogLevel(200, "DEBUG");
	public static final LogLevel INFO = new LogLevel(300, "INFO");
	public static final LogLevel WARN = new LogLevel(400, "WARN");
	public static final LogLevel ERROR = new LogLevel(500, "ERROR");
	public static final LogLevel FATAL = new LogLevel(600, "FATAL");

	private final int level;
	private final String name;

	private LogLevel(int level, String name) {
		this.level = level;
		this.name = name;
	}

	public boolean isAtLeast(LogLevel other) {
		Objects.requireNonNull(other, "other");
		return this.level >= other.getLevel();
	}

	public int getLevel() {
		return level;
	}

	public String getName() {
		return name;
	}

	@Override
	public String toString() {
		return name;
	}
}
