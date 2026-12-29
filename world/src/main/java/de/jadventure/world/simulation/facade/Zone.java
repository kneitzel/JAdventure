package de.jadventure.world.simulation.facade;

import de.jadventure.world.profession.TrainedBody;
import de.jadventure.world.adapter.file.SaveStore;
import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.Hatchling;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.level.model.DoorRule;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.level.model.PersonalSite;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.DoorTerrain;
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
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Welcome;
import org.jadv.protocol.model.QuestFlower;
import org.jadv.protocol.terrain.Point;

/**
 * One authoritative Drachenwiese, with one writer for all commands and ticks.
 * Only the session owner selects a profile. No command supplies a player identity.
 */
public final class Zone implements AutoCloseable {
    /** Closed geometry with independently committed shared openings. */
    private final DoorTerrain sharedTerrain;
    /** Single source of item ownership, including offline players. */
    private final SaveStore store;
    /** Wall clock independent of occupied simulation steps. */
    private final Clock clock;
    /** Avoid retrying a failed timer write on every single frame. */
    private long retryRespawn;
    /** Controlled avatars by authenticated name. */
    private final Map<String, Player> players = new LinkedHashMap<>();
    /** Local quest preview is scoped to the selected demo profile, never account gameplay. */
    private final Map<String,Map<UUID,PersonalSite>> questPreview;
    /** Ordinary local eyesight for quest previews. */
    private static final Sight PREVIEW_SIGHT=new Sight(100);
    /** Apparent size of the original blossom. */
    private static final Sight.Target PREVIEW_FLOWER=new Sight.Target(240,110);
    /** Claimed preview references for the lifetime of this local run. */
    private final Set<UUID> previewProgress=new HashSet<>();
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
        this(directory,seed,clock,level,"");
    }

    /** @param directory exclusive save location
     * @param seed dragon movement seed
     * @param clock server wall clock
     * @param level fixed authored content
     * @param phases local preparation as a comma-separated list of profile=quest:phase */
    public Zone(Path directory,long seed,Clock clock,LevelDefinition level,String phases) {
        questPreview=preview(level,phases);
        this.clock = Objects.requireNonNull(clock);
        var base=level.collisionMap();
        sharedTerrain=new DoorTerrain(base);
        store = new SaveStore(directory, level);
        store.current().openDoors().getOrDefault("*",Set.of()).forEach(sharedTerrain::openDoor);
        revision = store.current().revision();
        dragon = new Hatchling(base.edges().stream().anyMatch(DoorTerrain::door)?sharedTerrain:base,level.starts().get("Drache"),seed);
        bodies.add(dragon);
    }

    /** @param level fixed authored level
     * @param phases configured local preview phases
     * @return test offers eligible for each prepared demo profile */
    private static Map<String,Map<UUID,PersonalSite>> preview(LevelDefinition level,String phases) {
        var result=new LinkedHashMap<String,Map<UUID,PersonalSite>>();
        if (phases.isBlank()) return result;
        if (phases.length()>512) throw new IllegalArgumentException("Zu viele Questvorschauen.");
        for (String phase:phases.split(",",-1)) {
            var fields=phase.split("[=:]",-1);
            if (fields.length!=3 || !Set.of("Robin","Mira").contains(fields[0]))
                throw new IllegalArgumentException("Questvorschau als Robin=Auftrag:Phase angeben.");
            String profile=fields[0];
            var offers=result.computeIfAbsent(profile,key->new LinkedHashMap<>());
            boolean found=false;
            for (var entry:level.personalSites().entrySet()) {
                var requirement=entry.getValue().requirement();
                if (!requirement.quest().equals(fields[1]) || !requirement.phase().equals(fields[2])) continue;
                UUID preview=PersonalSite.reference(level.mapId(),profile,new UUID(0,0));
                offers.put(PersonalSite.reference(level.id(),entry.getKey(),preview),entry.getValue());
                found=true;
            }
            if (!found) throw new IllegalArgumentException("Keine passende Questfundstelle für die Vorschau.");
        }
        return result;
    }

    /** @param player selected test profile
     * @param command exact personal marker selection */
    private void gather(Player player,Command command) {
        UUID key=UUID.fromString(command.item());
        var site=questPreview.getOrDefault(player.getName(),Map.of()).get(key);
        if (site==null || !previewProgress.contains(key)
                && !player.reach.reached(player.getPosition(),site.position(),Game.REACH)) {
            player.reply(command.requestId(),"Persönliche Fundstelle nicht verfügbar. Näher herangehen oder Quest prüfen.");
            return;
        }
        previewProgress.add(key);
        player.reply(command.requestId(),"Blume gesammelt · Vorschaufortschritt bestätigt");
    }

    /** @param name authenticated local profile
     * @return the same geometry used for this profile's sight and movement */
    private DoorTerrain personalTerrain(String name) {
        var terrain=new DoorTerrain(sharedTerrain);
        store.current().openDoors().getOrDefault(name,Set.of()).forEach(terrain::openDoor);
        return terrain;
    }

    /** @param player authenticated local profile
     * @param command exact door and operation identifier */
    private void openDoor(Player player,Command command) {
        var current=store.current();
        String id=command.item();
        var edge=current.level().map().edges().stream().filter(row->row.id().equals(id) && DoorTerrain.door(row)
                && (row.blocksMovement() || row.blocksSight())).findFirst().orElse(null);
        if (edge==null || !Navigation.doorReachable(player.getGeometry(),player.getPosition(),edge)) {
            player.reply(command.requestId(),"Tür nicht erreichbar.");
            return;
        }
        var rule=current.level().doors().getOrDefault(id,DoorRule.DEFAULT);
        boolean shared=rule.shared(false);
        String owner=shared?"*":player.getName();
        var opened=new HashSet<>(current.openDoors().getOrDefault(owner,Set.of()));
        if (!opened.add(id)) {
            player.reply(command.requestId(),"Tür geöffnet");
            return;
        }
        var stock=current.stock();
        if (!rule.key().isEmpty()) {
            var key=stock.pieces().values().stream().filter(piece->player.getName().equals(piece.owner())
                    && rule.key().equals(piece.typeId()) && !piece.equipped()).map(ItemInstance::id).sorted().findFirst();
            if (key.isEmpty()) {
                player.reply(command.requestId(),"Passender Schlüssel fehlt.");
                return;
            }
            if (rule.consumes()) {
                var items=new HashMap<>(stock.pieces());
                items.remove(key.orElseThrow());
                stock=new ItemStock(stock.spawns(),items,stock.vacant());
            }
        }
        var openings=new HashMap<>(current.openDoors());
        openings.put(owner,opened);
        try {
            store.save(revision,positions(),stock,player.getName()+"/"+command.requestId(),"Tür geöffnet",openings);
            (shared?sharedTerrain:(DoorTerrain)player.getGeometry()).openDoor(id);
            player.reply(command.requestId(),"Tür geöffnet");
        } catch (UncheckedIOException failure) {
            player.reply(command.requestId(),"Speichern fehlgeschlagen");
            player.saveFailed=true;
        }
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
        player.relocate(player.navigation(bodies).freeSpawn(saved));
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
            case "gather" -> gather(player, command);
            case "open-door" -> openDoor(player,command);
            case "equip", "unequip" -> changeEquipment(player, command);
            case "walk", "run" -> {
                player.gait = command.op();
                if (player.getTarget() == null && !player.gesturing()) player.show(command.op());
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
        if (!take && !p.reach.canMove(goal, goal)) {
            p.reply(id, "Ziel nicht erreichbar");
            return;
        }
        p.travelId = id;
        p.pickup = take ? command.item() : null;
        p.setTarget(goal);
        if (take && p.reach.reached(p.getPosition(), goal, Game.REACH)) {
            collect(p);
        } else {
            if (!take) p.reply(id, "");
            if (p.getPosition().equals(goal)) p.stop();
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
        } else if (!piece.position().equals(p.getTarget())) {
            finishItem(p, p.travelId, "Fundort geändert", stock);
        } else if (p.reach.reached(p.getPosition(), piece.position(), Game.REACH)) {
            if (stock.pieces().values().stream().filter(it -> p.getName().equals(it.owner())).count() >= ItemStock.MAX_OWNED) {
                finishItem(p, p.travelId, "Inventar voll", stock);
            } else {
                finishItem(p, p.travelId, Game.ITEM_TYPES.get(piece.typeId()).name() + " aufgenommen",
                        stock.take(piece, p.getName(), clock.millis()));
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
        if (piece == null || !p.getName().equals(piece.owner()) || piece.equipped() == equip) {
            finishItem(p, command.requestId(), "Gegenstand nicht verfügbar", stock);
            return;
        }
        if (equip && Game.ITEM_TYPES.get(piece.typeId()).slots().isEmpty()) {
            p.reply(command.requestId(),"Nicht anlegbar");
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
            store.save(revision, positions(), items, p.getName() + "/" + id, notice);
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
        for (Body body : bodies) body.setBefore(body.getPosition());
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
        for (Player p : players.values()) visible.add(p.view(time, carried(p.getName(), true)));
        visible.add(dragon.view(time, Set.of()));
        var ground = new HashMap<String,Point>();
        var types = new HashMap<String,String>();
        items().forEach((id, item) -> {
            if (item.position() != null) ground.put(id, item.position());
            if (item.position() != null || item.equipped() && players.containsKey(item.owner())
                    || name.equals(item.owner())) types.put(id, item.typeId());
        });
        for (var entry:questPreview.getOrDefault(name,Map.of()).entrySet()) {
            if (ground.size()>=ItemStock.MAX_GROUND) break;
            if (previewProgress.contains(entry.getKey())
                    || PREVIEW_SIGHT.detail(self.getGeometry(),self.getPosition(),entry.getValue().position(),PREVIEW_FLOWER,false)
                    .compareTo(Sight.Detail.APPEARANCE)<0) continue;
            String key=entry.getKey().toString();
            ground.put(key,entry.getValue().position());
            types.put(key,QuestFlower.TYPE);
        }
        var open=new HashSet<>(store.current().openDoors().getOrDefault("*",Set.of()));
        open.addAll(store.current().openDoors().getOrDefault(name,Set.of()));
        return new Frame(revision,visible,ground,types,carried(name,false),self.gait,self.notice,self.replyId,
                Map.of(),Map.of(),open);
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
        players.forEach((name, p) -> positions.put(name, p.getPosition()));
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
    private final class Player extends TrainedBody {
        /** Reach and destination checks use this profile's physical doors. */
        private final Navigation reach;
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
            super(Zone.this.personalTerrain(name),name,position,Game.PLAYER_RADIUS);
            reach=new Navigation(getGeometry(),Game.PLAYER_RADIUS,List.of());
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
            setTarget(null);
            pickup = null;
            travelId = null;
            getPath().clear();
            failures = 0;
            retryAt = 0;
            if (!gesturing()) {
                resume = 0;
                animate("idle", time, false);
            }
        }

        /** Replans around moving blockers, giving up after a bounded wait. */
        void blocked() {
            getPath().clear();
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
            if (getTarget() == null) {
                if (time >= resume) animate("idle", time, false);
                return;
            }
            if (pickup != null && (!items().containsKey(pickup) || !getTarget().equals(items().get(pickup).position())
                    || reach.reached(getPosition(), getTarget(), Game.REACH))) {
                collect(this);
                return;
            }
            if (getPath().isEmpty()) setPath(navigation(bodies).route(getPosition(), getTarget(), pickup == null ? 0 : Game.REACH));
            if (getPath().isEmpty() || !advance(gait.equals("run") ? 4.8 : 2.4, bodies)) {
                blocked();
                return;
            }
            failures = 0;
            animate(gait, time, false);
            if (pickup != null && reach.reached(getPosition(), getTarget(), Game.REACH)) collect(this);
            else if (getPosition().equals(getTarget())) stop();
        }
    }
}
