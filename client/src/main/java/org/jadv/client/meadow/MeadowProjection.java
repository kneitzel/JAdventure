package org.jadv.client.meadow;

import com.google.protobuf.ByteString;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.Visibility;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Welcome;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Point;

/** Adapt complete DEMO frames to the shared renderer. No account release or terrain recall is involved. */
final class MeadowProjection {
    /** Only this local name owns the inventory and the camera. */
    private final String player;
    /** Every public DEMO map fits in a single immutable display window. */
    private final Patch patch;

    /** Check the initial message before exposing any scenery or accepting frames.
     * @param player selected local profile
     * @param welcome first message on this connection
     * @throws IllegalArgumentException on incompatible content, identity or level
     */
    MeadowProjection(String player, Welcome welcome) {
        if (welcome.version() != Game.VERSION || !Game.CONTENT.equals(welcome.content())
                || !player.equals(welcome.player()) || !Game.ITEM_TYPES.equals(welcome.itemTypes())
                || welcome.instanceId() == null || welcome.map() == null
                || welcome.title() == null || welcome.title().isBlank() || welcome.title().length() > 48
                || welcome.mapId() == null || !welcome.mapId().matches("[a-z0-9-]{1,48}")
                || welcome.levelId() == null || !welcome.levelId().matches("[a-z0-9-]{1,48}")) {
            throw new IllegalArgumentException("Die Spielversionen passen nicht zusammen.");
        }
        this.player = player;
        MapData map = welcome.map();
        var cells = new char[Patch.SIDE * Patch.SIDE];
        java.util.Arrays.fill(cells, '?');
        for (int y = 0; y < map.height(); y++) {
            for (int x = 0; x < map.width(); x++) cells[y * Patch.SIDE + x] = symbol(map, x, y);
        }
        patch = new Patch(0, 0, new String(cells), ByteString.EMPTY, map.width(), map.height(), map.edges());
    }

    /** Apply the same first visible fixture as the personal terrain projection.
     * @param map public geometry without hidden barriers
     * @param x column inside the map
     * @param y row inside the map
     * @return terrain or covering fixture
     */
    private static char symbol(MapData map, int x, int y) {
        char fixture = Visibility.fixture(map.obstacles(), x, y);
        return fixture == 0 ? map.cell(x, y) : fixture;
    }

    /** @param frame complete local snapshot
     * @return the public base with confirmed open leaves for this profile */
    private Patch doors(Frame frame) {
        if (frame.localOpenDoors().isEmpty()) return patch;
        var pending=new HashSet<>(frame.localOpenDoors());
        var edges=patch.edges().stream().map(edge->{
            if (!org.jadv.protocol.terrain.BuildKit.Piece.DOOR.id().equals(edge.piece()) || !pending.remove(edge.id())) return edge;
            return new org.jadv.protocol.terrain.FieldEdge(edge.id(),edge.x(),edge.y(),edge.turns(),edge.piece(),false,false);
        }).toList();
        require(pending.isEmpty());
        return new Patch(patch.left(),patch.top(),patch.cells(),patch.memory(),patch.width(),patch.height(),edges);
    }

    /** Publish only complete, newer replacements. Preserve public destinations including the dragon's.
     * @param frame recipient-specific JSON snapshot
     * @param prior last accepted display on this socket, or null before the first one
     * @return new display, or the unchanged previous one for a stale snapshot
     * @throws IllegalArgumentException on an inconsistent actor, position or piece
     */
    Play project(Frame frame, Play prior) {
        if (prior != null && frame.revision() <= prior.frame().revision()) return prior;
        validate(frame);
        long base = prior == null ? 0 : prior.sequence();
        long steps = 1;
        var actors = new ArrayList<Actor>();
        for (var actor : frame.actors()) {
            boolean dragon = "Drache".equals(actor.name());
            boolean self = player.equals(actor.name());
            String label = dragon ? Game.ACCOUNT_DRAGON : actor.name();
            Actor before = prior == null ? null : prior.frame().actors().stream()
                    .filter(old -> old.name().equals(label)).findFirst().orElse(null);
            // Revisions include commands and joins. Continuous animation time counts only simulation steps.
            if (before != null && actor.action().equals(before.action())) {
                long elapsed = Math.round((actor.elapsed() - before.elapsed()) * 20);
                // A visitor can leave and return between releases with a different animation origin.
                if (elapsed <= frame.revision() - prior.frame().revision()) steps = Math.max(steps, elapsed);
            }
            // Zero belongs to the viewer, one to the permanent hatchling. A returning visitor gets a fresh key.
            long key = self ? 0 : dragon ? 1 : before == null ? base + 2 : before.observation();
            actors.add(new Actor(label, actor.x(), actor.y(), actor.heading(), actor.action(), actor.elapsed(),
                    actor.equipped(), actor.target(), key, 0));
        }
        var display = new Frame(frame.revision(), actors, frame.ground(), frame.types(), frame.inventory(),
                frame.gait(), frame.notice(), frame.replyId());
        long tick = prior == null ? 0 : prior.tick() + steps;
        return new Play(null, display, base + 1, base, List.of(), true, true, tick, null, doors(frame),
                null, null, null, null, null, List.of());
    }

    /** Check actor roles and every public or private location before assigning observation keys.
     * @param frame complete message from the local server
     * @throws IllegalArgumentException on invalid data, missing actors or inconsistent ownership
     */
    private void validate(Frame frame) {
        require(frame.revision() >= 0 && frame.actors().size() <= 3 && frame.ground().size() <= 128
                && ("walk".equals(frame.gait()) || "run".equals(frame.gait()))
                && frame.notice() != null && frame.notice().length() <= 120 && frame.replyId() != null
                && frame.replyId().matches("[A-Za-z0-9_-]{0,120}"));
        var located = new HashSet<>(frame.inventory());
        for (var entry : frame.ground().entrySet()) {
            require(located.add(entry.getKey()) && inside(entry.getValue()));
        }
        for (var entry : frame.types().entrySet()) {
            require(UUID.fromString(entry.getKey()).toString().equals(entry.getKey())
                    && (Game.ITEM_TYPES.containsKey(entry.getValue()) || frame.ground().containsKey(entry.getKey())
                    && org.jadv.protocol.model.QuestFlower.TYPE.equals(entry.getValue())));
        }
        var names = new HashSet<String>();
        for (var actor : frame.actors()) {
            boolean dragon = "Drache".equals(actor.name());
            boolean self = player.equals(actor.name());
            require(names.add(actor.name()) && (dragon || "Robin".equals(actor.name()) || "Mira".equals(actor.name()))
                    && actor.reference() == 0 && actor.attitude() == 0
                    && inside(new Point(actor.x(), actor.y())) && (actor.target() == null || inside(actor.target()))
                    && Double.isFinite(actor.heading()) && Double.isFinite(actor.elapsed()) && actor.elapsed() >= 0
                    && actor.action() != null && (dragon ? DRAGON : HUMAN).contains(actor.action()));
            require(!dragon || actor.equipped().isEmpty());
            require(!self || frame.inventory().size() + actor.equipped().size() <= 256);
            var slots = new HashSet<String>();
            for (String id : actor.equipped()) {
                require(located.add(id) && frame.types().containsKey(id));
                for (String slot : Game.ITEM_TYPES.get(frame.types().get(id)).slots()) require(slots.add(slot));
            }
        }
        require(names.contains(player) && names.contains("Drache") && located.equals(frame.types().keySet()));
    }

    /** Local cosmetic gestures cannot authorise combat or spells. */
    private static final Set<String> HUMAN = Set.of("idle", "walk", "run", "attack", "block");
    /** Flight, landing and harmless breath share the same rig as the account hatchling. */
    private static final Set<String> DRAGON = Set.of("idle", "walk", "run", "fly", "land", "fire");

    /** Check finite coordinates against the real level, including custom maps.
     * @param point actor, destination or loose item
     * @return true within the public map
     */
    private boolean inside(Point point) {
        return point.x() >= 0 && point.x() < patch.width() && point.y() >= 0 && point.y() < patch.height();
    }

    /** Reject the entire snapshot before any of its rows reach the scene.
     * @param valid invariant checked on a complete frame
     * @throws IllegalArgumentException on violation
     */
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Ungültiger Spielstand.");
    }
}
