package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Runtime levels and the dotted-name hierarchy (FR-2, FR-12).
 * A logger without its own level inherits from the nearest ancestor that has one, then from root.
 */
class LoggerLevelTests {

	private final RecordingSink sink = new RecordingSink();
	private final LoggerManager manager =
			new LoggerManager(LoggingMode.SYNCHRONOUS, LogLevel.INFO, List.of(sink));

	@AfterEach
	void closeManager() {
		manager.close();
	}

	@Test
	void newLoggersStartAtTheRootLevel() {
		Logger logger = manager.getLogger("com.app.payment");

		assertFalse(logger.isEnabled(LogLevel.DEBUG));
		assertTrue(logger.isEnabled(LogLevel.INFO));
	}

	@Test
	void setLevelChangesAnExistingLoggerImmediately() {
		Logger logger = manager.getLogger("com.app.payment");
		logger.debug("dropped");

		manager.setLevel("com.app.payment", LogLevel.DEBUG);
		logger.debug("written");

		assertEquals(List.of("written"), sink.messages());
	}

	@Test
	void childrenInheritTheLevelOfTheirParent() {
		Logger createdBefore = manager.getLogger("com.app.payment.RefundService");

		manager.setLevel("com.app.payment", LogLevel.DEBUG);
		Logger createdAfter = manager.getLogger("com.app.payment.ChargeService");

		assertTrue(createdBefore.isEnabled(LogLevel.DEBUG), "existing child did not inherit");
		assertTrue(createdAfter.isEnabled(LogLevel.DEBUG), "new child did not inherit");
	}

	@Test
	void inheritanceSkipsGenerationsUntilItFindsALevel() {
		manager.setLevel("com", LogLevel.WARN);

		assertEquals(LogLevel.WARN, manager.effectiveLevel("com.app.payment.RefundService"));
	}

	@Test
	void siblingsAndParentsAreNotAffected() {
		Logger parent = manager.getLogger("com.app");
		Logger sibling = manager.getLogger("com.app.orders");

		manager.setLevel("com.app.payment", LogLevel.DEBUG);

		assertFalse(parent.isEnabled(LogLevel.DEBUG));
		assertFalse(sibling.isEnabled(LogLevel.DEBUG));
	}

	/** "com.app.pay" is not the parent of "com.app.payment": the hierarchy follows dots, not text. */
	@Test
	void theHierarchyFollowsDotsNotTextPrefixes() {
		Logger payment = manager.getLogger("com.app.payment");

		manager.setLevel("com.app.pay", LogLevel.DEBUG);

		assertFalse(payment.isEnabled(LogLevel.DEBUG));
	}

	@Test
	void aChildsOwnLevelWinsOverItsParentsWhicheverIsSetFirst() {
		Logger child = manager.getLogger("com.app.payment.RefundService");

		manager.setLevel("com.app.payment.RefundService", LogLevel.ERROR);
		manager.setLevel("com.app.payment", LogLevel.DEBUG);

		assertFalse(child.isEnabled(LogLevel.WARN));
		assertEquals(LogLevel.ERROR, manager.effectiveLevel("com.app.payment.RefundService"));
	}

	@Test
	void aLevelSetBeforeTheLoggerExistsIsUsedWhenItIsCreated() {
		manager.setLevel("com.app.payment", LogLevel.TRACE);

		assertTrue(manager.getLogger("com.app.payment").isEnabled(LogLevel.TRACE));
	}

	@Test
	void clearingALevelMakesTheLoggerInheritAgain() {
		manager.setLevel("com.app", LogLevel.WARN);
		manager.setLevel("com.app.payment", LogLevel.DEBUG);
		Logger payment = manager.getLogger("com.app.payment");

		manager.clearLevel("com.app.payment");

		assertFalse(payment.isEnabled(LogLevel.INFO), "should now inherit WARN from com.app");
		assertEquals(LogLevel.WARN, manager.effectiveLevel("com.app.payment"));
	}

	@Test
	void theRootLevelAppliesToEveryLoggerWithoutItsOwnLevel() {
		Logger plain = manager.getLogger("com.app.orders");
		Logger configured = manager.getLogger("com.app.payment");
		manager.setLevel("com.app.payment", LogLevel.ERROR);

		manager.setRootLevel(LogLevel.TRACE);

		assertTrue(plain.isEnabled(LogLevel.TRACE));
		assertFalse(configured.isEnabled(LogLevel.WARN), "an explicit level must beat the root level");
	}
}
