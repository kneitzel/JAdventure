package de.jadventure.facade.account;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verify bounded view credit and admission-specific confirmation across transport stalls. */
final class PersonalViewDeliveryTest {
    /** World changes coalesce while the recipient has not applied the issued observation. */
    @Test
    @Tag("JADV-227")
    void boundedCreditCoalescesChangesUntilMatchingConfirmation() {
        var delivery = new PersonalViewDelivery();
        assertTrue(delivery.ready(4));
        assertEquals(0, delivery.base());
        delivery.issued(1);
        for (int tick = 0; tick < 10; tick++) {
            delivery.changed();
            assertFalse(delivery.ready(4));
        }
        assertFalse(delivery.feedback(3, 1, false));
        assertFalse(delivery.feedback(4, 2, false));
        assertFalse(delivery.ready(4));
        assertTrue(delivery.feedback(4, 1, false));
        assertEquals(1, delivery.base());
        assertTrue(delivery.ready(4));
        delivery.issued(2);
        assertTrue(delivery.feedback(4, 2, false));
        assertFalse(delivery.ready(4));
    }

    /** A socket that could not queue a projection releases its slot without confirming that view. */
    @Test
    @Tag("JADV-227")
    void preservesTheLastAppliedBasisWhenAnObservationIsUnsent() {
        var delivery = new PersonalViewDelivery();
        assertTrue(delivery.ready(4));
        delivery.issued(1);
        assertTrue(delivery.feedback(4, 1, false));

        delivery.changed();
        assertTrue(delivery.ready(4));
        delivery.issued(2);
        delivery.unsent(4, 2);
        assertFalse(delivery.feedback(4, 2, false));
        assertEquals(1, delivery.base());
        assertTrue(delivery.ready(4));
    }

    /** A rebuild discards the old basis, and stale controls cannot release a replacement visit's slot. */
    @Test
    @Tag("JADV-227")
    void rebuildAndReplacementUseFreshBases() {
        var delivery = new PersonalViewDelivery();
        assertTrue(delivery.ready(4));
        delivery.issued(1);
        assertTrue(delivery.feedback(4, 1, false));
        assertTrue(delivery.feedback(4, 1, true));

        assertTrue(delivery.ready(4));
        assertEquals(0, delivery.base());
        delivery.issued(2);
        assertTrue(delivery.feedback(4, 2, true));
        assertEquals(0, delivery.base());
        assertTrue(delivery.ready(4));
        delivery.issued(3);

        assertTrue(delivery.ready(5));
        assertEquals(0, delivery.base());
        delivery.issued(1);
        delivery.unsent(4, 3);
        assertFalse(delivery.feedback(4, 3, true));
        assertFalse(delivery.ready(5));
        assertTrue(delivery.feedback(5, 1, false));
    }
}
