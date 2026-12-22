package de.jadventure.world;

import org.jadv.protocol.Actor;
import org.jadv.protocol.Command;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Game;
import org.jadv.protocol.Point;
import org.jadv.protocol.MapData;
import org.jadv.protocol.Welcome;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One authoritative Drachenwiese, with one writer for all commands and ticks.
 * Only the session owner selects a profile. No command supplies a player identity.
 */
public final class Zone implements AutoCloseable {
    /** Movement geometry excluding transient blockers. */
    private final Navigation terrain;
    /** One immutable collision view shared by actors in this zone. */
    private final MapData collisions;
    /** Single source of item ownership, including offline players. */
    private final SaveStore store;
    /** Wall clock independent of occupied simulation steps. */
    private final Clock clock;
    /** Avoid retrying a failed timer write on every single frame. */
    private long retryRespawn;
    /** Controlled avatars by authenticated name. */
    private final Map<String, Player> players = new LinkedHashMap<>();
    /** Active collision bodies in stable order. */
    private final List<Body> bodies = new ArrayList<>();
    /** Autonomous inhabitant. */
    private final Hatchling dragon;
    /** Elapsed simulation time in steps. */
    private long time;
    /** State revision, increasing for every command, join, departure and tick. */
    private long revision;
    /** Prevents a second checkpoint after releasing the save lock. */
    private boolean closed;

    /**
     * Opens a local game, or starts a fresh game in an empty directory.
     * @param directory exclusive save location
     * @param seed dragon movement seed
     * @throws UncheckedIOException if the save cannot be read
     * @throws IllegalStateException if the directory is already in use
     */
    public Zone(Path directory, long seed) {
        this(directory, seed, Clock.systemUTC(), ItemSpawn.defaults());
    }

    /** Opens a world with an explicit time source and fixed set of item offers.
     * @param directory exclusive save location
     * @param seed dragon movement seed
     * @param clock server wall clock
     * @param spawns one definition per site
     */
    public Zone(Path directory, long seed, Clock clock, Map<String,ItemSpawn> spawns) {
        this(directory, seed, clock, LevelDefinition.meadow(spawns));
    }

    /** Opens an independent instance of the selected level or resumes its existing playthrough.
     * @param directory exclusive save location
     * @param seed dragon movement seed
     * @param clock server wall clock
     * @param level fixed content
     */
    public Zone(Path directory, long seed, Clock clock, LevelDefinition level) {
        this.clock = Objects.requireNonNull(clock);
        collisions = level.collisionMap();
        terrain = new Navigation(collisions, Game.PLAYER_RADIUS, List.of());
        store = new SaveStore(directory, level);
        revision = store.current().revision();
        dragon = new Hatchling(collisions, level.starts().get("Drache"), seed);
        bodies.add(dragon);
    }

    /** Builds a public admission message without sending server-only objects or spawn rules.
     * @param name admitted profile
     * @return public data for the exact playthrough
     */
    public Welcome welcome(String name) {
        requirePlayer(name);
        var instance = store.current();
        var level = instance.level();
        return new Welcome(Game.VERSION, Game.CONTENT, name, level.mapId(), level.id(), level.title(),
                instance.id(), level.publicMap(), Game.ITEM_TYPES);
    }

    /** Looks up a piece, including equipment of offline owners. Server use only.
     * @param id instance ID
     * @return current immutable state if present
     */
    public Optional<ItemInstance> findItem(String id) {
        return Optional.ofNullable(store.current().stock().pieces().get(id));
    }

    /** Lists all committed pieces for trusted zone code.
     * @return immutable snapshot keyed by instance ID
     */
    public Map<String,ItemInstance> items() {
        return store.current().stock().pieces();
    }

    /** Places a new piece without a respawn timer.
     * @param typeId catalog key
     * @param position valid terrain
     * @return persisted instance
     */
    public ItemInstance createItem(String typeId, Point position) {
        var piece = ItemInstance.create(typeId, position, null);
        commit(store.current().stock().add(piece));
        return piece;
    }

    /** Moves an existing loose piece. Future offers still use the original site.
     * @param id instance ID
     * @param position new point
     * @return moved piece
     */
    public ItemInstance moveItem(String id, Point position) {
        commit(store.current().stock().relocate(id, Objects.requireNonNull(position)));
        return items().get(id);
    }

    /** Retires a loose piece and any current offer without simulating a pickup.
     * @param id instance ID
     */
    public void deleteItem(String id) {
        commit(store.current().stock().relocate(id, null));
    }

    /** Publishes one server-side change under the zone's single-writer boundary.
     * @param next proposed stock
     */
    private void commit(ItemStock next) {
        if (closed) throw new IllegalStateException("Zone geschlossen");
        store.save(revision + 1, positions(), next, null, null);
        revision++;
    }

    /** Performs one catch-up pass before admission and during active simulation. */
    private void replenish() {
        ItemStock stock = store.current().stock();
        ItemStock next = stock.replenish(clock.millis());
        if (next != stock) commit(next);
    }

    /**
     * Restores a player without reviving an old movement or gesture.
     * @param name test profile
     * @throws IllegalArgumentException if the profile is unknown or already connected
     * @throws IllegalStateException if closed or no free spawn exists
     */
    public void join(String name) {
        if (closed) throw new IllegalStateException("Zone geschlossen");
        Point saved = store.current().positions().get(name);
        if (saved == null || players.containsKey(name)) throw new IllegalArgumentException("Profil nicht verfügbar");
        replenish();
        Player player = new Player(name, saved);
        player.position = player.before = player.navigation(bodies).freeSpawn(saved);
        players.put(name, player);
        bodies.add(player);
        revision++;
    }

    /**
     * Stops movement, records the last position and releases a profile.
     * @param name departing player, ignored if absent
     * @throws UncheckedIOException if the position cannot be saved
     */
    public void leave(String name) {
        Player player = players.get(name);
        if (player == null) return;
        revision++;
        try {
            checkpoint();
        } finally {
            players.remove(name);
            bodies.remove(player);
        }
    }

    /**
     * Applies one authenticated intention. Inventory operations are replayable by request ID.
     * @param name controlling profile
     * @param command player intention
     * @throws IllegalArgumentException when the profile is not active
     */
    public void command(String name, Command command) {
        Player player = requirePlayer(name);
        revision++;
        if (command == null || command.op() == null || command.requestId() == null
                || command.requestId().isBlank() || command.requestId().length() > 120) {
            player.reply("", "Ungültiger Befehl");
            return;
        }
        String id = command.requestId();
        String previous = store.current().replies().get(name + "/" + id);
        if (previous != null) {
            player.reply(id, previous);
            return;
        }
        if (id.equals(player.travelId) || (id.equals(player.replyId) && !player.saveFailed)) return;
        switch (command.op()) {
            case "move", "take" -> startTravel(player, command);
            case "equip", "unequip" -> changeEquipment(player, command);
            case "walk", "run" -> {
                player.gait = command.op();
                if (player.target == null && !player.gesturing()) player.show(command.op());
                player.reply(id, "");
            }
            case "attack", "block" -> {
                player.show(command.op());
                player.reply(id, "");
            }
            default -> player.reply(id, "Unbekannter Befehl");
        }
    }

    /**
     * Replaces the pending destination and validates reachability before accepting it.
     * @param p controlled player
     * @param command ordinary movement or pickup request
     */
    private void startTravel(Player p, Command command) {
        if (p.pickup != null) finishItem(p, p.travelId, "Aufnahme abgebrochen", store.current().stock());
        p.stop();
        String id = command.requestId();
        boolean take = command.op().equals("take");
        var piece = take && command.item() != null ? items().get(command.item()) : null;
        if (take && piece == null) {
            p.reply(id, "Unbekannter Gegenstand");
            return;
        }
        if (take && piece.owner() != null) {
            finishItem(p, id, "Bereits aufgenommen", store.current().stock());
            return;
        }
        Point goal = take ? piece.position() : new Point(command.x(), command.y());
        if (!take && !terrain.canMove(goal, goal)) {
            p.reply(id, "Ziel nicht erreichbar");
            return;
        }
        p.travelId = id;
        p.pickup = take ? command.item() : null;
        p.target = goal;
        if (take && terrain.reached(p.position, goal, Game.REACH)) {
            collect(p);
        } else {
            if (!take) p.reply(id, "");
            if (p.position.equals(goal)) p.stop();
        }
    }

    /**
     * Claims the still available object only after walking within unobstructed reach.
     * @param p player with a pickup order
     */
    private void collect(Player p) {
        var stock = store.current().stock();
        var piece = stock.pieces().get(p.pickup);
        if (piece == null || piece.owner() != null) {
            finishItem(p, p.travelId, "Bereits aufgenommen", stock);
        } else if (!piece.position().equals(p.target)) {
            finishItem(p, p.travelId, "Fundort geändert", stock);
        } else if (terrain.reached(p.position, piece.position(), Game.REACH)) {
            if (stock.pieces().values().stream().filter(it -> p.name.equals(it.owner())).count() >= ItemStock.MAX_OWNED) {
                finishItem(p, p.travelId, "Inventar voll", stock);
            } else {
                finishItem(p, p.travelId, Game.ITEM_TYPES.get(piece.typeId()).name() + " aufgenommen",
                        stock.take(piece, p.name, clock.millis()));
            }
        }
        p.stop();
    }

    /**
     * Moves every displaced piece to the backpack in the same commit as the requested change.
     * Each item occurs only once, regardless of how many slots it occupies.
     * @param p controlling player
     * @param command equip or unequip operation
     */
    private void changeEquipment(Player p, Command command) {
        var stock = store.current().stock();
        var piece = command.item() == null ? null : stock.pieces().get(command.item());
        boolean equip = command.op().equals("equip");
        if (piece == null || !p.name.equals(piece.owner()) || piece.equipped() == equip) {
            finishItem(p, command.requestId(), "Gegenstand nicht verfügbar", stock);
            return;
        }
        String label = Game.ITEM_TYPES.get(piece.typeId()).name();
        finishItem(p, command.requestId(), label + (equip ? " angelegt" : " abgelegt"), stock.wear(piece, equip));
    }

    /**
     * Acknowledges an item operation only after the resulting snapshot is durable.
     * @param p player receiving the result
     * @param id request ID
     * @param notice result text
     * @param items proposed stock and timers
     */
    private void finishItem(Player p, String id, String notice, ItemStock items) {
        try {
            store.save(revision, positions(), items, p.name + "/" + id, notice);
            p.reply(id, notice);
        } catch (UncheckedIOException failure) {
            p.reply(id, "Speichern fehlgeschlagen");
            p.saveFailed = true;
        }
    }

    /** Advances the simulation by exactly 50 milliseconds. */
    public void tick() {
        if (closed || players.isEmpty()) return;
        time++;
        if (time >= retryRespawn) {
            try {
                replenish();
            } catch (UncheckedIOException failure) {
                retryRespawn = time + 20;
                System.getLogger(Zone.class.getName()).log(System.Logger.Level.WARNING,
                        "Respawn nicht gespeichert", failure);
            }
        }
        revision++;
        for (Body body : bodies) body.before = body.position;
        dragon.step(time, bodies);
        for (Player p : players.values()) p.step();
    }

    /**
     * Builds a snapshot for precisely one recipient.
     * @param name recipient
     * @return public actors and ground, plus the recipient's private backpack and replies
     * @throws IllegalArgumentException if the recipient is not active
     */
    public Frame view(String name) {
        Player self = requirePlayer(name);
        List<Actor> visible = new ArrayList<>();
        for (Player p : players.values()) visible.add(p.view(time, carried(p.name, true)));
        visible.add(dragon.view(time, Set.of()));
        var ground = new HashMap<String,Point>();
        var types = new HashMap<String,String>();
        items().forEach((id, item) -> {
            if (item.position() != null) ground.put(id, item.position());
            if (item.position() != null || item.equipped() && players.containsKey(item.owner())
                    || name.equals(item.owner())) types.put(id, item.typeId());
        });
        return new Frame(revision, List.copyOf(visible), Map.copyOf(ground), Map.copyOf(types), carried(name, false),
                self.gait, self.notice, self.replyId);
    }

    /**
     * Selects item IDs by player and location.
     * @param owner player profile
     * @param equipped true for worn items, false for backpack
     * @return immutable set of IDs
     */
    private Set<String> carried(String owner, boolean equipped) {
        Set<String> ids = new HashSet<>();
        items().forEach((id, held) -> {
            if (owner.equals(held.owner()) && held.equipped() == equipped) ids.add(id);
        });
        return Set.copyOf(ids);
    }

    /**
     * Resolves the profile of an established connection.
     * @param name profile ID
     * @return active avatar
     * @throws IllegalArgumentException if the profile is absent
     */
    private Player requirePlayer(String name) {
        Player player = players.get(name);
        if (player == null) throw new IllegalArgumentException("Figur nicht verbunden");
        return player;
    }

    /**
     * Captures positions for the next checkpoint.
     * @return locations of players currently in the zone
     */
    private Map<String, Point> positions() {
        var positions = new HashMap<String, Point>();
        players.forEach((name, p) -> positions.put(name, p.position));
        return positions;
    }

    /** Writes positions without changing any inventory or operation result. */
    private void checkpoint() {
        store.save(revision, positions(), store.current().stock(), null, null);
    }

    /** Saves positions on orderly shutdown and releases the exclusive save lock. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            checkpoint();
        } finally {
            bodies.clear();
            players.clear();
            store.close();
        }
    }

    /** Transient player intentions. None of these are restored on reconnect. */
    private final class Player extends Body {
        /** Most recent direct reply to this player. */
        private String notice = "";
        /** A failed write does not complete the request. */
        private boolean saveFailed;
        /** Corresponding request ID. */
        private String replyId = "";
        /** Selected movement mode. */
        private String gait = "walk";
        /** Identifier of the active movement or pickup. */
        private String travelId;
        /** Item to collect on arrival, null for a ground click. */
        private String pickup;
        /** Consecutive failed attempts at passing a blocker. */
        private int failures;
        /** Earliest step at which to retry the route. */
        private long retryAt;
        /** Active gesture or gait preview. */
        private String pose;
        /** First step after the gesture or preview. */
        private long resume;

        /**
         * Starts a new session without pending orders.
         * @param name profile name
         * @param position last saved position
         */
        Player(String name, Point position) {
            super(collisions, name, position, Game.PLAYER_RADIUS);
        }

        /**
         * Updates feedback on the owning connection.
         * @param id request ID
         * @param text short localized result
         */
        void reply(String id, String text) {
            saveFailed = false;
            replyId = id;
            notice = text;
        }

        /**
         * Starts a cosmetic action.
         * @param next gesture or movement mode
         */
        void show(String next) {
            pose = next;
            resume = time + 24;
            animate(next, time, true);
        }

        /**
         * Distinguishes location-independent gestures from in-place gait previews.
         * @return true while an attack or block is playing
         */
        boolean gesturing() {
            return time < resume && ("attack".equals(pose) || "block".equals(pose));
        }

        /** Cancels travel, including any associated pickup and retry state. */
        void stop() {
            target = null;
            pickup = null;
            travelId = null;
            path.clear();
            failures = 0;
            retryAt = 0;
            if (!gesturing()) {
                resume = 0;
                animate("idle", time, false);
            }
        }

        /** Replans around moving blockers, giving up after a bounded wait. */
        void blocked() {
            path.clear();
            animate("idle", time, false);
            if (++failures >= 7) {
                if (pickup == null) reply(travelId, "Weg blockiert");
                else finishItem(this, travelId, "Weg blockiert", store.current().stock());
                stop();
            } else {
                retryAt = time + 6;
            }
        }

        /** Runs this player's one sequential movement and pickup step. */
        void step() {
            if (gesturing() || time < retryAt) return;
            if (target == null) {
                if (time >= resume) animate("idle", time, false);
                return;
            }
            if (pickup != null && (!items().containsKey(pickup) || !target.equals(items().get(pickup).position())
                    || terrain.reached(position, target, Game.REACH))) {
                collect(this);
                return;
            }
            if (path.isEmpty()) path = navigation(bodies).route(position, target, pickup == null ? 0 : Game.REACH);
            if (path.isEmpty() || !advance(gait.equals("run") ? 4.8 : 2.4, bodies)) {
                blocked();
                return;
            }
            failures = 0;
            animate(gait, time, false);
            if (pickup != null && terrain.reached(position, target, Game.REACH)) collect(this);
            else if (position.equals(target)) stop();
        }
    }
}
