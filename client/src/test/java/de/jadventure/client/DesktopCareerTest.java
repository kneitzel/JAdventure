package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder.Operation;
import de.jadventure.facade.game.client.protocol.CareerPreview;
import de.jadventure.facade.game.client.protocol.CareerState;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.PracticeCue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check that the ordinary desktop class presentation never promotes a proposal or stale grant into authority.
 * These tests operate on the generated matched replies, independently of native window animation.
 */
class DesktopCareerTest {
    /** A class proposal names the shared starter equipment and never confirms the class until the separate reply. */
    @Test
    void previewsThenConfirmsTheExactClass() {
        var tool = new DesktopCareer();
        tool.open();
        assertEquals(Operation.STATUS, tool.next().getPlay().getCareerOrder().getOperation());
        tool.receive(reply(CareerState.newBuilder().addProfessions("MAGE").build(), 0));
        tool.preview("MAGE");
        assertEquals(Operation.PREVIEW, tool.next().getPlay().getCareerOrder().getOperation());
        var preview = CareerPreview.newBuilder().setProfession("MAGE").addEquipment("Erster Zauberstab").build();
        tool.receive(reply(CareerState.newBuilder().setPreview(preview).build(), 0));
        assertTrue(tool.snapshot().state().getProfession().isEmpty());
        assertEquals(preview, tool.snapshot().preview());
        tool.choose(preview.toBuilder().setProfession("ROGUE").build());
        assertNull(tool.next());
        tool.choose(preview);
        assertEquals("MAGE", tool.next().getPlay().getCareerOrder().getChoice());
        assertTrue(tool.blocksAbilities());
        tool.receive(reply(progress(1, 0), 10));
        assertEquals("MAGE", tool.snapshot().state().getProfession());
        tool.observe(10);
        assertTrue(tool.blocksAbilities());
        tool.observe(11);
        assertFalse(tool.blocksAbilities());
    }

    /** A stale point grant clears the preview and blocks old actions until verified new progress and a newer view. */
    @Test
    void stalePointGrantClosesOldStateAndWaitsForNewAuthority() {
        var tool = new DesktopCareer();
        var captured = progress(7, 3);
        tool.open();
        tool.next();
        tool.receive(reply(captured, 0));
        tool.allocate("WISDOM", captured);
        var order = tool.next().getPlay().getCareerOrder();
        assertEquals(Operation.ALLOCATE, order.getOperation());
        assertEquals(7, order.getExpectedVersion());
        assertTrue(tool.blocksAbilities());
        tool.receive(Account.newBuilder().setMessage("CAREER_VERSION").build());
        assertEquals("CAREER_VERSION", tool.snapshot().notice());
        assertNull(tool.snapshot().state());
        tool.observe(100);
        assertTrue(tool.blocksAbilities());
        tool.allocate("WISDOM", captured);
        assertNull(tool.next());
        tool.refresh();
        tool.next();
        tool.receive(reply(CareerState.getDefaultInstance(), 0));
        assertEquals("CAREER_UNREADABLE", tool.snapshot().notice());
        assertNull(tool.snapshot().state());
        tool.refresh();
        tool.next();
        var refreshed = progress(9, 5);
        tool.receive(reply(refreshed, 120));
        tool.observe(119);
        assertTrue(tool.blocksAbilities());
        tool.observe(120);
        assertTrue(tool.blocksAbilities());
        tool.observe(121);
        assertFalse(tool.blocksAbilities());
        assertEquals(refreshed, tool.snapshot().state());
    }

    /** A timed exercise submits the original IDs and an old button cannot submit a previous interaction again. */
    @Test
    void usesOnlyTheCurrentChallengeAndPracticeCue() {
        var tool = new DesktopCareer();
        tool.open();
        tool.next();
        var cue = PracticeCue.newBuilder().setId("interaction-once").setTarget("target").setDueStep(140).build();
        var current = progress(7, 3).toBuilder().setExercise("exercise")
                .setNextPractice("INTERRUPT").setPractice(cue).build();
        tool.receive(reply(current, 0));
        tool.practice(current);
        var order = tool.next().getPlay().getCareerOrder();
        assertEquals("exercise", order.getExercise());
        assertEquals("interaction-once", order.getPracticeObjective());
        assertEquals("INTERRUPT", order.getChoice());
        tool.receive(reply(progress(8, 3), 0));
        tool.practice(current);
        assertNull(tool.next());
        tool.reset();
        assertFalse(tool.blocksAbilities());
        assertNull(tool.snapshot().state());
    }

    /**
     * Build the exact confirmed personal projection shown by the reducer.
     * @param version displayed training version
     * @param points displayed free attribute points
     * @return ordinary class projection
     */
    private static CareerState progress(long version, int points) {
        return CareerState.newBuilder().setProfession("MAGE").setLevel(10).setVersion(version).setFreePoints(points)
                .putAttributes("WISDOM", 20).addDirections("arcane").build();
    }

    /**
     * Wrap one synthetic class reply in the ordered account shape.
     * @param career result attached to this authorized command
     * @param step server world step attached to the ordered envelope
     * @return matched account response
     */
    private static Account reply(CareerState career, long step) {
        return Account.newBuilder().setPlay(Play.newBuilder().setCareerState(career).setTick(step)).build();
    }
}
