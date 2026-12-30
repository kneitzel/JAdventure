package de.jadventure.application.account;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.application.world.SocialService;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.util.UUID;

/**
 * Translate account protocol structures to and from the authorized social contract.
 *
 * <p>Decode only operation fields understood by the social service. Encode the recipient's authorized snapshot, which
 * already incorporates membership and visibility rules. {@link de.jadventure.application.world.SocialService} owns
 * invitations, membership and delivery.</p>
 */
final class AccountSocial {
    /** Stateless account boundary mapping. */
    private AccountSocial() {
    }

    /**
     * Decode only the required fields for a bounded social operation.
     * @param request generated special payload
     * @return request without network-supplied player authority
     * @throws IllegalArgumentException if the envelope has an invalid value
     */
    static SocialService.Command read(Struct request) {
        try {
            var action = SocialService.Action.valueOf(SocialWire.text(request, "action", 20).toUpperCase(java.util.Locale.ROOT));
            String name = switch (action) {
                case INVITE, REQUEST, DELEGATE, REMOVE, FOLLOW, IGNORE, UNIGNORE, CHAT -> SocialWire.text(request, "name", 24);
                default -> "";
            };
            UUID offer = switch (action) {
                case ACCEPT, DECLINE -> UUID.fromString(SocialWire.text(request, "offer", 36));
                default -> null;
            };
            var channel = action == SocialService.Action.CHAT
                    ? SocialService.Channel.valueOf(SocialWire.text(request, "channel", 10)) : null;
            String body = action == SocialService.Action.CHAT ? SocialWire.text(request, "body", 1_000) : "";
            return new SocialService.Command(action, name, offer, channel, body);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("SOCIAL_DENIED");
        }
    }

    /**
     * Encode the private group projection without including world handles or personal observations.
     * @param view current authorized social state
     * @return generated separate social response
     */
    static Struct write(SocialService.Snapshot view) {
        var result = Struct.newBuilder();
        SocialWire.text(result, "group", view.group());
        SocialWire.flag(result, "restricted", view.restricted());
        SocialWire.flag(result, "sharing", view.sharing());
        SocialWire.flag(result, "suppress", view.suppress());
        SocialWire.text(result, "following", view.following());
        SocialWire.rows(result, "members", view.members().stream().map(AccountSocial::member).toList());
        SocialWire.rows(result, "offers", view.offers().stream().map(AccountSocial::offer).toList());
        SocialWire.rows(result, "messages", view.messages().stream().map(AccountSocial::message).toList());
        var ignored = ListValue.newBuilder();
        view.ignored().forEach(name -> ignored.addValues(SocialWire.string(name)));
        result.putFields("ignored", Value.newBuilder().setListValue(ignored).build());
        return result.build();
    }

    /**
     * Write stable group facts and only explicitly released current statistics or coordinates.
     * @param member authorized group member
     * @return bounded generated row
     */
    private static Struct member(SocialService.Member member) {
        var row = SocialWire.text(Struct.newBuilder(), "name", member.name());
        SocialWire.flag(row, "leader", member.leader());
        SocialWire.flag(row, "connected", member.connected());
        if (member.connected()) {
            SocialWire.text(row, "area", member.area());
            SocialWire.flag(row, "combat", member.inCombat());
            number(row, "health", member.vitals().health());
            number(row, "maxHealth", member.vitals().healthLimit());
            number(row, "energy", member.vitals().energy());
            number(row, "maxEnergy", member.vitals().resourceLimit());
        }
        if (member.position() != null) {
            number(row, "x", member.position().x());
            number(row, "y", member.position().y());
        }
        return row.build();
    }

    /**
     * Write a private actionable offer.
     * @param offer current proposal
     * @return generated offer row
     */
    private static Struct offer(SocialService.Proposal offer) {
        var row = SocialWire.text(Struct.newBuilder(), "id", offer.id().toString());
        SocialWire.text(row, "sender", offer.sender());
        SocialWire.flag(row, "request", offer.request());
        return row.build();
    }

    /**
     * Write one delivered line without adding other recipients or data from their views.
     * @param message private live line
     * @return generated message row
     */
    private static Struct message(SocialService.Message message) {
        var row = SocialWire.text(Struct.newBuilder(), "channel", message.channel().name());
        SocialWire.text(row, "sender", message.sender());
        SocialWire.text(row, "body", message.body());
        return row.build();
    }

    /**
     * Add an integer-sized field to the existing structured payload.
     * @param row generated output row
     * @param key stable field name
     * @param value authorized bounded integer
     */
    private static void number(Struct.Builder row, String key, int value) {
        row.putFields(key, Value.newBuilder().setNumberValue(value).build());
    }
}
