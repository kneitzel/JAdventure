package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify how matched account replies change the wizard role and its visible draft.
 *
 * <p>The cases distinguish a reply that explicitly changes authority from a generic
 * operation failure. They also check that the desktop can clear a failed draft
 * without treating the wizard window itself as closed.</p>
 */
@Tag("JADV-232")
@Tag("JADV-232/H")
final class AccountLinkWizardTest {
    /** Authorized role changes require a roster or the typed route's own role decision. */
    @Test
    void acceptsQualifiedRoleRepliesAndClearsLostAccountAuthority() {
        var roster = Account.newBuilder().setRoster(Roster.getDefaultInstance());
        assertTrue(AccountLink.wizardRole(false, roster.setWizard(true).build()));
        assertFalse(AccountLink.wizardRole(true, roster.setWizard(false).build()));

        var region = reply("WIZARD_GROUND_REGION").setWizardGroundView(WizardGroundView.getDefaultInstance());
        assertTrue(AccountLink.wizardRole(false, region.setWizard(true).build()));
        assertFalse(AccountLink.wizardRole(true, region.setWizard(false).build()));
        var unavailable = reply("WIZARD_UNAVAILABLE");
        assertTrue(AccountLink.wizardRole(true, unavailable.setWizard(true).build()));
        assertFalse(AccountLink.wizardRole(true, unavailable.setWizard(false).build()));

        assertFalse(AccountLink.wizardRole(true, Account.newBuilder().setMessage("SIGNED_OUT").build()));
        assertFalse(AccountLink.wizardRole(true, Account.newBuilder().setMessage("ACCOUNT_REQUIRED").build()));
    }

    /** Ordinary or ambiguous failures carry no new role assertion. */
    @Test
    void keepsCurrentRoleWhenTheResponseHasNoAuthorityDecision() {
        assertTrue(AccountLink.wizardRole(true, reply("ACCOUNT_BUSY").build()));
        assertTrue(AccountLink.wizardRole(true, reply("ACCOUNT_OPERATION_FAILED").build()));
        assertTrue(AccountLink.wizardRole(true, reply("WIZARD_UNCERTAIN").build()));
        assertTrue(AccountLink.wizardRole(true,
                Account.newBuilder().setOperation("error").setMessage("ACCOUNT_OPERATION_FAILED").build()));
        assertTrue(AccountLink.wizardRole(true,
                Account.newBuilder().setOperation("wizard").setMessage("WIZARD_UNAVAILABLE").build()));
        assertFalse(AccountLink.wizardRole(false, reply("ACCOUNT_BUSY").setWizard(true).build()));
    }

    /** A transient failure invalidates the displayed draft and requires a fresh region before further edits. */
    @Test
    void clearsTheDraftOnTransientFailureWithoutClosingTheWizard() {
        String area = "zone:wizard-test";
        String proposal = "proof-of-pending-preview";
        var state = new WizardDesktopState();
        state.open(0, 0);
        assertEquals(Action.REGION, state.next().getAction());
        state.receive(reply("WIZARD_GROUND_REGION").setWizard(true).setWizardGroundView(WizardGroundView.newBuilder()
                .setArea(area).setWidth(3).setHeight(3).setRevision(4).addRows("...")).build());
        var create = WizardGround.newBuilder().setAction(Action.PREPARE_CREATE).setArea(area).setRevision(4)
                .setTemplate("item:staff").setX(1).setY(1).build();
        state.request(create);
        assertEquals(create, state.next());
        state.receive(reply("WIZARD_CONFIRM_REQUIRED").setWizard(true).setWizardGroundView(WizardGroundView.newBuilder()
                .setArea(area).setProposal(WizardGroundProposal.newBuilder().setId(proposal)
                        .setAction(Action.PREPARE_CREATE).setTarget("new-item").setTemplate("item:staff")
                        .setX(1).setY(1).setUntil("2026-12-30T12:00:30Z"))).build());
        var confirm = WizardGround.newBuilder().setAction(Action.CONFIRM).setArea(area).setProposal(proposal).build();
        state.request(confirm);
        assertEquals(confirm, state.next());
        var failure = reply("ACCOUNT_OPERATION_FAILED").build();
        assertTrue(AccountLink.wizardRole(true, failure));
        state.receive(failure);
        assertTrue(state.snapshot().open());
        assertNull(state.snapshot().preview());
        assertNull(state.snapshot().region());
        assertEquals("WIZARD_UNAVAILABLE", state.snapshot().status());
        state.request(confirm);
        assertNull(state.next());
        state.request(WizardGround.newBuilder().setAction(Action.REGION).build());
        assertEquals(Action.REGION, state.next().getAction());
    }

    /**
     * Create a matched account response on the typed wizard route.
     * @param status safe response code
     * @return generated response builder
     */
    private static Account.Builder reply(String status) {
        return Account.newBuilder().setOperation(WizardDesktopState.OPERATION).setMessage(status);
    }
}
