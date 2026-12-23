package com.example.loggersystem.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * Spring Boot only finds an auto-configuration that is listed in the imports file. Every other test
 * names its configurations directly, so a missing line would pass them all and only fail in a real
 * app. Like CoreHasNoSpringDependencyTests, this reads the folder and checks a rule over all of it.
 */
class AutoConfigurationRegistrationTests {

	private static final Path FOLDER = Path.of("src/main/java/com/example/loggersystem/autoconfigure");
	private static final Path IMPORTS = Path.of(
			"src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");
	private static final String PACKAGE = LoggerSystemAutoConfiguration.class.getPackageName();

	@Test
	void everyAutoConfigurationIsRegisteredAndNothingElse() throws IOException {
		assertTrue(Files.isDirectory(FOLDER), "run from the project folder: " + FOLDER.toAbsolutePath());

		Set<String> declared;
		try (Stream<Path> files = Files.list(FOLDER)) {
			declared = files.map(file -> file.getFileName().toString())
					.filter(name -> name.endsWith(".java"))
					.map(name -> PACKAGE + "." + name.substring(0, name.length() - ".java".length()))
					.filter(AutoConfigurationRegistrationTests::isAutoConfiguration)
					.collect(Collectors.toSet());
		}
		Set<String> registered = Files.readAllLines(IMPORTS).stream()
				.map(String::strip)
				.filter(line -> !line.isEmpty() && !line.startsWith("#"))
				.collect(Collectors.toSet());

		assertEquals(declared, registered);
	}

	private static boolean isAutoConfiguration(String className) {
		try {
			return Class.forName(className).isAnnotationPresent(AutoConfiguration.class);
		} catch (ClassNotFoundException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
