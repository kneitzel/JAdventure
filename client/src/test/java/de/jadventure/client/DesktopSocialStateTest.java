package de.jadventure.client;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.SocialWire;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static de.jadventure.client.DesktopSocialState.Channel.DIRECT;
import static de.jadventure.client.DesktopSocialState.Channel.LOCAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify the private group projection and the chat draft while requests are ordered.
 *
 * <p>Explore failures before and after a queued command, including an edited draft
 * and a changed invitation. The reducer must distinguish a rejected send from
 * confirmed delivery, and bound the rendered log while authority remains active.</p>
 */
@Tag("JADV-232")
@Tag("JADV-234")
@Tag("JADV-234/E")
final class DesktopSocialStateTest {
    /** One exact test offer key that can be removed between a click and dispatch. */
    private static final UUID OFFER = UUID.fromString("1e6688b3-2fd6-4d7f-9ada-eb94c3190e85");

    /** A slow worker cannot drop or replace an edited draft when an older send completes. */
    @Test
    void fullQueueAndEarlierConfirmationRetainTheEditedDraft() {
        var state = ready(List.of(), List.of());
        state.channel(DIRECT);
        state.recipient("Morgan");
        state.draft("proposed line");
        state.send();
        assertTrue(state.snapshot().pending());
        assertTrue(state.snapshot().messages().isEmpty());

        state.draft("");
        state.draft("proposed line");
        state.send();
        assertEquals("SOCIAL_QUEUE_FULL", state.snapshot().chatNotice());
        var send = state.next(false);
        assertEquals("WHISPER", SocialWire.text(send.getSpecial(), "channel", 10));
        assertEquals("Morgan", SocialWire.text(send.getSpecial(), "name", 24));
        assertEquals("proposed line", SocialWire.text(send.getSpecial(), "body", 1_000));
        state.receive(reply(List.of(), List.of(), List.of(message("WHISPER", "Robin", "proposed line"))));

        assertEquals("proposed line", state.snapshot().draft(), "same text entered later belongs to another draft");
        assertEquals("SOCIAL_QUEUE_FULL", state.snapshot().chatNotice(), "the newer rejected click stays visible");
        assertFalse(state.snapshot().pending());
        assertEquals(List.of(new DesktopSocialState.Message(DIRECT, "Robin", "proposed line")), state.snapshot().messages());
        assertNull(state.next(false));
    }

    /** Explicit rejects retain draft and no local echo; a matching confirmation clears only the submitted draft. */
    @Test
    void explicitRejectionsAndConfirmedSendAreDistinguished() {
        var state = ready(List.of(), List.of());
        state.draft("hear this");
        state.send();
        assertEquals("CHAT", action(state.next(false)));
        state.receive(error("SOCIAL_DENIED"));
        assertTrue(state.snapshot().authorized());
        assertEquals("SOCIAL_DENIED", state.snapshot().chatNotice());
        assertEquals("hear this", state.snapshot().draft());
        assertTrue(state.snapshot().messages().isEmpty());

        state.send();
        assertEquals("CHAT", action(state.next(false)));
        state.receive(error("CHAT_RATE_LIMIT"));
        assertEquals("CHAT_RATE_LIMIT", state.snapshot().chatNotice());
        assertEquals("hear this", state.snapshot().draft());
        assertNull(state.next(false), "retry is explicit");
        state.send();
        assertEquals("CHAT", action(state.next(false)));
        state.receive(reply(List.of(), List.of(), List.of(message("SAY", "Robin", "hear this"))));
        assertEquals("", state.snapshot().draft());
        assertEquals("CHAT_SUBMITTED", state.snapshot().chatNotice());
        assertEquals(new DesktopSocialState.Message(LOCAL, "Robin", "hear this"), state.snapshot().messages().getFirst());
    }

    /** A read can withdraw a clicked offer before the account worker takes the exact action. */
    @Test
    void pendingOfferIsCheckedAgainAfterAnOrderedAuthorityRefresh() {
        var state = ready(List.of(), List.of(offer()));
        assertEquals(OFFER, state.snapshot().offers().getFirst().id());
        assertEquals("READ", action(state.next(true)));
        state.accept(OFFER);
        assertTrue(state.snapshot().pending());
        state.receive(reply(List.of(), List.of(), List.of()));
        assertNull(state.next(false));
        assertEquals("OFFER_UNAVAILABLE", state.snapshot().groupNotice());
        assertTrue(state.snapshot().offers().isEmpty());

        refresh(state, reply(List.of(), List.of(offer()), List.of()));
        state.decline(OFFER);
        var command = state.next(false);
        assertEquals("DECLINE", action(command));
        assertEquals(OFFER.toString(), SocialWire.text(command.getSpecial(), "offer", 36));
        state.receive(error("SOCIAL_DENIED"));
        assertEquals("SOCIAL_DENIED", state.snapshot().groupNotice());
        assertTrue(state.snapshot().offers().isEmpty(), "an exact refused offer is immediately withdrawn");
    }

    /** Failed reads clear actionable data and a visit ending fences late replies and all conversation. */
    @Test
    void refreshFailureAndVisitEndEachClearTheirOwnScope() {
        var state = ready(List.of(member()), List.of(offer()));
        assertEquals(12, state.snapshot().members().getFirst().health());
        refresh(state, reply(List.of(member()), List.of(offer()), List.of(message("GROUP", "Morgan", "old visit only"))));
        assertEquals("READ", action(state.next(true)));
        state.accept(OFFER);
        state.draft("keep editing");
        state.receive(error("ACCOUNT_OPERATION_FAILED"));
        assertFalse(state.snapshot().authorized());
        assertTrue(state.snapshot().members().isEmpty());
        assertTrue(state.snapshot().offers().isEmpty());
        assertEquals("SOCIAL_UNAVAILABLE", state.snapshot().groupNotice());
        assertEquals("keep editing", state.snapshot().draft());
        assertEquals(1, state.snapshot().messages().size());
        assertNull(state.next(false));

        assertEquals("READ", action(state.next(true)));
        state.revoke();
        state.receive(reply(List.of(member()), List.of(offer()), List.of(message("WHISPER", "Morgan", "old visit only"))));
        state.send();
        state.accept(OFFER);
        var after = state.snapshot();
        assertFalse(after.authorized());
        assertFalse(after.pending());
        assertTrue(after.messages().isEmpty());
        assertTrue(after.members().isEmpty());
        assertEquals("", after.draft());
        assertEquals("", after.chatNotice());
        assertNull(state.next(true));
    }

    /** Invalid projections never expose partially decoded rows and the live log is bounded. */
    @Test
    void completeValidatedProjectionsBoundTheLiveLog() {
        var state = ready(List.of(), List.of());
        for (int batch = 0; batch < 5; batch++) {
            var messages = new ArrayList<Struct>();
            for (int line = 0; line < 16; line++) {
                messages.add(message("SAY", "Morgan", "line " + (batch * 16 + line)));
            }
            refresh(state, reply(List.of(), List.of(), messages));
        }
        assertEquals(64, state.snapshot().messages().size());
        assertEquals("line 16", state.snapshot().messages().getFirst().body());
        assertEquals("line 79", state.snapshot().messages().getLast().body());
        refresh(state, reply(List.of(member()), List.of(), List.of(message("ALIEN", "Morgan", "invalid"))));
        assertFalse(state.snapshot().authorized());
        assertTrue(state.snapshot().members().isEmpty());
        assertEquals("line 79", state.snapshot().messages().getLast().body());
    }

    /**
     * Create a newly confirmed desktop projection with no live messages.
     * @param members allowed group seats
     * @param offers allowed current offers
     * @return render-owner state
     */
    private static DesktopSocialState ready(List<Struct> members, List<Struct> offers) {
        var state = new DesktopSocialState();
        assertFalse(state.snapshot().authorized());
        refresh(state, reply(members, offers, List.of()));
        assertTrue(state.snapshot().authorized());
        return state;
    }

    /**
     * Apply one correlated read response after taking its matching command.
     * @param state render owner
     * @param reply complete refresh response
     */
    private static void refresh(DesktopSocialState state, Account reply) {
        assertEquals("READ", action(state.next(true)));
        state.receive(reply);
    }

    /**
     * Identify an existing generated social command.
     * @param command claimed outgoing command
     * @return exact wire verb
     */
    private static String action(Account.Builder command) {
        assertEquals(SocialWire.OPERATION, command.getOperation());
        return SocialWire.text(command.getSpecial(), "action", 20);
    }

    /**
     * Create a complete generated social reply.
     * @param members released group seats
     * @param offers released offers
     * @param messages newly delivered chat lines
     * @return matched response fixture
     */
    private static Account reply(List<Struct> members, List<Struct> offers, List<Struct> messages) {
        var reply = SocialWire.rows(Struct.newBuilder(), "members", members);
        SocialWire.rows(reply, "offers", offers);
        SocialWire.rows(reply, "messages", messages);
        reply.putFields("ignored", Value.newBuilder().setListValue(ListValue.getDefaultInstance()).build());
        return Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(reply).build();
    }

    /**
     * Create the normal account error envelope for a matched command.
     * @param reason safe returned reason
     * @return matched error fixture
     */
    private static Account error(String reason) {
        return Account.newBuilder().setOperation("error").setMessage(reason).build();
    }

    /** {@return an exact incoming invitation} */
    private static Struct offer() {
        var row = SocialWire.text(Struct.newBuilder(), "id", OFFER.toString());
        SocialWire.text(row, "sender", "Morgan");
        return SocialWire.flag(row, "request", false).build();
    }

    /** {@return a connected group member with current released values} */
    private static Struct member() {
        var row = SocialWire.text(Struct.newBuilder(), "name", "Morgan");
        SocialWire.text(row, "area", "zone:meadow");
        SocialWire.flag(row, "leader", true);
        SocialWire.flag(row, "connected", true);
        SocialWire.flag(row, "combat", false);
        row.putFields("health", Value.newBuilder().setNumberValue(12).build());
        row.putFields("maxHealth", Value.newBuilder().setNumberValue(15).build());
        row.putFields("energy", Value.newBuilder().setNumberValue(5).build());
        row.putFields("maxEnergy", Value.newBuilder().setNumberValue(10).build());
        return row.build();
    }

    /**
     * Build one authorized line or an intentionally invalid channel for validation.
     * @param channel generated channel name
     * @param sender released sender
     * @param body released content
     * @return message row
     */
    private static Struct message(String channel, String sender, String body) {
        var row = SocialWire.text(Struct.newBuilder(), "channel", channel);
        SocialWire.text(row, "sender", sender);
        return SocialWire.text(row, "body", body).build();
    }
}
