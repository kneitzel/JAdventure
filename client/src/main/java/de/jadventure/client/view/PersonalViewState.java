package de.jadventure.client.view;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import de.jadventure.facade.game.client.protocol.SceneArtwork;
import de.jadventure.facade.game.client.protocol.SceneDecoration;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Optional;

/**
 * Reduce authorized personal observation frames to a render-thread scene.
 *
 * <p>Call {@link #enter(long, long)} after a confirmed visit, then apply server
 * envelopes with {@link #apply(Transport)} or a matched poll reply with
 * {@link #applyFrameReply(Transport)}. Deltas require the correct prior
 * observation. A missing or invalid base prevents drawable state from surviving
 * and lets the caller request a new baseline using {@link #frameRequest(long)}.
 * {@link #scene()} supplies immutable scene data. The released actor reference,
 * rather than its visible observation key, determines whether selection is
 * possible. Use {@link #withdraw()} when authority ends. Rendering and picking
 * belong to {@link PersonalViewScene}.</p>
 */
public final class PersonalViewState {
    /** Maximum actors and items in a released frame respectively. */
    private static final int ENTITY_LIMIT = 256;
    /** The world renders hands and the three released clothing positions. */
    private static final int VISUAL_EQUIPMENT_LIMIT = 5;
    /** Current transport visit identity, or zero when withdrawn. */
    private long visit;
    /** Current transport release identity, or zero when withdrawn. */
    private long release;
    /** Latest applied sequence used as the next delta base. */
    private long sequence;
    /** Highest seen sequence, including a delta that exposed a gap. */
    private long observed;
    /** Current scene, withdrawn immediately when a baseline is lost. */
    private Scene scene;

    /** Create an empty receiver before negotiating a new visit. */
    public PersonalViewState() { }

    /**
     * Keep own figures and anonymous observations out of target controls.
     * @param actor actor from the current personal scene, or null when absent
     * @return whether the scene grants an identifying reference
     */
    public static boolean selectable(VisibleActor actor) {
        return actor != null && !actor.getOwn() && actor.getReference() > 0;
    }

    /**
     * Bind subsequent scene updates to the accepted connection's exact visit and release.
     * @param visit authorized visit
     * @param release authorized generation of its view
     * @throws IllegalArgumentException if the scope has no active visit or release
     */
    public void enter(long visit, long release) {
        if (visit <= 0 || release <= 0) {
            throw new IllegalArgumentException("Positive visit and release are required");
        }
        withdraw();
        this.visit = visit;
        this.release = release;
    }

    /** Discard all scene, selection and terrain state on disconnect or withdraw. */
    public void withdraw() {
        visit = release = sequence = observed = 0;
        scene = null;
    }

    /**
     * Accept one matching generated frame as a whole, or withdraw on a missing or invalid delta.
     * @param envelope response or push from the authorized account link
     * @return new render state, ignored message, or request for a new baseline
     */
    public Outcome apply(Transport envelope) {
        if (visit == 0 || envelope.getVisit() != visit || envelope.getRelease() != release) {
            return Outcome.IGNORED;
        }
        if (envelope.hasWithdraw()) {
            withdraw();
            return Outcome.WITHDRAWN;
        }
        Account account = envelope.hasResponse() ? envelope.getResponse() : envelope.getUpdate();
        if (account.getVersion() != ViewWire.VERSION || !ViewWire.OPERATION.equals(account.getOperation())
                || !account.hasPlay()) {
            return Outcome.IGNORED;
        }
        Play frame = account.getPlay();
        long next = frame.getSequence();
        if (next <= sequence || next < observed) {
            return Outcome.IGNORED;
        }
        observed = next;
        boolean full = frame.getBase() == 0;
        if (!full && (scene == null || frame.getBase() != sequence || next != sequence + 1)) {
            scene = null;
            return Outcome.REBUILD;
        }
        try {
            scene = reconstruct(frame, full ? null : scene);
        } catch (IllegalArgumentException invalid) {
            scene = null;
            return Outcome.REBUILD;
        }
        sequence = next;
        return Outcome.APPLIED;
    }

    /**
     * Consume the matched response to an outstanding frame poll, including an account error response.
     * @param envelope correlated reply from the current connection
     * @return new render state, ignored response, or request for a new baseline
     */
    public Outcome applyFrameReply(Transport envelope) {
        if (visit != 0 && envelope.getVisit() == visit && envelope.getRelease() == release && envelope.hasResponse()) {
            Account response = envelope.getResponse();
            if (response.getVersion() != ViewWire.VERSION || !ViewWire.OPERATION.equals(response.getOperation())
                    || !response.hasPlay()
                    || response.getPlay().getSequence() == 0) {
                scene = null;
                return Outcome.REBUILD;
            }
        }
        return apply(envelope);
    }

    /**
     * Create an account-ordered poll. After a gap the zero base requests a full filtered view.
     * @param request request number allocated by the account link
     * @return generated transport scoped to the current view
     * @throws IllegalStateException if no visit is active
     * @throws IllegalArgumentException if the account request number is not positive
     */
    public Transport frameRequest(long request) {
        if (visit == 0) {
            throw new IllegalStateException("No active personal view");
        }
        if (request <= 0) {
            throw new IllegalArgumentException("A view poll requires a positive account request number");
        }
        return Transport.newBuilder().setVisit(visit).setRelease(release)
                .setRequest(Account.newBuilder().setVersion(ViewWire.VERSION).setRequest(request)
                        .setOperation(ViewWire.OPERATION).setPlay(Play.newBuilder().setBase(scene == null ? 0 : sequence)))
                .build();
    }

    /** {@return current confirmed personal scene, empty while waiting for a baseline} */
    public Optional<Scene> scene() {
        return Optional.ofNullable(scene);
    }

    /**
     * Reconstruct an authorized scene privately before any field becomes visible to the renderer.
     * @param frame next generated payload
     * @param previous prior confirmed scene or null on full replacement
     * @return complete next scene
     */
    private Scene reconstruct(Play frame, Scene previous) {
        var actors = previous == null ? new HashMap<Long, VisibleActor>() : new HashMap<>(previous.actors());
        var items = previous == null ? new HashMap<String, VisibleItem>() : new HashMap<>(previous.items());
        if (frame.getActorsCount() > ENTITY_LIMIT || frame.getItemsCount() > ENTITY_LIMIT
                || frame.getRemovedCount() > 2 * ENTITY_LIMIT || previous == null && frame.getRemovedCount() != 0) {
            throw new IllegalArgumentException("Invalid personal view object count");
        }
        for (String removed : frame.getRemovedList()) {
            if (removed.startsWith("actor:")) {
                if (actors.remove(Long.parseLong(removed.substring(6))) == null) {
                    throw new IllegalArgumentException("Unknown actor withdrawal");
                }
            } else if (removed.startsWith("item:")) {
                if (items.remove(removed.substring(5)) == null) {
                    throw new IllegalArgumentException("Unknown item withdrawal");
                }
            } else {
                throw new IllegalArgumentException("Unknown personal view withdrawal");
            }
        }
        var terrain = frame.hasTerrain() ? applyTerrain(frame.getTerrain(), previous)
                : requirePrevious(previous).terrain();
        var actorChanges = new HashMap<Long, VisibleActor>();
        for (VisibleActor actor : frame.getActorsList()) {
            long key = ViewWire.actorKey(actor);
            if (key <= 0 || !Double.isFinite(actor.getHeading())
                    || (actor.getReference() == 0 && (!actor.getName().isEmpty() || actor.getEquipmentCount() > 0
                    || actor.getOwn() || !actor.getRace().isEmpty() || !actor.getBody().isEmpty()
                    || actor.hasInspection()))
                    || (actor.getCombatLocked() && !actor.getOwn())
                    || !validTacticalGrant(actor)
                    || !validAppearanceGrant(actor)
                    || !validPhaseGrant(actor)
                    || !validGestureGrant(actor)
                    || (actor.getOwn() && (actor.getX() != terrain.eyeX() || actor.getY() != terrain.eyeY()))
                    || actorChanges.putIfAbsent(key, actor) != null || !inside(actor.getX(), actor.getY(), terrain.extent())) {
                throw new IllegalArgumentException("Malformed actor observation");
            }
        }
        actors.putAll(actorChanges);
        var itemChanges = new HashMap<String, VisibleItem>();
        for (VisibleItem item : frame.getItemsList()) {
            if (!item.getId().startsWith("view-") || !item.hasX() || !item.hasY() || item.hasUnits()
                    || itemChanges.putIfAbsent(item.getId(), item) != null || !inside(item.getX(), item.getY(), terrain.extent())) {
                throw new IllegalArgumentException("Malformed floor observation");
            }
        }
        items.putAll(itemChanges);
        if (actors.values().stream().filter(VisibleActor::getOwn).count() > 1
                || actors.values().stream().anyMatch(actor -> actor.getOwn()
                && (actor.getX() != terrain.eyeX() || actor.getY() != terrain.eyeY()))) {
            throw new IllegalArgumentException("Invalid owner projection");
        }
        if (actors.size() > ENTITY_LIMIT || items.size() > ENTITY_LIMIT) {
            throw new IllegalArgumentException("Too many released view objects");
        }
        if (actors.values().stream().anyMatch(actor -> !visible(terrain, actor.getX(), actor.getY()))
                || items.values().stream().anyMatch(item -> !visible(terrain, item.getX(), item.getY()))) {
            throw new IllegalArgumentException("View objects must remain on currently released terrain");
        }
        long inventoryRevision = previous == null ? 0 : previous.inventoryRevision();
        List<String> carried = previous == null ? List.of() : previous.carried();
        if (frame.getInventoryChanged()) {
            if (!frame.hasInventoryRevision() || frame.getInventoryRevision() < inventoryRevision
                    || frame.getInventoryCount() > ENTITY_LIMIT
                    || frame.getInventoryList().stream().anyMatch(id -> !id.equals(UUID.fromString(id).toString()))
                    || frame.getInventoryList().stream().distinct().count() != frame.getInventoryCount()) {
                throw new IllegalArgumentException("Invalid private possession state");
            }
            inventoryRevision = frame.getInventoryRevision();
            carried = frame.getInventoryList();
        } else if (frame.hasInventoryRevision() || frame.getInventoryCount() != 0) {
            throw new IllegalArgumentException("Private possession data requires its replacement marker");
        }
        return new Scene(terrain, actors, items, carried, inventoryRevision, frame.getTick());
    }

    /**
     * Protect new tactical details in the same identifying grant as the exact NPC appearance.
     * @param actor generated appearance from the current frame
     * @return whether the appearance contains only details allowed for its kind and reference
     */
    private static boolean validTacticalGrant(VisibleActor actor) {
        var inspection = actor.getInspection();
        boolean tactical = actor.getBossAttemptActive() || inspection.getAttackProtected()
                || inspection.hasAttackRange() || !inspection.getAttackDecision().isEmpty();
        return !tactical || selectable(actor) && "npc".equals(actor.getForm());
    }

    /**
     * Keep class and visual equipment with personally identified players, and exact pieces with their owner.
     * @param actor appearance from the current generated frame
     * @return whether the visual metadata obeys its grant
     */
    private static boolean validAppearanceGrant(VisibleActor actor) {
        if (!actor.getOwn() && (actor.getSlotsCount() > 0 || actor.getGearGradesCount() > 0)) {
            return false;
        }
        if (actor.getVocation().isEmpty() && actor.getVisualEquipmentCount() == 0) {
            return true;
        }
        if (actor.getReference() <= 0 || !"player".equals(actor.getForm()) || actor.getName().isBlank()
                || actor.getVisualEquipmentCount() > VISUAL_EQUIPMENT_LIMIT) {
            return false;
        }
        var owned = new HashSet<String>();
        for (var piece : actor.getVisualEquipmentList()) {
            if (actor.getOwn()) {
                String key = piece.getId();
                if (!key.equals(UUID.fromString(key).toString()) || !owned.add(key)) {
                    return false;
                }
            } else if (!piece.getId().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Check that a confirmed pose sample is usable and limits a corpse to a display-only death phase.
     * @param actor generated appearance from the current frame
     * @return whether the optional timing agrees with the current personal release
     */
    private static boolean validPhaseGrant(VisibleActor actor) {
        double elapsed = actor.getElapsed();
        double duration = actor.getAnimationDuration();
        if (!Double.isFinite(elapsed) || elapsed < 0 || elapsed > Long.MAX_VALUE / 20.0) {
            return false;
        }
        if ("outline".equals(actor.getForm())) {
            return actor.getAnimation().isEmpty() && elapsed == 0
                    && !actor.hasAnimationStartStep() && !actor.hasAnimationDuration();
        }
        if (actor.hasCorpseAnimal() && (actor.getReference() != 0 || !List.of("DEATH", "DEAD").contains(actor.getAnimation()))) {
            return false;
        }
        if (actor.hasAnimationStartStep() && (actor.getAnimationStartStep() < 0 || actor.getAnimation().isBlank()
                || actor.getReference() == 0 && !actor.hasAnimal() && !actor.hasCorpseAnimal())) {
            return false;
        }
        return !actor.hasAnimationDuration() || actor.hasAnimationStartStep() && duration > 0 && Double.isFinite(duration);
    }

    /**
     * Check that a visual combat overlay is complete and only accompanies an identified living player.
     * @param actor generated appearance from the current frame
     * @return whether the overlay stays within the current release
     */
    private static boolean validGestureGrant(VisibleActor actor) {
        if (!actor.hasGesture()) {
            return true;
        }
        var gesture = actor.getGesture();
        return actor.getReference() > 0 && "player".equals(actor.getForm()) && !actor.getName().isBlank()
                && !actor.hasCorpseAnimal() && !"DEFEATED".equals(actor.getAnimation())
                && (gesture.getKind() == ActorGesture.Kind.ATTACK || gesture.getKind() == ActorGesture.Kind.BLOCK)
                && gesture.getStartStep() >= 0 && gesture.getElapsed() >= 0 && gesture.getElapsed() <= gesture.getDuration()
                && Double.isFinite(gesture.getElapsed()) && Double.isFinite(gesture.getDuration()) && gesture.getDuration() > 0;
    }

    /**
     * Apply a terrain window and preserve fixed remembered terrain on a visibility withdrawal.
     * @param delta authorised changes
     * @param previous complete earlier frame, absent without a trusted base
     * @return new immutable terrain
     */
    private Terrain applyTerrain(TerrainDelta delta, Scene previous) {
        if (!delta.hasOrigin() || !delta.hasViewport() || delta.getViewport() != delta.getOrigin()
                || !delta.hasEyeX() || !delta.hasEyeY() || !delta.hasStrength() || delta.getStrength() != 100
                || !delta.getShared().isEmpty() || !delta.getMapped().isEmpty() || !delta.getShow().isEmpty()
                || !delta.getDeparted().isEmpty() || !delta.getExpired().isEmpty() || !delta.getDiscovered().isEmpty()
                || delta.hasEdges() || delta.hasRememberedDoors()) {
            throw new IllegalArgumentException("Unsupported personal terrain layer");
        }
        int origin = delta.getOrigin();
        int extent;
        Map<Integer, Integer> visible;
        Map<Integer, Integer> remembered;
        ViewWire.requirePair(origin);
        if (previous == null) {
            if (!delta.hasExtent() || !delta.hasRecalled() || !delta.getHide().isEmpty()) {
                throw new IllegalArgumentException("Incomplete personal terrain baseline");
            }
            extent = delta.getExtent();
            visible = new HashMap<>();
            remembered = new HashMap<>();
        } else {
            if (delta.hasExtent() || delta.hasRecalled() || previous.terrain().origin() != origin) {
                throw new IllegalArgumentException("A terrain window switch requires a new baseline");
            }
            extent = previous.terrain().extent();
            visible = new HashMap<>(previous.terrain().visible());
            remembered = new HashMap<>(previous.terrain().remembered());
        }
        ViewWire.requirePair(extent);
        if (!inside(delta.getEyeX(), delta.getEyeY(), extent)
                || ViewWire.x(origin) > ViewWire.x(extent) || ViewWire.y(origin) > ViewWire.y(extent)) {
            throw new IllegalArgumentException("Personal terrain window outside the map");
        }
        for (var entry : ViewWire.symbols(delta.getRecalled())) {
            remembered.put(absolute(entry.index(), origin, extent), entry.value());
        }
        var hidden = ViewWire.mask(delta.getHide());
        for (int i = hidden.nextSetBit(0); i >= 0; i = hidden.nextSetBit(i + 1)) {
            int cell = absolute(i, origin, extent);
            if (visible.remove(cell) == null) {
                throw new IllegalArgumentException("Cannot hide unreleased terrain");
            }
        }
        for (var entry : ViewWire.symbols(delta.getOwn())) {
            int cell = absolute(entry.index(), origin, extent);
            visible.put(cell, entry.value());
            remembered.put(cell, entry.value());
        }
        var decorations = delta.getDecorationsList();
        var floors = new HashSet<Integer>();
        if (decorations.size() > SceneArtwork.PLACEMENT_LIMIT || new HashSet<>(decorations).size() != decorations.size()
                || decorations.stream().anyMatch(part -> !visible.containsKey(part.getCell())
                        || !SceneArtwork.contains(part.getArtwork()) || part.getTurns() < 0 || part.getTurns() > 3
                        || part.getOpen() && !"door".equals(part.getArtwork())
                        || SceneArtwork.floor(part.getArtwork()) && !floors.add(part.getCell()))) {
            throw new IllegalArgumentException("Invalid personal terrain decoration");
        }
        return new Terrain(origin, extent, delta.getEyeX(), delta.getEyeY(), visible, remembered, decorations);
    }

    /**
     * Decode the absolute coordinates of one symbol and require it to lie within the released map.
     * @param index row-major window index
     * @param origin packed window origin
     * @param extent packed map bounds
     * @return packed absolute cell
     */
    private int absolute(int index, int origin, int extent) {
        int x = ViewWire.x(origin) + index % ViewWire.SIDE;
        int y = ViewWire.y(origin) + index / ViewWire.SIDE;
        if (x > ViewWire.x(extent) || y > ViewWire.y(extent)) {
            throw new IllegalArgumentException("Terrain change outside the map");
        }
        return ViewWire.pair(x, y);
    }

    /**
     * Require an actor or item to remain on currently released terrain after all delta operations.
     * @param terrain fully applied current terrain
     * @param x confirmed east coordinate
     * @param y confirmed north coordinate
     * @return whether the containing cell is visible
     */
    private boolean visible(Terrain terrain, double x, double y) {
        return terrain.visible().containsKey(ViewWire.pair((int) x, (int) y));
    }

    /**
     * Test finite world coordinates against map dimensions.
     * @param x east coordinate
     * @param y north coordinate
     * @param extent packed last map column and row
     * @return whether the point is contained
     */
    private boolean inside(double x, double y, int extent) {
        return x >= 0 && x < ViewWire.x(extent) + 1 && y >= 0 && y < ViewWire.y(extent) + 1;
    }

    /**
     * Require that a missing terrain field means an unchanged previously confirmed window.
     * @param previous previous authorized scene
     * @return previous scene if present
     */
    private Scene requirePrevious(Scene previous) {
        if (previous == null) {
            throw new IllegalArgumentException("A baseline requires terrain");
        }
        return previous;
    }

    /** Result of consuming one account transport message. */
    public enum Outcome {
        /** A new confirmed scene was applied. */
        APPLIED,
        /** Another protocol operation or stale release left the view unchanged. */
        IGNORED,
        /** The old view was withdrawn and the account link must request a zero-base frame. */
        REBUILD,
        /** The transport withdrew the active scope. */
        WITHDRAWN
    }

    /**
     * Read-only scene consumable by the V1-derived drawing and pointer input.
     * @param terrain confirmed terrain and its private history
     * @param actors only released actor observations
     * @param items only released floor pieces
     * @param carried private confirmed carried pieces
     * @param inventoryRevision confirmed personal possession revision
     * @param tick latest confirmed area step, or zero in a frame without a simulation clock
     */
    public record Scene(Terrain terrain, Map<Long, VisibleActor> actors, Map<String, VisibleItem> items,
                        List<String> carried, long inventoryRevision, long tick) {
        /** Capture one immutable frame before handing it to the renderer. */
        public Scene {
            actors = Map.copyOf(actors);
            items = Map.copyOf(items);
            carried = List.copyOf(carried);
        }

        /**
         * Capture a standalone scene without an area-step sample.
         * @param terrain confirmed terrain and its private history
         * @param actors only released actor observations
         * @param items only released floor pieces
         * @param carried private confirmed carried pieces
         * @param inventoryRevision confirmed personal possession revision
         */
        public Scene(Terrain terrain, Map<Long, VisibleActor> actors, Map<String, VisibleItem> items,
                     List<String> carried, long inventoryRevision) {
            this(terrain, actors, items, carried, inventoryRevision, 0);
        }
    }

    /**
     * Confirmed personal terrain with distinct observed and remembered layers.
     * @param origin packed window position
     * @param extent packed last map cell
     * @param eyeX confirmed east position
     * @param eyeY confirmed north position
     * @param visible visible fixed symbols
     * @param remembered personally known fixed symbols including visible terrain
     * @param decorations currently visible entries from the approved artwork catalogue
     */
    public record Terrain(int origin, int extent, double eyeX, double eyeY, Map<Integer, Integer> visible,
                          Map<Integer, Integer> remembered, List<SceneDecoration> decorations) {
        /**
         * Create a personal terrain test or preview without cosmetic placements.
         * @param origin packed window origin
         * @param extent packed last cell
         * @param eyeX confirmed east position
         * @param eyeY confirmed north position
         * @param visible currently visible cells
         * @param remembered known floor
         */
        public Terrain(int origin, int extent, double eyeX, double eyeY, Map<Integer, Integer> visible,
                       Map<Integer, Integer> remembered) {
            this(origin, extent, eyeX, eyeY, visible, remembered, List.of());
        }
        /** Freeze both terrain layers. */
        public Terrain {
            visible = Map.copyOf(visible);
            remembered = Map.copyOf(remembered);
            decorations = List.copyOf(decorations);
        }
    }
}
