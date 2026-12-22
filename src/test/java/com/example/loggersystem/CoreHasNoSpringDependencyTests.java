package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * NFR-14 as a test (a "fitness function"): the core package must work without Spring, so only the
 * autoconfigure package may import it. Without this test, the rule lasts until someone adds one
 * convenient Spring import to a core class.
 */
class CoreHasNoSpringDependencyTests {

	private static final Path CORE = Path.of("src/main/java/com/example/loggersystem");

	/** The demo app lives in this folder too; a published library would keep it in a separate module. */
	private static final String DEMO_APP = "LoggerSystemApplication.java";

	@Test
	void coreClassesDoNotImportSpring() throws IOException {
		List<String> offenders;
		try (Stream<Path> files = Files.list(CORE)) {
			offenders = files.filter(file -> file.toString().endsWith(".java"))
					.filter(file -> !file.getFileName().toString().equals(DEMO_APP))
					.filter(CoreHasNoSpringDependencyTests::importsSpring)
					.map(file -> file.getFileName().toString())
					.toList();
		}

		assertTrue(Files.isDirectory(CORE), "run from the project folder: " + CORE.toAbsolutePath());
		assertEquals(List.of(), offenders, "core classes must not depend on Spring (NFR-14)");
	}

	private static boolean importsSpring(Path file) {
		try {
			return Files.readString(file).contains("import org.springframework");
		} catch (IOException exception) {
			throw new java.io.UncheckedIOException(exception);
		}
	}
}
