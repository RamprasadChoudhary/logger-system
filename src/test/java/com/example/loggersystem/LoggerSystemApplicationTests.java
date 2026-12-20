package com.example.loggersystem;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Only checks that the Spring application starts. Logger behaviour is covered by
 * plain unit tests (LoggerApiTests, SynchronousLoggerTests, AsynchronousLoggerTests...),
 * which don't pay for starting a Spring context.
 */
@SpringBootTest
class LoggerSystemApplicationTests {

	@Test
	void contextLoads() {
	}
}
