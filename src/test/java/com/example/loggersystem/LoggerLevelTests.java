package com.example.loggersystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Runtime levels and the dotted-name hierarchy (FR-2, FR-12).
 * A logger without its own level inherits from the nearest ancestor that has one, then from root.
 */
class LoggerLevelTests {

	private final RecordingSink sink = new RecordingSink();
	private final LoggerManager manager =
			new LoggerManager(LogLevel.INFO, List.of(sink));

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

	/** The emergency switch: a library floods the disk with errors, and OFF silences it and its children. */
	@Test
	void offSilencesALoggerAndItsChildrenFatalIncluded() {
		manager.setLevel("com.noisy", LogLevel.OFF);

		manager.getLogger("com.noisy.Library").fatal("disk full");
		manager.getLogger("com.noisy").error("still failing");
		manager.getLogger("com.app").info("kept");

		assertEquals(List.of("kept"), sink.messages());
	}

	/** Logging AT OFF makes no sense. Like any disabled level it is a silent no-op, never an exception. */
	@Test
	void loggingAtOffWritesNothingEvenWhenEverythingIsEnabled() {
		manager.setRootLevel(LogLevel.TRACE);
		Logger logger = manager.getLogger("com.app");

		assertFalse(logger.isEnabled(LogLevel.OFF));
		logger.log(LogLevel.OFF, "nonsense");

		assertEquals(List.of(), sink.messages());
	}

	/** What an admin screen (Actuator) needs: which loggers exist, and which levels were set on purpose. */
	@Test
	void reportsItsLoggersAndTheLevelsSetOnPurpose() {
		manager.getLogger("com.app.Orders");
		manager.setLevel("com.app", LogLevel.DEBUG);
		manager.setRootLevel(LogLevel.WARN);

		assertEquals(Set.of("com.app.Orders"), manager.loggerNames());
		assertEquals(Map.of("com.app", LogLevel.DEBUG), manager.configuredLevels());
		assertSame(LogLevel.WARN, manager.rootLevel());
	}

	@Test
	void theReportsAreCopiesThatCannotChangeTheManager() {
		manager.getLogger("com.app.Orders");
		manager.setLevel("com.app", LogLevel.DEBUG);

		assertThrows(UnsupportedOperationException.class, () -> manager.loggerNames().clear());
		assertThrows(UnsupportedOperationException.class, () -> manager.configuredLevels().clear());
	}
}
