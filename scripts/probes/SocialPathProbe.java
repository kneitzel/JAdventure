package de.jadventure.client;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Check confirmed group, chat and travel operations through separate account visits.
 *
 * <p>Use the packaged acceptance script to create its synthetic accounts. Compare
 * the individual projections during a visit transition and query the state
 * again after restart. User-facing group state therefore comes from the same
 * route as the generated desktop client.</p>
 */
public final class SocialPathProbe {
    /** Test credentials for the disposable local process. */
    private static final String PASSWORD = "Local-social-P239-only";

    /** Independent process checks have no shared memory. */
    private SocialPathProbe() {
    }

    /**
     * Run the connected or post-restart scenario against the packaged server.
     * @param args loopback port and optional restart mode
     * @throws Exception if a response differs from the authorized outcome
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (args.length > 1) {
            afterRestart(port);
        } else {
            connected(port);
        }
    }

    /**
     * Verify scoped membership, positions, receipt-free chat delivery and network resumption.
     * @param port private account server
     * @throws Exception if a generated command or assertion fails
     */
    private static void connected(int port) throws Exception {
        try (var robin = AccountLink.personal(port); var mira = AccountLink.personal(port);
             var outside = AccountLink.personal(port); var resumed = AccountLink.personal(port)) {
            enter(robin, "Robin", true);
            String resume = enter(mira, "Mira", true);
            enter(outside, "Wren", true);

            ok(robin, fields("invite", "name", "MIRA"));
            Struct invitation = rows(ok(mira, fields("read")), "offers").getFirst();
            require(rows(ok(outside, fields("read")), "offers").isEmpty(), "invitation is private");
            ok(mira, fields("accept", "offer", text(invitation, "id")));
            Struct group = ok(robin, fields("read"));
            String identity = text(group, "group");
            require(!identity.isEmpty() && rows(group, "members").size() == 2, "one two-member group");
            require(!named(group, "Mira").containsFields("x"), "membership alone does not release position");
            require(text(ok(outside, fields("read")), "group").isEmpty(), "outsider has no private group");
            require(send(outside, fields("chat", "channel", "SYSTEM", "body", "forbidden"))
                    .getMessage().equals("SOCIAL_DENIED"), "system channel cannot be forged");

            var move = robin.request(op("play").setPlay(Play.newBuilder().setAction("move").setX(3).setY(1)));
            require(move.getMessage().equals("ACCEPTED"), "leader can move on personal terrain");
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean seen = false;
            ok(robin, fields("share"));
            while (System.nanoTime() < deadline) {
                var leader = named(ok(mira, fields("read")), "Robin");
                if (leader.getFieldsOrThrow("x").getNumberValue() == 3) {
                    seen = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(seen, "authorized group position reflects confirmed movement");
            require(text(ok(mira, fields("follow", "name", "Robin")), "following").equals("Robin"),
                    "same-area follow uses consent");
            ok(robin, fields("unshare"));
            var revoked = ok(mira, fields("read"));
            require(text(revoked, "following").isEmpty() && !named(revoked, "Robin").containsFields("x"), "revoked follow and hint");

            ok(robin, fields("chat", "channel", "GROUP", "body", "Ready at the meadow"));
            require(messages(ok(mira, fields("read")), "GROUP").equals(List.of("Ready at the meadow")), "group line delivered");
            require(messages(ok(outside, fields("read")), "GROUP").isEmpty(), "group line stays private");

            ok(mira, fields("ignore", "name", "Wren"));
            ok(outside, fields("chat", "channel", "WHISPER", "name", "MIRA", "body", "Muted whisper"));
            require(messages(ok(mira, fields("read")), "WHISPER").isEmpty(), "muted direct line is withheld");
            ok(robin, fields("chat", "channel", "WHISPER", "name", "MIRA", "body", "Private whisper"));
            require(messages(ok(mira, fields("read")), "WHISPER").equals(List.of("Private whisper")), "exact-name direct");
            require(messages(ok(outside, fields("read")), "WHISPER").isEmpty(), "direct message stays private");
            ok(robin, fields("chat", "channel", "SAY", "body", "A local greeting"));
            require(messages(ok(outside, fields("read")), "SAY").equals(List.of("A local greeting")), "visible nearby listener");

            mira.close();
            deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean disconnected = false;
            while (System.nanoTime() < deadline) {
                if (!named(ok(robin, fields("read")), "Mira").getFieldsOrThrow("connected").getBoolValue()) {
                    disconnected = true;
                    break;
                }
                Thread.sleep(25);
            }
            require(disconnected, "temporarily held seat drops live stats");
            ok(robin, fields("chat", "channel", "GROUP", "body", "While disconnected"));
            require(resumed.request(op("resume").setToken(resume)).getMessage().equals("RESUMED"), "resumption authorized");
            Struct restored = ok(resumed, fields("read"));
            require(text(restored, "group").equals(identity) && rows(restored, "messages").isEmpty(), "same seat without backlog");
            verifyTravel(robin, resumed, identity);
        }
        System.out.println("SOCIAL_WIRE_OK membership consent channels reconnect");
    }

    /**
     * Exercise group continuity and visit-bound controls across a confirmed public journey.
     * @param leader group leader with the active source visit
     * @param member reconnected member who stays in the source zone
     * @param identity original confirmed group ID
     * @throws Exception if a generated command or assertion fails
     */
    private static void verifyTravel(AccountLink leader, AccountLink member, String identity) throws Exception {
        var draft = new AccountConsole.ChatDraft(leader, leader.visit(), leader.release(),
                op(SocialWire.OPERATION).setSpecial(fields("chat", "channel", "GROUP", "body", "Local draft")));
        require(draft.current(leader) && !draft.current(member), "draft belongs only to its original account visit");
        ok(leader, fields("share"));
        var move = leader.request(op("play").setPlay(Play.newBuilder().setAction("move").setX(5).setY(1)));
        require(move.getMessage().equals("ACCEPTED"), "confirmed source route to public exit");
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        boolean atExit = false;
        while (System.nanoTime() < deadline) {
            if (named(ok(member, fields("read")), "Robin").getFieldsOrThrow("x").getNumberValue() == 5) {
                atExit = true;
                break;
            }
            Thread.sleep(25);
        }
        require(atExit, "group can see opted-in leader at the exit");
        require(text(ok(member, fields("follow", "name", "Robin")), "following").equals("Robin"),
                "source follow is active");
        var travel = leader.request(op("play").setPlay(Play.newBuilder().setAction("travel")
                .setActionId(UUID.randomUUID().toString()).setItem("zone:fundwiese/zum-uebungsplatz")));
        require(travel.getMessage().equals("TRAVEL_CONFIRMED"), "source leader reaches the destination");
        require(!draft.current(leader), "visit replacement discards the chat draft");
        var snapshot = ok(member, fields("read"));
        require(text(snapshot, "group").equals(identity) && text(snapshot, "following").isEmpty()
                && !named(snapshot, "Robin").containsFields("x"), "membership remains and source controls end");
        require(text(ok(leader, fields("read")), "group").equals(identity), "new visit owns the original membership");
        System.out.println("SOCIAL_TRAVEL_OK membership=retained follow=withdrawn position=private");
    }

    /**
     * Verify only the ignore list survives an application restart.
     * @param port new packaged server process
     * @throws Exception if the restored result differs
     */
    private static void afterRestart(int port) throws Exception {
        try (var mira = new AccountLink(port); var outside = new AccountLink(port)) {
            enter(mira, "Mira", false);
            enter(outside, "Wren", false);
            var view = ok(mira, fields("read"));
            require(text(view, "group").isEmpty() && rows(view, "messages").isEmpty(), "process loses ephemeral group and messages");
            require(view.getFieldsOrThrow("ignored").getListValue().getValues(0).getStringValue().equals("wren"), "mute persisted");
            ok(outside, fields("chat", "channel", "WHISPER", "name", "Mira", "body", "Still muted"));
            require(messages(ok(mira, fields("read")), "WHISPER").isEmpty(), "mute stays active");
            ok(mira, fields("unignore", "name", "WREN"));
            ok(outside, fields("chat", "channel", "WHISPER", "name", "Mira", "body", "Allowed again"));
            require(messages(ok(mira, fields("read")), "WHISPER").equals(List.of("Allowed again")), "explicit unignore");
        }
        System.out.println("SOCIAL_RESTART_OK durable-ignore ephemeral-groups");
    }

    /**
     * Register or recover a full authenticated test character.
     * @param client actual generated local client
     * @param name displayed synthetic character name
     * @param fresh whether the account and roster must be created
     * @return recovery token
     * @throws Exception if the connection cannot admit the character
     */
    static String enter(AccountLink client, String name, boolean fresh) throws Exception {
        String login = name.toLowerCase(java.util.Locale.ROOT);
        if (fresh) {
            require(client.request(op("register").setLogin(login).setPassword(PASSWORD)).getMessage().equals("REGISTERED"),
                    "synthetic registration");
        }
        var signed = client.request(op("login").setLogin(login).setPassword(PASSWORD));
        require(signed.getMessage().equals("SIGNED_IN"), "authorized account");
        var roster = fresh ? client.request(op("create").setRoster(Roster.newBuilder().setName(name).setRace("human"))) : signed;
        String id = roster.getRoster().getHeroes(0).getId();
        require(client.request(op("select").setRoster(Roster.newBuilder().setSelected(id)))
                .getMessage().equals("CHARACTER_SELECTED"), "owned character");
        require(client.request(op("enter")).getMessage().equals("ENTERED"), "authorized visit");
        if (fresh) {
            require(client.request(op("frame")).hasPlay(), "current personal terrain baseline");
        }
        return signed.getToken();
    }

    /**
     * Build a bounded generated social request.
     * @param action social operation
     * @param pairs string fields and values
     * @return payload for the existing special extension
     */
    private static Struct fields(String action, String... pairs) {
        var request = SocialWire.text(Struct.newBuilder(), "action", action);
        for (int i = 0; i < pairs.length; i += 2) {
            SocialWire.text(request, pairs[i], pairs[i + 1]);
        }
        return request.build();
    }

    /**
     * Send a social request without assuming success.
     * @param client authorized account adapter
     * @param fields generated payload
     * @return request-correlated result
     * @throws Exception if the network command fails
     */
    private static Account send(AccountLink client, Struct fields) throws Exception {
        return client.request(op(SocialWire.OPERATION).setSpecial(fields));
    }

    /**
     * Read a successful exact social response.
     * @param client authorized adapter
     * @param fields generated payload
     * @return private generated result
     * @throws Exception if the transport or response rejects the command
     */
    private static Struct ok(AccountLink client, Struct fields) throws Exception {
        var reply = send(client, fields);
        require(reply.hasSpecial(), "social " + text(fields, "action") + ": " + reply.getMessage());
        return reply.getSpecial();
    }

    /**
     * Select only one authorized member row.
     * @param view current social projection
     * @param name complete displayed member name
     * @return matching member
     */
    private static Struct named(Struct view, String name) {
        return rows(view, "members").stream().filter(member -> text(member, "name").equals(name)).findFirst().orElseThrow();
    }

    /**
     * Read rows from a structured projection.
     * @param view complete or nested generated payload
     * @param field field key
     * @return immutable rows
     */
    private static List<Struct> rows(Struct view, String field) {
        return view.getFieldsOrThrow(field).getListValue().getValuesList().stream().map(Value::getStructValue).toList();
    }

    /**
     * Read the delivered text of one channel.
     * @param view current social projection
     * @param channel requested channel
     * @return messages in delivery order
     */
    private static List<String> messages(Struct view, String channel) {
        return rows(view, "messages").stream().filter(line -> text(line, "channel").equals(channel))
                .map(line -> text(line, "body")).toList();
    }

    /**
     * Read one generated string field from the result.
     * @param row generated payload
     * @param field field key
     * @return string value or empty
     */
    private static String text(Struct row, String field) {
        return SocialWire.text(row, field, 1_000);
    }

    /**
     * Build an account request with the indicated operation.
     * @param operation request discriminator
     * @return generated builder
     */
    static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Check a packaged assertion with a precise failure detail.
     * @param condition expected outcome
     * @param message failure detail
     */
    static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
