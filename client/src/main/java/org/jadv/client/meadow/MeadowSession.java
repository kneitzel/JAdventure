package org.jadv.client.meadow;

import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Message;
import org.jadv.protocol.message.Welcome;
import org.jadv.protocol.model.Hero;

/** One local profile on one disposable DEMO connection, owned by the game thread. */
@Accessors(fluent = true)
final class MeadowSession implements AutoCloseable {
    /** Ordered handoff. Link requests the next message only when this one has been applied. */
    private final ConcurrentLinkedQueue<Runnable> events = new ConcurrentLinkedQueue<>();
    /** The transport never receives credentials or a saved character ID. */
    private final Link link = new Link(events::add, this::accept, this::fail);
    /** Unique render owner for this visit, even after rejoining the same meadow. */
    @Getter(AccessLevel.PACKAGE)
    private final Hero hero;
    /** Initial map and level information, null until accepted or after leaving. */
    @Getter(AccessLevel.PACKAGE)
    private Welcome welcome;
    /** Adapter for this socket's map and actors. */
    private MeadowProjection projection;
    /** Last complete display, null before admission and after departure. */
    @Getter(AccessLevel.PACKAGE)
    private Play world;
    /** Connection progress, personal feedback or the terminal error. */
    @Getter(AccessLevel.PACKAGE)
    private String status = "Verbinde mit der Spielwelt …";
    /** A terminal failure requires a new session. */
    @Getter(AccessLevel.PACKAGE)
    private boolean failed;
    /** Each session may open exactly one socket. */
    private boolean started;
    /** Suppress queued work after leaving. */
    private boolean closed;

    /** Prepare a local human without loading an account or a saved game.
     * @param player selected test profile
     * @throws IllegalArgumentException for unknown names
     */
    MeadowSession(String player) {
        if (!"Robin".equals(player) && !"Mira".equals(player)) {
            throw new IllegalArgumentException("Nur Robin und Mira können die Drachenwiese betreten.");
        }
        hero = new Hero(UUID.randomUUID(), player, "human");
    }

    /** Connect asynchronously to the running meadow.
     * @param address validated by the transport before opening the socket
     * @throws IllegalStateException if this disposable session has already been used
     */
    void connect(String address) {
        if (started || closed) throw new IllegalStateException("Diese Verbindung wurde bereits verwendet.");
        started = true;
        link.connect(address, hero.name());
    }

    /** Process ordered transport events on the game thread before rendering or accepting input. */
    void tick() {
        for (Runnable event; !closed && (event = events.poll()) != null;) event.run();
    }

    /** Require one greeting followed by full replacements on this connection only.
     * @param message decoded local protocol envelope
     */
    private void accept(Message message) {
        if (message.welcome() != null && message.frame() == null && welcome == null) {
            try {
                projection = new MeadowProjection(hero.name(), message.welcome());
                welcome = message.welcome();
            } catch (IllegalArgumentException invalid) {
                fail("Die Spielversionen passen nicht zusammen.");
            }
        } else if (message.welcome() == null && message.frame() != null && projection != null) {
            try {
                world = projection.project(message.frame(), world);
                var frame = world.frame();
                status = (frame.notice().isEmpty() ? "" : frame.notice() + " · ")
                        + (frame.actors().size() - 1) + " von 2 online";
            } catch (IllegalArgumentException invalid) {
                fail("Ungültiger Spielstand.");
            }
        } else fail("Unerwartete Spielnachricht.");
    }

    /** Submit only local operations and never a directed account attack.
     * @param command one new intention with its own correlation ID
     * @return whether the transport queued the command, independently of server acceptance
     */
    boolean play(Command command) {
        if (world == null || command == null || command.op() == null || command.requestId() == null
                || !command.requestId().matches("[A-Za-z0-9_-]{1,120}")
                || !Double.isFinite(command.x()) || !Double.isFinite(command.y())) return false;
        String item = command.item();
        boolean allowed = switch (command.op()) {
            case "move", "walk", "run", "attack", "block" -> item == null || item.isEmpty();
            case "take", "equip", "unequip", "gather" -> item != null
                    && item.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
            case "open-door" -> item!=null && item.matches("[a-z0-9-]{1,48}");
            default -> false;
        };
        return allowed && link.send(command);
    }

    /** Withdraw the whole view and retain the first rejection for the menu.
     * @param reason explanation for this profile
     */
    private void fail(String reason) {
        failed = true;
        status = reason;
        close();
    }

    /** Discard all pending work and the previous player's possessions on departure. */
    @Override public void close() {
        closed = true;
        link.close();
        events.clear();
        world = null;
        welcome = null;
        projection = null;
    }
}
