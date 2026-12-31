package de.jadventure.application.world;

import com.google.protobuf.ByteString;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.exploration.Exploration;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.ActorInspection;
import de.jadventure.facade.game.client.protocol.EquipmentSlot;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import de.jadventure.facade.game.client.protocol.SceneDecoration;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

import java.io.IOException;
import java.time.Instant;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.security.SecureRandom;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * Build a filtered world projection for one exact authorized character visit.
 *
 * <p>Open a session for the active visit and retain that session for frame requests and actions using observed targets.
 * A frame uses the caller's requested base sequence to choose a delta or rebuild, and updates the retained personal
 * observation. Terrain remembered across visits is persisted separately from the transient set of visible actors.</p>
 *
 * <p>Treat a visible actor reference as scoped to its issuing session. Resolve it through this service before using it
 * as a gameplay target. {@link PlayerVisits} owns current visit authority and {@link TerrainSight} owns terrain
 * occlusion.</p>
 */
@Singleton
public final class PersonalViews {
    /** Maximum actors and ground pieces in one released projection respectively. */
    private static final int ENTITY_LIMIT = 256;
    /** Nominal duration of the harmless dragon fire clip on the simulation clock. */
    private static final int FIRE_STEPS = 4;
    /** Cardinal neighboring offsets for safe approach. */
    private static final List<Cell> ADJACENT = List.of(new Cell(0, -1), new Cell(-1, 0), new Cell(1, 0), new Cell(0, 1));
    /** Identification boundary, 40 percent of object range. */
    static final int IDENTITY_RANGE = TerrainSight.RANGE * 40 / 100;
    /** Visit lifecycle authority. */
    private final PlayerVisits visits;
    /** Independent durable terrain snapshots. */
    private final Persistence persistence;
    /** Confirmed combat presentation and owner-only combat lock access. */
    private final CombatService combat;
    /** Cached confirmed private terrain per exact visit. The visit and area protect updates. */
    private final Map<Visit, Exploration> memory = Collections.synchronizedMap(new WeakHashMap<>());
    /** Random release keys reveal no ordering or other recipients' issuance. */
    private final SecureRandom handles = new SecureRandom();
    /** Reserve prior actor keys so a delayed reference cannot be issued again in this process. */
    private final Set<Long> issuedActors = ConcurrentHashMap.newKeySet();

    /**
     * Bind the stored knowledge path to the exact active visit authority.
     * @param visits server's visit registry
     * @param persistence normal attribute snapshots
     * @param combat authority for shared phase presentation and the recipient's combat lock
     */
    @Inject
    public PersonalViews(PlayerVisits visits, Persistence persistence, CombatService combat) {
        this.visits = visits;
        this.persistence = persistence;
        this.combat = combat;
    }

    /**
     * Begin a fresh projection state for an already admitted visit.
     * @param visit account connection's own active visit
     * @return session handle kept privately by the authorized connection
     * @throws IllegalStateException if the visit has left, changed or been unloaded
     */
    public Session open(Visit visit) {
        return open(visit, (member, name) -> Optional.of(new Appearance(name, "", "")));
    }

    /**
     * Begin a new observation using published character labels instead of storage identities.
     * @param visit the account connection's exact active visit
     * @param displayNames approved appearance or empty for a player outside the active public account mapping
     * @return session tied to the exact visit and label authority
     * @throws IllegalStateException if the visit is no longer authorized
     */
    public Session open(Visit visit, BiFunction<Visit, String, Optional<Appearance>> displayNames) {
        visits.requireCurrent(visit);
        return new Session(visit, displayNames);
    }

    /**
     * Poll a filtered baseline or changes from precisely the previous issued sequence.
     * @param session exact visiting observation session
     * @param base client's last confirmed sequence
     * @param rebuild whether a new baseline was requested
     * @return generated frame for this recipient
     * @throws IllegalStateException if the admission was replaced, departed or unloaded
     * @throws IOException if personal exploration cannot be restored or safely saved
     */
    public Play frame(Session session, long base, boolean rebuild) throws IOException {
        return frame(session, base, rebuild, Instant.now());
    }

    /**
     * Poll a filtered frame at one controlled ground visibility time.
     * @param session exact visiting observation session
     * @param base client's last confirmed sequence
     * @param rebuild whether a new baseline was requested
     * @param now authorized time for timed loose pieces
     * @return generated frame for this recipient
     * @throws IOException if private exploration cannot be restored or safely saved
     */
    public Play frame(Session session, long base, boolean rebuild, Instant now) throws IOException {
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                Projection current = project(session, area, location.cell(), player.ownership().possessions(), now);
                Exploration known = memory(session, current.visible());
                Play response = encode(current, known, rebuild ? 0 : base, session);
                session.previous = current;
                session.sequence = response.getSequence();
                recordSizes(current, known.cells().size());
                return response;
            });
        }
    }

    /**
     * Resolve only an observation key whose original confirmed target remains personally identified.
     * @param session exact visiting observation authority
     * @param reference positive actor key supplied by the recipient
     * @return internal target chosen by the server, or empty when the grant does not authorize this action
     * @throws IOException if the current visit cannot be resolved
     */
    public Optional<CombatService.Target> combatTarget(Session session, long reference) throws IOException {
        if (reference <= 0) {
            return Optional.empty();
        }
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                if (session.previous == null) {
                    return Optional.empty();
                }
                var actors = session.previous.actors();
                Object target = actors.entrySet().stream().filter(entry -> entry.getValue().wire().getReference() == reference)
                        .map(Map.Entry::getKey).findFirst().orElse(null);
                if (target == session.visit) {
                    return Optional.of(new CombatService.PlayerTarget(session.visit.playerId()));
                }
                var sight = new TerrainSight(area, location.cell(), session.visit.playerId());
                Cell live = actorCell(area, session, target);
                if (live == null || !sight.sees(live, IDENTITY_RANGE)) {
                    return Optional.empty();
                }
                if (target instanceof Visit member) {
                    return Optional.of(new CombatService.PlayerTarget(member.playerId(), member.token()));
                }
                return Optional.of(new CombatService.NpcTarget((UUID) target));
            });
        }
    }

    /**
     * Resolve the live non-owner visit represented by a currently identified player key.
     * @param session exact visiting observation authority
     * @param reference positive actor key issued to the recipient
     * @return current personally identified original visiting player, if still available
     * @throws IOException if the current observing visit cannot be resolved
     */
    Optional<Visit> tradeTarget(Session session, long reference) throws IOException {
        synchronized (session) {
            var target = combatTarget(session, reference).filter(CombatService.PlayerTarget.class::isInstance)
                    .map(CombatService.PlayerTarget.class::cast).orElse(null);
            if (target == null || target.visit() == null) {
                return Optional.empty();
            }
            return visits.observing(session.visit).stream().map(PlayerVisits.ObservedPlayer::visit)
                    .filter(candidate -> candidate.token().equals(target.visit())).findFirst();
        }
    }

    /**
     * Resolve the live public label already issued for the exact authorized counterparty.
     * @param session recipient's current personal observation
     * @param counterpart exact original counterparty involved in the approved negotiation
     * @return public actor label, when present in the last personal view
     */
    Optional<String> tradeName(Session session, Visit counterpart) {
        synchronized (session) {
            var actor = session.previous == null ? null : session.previous.actors().get(counterpart);
            return actor == null || actor.wire().getReference() == 0 || actor.wire().getName().isEmpty()
                    ? Optional.empty() : Optional.of(actor.wire().getName());
        }
    }

    /**
     * Safely approach a previously issued and still identified figure, using only newly confirmed open cells.
     * @param session exact visiting observation session
     * @param reference selection reference from this observation
     * @param nowNanos monotonic movement time
     * @return whether a legal route to a free neighboring cell was accepted
     * @throws IllegalStateException if the visit is no longer authorized
     * @throws IOException if the underlying visit operation cannot be completed
     */
    public boolean approach(Session session, long reference, long nowNanos) throws IOException {
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                if (session.previous == null || reference <= 0) {
                    return false;
                }
                var actors = session.previous.actors();
                var target = actors.entrySet().stream().filter(e -> e.getValue().wire().getReference() == reference)
                        .map(Map.Entry::getKey).findFirst().orElse(null);
                if (target == null || target == session.visit) {
                    return false;
                }
                var sight = new TerrainSight(area, location.cell(), session.visit.playerId());
                Cell live = actorCell(area, session, target);
                if (live == null || !sight.sees(live, IDENTITY_RANGE)) {
                    return false;
                }
                var visible = sight.visible();
                var candidates = ADJACENT.stream().map(offset -> new Cell(live.x() + offset.x(),
                        live.y() + offset.y())).filter(cell -> area.isCellOpen(cell, session.visit.playerId())
                        && visible.getOrDefault(point(cell), 0) == '.')
                        .sorted(Comparator.comparingLong(cell -> distanceSquared(location.cell(), cell))).toList();
                for (Cell candidate : candidates) {
                    var result = visits.requestMove(session.visit, candidate, Gait.WALK, nowNanos,
                            cell -> area.map().contains(cell) && visible.getOrDefault(point(cell), 0) == '.');
                    if (result == PlayerVisits.MoveResult.ACCEPTED) {
                        return true;
                    }
                }
                return false;
            });
        }
    }

    /**
     * Walk toward a currently visible open cell. Exploration can continue one visible region at a time.
     * @param session exact visiting observation session
     * @param destination requested confirmed-map position
     * @param nowNanos monotonic movement time
     * @return whether the restricted route was accepted
     * @throws IllegalStateException if the visit is no longer authorized
     * @throws IOException if the underlying visit operation cannot be completed
     */
    public boolean walk(Session session, Cell destination, long nowNanos) throws IOException {
        return walk(session, destination, Gait.WALK, nowNanos);
    }

    /**
     * Request an authorized visible route using an explicitly requested gait.
     * @param session exact current observer
     * @param destination released destination
     * @param gait requested gait, subject to current carry rules
     * @param nowNanos monotonic server clock
     * @return whether the route was accepted
     * @throws IOException if the current visit cannot be resolved
     */
    public boolean walk(Session session, Cell destination, Gait gait, long nowNanos) throws IOException {
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                if (!area.map().contains(destination) || session.previous == null
                        || session.previous.visible().getOrDefault(point(destination), 0) != '.') {
                    return false;
                }
                var visible = new TerrainSight(area, location.cell(), session.visit.playerId()).visible();
                if (visible.getOrDefault(point(destination), 0) != '.') {
                    return false;
                }
                return visits.requestMove(session.visit, destination, gait, nowNanos,
                        cell -> area.map().contains(cell) && visible.getOrDefault(point(cell), 0) == '.')
                        == PlayerVisits.MoveResult.ACCEPTED;
            });
        }
    }

    /**
     * Resolve a released ground handle to a still-visible piece for a subsequent ordinary pickup check.
     * @param session current observation session
     * @param handle ground identifier from the session's last frame
     * @return owned server-side identity of the still-visible floor object, if any
     * @throws IllegalStateException if the visit is no longer authorized
     * @throws IOException if the underlying visit operation cannot be completed
     */
    public Optional<UUID> groundTarget(Session session, String handle) throws IOException {
        return groundTarget(session, handle, Instant.now());
    }

    /**
     * Resolve an issued ground alias while both sight and timed access remain valid.
     * @param session exact recipient and visit
     * @param handle ground identifier from the session's last frame
     * @param now same authoritative clock as the possession decision
     * @return current visible and accessible exact ground identity
     * @throws IOException if the current visit cannot be resolved
     */
    public Optional<UUID> groundTarget(Session session, String handle, Instant now) throws IOException {
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                if (session.previous == null) {
                    return Optional.empty();
                }
                var released = session.previous.items().entrySet().stream()
                        .filter(entry -> entry.getValue().getId().equals(handle)).map(Map.Entry::getKey).findFirst();
                if (released.isEmpty()) {
                    return Optional.empty();
                }
                var sight = new TerrainSight(area, location.cell(), session.visit.playerId());
                return released.filter(uuid -> area.groundCell(uuid, session.visit.playerId(), now).filter(cell -> sight.sees(cell, IDENTITY_RANGE))
                        .isPresent());
            });
        }
    }

    /**
     * Inspect an exact loose piece while the last issued alias remains accessible and visible.
     * @param session exact recipient and visit
     * @param handle ground identifier from the session's last observation
     * @param now authoritative time when checking private protection
     * @return original ground piece within this authorized personal view
     * @throws IOException if the current visit cannot be resolved
     */
    public Optional<ItemPiece> comparisonGround(Session session, String handle, Instant now) throws IOException {
        synchronized (session) {
            var target = groundTarget(session, handle, now);
            if (target.isEmpty()) {
                return Optional.empty();
            }
            return visits.duringVisit(session.visit, (player, area, location) -> {
                var sight = new TerrainSight(area, location.cell(), session.visit.playerId());
                UUID id = target.orElseThrow();
                if (area.groundCell(id, session.visit.playerId(), now).filter(cell -> sight.sees(cell, IDENTITY_RANGE)).isEmpty()) {
                    return Optional.empty();
                }
                return java.util.stream.Stream.concat(area.visibleDrops(session.visit.playerId(), now).stream().map(drop -> drop.piece()),
                        area.findSites().stream().flatMap(site -> site.piece().stream()))
                        .filter(piece -> piece.pieceId().equals(id)).findFirst();
            });
        }
    }

    /**
     * Recheck previously identified residents against the exact currently authorized admission.
     * @param session recipient's current observation scope
     * @param action checked operation using only this admitted character and visible residents
     * @param <T> private operation result
     * @return the result for this recipient
     * @throws IllegalStateException if the exact admission is stale
     * @throws IOException if the operation cannot complete
     */
    <T> T duringNpcObservation(Session session, NpcObservationAction<T> action) throws IOException {
        synchronized (session) {
            return visits.duringVisit(session.visit, (player, area, location) -> {
                List<ObservedNpc> observed = new ArrayList<>();
                if (session.previous != null) {
                    var sight = new TerrainSight(area, location.cell(), session.visit.playerId());
                    for (Npc npc : area.npcs()) {
                        var prior = session.previous.actors().get(npc.npcId());
                        if (prior != null && prior.wire().getReference() > 0 && observable(npc)) {
                            npc.placement().filter(place -> sight.sees(place.position(), IDENTITY_RANGE)).ifPresent(place -> {
                                Cell cell = place.position();
                                int distance = Math.abs(cell.x() - location.cell().x()) + Math.abs(cell.y() - location.cell().y());
                                observed.add(new ObservedNpc(npc.npcId(), prior.wire().getReference(), npc.templateId(),
                                        npc.contactVersion(), npc.blocksPlayers() && distance <= 1, npc.summon().isPresent()));
                            });
                        }
                    }
                }
                return action.apply(session.visit, location.areaId(), List.copyOf(observed));
            });
        }
    }

    /**
     * Opaque resident identification revalidated inside the area monitor.
     * @param npc internal exact identity, never sent to the client by this projection
     * @param reference previously issued public reference in this exact view
     * @param template reusable server-side resident definition
     * @param contactVersion changes when the NPC moves or ceases to be a valid contact
     * @param reachable whether live dialogue can take place from the recipient's current cell
     * @param summoned whether this exact resident belongs to a temporary encounter body
     */
    record ObservedNpc(UUID npc, long reference, String template, long contactVersion, boolean reachable, boolean summoned) { }

    /**
     * Checked operation inside an active personal resident observation.
     * @param <T> result type
     */
    @FunctionalInterface
    interface NpcObservationAction<T> {
        /**
         * Run without releasing the observation, visit or area before confirmation.
         * @param visit exact active personal admission
         * @param area current authorized area identity
         * @param observed already released residents that remain identifiable
         * @return private result for the recipient
         * @throws IOException if the checked operation cannot complete
         */
        T apply(Visit visit, AreaId area, List<ObservedNpc> observed) throws IOException;
    }

    /**
     * Confirm the current placement of an exact actor from a previously issued view.
     * @param area active area
     * @param session recipient used for matching visiting players
     * @param target exact server identity from the prior view
     * @return current confirmed cell, or null if the actor is no longer present
     */
    private Cell actorCell(Area area, Session session, Object target) {
        if (target instanceof Visit visit) {
            return visits.observing(session.visit).stream().filter(member -> member.visit() == visit
                    && session.displayNames.apply(member.visit(), member.name()).isPresent()
                    && combat.observable(session.visit, member.visit()))
                    .map(PlayerVisits.ObservedPlayer::cell).findFirst().orElse(null);
        }
        return area.npcs().stream().filter(npc -> npc.npcId().equals(target) && observable(npc))
                .flatMap(npc -> npc.placement().stream()).map(place -> place.position()).findFirst().orElse(null);
    }

    /**
     * Check physical activation before releasing a placed NPC or its approach target.
     * @param npc candidate owned by the active area
     * @return whether the living NPC has entered the active terrain
     */
    private static boolean observable(Npc npc) {
        return npc.health() > 0 && npc.motion() != Npc.Motion.WAITING;
    }

    /**
     * Collect lines, actors and ground pieces against one confirmed area observation.
     * @param session recipient and previously released keys
     * @param area exact managed area of the recipient
     * @param eye current confirmed recipient position
     * @param possessions observer's private confirmed holdings
     * @param now authoritative time for loose piece availability
     * @return immutable personal scene
     */
    private Projection project(Session session, Area area, Cell eye, Possessions possessions, Instant now) {
        var sight = new TerrainSight(area, eye, session.visit.playerId());
        var visible = sight.visible();
        var phases = combat.scenePhase(session.visit);
        Map<Object, Actor> actors = new LinkedHashMap<>();
        var previous = session.previous;
        int width = area.map().width();
        int height = area.map().height();
        int origin = ViewWire.pair(windowStart(eye.x(), width), windowStart(eye.y(), height));
        var people = visits.observing(session.visit);
        people.stream().filter(member -> member.visit() == session.visit || sight.sees(member.cell(), TerrainSight.RANGE)
                        && combat.observable(session.visit, member.visit()))
                .sorted(Comparator.comparingLong(member -> sight.distanceSquared(member.cell())))
                .limit(ENTITY_LIMIT)
                .forEach(member -> session.displayNames.apply(member.visit(), member.name()).ifPresent(appearance -> {
                    boolean owner = member.visit() == session.visit;
                    Tier detail = owner ? Tier.IDENTIFIED : tier(sight, member.cell());
                    var look = VisibleActor.newBuilder().setForm("player");
                    if (detail != Tier.OUTLINE) {
                        look.setHeading(member.heading());
                    }
                    if (detail == Tier.IDENTIFIED) {
                        look.setName(appearance.name()).setRace(appearance.race()).setBody(appearance.body())
                                .setVocation(member.vocation());
                        projectStride(look, member, phases.step());
                        if (member.alive()) {
                            projectGesture(look, phases.gestures().get(member.visit().token()));
                        }
                        projectEquipment(look, member.possessions(), owner);
                    }
                    addActor(actors, previous, member.visit(), member.cell(), detail, look);
                }));
        var self = actors.get(session.visit);
        if (self != null) {
            var resources = session.visit.player().combatVitals();
            var own = self.wire().toBuilder().setOwn(true).setCombatLocked(combat.inCombat(session.visit))
                    .setInspection(ActorInspection.newBuilder().setLifePercent(resources.health() * 100 / resources.healthLimit()));
            possessions.hands().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                    own.addSlots(EquipmentSlot.newBuilder().setSlot(entry.getKey().name())
                            .setItem(entry.getValue().pieceId().toString())));
            actors.put(session.visit, new Actor(self.tier(), own.build()));
        }
        var identified = new ArrayList<Npc>();
        for (Npc npc : area.npcs()) {
            var species = npc.species().map(de.jadventure.business.world.npc.Species::key)
                    .or(() -> npc.templateId().equals("npc:muehlenratte") ? Optional.of("rat")
                            : npc.behavior().map(progress -> progress.reference().id().value()).flatMap(PersonalViews::animal));
            npc.placement().filter(place -> actors.size() < ENTITY_LIMIT
                    && (observable(npc) || npc.health() == 0 && species.filter(PersonalViews::quadruped).isPresent())
                    && sight.sees(place.position(), TerrainSight.RANGE)).ifPresent(place -> {
                Tier detail = tier(sight, place.position());
                var look = VisibleActor.newBuilder().setForm("npc");
                if (npc.health() == 0) {
                    if (detail != Tier.OUTLINE) {
                        look.setCorpseAnimal(species.orElseThrow()).setHeading(npc.heading());
                        long age = phases.step() - npc.impactStep();
                        if (npc.impactStep() >= 0 && age < 12) {
                            look.setAnimation("DEATH").setAnimationStartStep(npc.impactStep()).setAnimationDuration(seconds(12));
                        } else {
                            look.setAnimation("DEAD");
                        }
                        addActor(actors, previous, npc.npcId(), place.position(), Tier.APPEARANCE, look);
                    }
                    return;
                }
                if (detail != Tier.OUTLINE) {
                    species.ifPresent(look::setAnimal);
                    projectMotion(look, npc, detail == Tier.IDENTIFIED || look.hasAnimal(), phases);
                }
                if (detail == Tier.IDENTIFIED) {
                    look.setName(npc.name());
                    identified.add(npc);
                }
                addActor(actors, previous, npc.npcId(), place.position(), detail, look);
            });
        }
        projectNpcCombat(session.visit, area, now, identified, actors);
        var ground = new ArrayList<Ground>();
        area.findSites().forEach(site -> site.piece().ifPresent(
                piece -> ground.add(new Ground(site.placement().position(), piece))));
        area.visibleDrops(session.visit.playerId(), now).forEach(drop -> ground.add(new Ground(drop.cell(), drop.piece())));
        Map<UUID, VisibleItem> items = new LinkedHashMap<>();
        ground.stream().filter(item -> sight.sees(item.cell(), IDENTITY_RANGE)).limit(ENTITY_LIMIT)
                .forEach(item -> {
                    var uuid = item.piece().pieceId();
                    var known = previous == null ? null : previous.items().get(uuid);
                    String id = known == null ? "view-" + UUID.randomUUID() : known.getId();
                    var projected = VisibleItem.newBuilder().setId(id).setType(item.piece().kind().name())
                            .setModelForm(EquipmentAppearance.modelForm(item.piece()))
                            .setX(item.cell().x() + .5).setY(item.cell().y() + .5);
                    EquipmentAppearance.grade(item.piece()).ifPresent(projected::setGroundGrade);
                    items.put(uuid, projected.build());
                });
        var decorations = area.map().terrain().decorations().stream()
                .filter(part -> visible.containsKey(ViewWire.pair(part.cell().x(), part.cell().y())))
                .map(part -> SceneDecoration.newBuilder().setCell(ViewWire.pair(part.cell().x(), part.cell().y()))
                        .setArtwork(part.artwork()).setTurns(part.turns())
                        .setOpen(!part.gate().isEmpty() && area.isGateOpen(part.gate(), session.visit.playerId())).build())
                .toList();
        return new Projection(eye, origin, ViewWire.pair(width - 1, height - 1), visible, decorations, actors, items,
                possessions.carried().stream().map(piece -> piece.pieceId().toString()).toList(),
                possessions.revision(), phases.step());
    }

    /**
     * Release only an already confirmed gait for a personally identified player.
     * @param look current personal appearance
     * @param member confirmed player facts from the same area
     * @param step last completed area simulation step
     */
    private static void projectStride(VisibleActor.Builder look, PlayerVisits.ObservedPlayer member, long step) {
        var stride = member.stride();
        long clock = step * CombatService.STEP_NANOS;
        if (!member.alive()) {
            look.setAnimation("DEFEATED");
        } else if (stride != null && clock - stride.started() >= 0 && clock - stride.until() < 0) {
            look.setAnimation(stride.gait().name()).setAnimationStartStep(stride.started() / CombatService.STEP_NANOS);
        } else {
            look.setAnimation("IDLE");
        }
    }

    /**
     * Add the animation of an actual released action without publishing any combat result or target.
     * @param look current personally identified player appearance
     * @param gesture active confirmed release, or null
     */
    private static void projectGesture(VisibleActor.Builder look, CombatService.Gesture gesture) {
        if (gesture != null) {
            var kind = gesture.action() == CombatActionId.BLOCK ? ActorGesture.Kind.BLOCK : ActorGesture.Kind.ATTACK;
            look.setGesture(ActorGesture.newBuilder().setKind(kind).setStartStep(gesture.start())
                    .setDuration(seconds(gesture.duration())));
        }
    }

    /**
     * Apply the confirmed look and motion of a recognizable NPC without releasing its opponent.
     * @param look current personal appearance
     * @param npc placed living resident behind this appearance
     * @param timed whether identifying or species detail grants the phase clock
     * @param phases confirmed area step and active release presentations
     */
    private static void projectMotion(VisibleActor.Builder look, Npc npc, boolean timed, CombatService.ScenePhase phases) {
        look.setHeading(npc.heading());
        var motion = npc.motion();
        Long bite = phases.bites().get(npc.npcId());
        if (timed && look.hasAnimal() && bite != null && !motion.airborne()) {
            look.setAnimation("BITE").setAnimationStartStep(bite).setAnimationDuration(seconds(CombatService.BITE_STEPS));
            return;
        }
        long impact = npc.impactStep();
        if (timed && look.hasAnimal() && quadruped(look.getAnimal()) && impact >= 0 && phases.step() - impact < 5) {
            look.setAnimation("HIT").setAnimationStartStep(impact).setAnimationDuration(seconds(5));
            return;
        }
        long start = npc.motionStartStep();
        if (motion == Npc.Motion.FIRE && start >= 0 && phases.step() - start >= FIRE_STEPS) {
            look.setAnimation(Npc.Motion.IDLE.name());
            return;
        }
        look.setAnimation(motion.name());
        if (!timed || start < 0) {
            return;
        }
        look.setAnimationStartStep(start);
        if (motion == Npc.Motion.LANDING) {
            look.setAnimationDuration(seconds(Npc.LANDING_STEPS));
        } else if (motion == Npc.Motion.FIRE) {
            look.setAnimationDuration(seconds(FIRE_STEPS));
        }
    }

    /**
     * Translate duration on the exact area step clock to renderer seconds.
     * @param steps time in simulation steps
     * @return seconds
     */
    private static double seconds(long steps) {
        return steps * (CombatService.STEP_NANOS / 1_000_000_000.0);
    }

    /**
     * Release one appearance per equipped piece only after the actor was individually identified.
     * @param actor currently identified actor description
     * @param possessions confirmed exact equipment of this actor
     * @param owner whether the actor is the current recipient
     */
    private static void projectEquipment(VisibleActor.Builder actor, Possessions possessions, boolean owner) {
        actor.addAllEquipment(possessions.hands().values().stream()
                .map(piece -> piece.kind().name()).distinct().sorted().toList());
        var slots = possessions.equipmentSlots();
        for (var item : possessions.equipped()) {
            var visual = VisualEquipment.newBuilder().setKind(item.kind().name())
                    .setModelForm(EquipmentAppearance.modelForm(item))
                    .addAllSlots(slots.entrySet().stream().filter(entry -> entry.getValue().equals(item.pieceId()))
                            .map(Map.Entry::getKey).sorted().toList());
            if (owner) {
                visual.setId(item.pieceId().toString());
            }
            EquipmentAppearance.grade(item).ifPresent(visual::setGrade);
            actor.addVisualEquipment(visual);
        }
    }

    /**
     * Add tactical hints solely to identified residents of this recipient's current projection.
     * @param visit current authorized recipient
     * @param area exact currently loaded area
     * @param now authoritative observation time
     * @param identified residents already personally identified in this projection
     * @param actors mutable projected actors prior to delta encoding
     */
    private void projectNpcCombat(Visit visit, Area area, Instant now, List<Npc> identified, Map<Object, Actor> actors) {
        if (identified.isEmpty()) {
            return;
        }
        UUID boss = activeBoss(visit, area, now).orElse(null);
        var hints = combat.attackHints(visit, identified);
        for (Npc npc : identified) {
            UUID id = npc.npcId();
            var hint = hints.get(id);
            var inspection = ActorInspection.newBuilder().setAttackable(npc.vulnerable())
                    .setAttackDecision(hint.decision().name()).setAttackProtected(hint.protectedPath());
            if (hint.range() != null) {
                inspection.setAttackRange(hint.range());
            }
            var actor = actors.get(id);
            var wire = actor.wire().toBuilder().setInspection(inspection)
                    .setBossAttemptActive(id.equals(boss) && npc.health() > 0).build();
            actors.put(id, new Actor(actor.tier(), wire));
        }
    }

    /**
     * Read a committed boss binding under the current area's observation boundary.
     * @param visit authorized character admitted to this exact area
     * @param area exact runtime load
     * @param now authoritative observation time
     * @return internal boss identity if the current run is open, bound and confirmed
     */
    private Optional<UUID> activeBoss(Visit visit, Area area, Instant now) {
        if (!(area instanceof Instance)) {
            return Optional.empty();
        }
        try {
            return RunService.boundOpenRun(persistence.runBook(), visit.location().areaId(), visit.playerId(), now)
                    .flatMap(InstanceRun::attempt).map(InstanceRun.Attempt::boss);
        } catch (IOException unavailable) {
            return Optional.empty();
        }
    }

    /**
     * Add an appearance whose selection rights and public key depend on current detail.
     * @param actors destination
     * @param previous earlier projection used only to preserve still valid appearance keys
     * @param identity exact internal actor identity
     * @param cell confirmed position
     * @param tier recognized detail
     * @param appearance public fields already limited to the released detail
     */
    private void addActor(Map<Object, Actor> actors, Projection previous, Object identity, Cell cell,
                          Tier tier, VisibleActor.Builder appearance) {
        Actor prior = previous == null ? null : previous.actors().get(identity);
        long key = prior != null && prior.tier() == tier && prior.wire().hasCorpseAnimal() == appearance.hasCorpseAnimal() ? ViewWire.actorKey(prior.wire()) : actorReference();
        var wire = appearance.setX(cell.x() + .5).setY(cell.y() + .5);
        if (tier == Tier.IDENTIFIED) {
            wire.setReference(key);
        } else {
            wire.setObservation(key);
            if (tier == Tier.OUTLINE) {
                wire.setForm("outline");
            }
        }
        actors.put(identity, new Actor(tier, wire.build()));
    }

    /**
     * Translate a configured habitat rule to a public animal silhouette.
     * @param behavior stable registered behavior address
     * @return public animal presentation, or empty for a humanoid
     */
    private static Optional<String> animal(String behavior) {
        return switch (behavior) {
            case "npc-behavior:prey" -> Optional.of("hare");
            case "npc-behavior:pack" -> Optional.of("wolf");
            case "npc-behavior:alpha" -> Optional.of("alpha");
            case "npc-behavior:dragon" -> Optional.of("dragon");
            default -> Optional.empty();
        };
    }

    /**
     * Check which species has the complete V1 hit and death clip set.
     * @param species public appearance key
     * @return whether the model has quadruped combat clips
     */
    private static boolean quadruped(String species) {
        return !"dragon".equals(species);
    }

    /**
     * Public cosmetic description for a confirmed account participant.
     * @param name approved display name
     * @param race catalogue appearance key
     * @param body catalogue body form
     */
    public record Appearance(String name, String race, String body) { }

    /** @return an opaque positive actor key reserved uniquely for this process */
    private long actorReference() {
        long next;
        do {
            next = handles.nextLong(1, Long.MAX_VALUE);
        } while (!issuedActors.add(next));
        return next;
    }

    /**
     * Preserve last seen fixed terrain independently from the area, inventory or live object state.
     * @param session current observer and latest private snapshot
     * @param visible currently and personally revealed fixed symbols
     * @return reloaded or newly saved knowledge
     * @throws IOException if memory cannot be restored or saved
     */
    private Exploration memory(Session session, Map<Integer, Integer> visible) throws IOException {
        var area = session.visit.location().areaId();
        String owner = session.visit.playerId();
        Exploration before = memory.get(session.visit);
        if (before == null) {
            try {
                before = persistence.load(Exploration.id(owner, area));
            } catch (NoSuchFileException missing) {
                before = new Exploration(owner, area, Map.of());
            }
            if (!before.belongsTo(owner, area)) {
                throw new IOException("Personal terrain snapshot belongs to another visit identity");
            }
            memory.put(session.visit, before);
        }
        if (before.cells().entrySet().containsAll(visible.entrySet())) {
            return before;
        }
        var symbols = new LinkedHashMap<>(before.cells());
        symbols.putAll(visible);
        var next = new Exploration(owner, area, symbols);
        var write = new ExplorationWrite();
        write.begin();
        persistence.save(next);
        write.end();
        if (write.shouldCommit()) {
            write.cells = next.cells().size();
            write.commit();
        }
        memory.put(session.visit, next);
        return next;
    }

    /**
     * Record private-view sizes locally when the operator explicitly enables the event.
     * @param projection confirmed recipient projection
     * @param exploredCells size of its persistent fixed terrain memory
     */
    private void recordSizes(Projection projection, int exploredCells) {
        var sample = new ViewSizes();
        if (sample.isEnabled()) {
            sample.exploredCells = exploredCells;
            sample.activeActorReferences = (int) projection.actors().values().stream()
                    .filter(actor -> actor.wire().getReference() != 0).count();
            sample.reservedActorReferences = issuedActors.size();
            sample.commit();
        }
    }

    /** Local diagnostic counts for a confirmed personal view. */
    @Name("de.jadventure.PersonalViewSizes")
    @Label("Personal view sizes")
    @Enabled(false)
    @StackTrace(false)
    private static final class ViewSizes extends Event {
        /** Fixed terrain cells stored for this observer. */
        int exploredCells;
        /** Actionable actor keys in this projection. */
        int activeActorReferences;
        /** Previously issued keys retained across all visits in this process. */
        int reservedActorReferences;
    }

    /** Local duration of one successful exploration persistence call. */
    @Name("de.jadventure.ExplorationWrite")
    @Label("Exploration snapshot write")
    @Enabled(false)
    @StackTrace(false)
    private static final class ExplorationWrite extends Event {
        /** Fixed terrain cells in the saved snapshot. */
        int cells;
    }

    /**
     * Delta-encode visible changes and explicit removals, or replace a missing/mismatched base.
     * @param current fresh filtered projection
     * @param known personal fixed terrain memory
     * @param requested requested base sequence
     * @param session previous projection and sequence counter
     * @return generated document for one frame
     */
    private Play encode(Projection current, Exploration known, long requested, Session session) {
        Projection previous = session.previous;
        boolean full = previous == null || requested != session.sequence || current.origin() != previous.origin();
        var result = Play.newBuilder().setSequence(session.sequence + 1).setBase(full ? 0 : session.sequence)
                .setTick(Math.max(0, current.step()));
        if (full || !current.visible().equals(previous.visible()) || !current.eye().equals(previous.eye())
                || !current.decorations().equals(previous.decorations())) {
            result.setTerrain(encodeTerrain(current, full ? null : previous, known));
        }
        for (var entry : current.actors().entrySet()) {
            Actor actor = entry.getValue();
            if (full || !actor.equals(previous.actors().get(entry.getKey()))) {
                result.addActors(timedActor(actor.wire(), current.step()));
            }
        }
        if (!full) {
            previous.actors().forEach((id, before) -> {
                Actor after = current.actors().get(id);
                if (after == null || ViewWire.actorKey(before.wire()) != ViewWire.actorKey(after.wire())) {
                    result.addRemoved("actor:" + ViewWire.actorKey(before.wire()));
                }
            });
        }
        for (var entry : current.items().entrySet()) {
            if (full || !entry.getValue().equals(previous.items().get(entry.getKey()))) {
                result.addItems(entry.getValue());
            }
        }
        if (!full) {
            previous.items().forEach((id, before) -> {
                if (!current.items().containsKey(id)) {
                    result.addRemoved("item:" + before.getId());
                }
            });
        }
        if (full || current.inventoryRevision() != previous.inventoryRevision()) {
            result.setInventoryChanged(true).setInventoryRevision(current.inventoryRevision()).addAllInventory(current.carried());
        }
        return result.setItemsChanged(full || !current.items().equals(previous.items())).build();
    }

    /**
     * Add elapsed time at transmission so a changing age alone never causes an actor delta.
     * @param actor stable appearance and clip identities
     * @param step current confirmed area step
     * @return the wire appearance with elapsed clip time for this step
     */
    private static VisibleActor timedActor(VisibleActor actor, long step) {
        if (!actor.hasAnimationStartStep() && !actor.hasGesture()) {
            return actor;
        }
        var wire = actor.toBuilder();
        if (actor.hasAnimationStartStep()) {
            wire.setElapsed(seconds(step - actor.getAnimationStartStep()));
        }
        if (actor.hasGesture()) {
            var gesture = actor.getGesture();
            wire.setGesture(gesture.toBuilder().setElapsed(seconds(step - gesture.getStartStep())));
        }
        return wire.build();
    }

    /**
     * Encode only released symbols, private recall and explicit visibility withdrawals.
     * @param current fresh authorized projection
     * @param previous comparison frame or null for a full window
     * @param known saved private terrain
     * @return sparse terrain content
     */
    private TerrainDelta encodeTerrain(Projection current, Projection previous, Exploration known) {
        var terrain = TerrainDelta.newBuilder().setOrigin(current.origin()).setViewport(current.origin())
                .setEyeX(current.eye().x() + .5).setEyeY(current.eye().y() + .5).setStrength(100)
                .addAllDecorations(current.decorations());
        Map<Integer, Integer> revealed = new LinkedHashMap<>();
        current.visible().forEach((coordinate, symbol) -> {
            if (previous == null || !symbol.equals(previous.visible().get(coordinate))) {
                revealed.put(index(coordinate, current.origin()), symbol);
            }
        });
        terrain.setOwn(ViewWire.symbols(revealed));
        if (previous == null) {
            terrain.setExtent(current.extent());
            Map<Integer, Integer> recalled = new LinkedHashMap<>();
            for (int row = 0; row < ViewWire.SIDE && ViewWire.y(current.origin()) + row <= ViewWire.y(current.extent()); row++) {
                for (int column = 0; column < ViewWire.SIDE
                        && ViewWire.x(current.origin()) + column <= ViewWire.x(current.extent()); column++) {
                    int coordinate = ViewWire.pair(ViewWire.x(current.origin()) + column, ViewWire.y(current.origin()) + row);
                    Integer symbol = known.cells().get(coordinate);
                    if (symbol != null && !current.visible().containsKey(coordinate)) {
                        recalled.put(row * ViewWire.SIDE + column, symbol);
                    }
                }
            }
            terrain.setRecalled(ViewWire.symbols(recalled));
        } else {
            var changed = new BitSet(ViewWire.CELLS);
            previous.visible().keySet().stream().filter(coordinate -> !current.visible().containsKey(coordinate))
                    .forEach(coordinate -> changed.set(index(coordinate, current.origin())));
            terrain.setHide(ByteString.copyFrom(changed.toByteArray()));
        }
        return terrain.build();
    }

    /**
     * Determine the currently released detail for an object on a direct ray.
     * @param sight observer's confirmed ray origin
     * @param cell observed actor position
     * @return appearance tier for the current distance
     */
    private Tier tier(TerrainSight sight, Cell cell) {
        long distance = sight.distanceSquared(cell);
        if (distance <= IDENTITY_RANGE * IDENTITY_RANGE) {
            return Tier.IDENTIFIED;
        }
        return distance * 10_000 <= (long) TerrainSight.RANGE * TerrainSight.RANGE * 75 * 75 ? Tier.APPEARANCE : Tier.OUTLINE;
    }

    /**
     * Choose the start of a bounded window without restricting the map's full extent.
     * @param eye confirmed coordinate
     * @param extent map dimension
     * @return window origin on that axis
     */
    private int windowStart(int eye, int extent) {
        return Math.max(0, Math.min(eye - ViewWire.SIDE / 2, extent - ViewWire.SIDE));
    }

    /**
     * Convert an absolute cell to the wire coordinate pair.
     * @param cell valid map cell
     * @return packed absolute coordinate
     */
    private int point(Cell cell) {
        return ViewWire.pair(cell.x(), cell.y());
    }

    /**
     * Locate a released absolute point in a fixed-size wire window.
     * @param point packed released coordinate
     * @param origin packed absolute window origin
     * @return row-major wire index
     */
    private int index(int point, int origin) {
        return (ViewWire.y(point) - ViewWire.y(origin)) * ViewWire.SIDE + ViewWire.x(point) - ViewWire.x(origin);
    }

    /**
     * Rank approach destination cells by closeness to the exact visitor.
     * @param from current visitor position
     * @param to candidate free neighbor
     * @return squared distance
     */
    private long distanceSquared(Cell from, Cell to) {
        long dx = (long) from.x() - to.x();
        long dy = (long) from.y() - to.y();
        return dx * dx + dy * dy;
    }

    /** Opaque admission-specific projection state kept by the authorized connection. */
    public static final class Session {
        /** Exact active visit proven again before each operation. */
        private final Visit visit;
        /** Function approving the public character name independently of its storage address. */
        private final BiFunction<Visit, String, Optional<Appearance>> displayNames;
        /** Previous issued frame state for sparse comparisons and target authorization. */
        private Projection previous;
        /** Last issued sequence in this visit. */
        private long sequence;

        /**
         * Start without any issued terrain or selection authority.
         * @param visit exact authorization
         * @param displayNames public actor naming authority
         */
        private Session(Visit visit, BiFunction<Visit, String, Optional<Appearance>> displayNames) {
            this.visit = visit;
            this.displayNames = displayNames;
        }

        /**
         * Match this scope against the account connection's current exact token.
         * @param current visit held by the connection
         * @return whether the observer was opened for that exact visit
         */
        public boolean belongsTo(Visit current) {
            return visit == current;
        }


    }

    /** Distinct levels of released actor detail. */
    private enum Tier {
        /** Position and silhouette only. */
        OUTLINE,
        /** Recognized category without identifying or targeting information. */
        APPEARANCE,
        /** Display name, visible gear categories and a selectable reference. */
        IDENTIFIED
    }

    /**
     * One projected actor's stable fields, before adding the current animation age to an emitted frame.
     * @param tier released detail
     * @param wire only visible presentation fields
     */
    private record Actor(Tier tier, VisibleActor wire) { }

    /**
     * One candidate floor piece.
     * @param cell ground position
     * @param piece identified loose item owned by the area
     */
    private record Ground(Cell cell, ItemPiece piece) { }

    /**
     * Authorized scene captured without retaining another player's mutable domain object.
     * @param eye confirmed receiving player's position
     * @param origin selected window origin
     * @param extent packed dimensions minus one
     * @param visible absolute fixed terrain symbols
     * @param decorations map artwork visible in this personal view
     * @param actors released actors by exact internal identity
     * @param items released loose pieces by internal identity
     * @param carried confirmed private carried IDs
     * @param inventoryRevision confirmed private possession revision
     * @param step last completed area simulation step, or minus one before initialization
     */
    private record Projection(Cell eye, int origin, int extent, Map<Integer, Integer> visible,
                              List<SceneDecoration> decorations, Map<Object, Actor> actors,
                              Map<UUID, VisibleItem> items, List<String> carried,
                              long inventoryRevision, long step) { }
}
