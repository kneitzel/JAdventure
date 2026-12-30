package de.jadventure.client;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reduce the current account visit's group, ignore-list and chat replies to desktop state.
 *
 * <p>Stage invitations and the chat draft locally. {@link #next(boolean)} serializes
 * a queued action or refresh, and {@link #receive(Account)} applies its typed reply.
 * A draft remains local until submitted. Only the server projection supplies group
 * membership and messages, and {@link #revoke()} clears private state for the visit.
 * The wire envelope belongs to {@link de.jadventure.facade.game.client.protocol.SocialWire}.</p>
 */
final class DesktopSocialState {
    /** Number of previously delivered messages retained in this desktop visit. */
    private static final int MESSAGE_LIMIT = 64;
    /** Length accepted by the wire for chat bodies before the server checks the displayed length. */
    private static final int DRAFT_LENGTH = 1_000;
    /** Length accepted for a complete character name. */
    private static final int NAME_LENGTH = 24;
    /** Status used when the social projection needs a fresh grant. */
    private static final String UNAVAILABLE = "SOCIAL_UNAVAILABLE";
    /** One explicit user command awaiting the account worker. */
    private Order queued;
    /** Exact command currently owned by the account worker, including refresh. */
    private Order outstanding;
    /** Permanent fence when the view returns its visit or loses its transport scope. */
    private boolean ended;
    /** Last authorized social projection, or null until confirmed. */
    private Projection projection;
    /** Displayed live deliveries, in receipt order. */
    private final ArrayDeque<Message> messages = new ArrayDeque<>();
    /** Active outgoing chat channel. */
    private Channel channel = Channel.LOCAL;
    /** Edited complete name used for direct chat or mute preferences. */
    private String recipient = "";
    /** In-progress text. */
    private String draft = "";
    /** Incremented after a user edit, even when a later edit restores the text that was sent. */
    private long draftRevision;
    /** Latest group-control response. */
    private String groupNotice = "";
    /** Latest chat-control response. */
    private String chatNotice = "";

    /** {@return an immutable copy of the social data and controls for this visit} */
    Snapshot snapshot() {
        var current = projection == null ? Projection.EMPTY : projection;
        return new Snapshot(projection != null, current.members(), current.offers(), List.copyOf(messages),
                groupNotice, chatNotice, recipient, draft, channel, current.ignored(), actionPending());
    }

    /**
     * Accept an exact currently released offer.
     * @param id displayed offer identity
     */
    void accept(UUID id) {
        decide(Action.ACCEPT, id);
    }

    /**
     * Decline an exact currently released offer.
     * @param id displayed offer identity
     */
    void decline(UUID id) {
        decide(Action.DECLINE, id);
    }

    /** Request release of the current group seat. */
    void leave() {
        if (projection != null && !projection.members().isEmpty()) {
            enqueue(new Order(Action.LEAVE, fields(Action.LEAVE).build(), null, 0));
        }
    }

    /**
     * Invite an exact named character to the current or newly formed group.
     * @param name full entered character name
     */
    void invite(String name) {
        named(Action.INVITE, name);
    }

    /**
     * Add the exact named character to the server's mute preferences.
     * @param name full entered character name
     */
    void mute(String name) {
        named(Action.IGNORE, name);
    }

    /**
     * Remove the exact named character from the server's mute preferences.
     * @param name full entered character name
     */
    void unmute(String name) {
        named(Action.UNIGNORE, name);
    }

    /**
     * Set the outgoing channel without issuing a command.
     * @param next player-writable channel
     */
    void channel(Channel next) {
        if (!ended && next != Channel.SYSTEM && channel != next) {
            channel = Objects.requireNonNull(next);
            draftRevision++;
        }
    }

    /**
     * Replace the name input with bounded text.
     * @param next edited name
     */
    void recipient(String next) {
        next = fit(next, NAME_LENGTH);
        if (!ended && !recipient.equals(next)) {
            recipient = next;
            draftRevision++;
        }
    }

    /**
     * Replace the chat input with bounded text.
     * @param next edited chat body
     */
    void draft(String next) {
        next = fit(next, DRAFT_LENGTH);
        if (!ended && !draft.equals(next)) {
            draft = next;
            draftRevision++;
        }
    }

    /** Submit the exact edited message without displaying an optimistic echo. */
    void send() {
        if (ended) {
            return;
        }
        if (draft.isBlank()) {
            chatNotice = "CHAT_EMPTY";
            return;
        }
        if (channel == Channel.DIRECT && recipient.isBlank()) {
            chatNotice = "CHAT_NAME_REQUIRED";
            return;
        }
        var intent = SocialWire.text(fields(Action.CHAT), "channel", channel.wire);
        SocialWire.text(intent, "body", draft);
        if (channel == Channel.DIRECT) {
            SocialWire.text(intent, "name", recipient);
        }
        enqueue(new Order(Action.CHAT, intent.build(), null, draftRevision));
    }

    /** {@return whether the ordered worker is waiting for or sending an explicit social action} */
    private boolean actionPending() {
        return queued != null || outstanding != null && outstanding.action() != Action.READ;
    }

    /**
     * Bind a request to the exact offer rather than the displayed row or sender.
     * @param action accept or decline
     * @param id exact offer key
     */
    private void decide(Action action, UUID id) {
        if (ended) {
            return;
        }
        if (!containsOffer(id)) {
            groupNotice = "OFFER_UNAVAILABLE";
            return;
        }
        var intent = SocialWire.text(fields(action), "offer", id.toString());
        enqueue(new Order(action, intent.build(), id, 0));
    }

    /**
     * Build an action addressed to one complete character name.
     * @param action command taking a character name
     * @param name entered name
     */
    private void named(Action action, String name) {
        if (ended) {
            return;
        }
        if (name.isBlank()) {
            notice(action, "CHAT_NAME_REQUIRED");
            return;
        }
        var intent = SocialWire.text(fields(action), "name", name);
        enqueue(new Order(action, intent.build(), null, 0));
    }

    /**
     * Guard the one action slot and the current social authorization.
     * @param order exact user-selected action
     */
    private void enqueue(Order order) {
        if (projection == null) {
            notice(order.action(), UNAVAILABLE);
        } else if (actionPending()) {
            notice(order.action(), "SOCIAL_QUEUE_FULL");
        } else {
            queued = order;
            notice(order.action(), order.action().waiting());
        }
    }

    /**
     * Take the exact next social exchange for the current visit.
     * @param refresh whether to use the slot for the due authorization poll
     * @return command builder for the account worker, or null when no command can be sent
     */
    Account.Builder next(boolean refresh) {
        if (ended || outstanding != null) {
            return null;
        }
        if (refresh) {
            outstanding = new Order(Action.READ, fields(Action.READ).build(), null, 0);
        } else {
            var order = queued;
            queued = null;
            if (order == null || projection == null) {
                return null;
            }
            if (order.offer() != null && !containsOffer(order.offer())) {
                groupNotice = "OFFER_UNAVAILABLE";
                return null;
            }
            if (order.action() == Action.LEAVE && projection.members().isEmpty()) {
                groupNotice = UNAVAILABLE;
                return null;
            }
            outstanding = order;
        }
        return Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(outstanding.intent());
    }

    /**
     * Apply the matched account reply after the caller validates visit, release and correlation.
     * @param response generated current account response
     */
    void receive(Account response) {
        var order = outstanding;
        outstanding = null;
        if (order == null) {
            return;
        }
        Action action = order.action();
        if (SocialWire.OPERATION.equals(response.getOperation()) && response.hasSpecial()) {
            try {
                apply(response.getSpecial());
            } catch (IllegalArgumentException malformed) {
                unconfirmed(action);
                return;
            }
            if (action == Action.CHAT && order.draftRevision() == draftRevision) {
                draft = "";
                draftRevision++;
            }
            if (action != Action.READ) {
                completeNotice(action, action.confirmation);
            }
        } else if (action != Action.READ && "error".equals(response.getOperation())
                && ("SOCIAL_DENIED".equals(response.getMessage()) || "CHAT_RATE_LIMIT".equals(response.getMessage()))) {
            reject(order, response.getMessage());
        } else {
            unconfirmed(action);
        }
    }

    /**
     * Replace the private projection and append only newly delivered live messages.
     * @param reply complete validated server response payload
     * @throws IllegalArgumentException if the payload cannot be used as a social projection
     */
    private void apply(Struct reply) {
        var members = rows(reply, "members").stream().map(DesktopSocialState::member).toList();
        var offers = rows(reply, "offers").stream().map(DesktopSocialState::offer).toList();
        var delivered = rows(reply, "messages").stream().map(DesktopSocialState::message).toList();
        var ignored = list(reply, "ignored").stream().map(DesktopSocialState::ignoredName).toList();
        projection = new Projection(members, offers, ignored);
        for (var message : delivered) {
            if (messages.size() == MESSAGE_LIMIT) {
                messages.removeFirst();
            }
            messages.addLast(message);
        }
        if (UNAVAILABLE.equals(groupNotice)) {
            groupNotice = "";
        }
        if (UNAVAILABLE.equals(chatNotice)) {
            chatNotice = "";
        }
    }

    /**
     * Reflect a server rejection and immediately stop offering a refused old invitation.
     * @param order exact previously sent action
     * @param reason safe confirmed server status
     */
    private void reject(Order order, String reason) {
        if (order.offer() != null && projection != null) {
            var remaining = projection.offers().stream().filter(offer -> !offer.id().equals(order.offer())).toList();
            projection = new Projection(projection.members(), remaining, projection.ignored());
        }
        completeNotice(order.action(), reason);
    }

    /**
     * Clear controls after a failed authorization refresh or unexpected action response.
     * @param action request whose outcome cannot be proven
     */
    private void unconfirmed(Action action) {
        projection = null;
        if (queued != null) {
            notice(queued.action(), UNAVAILABLE);
            queued = null;
        }
        groupNotice = UNAVAILABLE;
        if (action.chat) {
            completeNotice(action, action == Action.CHAT ? "CHAT_SEND_UNCERTAIN" : UNAVAILABLE);
        }
    }

    /** Drop all visit-private data and fence outstanding replies after the visit is lost. */
    void revoke() {
        ended = true;
        projection = null;
        queued = null;
        outstanding = null;
        messages.clear();
        channel = Channel.LOCAL;
        recipient = "";
        draft = "";
        groupNotice = "";
        chatNotice = "";
    }

    /**
     * Check that the exact offer is still present in the current projection.
     * @param id previously displayed UUID
     * @return whether the offer can currently be acted upon
     */
    private boolean containsOffer(UUID id) {
        return projection != null && projection.offers().stream().anyMatch(offer -> offer.id().equals(id));
    }

    /**
     * Keep feedback for newer rejected input while an earlier operation completes.
     * @param action finished action
     * @param status reply outcome
     */
    private void completeNotice(Action action, String status) {
        String current = action.chat ? chatNotice : groupNotice;
        if (action.waiting().equals(current)) {
            notice(action, status);
        }
    }

    /**
     * Put feedback in the pane that owns the action.
     * @param action attempted action
     * @param status bounded local or server reason code
     */
    private void notice(Action action, String status) {
        if (action.chat) {
            chatNotice = status;
        } else {
            groupNotice = status;
        }
    }

    /**
     * Begin a typed request using the generated account special payload.
     * @param action selected operation
     * @return generated payload builder
     */
    private static Struct.Builder fields(Action action) {
        return SocialWire.text(Struct.newBuilder(), "action", action.name());
    }

    /**
     * Limit editable text without leaving an unpaired surrogate after clipping a paste.
     * @param text edited text
     * @param max maximum wire length
     * @return bounded editable text
     */
    private static String fit(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    /**
     * Decode the exact ordered values in a required list.
     * @param reply generated social payload
     * @param field expected field
     * @return typed generated values
     */
    private static List<Value> list(Struct reply, String field) {
        return required(reply, field, Value.KindCase.LIST_VALUE).getListValue().getValuesList();
    }

    /**
     * Decode one required list of structured rows atomically.
     * @param reply generated social payload
     * @param field expected field
     * @return generated rows
     * @throws IllegalArgumentException if a row has the wrong wire kind
     */
    private static List<Struct> rows(Struct reply, String field) {
        return list(reply, field).stream().map(value -> {
            if (!value.hasStructValue()) {
                throw new IllegalArgumentException("Expected a social row");
            }
            return value.getStructValue();
        }).toList();
    }

    /**
     * Require an actual value of the specified wire type.
     * @param row generated payload or row
     * @param field expected wire field
     * @param kind required wire type
     * @return actual typed field
     * @throws IllegalArgumentException if the field is missing or malformed
     */
    private static Value required(Struct row, String field, Value.KindCase kind) {
        var value = row.getFieldsMap().get(field);
        if (value == null || value.getKindCase() != kind) {
            throw new IllegalArgumentException("Invalid social field");
        }
        return value;
    }

    /**
     * Read a released current or maximum combat value without numeric coercion.
     * @param row generated connected member row
     * @param field expected stat name
     * @return nonnegative released combat value
     * @throws IllegalArgumentException if the field is absent, fractional, or outside range
     */
    private static int stat(Struct row, String field) {
        double value = required(row, field, Value.KindCase.NUMBER_VALUE).getNumberValue();
        if (!(value >= 0 && value <= Integer.MAX_VALUE && value == Math.rint(value))) {
            throw new IllegalArgumentException("Invalid social stat");
        }
        return (int) value;
    }

    /**
     * Read a required released boolean.
     * @param row generated row
     * @param field expected flag name
     * @return exact flag
     * @throws IllegalArgumentException if the field is missing or has the wrong type
     */
    private static boolean flag(Struct row, String field) {
        return required(row, field, Value.KindCase.BOOL_VALUE).getBoolValue();
    }

    /**
     * Read required bounded text without coercion.
     * @param row generated row
     * @param field expected text name
     * @param max maximum accepted length
     * @return exact released text
     * @throws IllegalArgumentException if the field is missing, malformed or too long
     */
    private static String text(Struct row, String field, int max) {
        String value = required(row, field, Value.KindCase.STRING_VALUE).getStringValue();
        if (value.length() > max) {
            throw new IllegalArgumentException("Invalid social text");
        }
        return value;
    }

    /**
     * Read a member and apply the disclosure boundary on offline seats.
     * @param row generated member row
     * @return member data for the group pane
     * @throws IllegalArgumentException if a required member field is invalid
     */
    private static Member member(Struct row) {
        String name = text(row, "name", NAME_LENGTH);
        boolean leader = flag(row, "leader");
        if (!flag(row, "connected")) {
            return new Member(name, leader, false, "", false, 0, 0, 0, 0);
        }
        String area = required(row, "area", Value.KindCase.STRING_VALUE).getStringValue();
        return new Member(name, leader, true, area, flag(row, "combat"), stat(row, "health"),
                stat(row, "maxHealth"), stat(row, "energy"), stat(row, "maxEnergy"));
    }

    /**
     * Read the currently granted exact offer.
     * @param row generated offer row
     * @return actionable offer
     * @throws IllegalArgumentException if a field or the offer identity is invalid
     */
    private static Offer offer(Struct row) {
        return new Offer(UUID.fromString(text(row, "id", 36)), text(row, "sender", NAME_LENGTH), flag(row, "request"));
    }

    /**
     * Read a delivered message rather than the local send draft.
     * @param row generated message row
     * @return released line
     * @throws IllegalArgumentException if a field or the channel is invalid
     */
    private static Message message(Struct row) {
        return new Message(Channel.fromWire(text(row, "channel", 10)), text(row, "sender", NAME_LENGTH),
                text(row, "body", DRAFT_LENGTH));
    }

    /**
     * Read a complete ignored character name released by the server.
     * @param value private mute-list entry
     * @return exact stored name
     * @throws IllegalArgumentException if the entry has the wrong wire kind or exceeds the name limit
     */
    private static String ignoredName(Value value) {
        if (!value.hasStringValue() || value.getStringValue().length() > NAME_LENGTH) {
            throw new IllegalArgumentException("Invalid ignored character");
        }
        return value.getStringValue();
    }

    /** Desktop channels and their names in the existing generated account payload. */
    enum Channel {
        /** Perceptible characters in the local area. */
        LOCAL("SAY"),
        /** Current group members. */
        GROUP("GROUP"),
        /** The named recipient addressed by its complete name. */
        DIRECT("WHISPER"),
        /** Trusted server notices, displayed only. */
        SYSTEM("SYSTEM");

        /** Exact name used in the existing wire contract. */
        private final String wire;

        /**
         * Bind the label to the wire channel.
         * @param wire exact wire channel
         */
        Channel(String wire) {
            this.wire = wire;
        }

        /**
         * Decode an allowed message channel.
         * @param wire released channel name
         * @return corresponding desktop display channel
         * @throws IllegalArgumentException if the name is not a supported channel
         */
        private static Channel fromWire(String wire) {
            for (var channel : values()) {
                if (channel.wire.equals(wire)) {
                    return channel;
                }
            }
            throw new IllegalArgumentException("Invalid chat channel");
        }
    }

    /** Existing actions with their pane and local acknowledgement labels. */
    private enum Action {
        /** Poll the live social projection. */
        READ(false, ""),
        /** Send one invitation. */
        INVITE(false, "GROUP_INVITED"),
        /** Accept the exact offer. */
        ACCEPT(false, "GROUP_ACCEPTED"),
        /** Decline the exact offer. */
        DECLINE(false, "GROUP_DECLINED"),
        /** Release the current group seat. */
        LEAVE(false, "GROUP_LEFT"),
        /** Submit one chat body. */
        CHAT(true, "CHAT_SUBMITTED"),
        /** Persist a mute preference. */
        IGNORE(true, "CHAT_MUTED"),
        /** Remove an existing mute preference. */
        UNIGNORE(true, "CHAT_UNMUTED");

        /** Whether the chat pane owns the command feedback. */
        private final boolean chat;
        /** Local acknowledgement label after a confirmed response. */
        private final String confirmation;

        /**
         * Associate an action with its pane and successful status.
         * @param chat whether the chat pane owns the action
         * @param confirmation acknowledged status code
         */
        Action(boolean chat, String confirmation) {
            this.chat = chat;
            this.confirmation = confirmation;
        }

        /** {@return feedback displayed while this action is waiting} */
        private String waiting() {
            return chat ? "CHAT_WAITING" : "GROUP_WAITING";
        }
    }

    /**
     * One exact social order owned by the desktop queue or account worker.
     * @param action command discriminator
     * @param intent complete generated command
     * @param offer exact selected offer when needed, otherwise null
     * @param draftRevision editor revision captured at send time
     */
    private record Order(Action action, Struct intent, UUID offer, long draftRevision) { }

    /**
     * Authoritatively released group and preference rows.
     * @param members members in server order
     * @param offers current offers in server order
     * @param ignored complete names in the private mute list
     */
    private record Projection(List<Member> members, List<Offer> offers, List<String> ignored) {
        /** No controls or rows before authorization. */
        private static final Projection EMPTY = new Projection(List.of(), List.of(), List.of());
    }

    /**
     * Immutable display data for one desktop social view.
     * @param authorized whether the current visit has a confirmed social projection
     * @param members confirmed members in server order
     * @param offers only currently usable offers
     * @param messages bounded list of live deliveries, oldest first
     * @param groupNotice current group-command feedback
     * @param chatNotice current chat-command feedback
     * @param recipient current complete name input
     * @param draft current unsent chat text
     * @param channel currently chosen outgoing channel
     * @param ignored confirmed mute-list names
     * @param pending whether a user action occupies the queue slot
     */
    record Snapshot(boolean authorized, List<Member> members, List<Offer> offers, List<Message> messages,
                    String groupNotice, String chatNotice, String recipient, String draft, Channel channel,
                    List<String> ignored, boolean pending) { }

    /**
     * Group member facts, with live values only for a connected seat.
     * @param name displayed complete character name
     * @param leader whether this is the current leader
     * @param connected whether live values are released
     * @param area released public zone or instance label
     * @param combat whether current combat is active
     * @param health current life
     * @param maxHealth maximum life
     * @param energy current resource
     * @param maxEnergy maximum resource
     */
    record Member(String name, boolean leader, boolean connected, String area, boolean combat,
                  int health, int maxHealth, int energy, int maxEnergy) { }

    /**
     * Exactly one actionable proposal.
     * @param id exact offer identifier
     * @param sender proposer name
     * @param request whether this is a request to join
     */
    record Offer(UUID id, String sender, boolean request) { }

    /**
     * One message delivered by the server on this visit.
     * @param channel released channel
     * @param sender released sender or empty for a trusted notice
     * @param body released content
     */
    record Message(Channel channel, String sender, String body) { }
}
