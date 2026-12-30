package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatActions;
import de.jadventure.business.world.combat.CombatActions.Effect;
import de.jadventure.business.world.combat.CombatActions.Profile;
import de.jadventure.business.world.combat.CombatActions.Weapon;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.player.Possessions.Ammunition;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.CombatEffects;
import de.jadventure.business.world.combat.CombatEffects.VisibleAura;
import de.jadventure.business.world.combat.CombatRatings;
import de.jadventure.business.world.combat.DamageResolution;
import de.jadventure.business.world.combat.DirectionTechniques;
import de.jadventure.business.world.combat.DirectionTechniques.School;
import de.jadventure.business.world.combat.EffectiveAttributes;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.player.Player;

import de.jadventure.business.world.npc.NpcBalance.Stats;
import de.jadventure.business.world.reward.NpcDefeat;
import jakarta.inject.Inject;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.npc.behavior.NpcFieldRule;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Run ordered combat and movement phases for the current load of an area.
 *
 * <p>A command targets an authorized visit and a local combat target. The service schedules releases and checks state
 * again when they become due. Changes to movement, membership or equipment can invalidate the original setup. Keep the
 * simulation step on the area's own clock.</p>
 *
 * <h2>Confirmed changes and observation</h2>
 *
 * <p>The area simulation advances confirmed movement, NPC responses and active combat effects. Projectile consumption
 * and durable rewards are delegated to {@link AmmunitionBooking} and {@link RewardService}. {@link PersonalViews}
 * projects visible phase and outcome data for an authorized visit. Practice is confirmed when a credited weapon
 * actually takes health from an ordinary placed NPC. Only one increase for each qualifying family can come from
 * a character's phase. The player retains its ranks and the original increasing order IDs in its snapshots.
 * Gameplay state held only in this simulation belongs to the exact area load. A field captures its center
 * at first release and each later pulse checks the live area around that same cell. Life drain enters the
 * simultaneous healing calculation only after this step has allocated actual hostile health loss.
 * {@link CombatEffects} owns persistent aura sources, refresh and pulse deadlines.</p>
 */
@Singleton
public final class CombatService {
    /** Duration of one logical simulation step, shared with the movement clock. */
    public static final long STEP_NANOS = 50_000_000L;
    /** Lifetime of a released visible dragon bite on the simulation clock. */
    static final int BITE_STEPS = 6;
    /** Lifetime of a released visible player swing on the simulation clock. */
    private static final int SWING_STEPS = 6;
    /** Maximum recently confirmed phase results retained for the owning character. */
    private static final int OUTCOME_LIMIT = 48;
    /** Personal combat tail after a lawful harmful release, measured in steps. */
    private static final long TAIL = 5;
    /** Real quiet time required before a disconnected character may leave combat. */
    private static final Duration LEAVE_QUIET = Duration.ofSeconds(10);
    /** One second on the common 50-millisecond phase clock. */
    private static final long SECOND = 20;
    /** Registered aura pulse interval and six inclusive pulse opportunities. */
    private static final int AURA_INTERVAL_MILLIS = 100;
    /** Registered six-pulse duration. */
    private static final int AURA_INTERVALS = 6;
    /** Maximum Manhattan reach of a field pulse from its fixed center. */
    private static final int FIELD_RADIUS = 2;
    /** Percentage of actual inflicted loss requested as drain healing, in basis points. */
    private static final int DRAIN_RATE = DamageResolution.BASIS / 2;
    /** Minimum 30 seconds between arrivals that grant NPC targeting immunity. */
    private static final long ARRIVAL_COOLDOWN = 600;
    /** Maximum missing steps a single travel order will catch up synchronously. */
    private static final long TRAVEL_CATCH_UP = 1_200;
    /** Damage of the exercise NPC's next-step counterattack. */
    private static final int COUNTER_DAMAGE = 10;
    /** Membership and movement authority, including combat's locking boundary. */
    private final PlayerVisits visits;
    /** Post-step settlement for the wired server, absent from the isolated combat test constructor. */
    private final RewardService rewards;
    /** Actual identified offences wait here for their original private commit. */
    private final FactionReports factionReports;
    /** Server roll source for balanced opponents, under the combat registry lock. */
    private final RandomGenerator rolls;
    /** Whether the runtime can publish gains on Player. Detached balance trials disable this. */
    private final boolean practiceEnabled;
    /** Projectile costs are durably booked before in-memory release publication. */
    private final AmmunitionBooking ammunition;
    /** Transient state owned by each currently loaded area, under the visit registry monitor. */
    private final Map<Area, Arena> arenas = new WeakHashMap<>();
    /** Transient replay ledger and personal tail, shared across areas during this server process. */
    private final Map<String, History> history = new HashMap<>();
    /** Highest step confirmed on the shared server clock, under the visit registry monitor. */
    private long worldStep = -1;

    /**
     * Connect combat to the same authority used for movement and equipment.
     * @param visits server's active visit service
     */
    public CombatService(PlayerVisits visits) {
        this(visits, null);
    }

    /**
     * Connect authoritative area simulation to the durable reward booking service.
     * @param visits server's active visit service
     * @param rewards reward booking after authoritative steps
     */
    public CombatService(PlayerVisits visits, RewardService rewards) {
        this(visits, rewards, (AmmunitionBooking) null);
    }

    /**
     * Wire the shared ordered weapon, area and reward authorities.
     * @param visits authoritative visits
     * @param rewards durable reward settlement
     * @param ammunition confirmed exact stack bookings
     */
    CombatService(PlayerVisits visits, RewardService rewards, AmmunitionBooking ammunition) {
        this(visits, rewards, ammunition, null, true, null);
    }

    /**
     * Wire live combat, including personally recognized faction offences.
     * @param visits authoritative visits
     * @param rewards durable reward settlement
     * @param ammunition confirmed exact stack bookings
     * @param factionReports authoritative local incident publisher
     */
    @Inject
    CombatService(PlayerVisits visits, RewardService rewards, AmmunitionBooking ammunition, FactionReports factionReports) {
        this(visits, rewards, ammunition, null, true, factionReports);
    }

    /**
     * Run ordinary combat with a private scripted or seeded roll source for isolated authoring.
     * @param visits current visit authority of the simulated world
     * @param rewards optional durable reward service within that world
     * @param rolls reproducible source for contested effects
     */
    public CombatService(PlayerVisits visits, RewardService rewards, RandomGenerator rolls) {
        this(visits, rewards, null, Objects.requireNonNull(rolls, "combat rolls"), true, null);
    }

    /**
     * Prepare an isolated authoring simulation without awarding live weapon practice.
     * @param visits detached visit authority
     * @param rewards optional detached reward service
     * @param rolls seeded rolls for the reproducible trial
     * @return isolated combat service for the supplied simulated world
     */
    public static CombatService forBalanceTrial(PlayerVisits visits, RewardService rewards, RandomGenerator rolls) {
        return new CombatService(visits, rewards, null, Objects.requireNonNull(rolls, "combat rolls"), false, null);
    }

    /**
     * Bind the core visit authority and optional booking services for one combat runtime.
     * @param visits exact visit authority for the simulated areas
     * @param rewards optional persistent reward booking
     * @param ammunition optional projectile booking service
     * @param rolls optional private source for contested effects
     * @param practiceEnabled whether to allow player weapon practice in this runtime
     * @param factionReports optional real persistence for recognized offences
     */
    private CombatService(PlayerVisits visits, RewardService rewards, AmmunitionBooking ammunition, RandomGenerator rolls,
                          boolean practiceEnabled, FactionReports factionReports) {
        this.rolls = rolls;
        this.factionReports = factionReports;
        this.practiceEnabled = practiceEnabled;
        this.visits = Objects.requireNonNull(visits, "player visits");
        this.rewards = rewards;
        this.ammunition = ammunition;
    }

    /**
     * Advance one area at a server-owned logical step. Movement is confirmed before release validation.
     * @param anchor current visit authorizing access to this load of the area
     * @param step current shared world-clock step, increasing by one for areas with surviving visits or pending work
     * @return the scheduled releases or cancellations decided by this call
     * @throws IllegalStateException if the visit is stale or if the step would repeat or skip live area history
     * @throws IllegalArgumentException if the time cannot be represented by the movement clock
     */
    public List<Release> advance(Visit anchor, long step) {
        Instant now = Instant.now();
        return visits.duringGameplayCombat(anchor, (area, members) -> simulate(anchor.location().areaId(), area, members, step,
                now, Map.of(), Map.of(), false).releases());
    }

    /**
     * Drive an authoritative loaded or restorable area, including simulation with no active players.
     * @param id canonical zone or instance address
     * @param step controlled simulation step
     * @param now wall time for fixed replacement, supplied by the server clock
     * @param groups authoritative group IDs keyed by canonical player address, with absent players treated as solo
     * @return immutable outcomes ready for processing outside the visit and area monitors
     * @throws IOException if the area or a template cannot be resolved, ammunition verification is pending,
     *                     or a confirmed step's rewards remain pending after a failed booking
     * @throws IllegalStateException if the live clock cannot advance as requested or the area unloads
     * @throws IllegalArgumentException if the supplied time is outside the supported range
     */
    public SimulationStep advance(AreaId id, long step, Instant now, Map<String, String> groups) throws IOException {
        RewardService.requireTime(now);
        Map<String, String> groupSnapshot = Map.copyOf(groups);
        PlayerVisits.SimulationArea prepared = visits.prepareSimulation(id);
        var result = simulatePrepared(prepared, step, now, groupSnapshot);
        if (rewards != null) {
            var retired = rewards.startPrivateAttempt(prepared, result.contributions(), now,
                    visit -> encounterRecoveryCells(visit, prepared.area(), groupSnapshot));
            discardEncounterTargets(prepared.area(), retired);
            rewards.settlePending(prepared, now);
        }
        return result;
    }

    /**
     * Advance the area's exact current load from the authenticated scheduler with confirmed group inputs.
     * @param anchor authorized current visitor of that load
     * @param step ordered common 50-millisecond step
     * @param now wall time at which this step is due
     * @param groups confirmed group snapshot from before acquiring the area locks
     * @return committed in-memory phase and effective results
     * @throws IOException if preparation, exact ammunition verification or post-step reward settlement fails
     */
    public SimulationStep advance(Visit anchor, long step, Instant now, Map<String, String> groups) throws IOException {
        RewardService.requireTime(now);
        var groupSnapshot = Map.copyOf(groups);
        var prepared = visits.prepareSimulation(anchor);
        var result = simulatePrepared(prepared, step, now, groupSnapshot);
        if (rewards != null) {
            var retired = rewards.startPrivateAttempt(prepared, result.contributions(), now,
                    visit -> encounterRecoveryCells(visit, prepared.area(), groupSnapshot));
            discardEncounterTargets(prepared.area(), retired);
            rewards.settlePending(prepared, now);
        }
        return result;
    }

    /**
     * Discard only phases and threat belonging to targets of a confirmed boss reset.
     * @param area exact loaded instance after publishing the reset
     * @param retired old boss and summon identities, including bodies returned to their original home
     */
    void discardEncounterTargets(Area area, Set<UUID> retired) {
        if (retired.isEmpty()) {
            return;
        }
        synchronized (area) {
            var arena = arenas.get(area);
            if (arena == null) {
                return;
            }
            arena.pending.values().removeIf(phase -> discardEncounterPhase(arena, phase, retired));
            arena.followups.values().removeIf(phase -> discardEncounterPhase(arena, phase, retired));
            arena.counters = arena.counters.stream().filter(counter -> !retired.contains(counter.npc().id())).toList();
            retired.forEach(id -> {
                arena.threat.remove(new NpcTarget(id));
                arena.rewards.remove(id);
                arena.bites.remove(id);
            });
            arena.npcEncounters.discard(retired);
        }
    }

    /**
     * End and record an unfinished action only when its explicit target belonged to the old encounter.
     * @param arena current area clock
     * @param phase outstanding attack or repeated pulse
     * @param retired exact identities changed by the reset
     * @return whether the active map should drop this phase
     */
    private boolean discardEncounterPhase(Arena arena, Pending phase, Set<UUID> retired) {
        if (phase.order().target() instanceof NpcTarget target && retired.contains(target.id())) {
            remember(new Release(phase.source(), phase.order(), arena.step, Decision.CANCELLED));
            return true;
        }
        return false;
    }

    /**
     * Resolve usable recovery cells for the exact defeated character on this encounter load.
     * @param visit current authorized character whose eligible recovery can keep the fight active
     * @param area exact instance already held by the encounter updater
     * @param groups latest group input for this phase, or null to use the completed local phase
     * @return currently valid recovery positions, with recall at the corpse and ordinary revival at the checked start
     */
    List<Cell> encounterRecoveryCells(Visit visit, Area area, Map<String, String> groups) {
        var arena = arenas.get(area);
        var members = visits.encounterVisitors(visit.location().areaId(), area);
        var available = new ArrayList<Cell>(2);
        if (activeRecall(visit, arena, area, members, groups) != null) {
            available.add(visit.location().cell());
        }
        var ledger = history.get(visit.playerId());
        if (ledger != null && revivalOpen(visit, arena, ledger.offer) && visits.revivalStartFree(visit, area)) {
            available.add(area.map().start());
        }
        return List.copyOf(available);
    }

    /**
     * Bind account admission to the first world step at which it may take part.
     * @param anchor exact newly admitted visit
     * @param step current server step when the visit was admitted
     */
    public void admitAt(Visit anchor, long step) {
        visits.duringCombat(anchor, (area, members) -> {
            anchor.firstCombatStep(step);
            return null;
        });
    }

    /**
     * Read the last ordered step in the exact currently loaded area, even before its first advancement.
     * @param anchor current exact admitted visit
     * @return the last completed step, or minus one before initialization
     */
    public long completedStep(Visit anchor) {
        return visits.duringCombat(anchor, (area, members) -> {
            Arena arena = arenas.get(area);
            return arena == null ? -1 : arena.step;
        });
    }

    /**
     * Read transient animation facts from the same authoritative area as the personal view.
     * @param anchor exact currently admitted observer
     * @return the confirmed area step and active release presentations, keyed by their source only
     */
    ScenePhase scenePhase(Visit anchor) {
        return visits.duringCombat(anchor, (area, members) -> {
            Arena arena = arenas.get(area);
            return arena == null ? new ScenePhase(-1, Map.of(), Map.of())
                    : new ScenePhase(arena.step, Map.copyOf(arena.bites), Map.copyOf(arena.gestures));
        });
    }

    /**
     * Runtime facts used to time a scene confirmed at one area step.
     * @param step last completed step in this area, or minus one before initialization
     * @param bites start of each active confirmed dragon release by source actor ID
     * @param gestures active confirmed player releases by exact source visit token
     */
    record ScenePhase(long step, Map<UUID, Long> bites, Map<UUID, Gesture> gestures) { }

    /**
     * One confirmed player release marked for rendering separately from gait.
     * @param action attack or block, without order or target data
     * @param start simulation step at which that action released
     * @param duration presentation time in simulation steps
     */
    record Gesture(CombatActionId action, long start, int duration) { }

    /**
     * Choose the next ordered phase for a continuing area, or the current phase when the area was idle.
     * @param anchor exact currently admitted visitor
     * @param current latest global scheduling phase
     * @return the first phase to try, or a later step when this area is current already
     */
    public long nextStep(Visit anchor, long current) {
        return visits.duringCombat(anchor, (area, members) -> {
            Arena arena = arenas.get(area);
            if (arena == null || arena.step < 0) {
                return current;
            }
            if (arena.awaitingShots != null) {
                return arena.awaitingShots.step();
            }
            if (arena.step >= current) {
                return arena.step + 1;
            }
            return continuing(arena, members).isEmpty() ? current : arena.step + 1;
        });
    }

    /**
     * Inspect the actor's current combat resources and its own earlier release decisions.
     * @param visit current authorized character
     * @param order optional exact own order ID, or null for recent results
     * @return immutable personal combat state
     */
    public PersonalCombat personal(Visit visit, UUID order) {
        return personal(visit, order, null);
    }

    /**
     * Inspect the exact visit and optionally sample the owner's confirmed display values in the same combat read.
     * @param visit current authorized character
     * @param order optional exact own order ID, or null for recent results
     * @param now wall time of a display read, or null for internal receipt inspection
     * @return immutable personal combat state
     */
    public PersonalCombat personal(Visit visit, UUID order, Instant now) {
        return personal(visit, order, now, null);
    }

    /**
     * Inspect the exact visit and any recall bound to the current account group.
     * @param visit current authorized character
     * @param order optional exact private order, or null for recent results
     * @param now wall time for effects and ratings, if requested
     * @param groups latest account membership, or null to use the completed local phase
     * @return immutable personal state for this authorized visit
     */
    public PersonalCombat personal(Visit visit, UUID order, Instant now, Map<String, String> groups) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = arenas.get(area);
            Player player = visit.player();
            var vitals = player.combatVitals();
            var owned = player.ownership().possessions();
            History state = history.get(visit.playerId());
            if (state == null && !vitals.alive()) {
                state = history(visit);
            }
            if (state != null && arena != null && !vitals.alive() && state.offer == null) {
                state.offer = new RevivalOffer(UUID.randomUUID(), state.lockedUntil);
            }
            var ratings = now == null ? Map.<String, Integer>of() : CombatRatings.rate(player.career(), owned.equipped(), visits.equipmentProfile()).values();
            var effects = now == null ? List.<VisibleAura>of() : equippedEffects(visit).sourcesFor(visit.playerId(), now);
            Recall recall = activeRecall(visit, arena, area, members, groups);
            RevivalOffer offer = recall == null ? state == null ? null : state.offer : recall.offer();
            return new PersonalCombat(arena == null ? -1 : arena.step, vitals,
                    state != null && worldStep < state.lockedUntil, offer,
                    state == null || order == null ? null : state.receipts.get(order),
                    order != null && owned.receipt(order)
                            .filter(receipt -> receipt.order().action() == PossessionReceipt.Action.FIRE_AMMUNITION).isPresent(),
                    state == null ? List.of() : state.outcomes.stream()
                            .filter(outcome -> order == null || outcome.order().id().equals(order)).toList(), effects, ratings,
                    pendingActions(visit, arena), recall != null
                            || revivalOpen(visit, arena, offer) && visits.revivalStartFree(visit, area),
                    order != null && player.weaponPractice().contains(order),
                    now == null ? Map.of() : player.weaponPractice().ranks(),
                    now == null || !vitals.alive() ? List.of() : abilities(player));
        });
    }

    /**
     * Read only auras whose original personal equipment source still exists and is usable.
     * @param actor affected actor in its current area
     * @return current timeline after filtering withdrawn equipment
     */
    private static CombatEffects equippedEffects(Visit actor) {
        var player = actor.player();
        var effects = player.combatEffects();
        if (!effects.equipmentBound()) {
            return effects;
        }
        var equipped = player.ownership().possessions().equipped().stream()
                .filter(piece -> piece.wear() == null || piece.wear().remaining() > 0)
                .map(piece -> piece.pieceId()).collect(Collectors.toUnmodifiableSet());
        return effects.retainEquipped(equipped);
    }

    /**
     * Read only phases currently held by this exact live visit.
     * @param visit authenticated source
     * @param arena current area clock, or null until the area starts
     * @return own active action followed by a waiting replacement, when present
     */
    private static List<PendingAction> pendingActions(Visit visit, Arena arena) {
        if (arena == null) {
            return List.of();
        }
        var actions = new ArrayList<PendingAction>(2);
        Pending active = arena.pending.get(visit.token());
        Pending waiting = arena.followups.get(visit.token());
        if (active != null) {
            actions.add(new PendingAction(active.order().id(), active.order().action(), active.due(), false));
        }
        if (waiting != null) {
            actions.add(new PendingAction(waiting.order().id(), waiting.order().action(), waiting.due(), true));
        }
        return List.copyOf(actions);
    }

    /**
     * Read ordinary attack guidance for NPCs already personally identified in this exact area's view.
     * The preview neither admits an order nor supplies a private actor identity to the client.
     * @param visit current authorized source
     * @param candidates already filtered NPCs of this exact area
     * @return geometry and current target eligibility keyed by internal NPC identity
     */
    Map<UUID, AttackHint> attackHints(Visit visit, List<Npc> candidates) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = arenas.get(area);
            Profile rule = profile(visit, CombatActionId.ATTACK).orElse(null);
            boolean alive = visit.player().combatVitals().alive();
            Cell origin = visit.location().cell();
            Map<UUID, AttackHint> hints = new LinkedHashMap<>();
            for (Npc npc : candidates) {
                UUID id = npc.npcId();
                Cell destination = npc.placement().orElseThrow().position();
                boolean protectedPath = !area.map().allowsHarm(origin, destination);
                Decision decision = !alive ? Decision.DEAD : rule == null ? Decision.EQUIPMENT
                        : !hostileTarget(npc, rule) || arena != null && arena.npcEncounters.excludes(id, visit) ? Decision.TARGET
                        : spatialReach(area, origin, destination, rule.range());
                if (decision == Decision.ACCEPTED && protectedPath) {
                    decision = Decision.PROTECTED;
                }
                Integer range = rule == null ? null : rule.range();
                hints.put(id, new AttackHint(decision, range, protectedPath));
            }
            return Map.copyOf(hints);
        });
    }

    /**
     * Verify the target's role for a hostile combat profile.
     * @param npc already resolved target, or null when it is unavailable
     * @param profile authoritative attack or provocation profile
     * @return whether that role can receive the action
     */
    private static boolean hostileTarget(Npc npc, Profile profile) {
        return npc != null && npc.vulnerable()
                && (profile.effect() != Effect.PROVOKE || NpcEncounters.rule(npc).isPresent());
    }

    /**
     * Check the shared effect geometry before settlement protection.
     * @param area current area held by the simulation or observer
     * @param from acting character's cell
     * @param to target cell
     * @param range maximum allowed Manhattan distance
     * @return geometric decision in validation order
     */
    private static Decision spatialReach(Area area, Cell from, Cell to, int range) {
        long distance = Math.abs((long) to.x() - from.x()) + Math.abs((long) to.y() - from.y());
        if (distance > range) {
            return Decision.RANGE;
        }
        var terrain = area.map().terrain();
        long height = Math.abs((long) terrain.elevation(to) - terrain.elevation(from));
        if (height > Math.max(1, range / 2)) {
            return Decision.HEIGHT;
        }
        return area.clearCombatLine(from, to) ? Decision.ACCEPTED : Decision.BLOCKED;
    }

    /**
     * Process one in-memory area step after resolving any required templates.
     * @param id canonical area address
     * @param area exact managed area
     * @param members all currently admitted visits of this load
     * @param step logical step supplied by the caller
     * @param now server wall time for replacement
     * @param groups detached group authority inputs
     * @param templates already resolved NPC templates by placement
     * @param driveWorld whether to drive timed replacement and actor motion even without a current player
     * @return immutable resolved outcomes
     */
    private SimulationStep simulate(AreaId id, Area area, List<Visit> members, long step, Instant now,
                                    Map<String, String> groups, Map<String, NpcTemplate> templates, boolean driveWorld) {
        Arena arena = arenas.get(area);
        if (arena != null && arena.awaitingShots != null) {
            throw new IllegalStateException("The ordered scheduler must recover the projectile booking");
        }
        var turn = begin(area, members, step, now);
        return finish(turn, id, members, now, groups, templates, driveWorld, turn.arena.bossPlacement);
    }

    /**
     * Prepare ordered movement and exact releases, book eligible projectile costs and resolve the shared phase.
     * The area stays stable throughout, with the registry used only by the two in-memory sections.
     * @param prepared exact area handle and detached templates
     * @param step ordered logical phase
     * @param now wall time associated with the phase
     * @param groups confirmed membership detached before entering the area
     * @return the shared authoritative simulation result
     * @throws IOException if the exact projectile booking cannot yet be verified
     */
    private SimulationStep simulatePrepared(PlayerVisits.SimulationArea prepared, long step, Instant now, Map<String, String> groups)
            throws IOException {
        for (;;) {
            var shooters = visits.duringSimulation(prepared, (area, members) -> projectileSources(area, members, step));
            var completed = lockShooters(shooters, 0, () -> bookAndFinish(prepared, step, now, groups, shooters));
            if (completed != null) {
                return completed;
            }
        }
    }

    /**
     * Capture potentially failable exact shooters in the same canonical visit order as trade.
     * @param area current exact area, under the registry monitor
     * @param members all active visits
     * @param step ordered due step
     * @return detached immutable list of exact visits that need to stay stable through the write
     */
    private List<Visit> projectileSources(Area area, List<Visit> members, long step) {
        Arena arena = arenas.get(area);
        if (arena == null) {
            return List.of();
        }
        return members.stream().filter(member -> {
            if (arena.awaitingShots != null) {
                return arena.awaitingShots.shots().containsKey(member.token());
            }
            Pending phase = arena.pending.get(member.token());
            return phase != null && phase.round() != null && phase.due() <= step;
        }).sorted(Comparator.comparing(Visit::playerId)).toList();
    }

    /**
     * Acquire only due shooter visits and then the area, without extending unrelated departure locks.
     * @param shooters canonically ordered exact visits
     * @param index next visit to acquire
     * @param work protected step work
     * @return step result or null if shooter membership changed before the protected section
     * @throws IOException if the ordered step cannot be verified
     */
    private static SimulationStep lockShooters(List<Visit> shooters, int index, PreparedStep work) throws IOException {
        if (index == shooters.size()) {
            return work.run();
        }
        synchronized (shooters.get(index)) {
            return lockShooters(shooters, index + 1, work);
        }
    }

    /** Work protected by the due shooter locks. */
    @FunctionalInterface
    private interface PreparedStep {
        /** @return completed step, or null when the shooter roster changed */
        SimulationStep run() throws IOException;
    }

    /**
     * Commit staged costs with shooter and area locks while leaving the registry free during storage.
     * @param prepared exact area handle
     * @param step due phase
     * @param now wall time associated with the phase
     * @param groups detached current membership
     * @param shooters visits locked in canonical order by this call
     * @return step result or null to retry after an admission or newly accepted exact projectile
     * @throws IOException if the area's original phase or exact booking is still pending
     */
    private SimulationStep bookAndFinish(PlayerVisits.SimulationArea prepared, long step, Instant now, Map<String, String> groups,
                                         List<Visit> shooters) throws IOException {
        synchronized (prepared.area()) {
            var waiting = visits.duringSimulation(prepared, (area, members) -> {
                Arena arena = arenas.get(area);
                return arena == null ? null : arena.awaitingShots;
            });
            if (waiting != null && waiting.step() != step) {
                throw new IOException("An earlier projectile booking still needs verification");
            }
            if (shooters.isEmpty() && waiting == null) {
                return visits.duringSimulation(prepared, (area, members) ->
                        projectileSources(area, members, step).isEmpty()
                                ? finish(begin(area, members, step, now), prepared.id(), members, now, groups,
                                        prepared.templates(), true, prepared.bossPlacement())
                                : null);
            }
            var phase = visits.duringSimulation(prepared, (area, members) -> {
                if (!shooters.equals(projectileSources(area, members, step))) {
                    return null;
                }
                if (waiting != null) {
                    return waiting;
                }
                var turn = begin(area, members, step, now);
                turn.prepareShots(now);
                return new ShotPhase(step, now, groups, Set.copyOf(turn.field.tokens.keySet()), Map.copyOf(turn.shots));
            });
            if (phase == null) {
                return null;
            }
            var charges = phase.shots().values().stream().map(Shot::charge).filter(Objects::nonNull).toList();
            boolean booked = false;
            if (!charges.isEmpty() && ammunition != null) {
                visits.duringSimulation(prepared, (area, members) -> {
                    arenas.get(area).awaitingShots = phase;
                    shooters.forEach(shooter -> shooter.ammunitionPending(true));
                    return null;
                });
                booked = waiting == null ? ammunition.confirm(charges) : ammunition.readBack(charges);
            }
            boolean confirmed = booked;
            return visits.duringSimulation(prepared, (area, members) -> {
                var present = members.stream().filter(member -> phase.participants().contains(member.token())).toList();
                var current = new Turn(arenas.get(area), area, present, phase.step(), phase.now());
                phase.shots().forEach((token, shot) -> current.shots.put(token, confirmed || shot.charge() == null
                        ? shot : new Shot(Decision.AMMUNITION_BOOKING, null)));
                var result = finish(current, prepared.id(), members, phase.now(), phase.groups(), prepared.templates(),
                        true, prepared.bossPlacement());
                current.arena.awaitingShots = null;
                shooters.forEach(shooter -> shooter.ammunitionPending(false));
                return result;
            });
        }
    }

    /**
     * Confirm the eligible movement phase before any release is validated.
     * @param area current exact area
     * @param members all active visits
     * @param step ordered simulation step
     * @param now authoritative wall time
     * @return captured pre-release battlefield
     */
    private Turn begin(Area area, List<Visit> members, long step, Instant now) {
        Objects.requireNonNull(now, "server wall time");
        if (step < 0 || step > Long.MAX_VALUE / STEP_NANOS || now.isAfter(Instant.MAX.minusSeconds(86_400))) {
            throw new IllegalArgumentException("Simulation time outside the supported range");
        }
        Arena arena = arenas.computeIfAbsent(area, ignored -> new Arena());
        List<Visit> participants = combatMembersAt(arena, members.stream()
                .filter(member -> member.firstCombatStep() <= step).toList(), step);
        for (Visit member : participants) {
            visits.advance(member, step * STEP_NANOS);
        }
        return new Turn(arena, area, participants, step, now);
    }

    /**
     * Publish one release phase, keeping NPC effects, healing and harmful effects on the same living-state view.
     * @param turn prepared phase in the exact current area
     * @param id canonical address for resulting events
     * @param occupants all current physical occupants
     * @param now phase wall time
     * @param groups confirmed group snapshot
     * @param templates detached respawn templates
     * @param driveWorld whether to also run managed area lifecycle
     * @param bossPlacement configured boss placement excluded from ordinary practice, as are its owned summons
     * @return immutable step result
     */
    private SimulationStep finish(Turn turn, AreaId id, List<Visit> occupants, Instant now, Map<String, String> groups,
                                  Map<String, NpcTemplate> templates, boolean driveWorld, Optional<String> bossPlacement) {
        turn.arena.bossPlacement = bossPlacement;
        SimulationStep result = turn.resolve(id, occupants, now, groups, templates, driveWorld);
        if (factionReports != null) {
            factionReports.publish();
        }
        worldStep = Math.max(worldStep, turn.step);
        return result;
    }

    /**
     * Resolve due movement and combat in source-step order before travel eligibility is decided.
     * @param source current source visit
     * @param step current server step, at least the last world step
     * @param now authoritative wall clock
     * @param groups confirmed membership snapshot taken before acquiring area locks
     * @throws IllegalStateException if the time is stale or the simulation scheduler must catch up first
     * @throws IllegalArgumentException if the clock is outside supported bounds
     */
    void beforeTravel(Visit source, long step, Instant now, Map<String, String> groups) {
        RewardService.requireTime(now);
        visits.duringCombat(source, (area, members) -> {
            if (step < 0 || step > Long.MAX_VALUE / STEP_NANOS) {
                throw new IllegalArgumentException("Invalid travel step");
            }
            Arena arena = arenas.get(area);
            if (arena != null && arena.awaitingShots != null) {
                throw new IllegalStateException("Travel requires verification of the original projectile booking");
            }
            if (step < worldStep) {
                throw new IllegalStateException("Travel requires an up-to-date combat clock");
            }
            if (arena == null || arena.step < 0) {
                visits.advance(source, step * STEP_NANOS);
            } else if (arena.step < step) {
                boolean projectileDue = arena.pending.values().stream().anyMatch(phase -> phase.round() != null && phase.due() <= step);
                if (projectileDue) {
                    throw new IllegalStateException("Travel requires the ordered scheduler to book due projectiles");
                }
                Set<UUID> boundTargets = arena.pending.values().stream().map(Pending::targetToken)
                        .filter(Objects::nonNull).collect(Collectors.toSet());
                boolean continuing = members.stream().anyMatch(visit -> arena.members.contains(visit.token())
                        || arena.pending.containsKey(visit.token()) || boundTargets.contains(visit.token()));
                long first = continuing ? arena.step + 1 : step;
                if (step - first >= TRAVEL_CATCH_UP) {
                    throw new IllegalStateException("Travel requires the simulation scheduler to catch up");
                }
                for (long due = first; due <= step; due++) {
                    simulate(source.location().areaId(), area, members, due, now, groups, Map.of(), false);
                }
            }
            return null;
        });
    }

    /**
     * Release source-only authority after a durable voluntary departure under the registry monitor.
     * A caller may also end any unsettled reward participation at this point.
     * @param source exact source area
     * @param departing old current visit
     */
    void departForTravel(Area source, Visit departing) {
        Arena arena = arenas.get(source);
        if (arena == null) {
            return;
        }
        forfeitRewards(source, departing);
        forgetVisit(arena, departing);
    }

    /**
     * Drop exact visit controls and threat without changing confirmed reward evidence.
     * @param arena current area combat state
     * @param departing old current visit
     */
    private void forgetVisit(Arena arena, Visit departing) {
        UUID token = departing.token();
        arena.pending.entrySet().removeIf(item -> item.getKey().equals(token) || token.equals(item.getValue().targetToken()));
        discardFollowup(arena, token, Decision.INTERRUPTED);
        arena.blocks.remove(token);
        arena.directions.depart(token);
        arena.combos.remove(token);
        arena.gestures.remove(token);
        arena.threat.values().forEach(threat -> threat.remove(token));
        arena.counters = arena.counters.stream().filter(counter -> !counter.target().equals(token)).toList();
        arena.npcEncounters.depart(departing);
    }

    /**
     * End this exact player's existing participation while the authorized departure still holds the registry lock.
     * @param source matching source area
     * @param departing old current visit
     */
    private void forfeitRewards(Area source, Visit departing) {
        Arena arena = arenas.get(source);
        UUID token = departing.token();
        arena.rewards.forEach((npc, eligibility) -> {
            boolean involved = arena.threat.getOrDefault(new NpcTarget(npc), Map.of()).containsKey(token)
                    || arena.npcEncounters.threat(npc, token) > 0;
            eligibility.forfeit(departing.playerId(), involved);
        });
    }

    /**
     * Confirm source victories after due effects have released the registry monitor but before travel is booked.
     * @param source exact prepared source load
     * @param now authoritative wall time
     * @throws IOException if a pending confirmation cannot be saved
     */
    void settleJourneySource(PlayerVisits.SimulationArea source, Instant now) throws IOException {
        if (rewards != null) {
            RewardService.requireTime(now);
            rewards.settlePending(source, now);
        }
    }

    /**
     * Grant ordinary NPC arrival rest independently of group membership.
     * @param arrival newly committed exact visit under the registry monitor
     * @param step current authoritative step
     */
    void markArrival(Visit arrival, long step) {
        History ledger = history(arrival);
        if (step >= ledger.nextArrival) {
            arrival.grantArrival(step);
            ledger.nextArrival = step + ARRIVAL_COOLDOWN;
        }
    }

    /**
     * Accept the first view confirmation for this exact arrival while its view budget is open.
     * @param arrival current exact visit
     * @param step current server step
     * @throws IllegalStateException if the visit is no longer active
     */
    void confirmArrivalView(Visit arrival, long step) {
        visits.duringCombat(arrival, (area, members) -> {
            arrival.confirmArrivalView(Math.max(step, worldStep));
            return null;
        });
    }

    /**
     * Validate and remember an order exactly once per player and server process.
     * @param source current visit authorizing the action
     * @param order immutable action key, target and retry identity
     * @return original acceptance or rejection including the first due step when accepted
     * @throws IllegalStateException if the visit is stale or the area has not advanced to the current world step
     * @throws IllegalArgumentException if the identity was previously used for another order
     */
    public Receipt submit(Visit source, Order order) {
        return submit(source, order, null);
    }

    /**
     * Confirm admission using the exact current account group even between combat phases.
     * @param source current acting visit
     * @param order original combat request
     * @param groups latest account membership, or null to use the completed local phase
     * @return the existing replay or a checked new admission decision
     * @throws IllegalStateException if the actor or clock is unavailable
     * @throws IllegalArgumentException if the order ID already has different inputs
     */
    public Receipt submit(Visit source, Order order, Map<String, String> groups) {
        Objects.requireNonNull(order, "combat order");
        return visits.duringGameplayCombat(source, (area, members) -> {
            History ledger = history(source);
            Receipt recorded = ledger.receipts.get(order.id());
            if (recorded != null) {
                if (!recorded.order().equals(order)) {
                    throw new IllegalArgumentException("Combat order ID already used: " + order.id());
                }
                return recorded;
            }
            if (source.player().weaponPractice().contains(order.id())) {
                return new Receipt(order, Decision.RELEASE_RECORDED, -1);
            }
            var previouslyBooked = source.player().ownership().possessions().receipt(order.id());
            if (previouslyBooked.isPresent()) {
                Decision decision = previouslyBooked.orElseThrow().order().action() == PossessionReceipt.Action.FIRE_AMMUNITION
                        ? Decision.RELEASE_RECORDED : Decision.ORDER_CONFLICT;
                return new Receipt(order, decision, -1);
            }
            Arena arena = startedArena(area);
            if (arena.awaitingShots != null || arena.step != worldStep) {
                throw new IllegalStateException("Combat area has not advanced to world step " + worldStep);
            }
            Receipt receipt = schedule(source, order, new Battlefield(area, members), arena,
                    groups == null ? arena.groups : groups);
            ledger.receipts.put(order.id(), receipt);
            return receipt;
        });
    }

    /**
     * Cancel the exact pending order of the current visit before a first release or later pulse.
     * @param source current visit holding the pending action
     * @param orderId exact order UUID to cancel
     * @return whether that visit canceled this order, including a retry of the same cancellation
     * @throws IllegalStateException if the visit is stale or the current area clock has not started
     */
    public boolean cancel(Visit source, UUID orderId) {
        Objects.requireNonNull(orderId, "combat order ID");
        return visits.duringCombat(source, (area, members) -> {
            Arena arena = startedArena(area);
            History ledger = history(source);
            if (source.token().equals(ledger.cancellations.get(orderId))) {
                return true;
            }
            if (source.ammunitionPending()) {
                return false;
            }
            Pending pending = arena.pending.get(source.token());
            Pending followup = arena.followups.get(source.token());
            if (pending != null && pending.order().id().equals(orderId)) {
                arena.pending.remove(source.token());
                discardFollowup(arena, source.token(), Decision.INTERRUPTED);
            } else if (followup != null && followup.order().id().equals(orderId)) {
                pending = arena.followups.remove(source.token());
            } else {
                return false;
            }
            ledger.cancellations.put(orderId, source.token());
            remember(new Release(source.playerId(), pending.order(), arena.step, Decision.CANCELLED));
            return true;
        });
    }

    /**
     * Check the personal combat tail on the common server clock.
     * @param visit current actor
     * @return whether the lock is still active, excluding its deadline step
     * @throws IllegalStateException if the visit is stale
     */
    public boolean inCombat(Visit visit) {
        return visits.duringCombat(visit, (area, members) -> {
            History ledger = history.get(visit.playerId());
            return ledger != null && ledger.lockedUntil > 0 && worldStep < ledger.lockedUntil;
        });
    }

    /**
     * Permit training only for an active living character with neither an action phase nor a personal combat tail.
     * @param visit current authorized character
     * @return whether training or class selection is currently available
     * @throws IllegalStateException if the authorization is stale
     */
    boolean trainingAvailable(Visit visit) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = arenas.get(area);
            History ledger = history.get(visit.playerId());
            return visit.player().combatVitals().alive()
                    && (ledger == null || worldStep >= ledger.lockedUntil)
                    && (arena == null || !arena.pending.containsKey(visit.token()));
        });
    }

    /**
     * Withdraw movement and pending outgoing combat controls from a former transport owner.
     * @param visit current world binding retained until final cleanup
     * @throws IllegalStateException if the exact visit is stale
     */
    public void stopControls(Visit visit) {
        visits.duringCombat(visit, (area, members) -> {
            visits.stop(visit);
            Arena arena = arenas.get(area);
            if (arena != null) {
                if (visit.ammunitionPending()) {
                    discardFollowup(arena, visit.token(), Decision.INTERRUPTED);
                } else {
                    arena.pending.remove(visit.token());
                }
                arena.blocks.remove(visit.token());
                arena.removeBlockGesture(visit.token());
            }
            return null;
        });
    }

    /**
     * Save and release only this exact inactive visit once its confirmed combat window is quiet.
     * @param visit exact formerly authorized world visit
     * @param now server wall clock used for confirmed combat outcomes
     * @param persistence normal player snapshot writer
     * @return whether the save and release are complete
     * @throws IOException if the final snapshot cannot be confirmed
     * @throws IllegalStateException if the visit is no longer active
     */
    public boolean finishLeaving(Visit visit, Instant now, Persistence persistence) throws IOException {
        return finishLeaving(visit, now, persistence::saveDeparture);
    }

    /**
     * Check the quiet period, commit the caller's final save and then release exactly this visit.
     * @param visit exact formerly authorized visit
     * @param now combat wall clock
     * @param commit final snapshot writer called under the active visit lock
     * @return whether the save and release are complete
     * @throws IOException if the final snapshot cannot be confirmed
     */
    public boolean finishLeaving(Visit visit, Instant now, DepartureCommit commit) throws IOException {
        if (visit.ammunitionPending()) {
            return false;
        }
        return visits.duringVisit(visit, (player, area, location) -> {
            boolean quiet = visits.duringCombat(visit, (current, members) -> {
                History ledger = history.get(visit.playerId());
                return ledger == null || ledger.lastCombat == null || !now.isBefore(ledger.lastCombat.plus(LEAVE_QUIET));
            });
            if (!quiet) {
                return false;
            }
            commit.save(player);
            visits.duringCombat(visit, (current, members) -> {
                Arena arena = arenas.get(current);
                if (arena != null) {
                    forgetVisit(arena, visit);
                }
                visits.leave(visit);
                return null;
            });
            return true;
        });
    }

    /** Writes the final snapshot under the current visit lock. */
    @FunctionalInterface
    public interface DepartureCommit {
        /**
         * Commit the exact departing character and any coupled state.
         * @param player the still-bound character
         * @throws IOException if the write cannot be confirmed
         */
        void save(Player player) throws IOException;
    }

    /**
     * Export anonymous simulation correction counts for a wizard-authorized live area.
     * @param visit exact currently authorized visit verified by the wizard adapter
     * @return CSV for the current and previous simulation hour
     * @throws IllegalStateException if the exact visit is stale
     */
    String corrections(Visit visit) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = arenas.get(area);
            return arena == null ? NpcMovementCorrections.HEADER + "\n" : arena.npcEncounters.corrections(arena.step);
        });
    }

    /**
     * Read recorded threat against a living NPC in the active area.
     * @param visit current player whose threat is queried
     * @param target NPC identity in this area
     * @return accumulated threat against that opponent, zero when there is no active record
     * @throws IllegalStateException if the visit is stale or the area clock has not started
     */
    public long threat(Visit visit, NpcTarget target) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = startedArena(area);
            return Math.max(arena.npcEncounters.threat(target.id(), visit.token()),
                    arena.threat.getOrDefault(target, Map.of()).getOrDefault(visit.token(), 0L));
        });
    }

    /**
     * Read a registered NPC's currently selected opponent, when still admitted in the same area.
     * @param observer current area visit
     * @param target exact NPC identity
     * @return canonical opponent address or empty when no current membership matches
     * @throws IllegalStateException if the observer is stale or no simulation has run in this area
     */
    public Optional<String> opponent(Visit observer, NpcTarget target) {
        return visits.duringCombat(observer, (area, members) -> startedArena(area).npcEncounters.opponent(target.id())
                .flatMap(token -> members.stream().filter(member -> member.token().equals(token)).findFirst())
                .map(Visit::playerId));
    }

    /**
     * Return the exact outstanding offer for one dead player, including after loading a dead snapshot.
     * @param visit current dead or living actor
     * @return outstanding revival offer, empty when alive
     * @throws IllegalStateException if the visit is stale or the area clock has not started
     */
    public Optional<RevivalOffer> revivalOffer(Visit visit) {
        return visits.duringCombat(visit, (area, members) -> {
            Arena arena = startedArena(area);
            if (visit.player().combatVitals().alive()) {
                return Optional.empty();
            }
            Recall recall = activeRecall(visit, arena, area, members, null);
            if (recall != null) {
                return Optional.of(recall.offer());
            }
            History ledger = history(visit);
            if (ledger.offer == null) {
                ledger.offer = new RevivalOffer(UUID.randomUUID(), ledger.lockedUntil);
            }
            return Optional.of(ledger.offer);
        });
    }

    /**
     * Consume an exact offer after the tail and return to the checked start in the same area.
     * @param visit current actor
     * @param offer exact identity presented for revival
     * @return whether the player returned alive and completed the offer; a blocked start leaves it available
     * @throws IllegalStateException if the visit is stale or the area clock has not started
     */
    public boolean revive(Visit visit, UUID offer) {
        return revive(visit, offer, null);
    }

    /**
     * Consume an authorized exact offer using the latest account group membership.
     * @param visit current dying character's exact visit
     * @param offer previously presented exact offer
     * @param groups latest account membership, or null to use the completed local phase
     * @return whether the offer still applies and was consumed once
     * @throws IllegalStateException if the visit or clock is unavailable
     */
    public boolean revive(Visit visit, UUID offer, Map<String, String> groups) {
        Objects.requireNonNull(offer, "revival offer");
        return visits.duringGameplayCombat(visit, (area, members) -> {
            Arena arena = startedArena(area);
            History ledger = history(visit);
            Recall recall = activeRecall(visit, arena, area, members, groups);
            if (recall != null && recall.offer().id().equals(offer)) {
                visits.reviveHere(visit);
                arena.directions.recalls.remove(visit.token());
                ledger.offer = null;
                return true;
            }
            if (!revivalOpen(visit, arena, ledger.offer) || !ledger.offer.id().equals(offer)
                    || !visits.returnToStart(visit, area)) {
                return false;
            }
            ledger.offer = null;
            return true;
        });
    }

    /**
     * Check the same current death, combat clock and tail conditions for state display and revival.
     * @param visit source of the current defeated figure
     * @param arena exact combat area clock, or null before it starts
     * @param offer previously issued exact revival offer
     * @return whether the offer has reached its eligible step on a current area clock
     */
    private boolean revivalOpen(Visit visit, Arena arena, RevivalOffer offer) {
        return arena != null && arena.awaitingShots == null && arena.step == worldStep && offer != null
                && !visit.player().combatVitals().alive() && worldStep >= offer.earliestStep();
    }

    /**
     * Revalidate a combat recall before presentation or use. The normal start offer stays independent.
     * @param visit exact defeated beneficiary
     * @param arena current area clock, if started
     * @param area current area and collision state
     * @param members all exact current visits
     * @param groups latest account memberships, or null for the completed local phase
     * @return the short recall authorized by its original living caster, or null
     */
    private Recall activeRecall(Visit visit, Arena arena, Area area, List<Visit> members, Map<String, String> groups) {
        if (arena == null || arena.step != worldStep || arena.awaitingShots != null
                || visit.player().combatVitals().alive() || !visits.revivalCellFree(visit, area, visit.location().cell())) {
            return null;
        }
        Recall offer = arena.directions.recalls.get(visit.token());
        if (offer == null || worldStep >= offer.until()) {
            return null;
        }
        var current = groups == null ? arena.groups : groups;
        return members.stream().filter(source -> source.token().equals(offer.source()) && source.player().combatVitals().alive())
                .filter(source -> CombatActions.trainedFor(CombatActionId.COMBAT_RECALL, source.player().career()))
                .filter(source -> sameGroup(current, source, visit)
                        && area.clearCombatLine(source.location().cell(), visit.location().cell())
                        && distance(source.location().cell(), visit.location().cell()) <= 8)
                .findFirst().isPresent() ? offer : null;
    }

    /**
     * Recompute the observer-specific concealment for an exact currently present actor.
     * @param observer current observer
     * @param target exact original visit of the actor
     * @return whether the observer may include the target in its ordinary terrain projection
     */
    boolean observable(Visit observer, Visit target) {
        return observer == target || visits.duringCombat(observer, (area, members) -> {
            Arena arena = arenas.get(area);
            return arena == null || arena.directions.concealed.getOrDefault(target.token(), 0L) <= arena.step
                    || !CombatActions.trainedFor(CombatActionId.STEALTH, target.player().career())
                    || distance(observer.location().cell(), target.location().cell()) <= 2;
        });
    }

    /**
     * Measure the cell distance used for short support and perception links.
     * @param from origin
     * @param to destination
     * @return Manhattan distance in cells
     */
    private static long distance(Cell from, Cell to) {
        return Math.abs((long) from.x() - to.x()) + Math.abs((long) from.y() - to.y());
    }

    /**
     * Advance an idle area at the current world step, or catch up a continuing area one step at a time.
     * Newly admitted participants join at the current world step and do not enter historical steps.
     * @param arena current area clock and preceding tokens
     * @param members visits of this load of the area now
     * @param step supplied world step
     * @return participants eligible for this step
     * @throws IllegalStateException if the step would repeat or skip live history, or backdate an idle arena
     */
    private List<Visit> combatMembersAt(Arena arena, List<Visit> members, long step) {
        if (step <= arena.step) {
            throw new IllegalStateException("Combat step was already passed: " + step);
        }
        List<Visit> continuing = continuing(arena, members);
        if (continuing.isEmpty() && step < worldStep) {
            throw new IllegalStateException("Idle combat area must resume at world step " + worldStep);
        }
        if (arena.step >= 0 && !continuing.isEmpty() && step != arena.step + 1) {
            throw new IllegalStateException("Expected combat step " + (arena.step + 1));
        }
        if (step < worldStep) {
            Set<Visit> known = Set.copyOf(continuing);
            return members.stream().filter(visit -> known.contains(visit)
                    || visit.firstCombatStep() >= 0 && visit.firstCombatStep() <= step).toList();
        }
        return members;
    }

    /**
     * Identify exact authority that carried live work across two consecutive area phases.
     * @param arena current area runtime
     * @param members all currently admitted visits
     * @return continuing actors and still authorized bound targets
     */
    private static List<Visit> continuing(Arena arena, List<Visit> members) {
        Set<UUID> boundTargets = arena.pending.values().stream().map(Pending::targetToken)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        return members.stream().filter(visit -> arena.members.contains(visit.token())
                || arena.pending.containsKey(visit.token()) || boundTargets.contains(visit.token())).toList();
    }

    /**
     * Validate and bind the current actor, equipment and exact target reach for a new order.
     * @param source current visit
     * @param order requested action
     * @param field view restricted to the active area
     * @param arena current timing and action slot state
     * @param groups latest confirmed group memberships
     * @return acceptance or reason for rejection without a resource change
     */
    private Receipt schedule(Visit source, Order order, Battlefield field, Arena arena, Map<String, String> groups) {
        if (!source.player().combatVitals().alive()) {
            return new Receipt(order, Decision.DEAD, -1);
        }
        Pending previous = arena.pending.get(source.token());
        boolean follow = order.followup() && order.action() == CombatActionId.ATTACK;
        if (order.followup() && !follow) {
            return new Receipt(order, Decision.BUSY, -1);
        }
        if (previous != null && (!follow || previous.order().action() != CombatActionId.ATTACK)) {
            return new Receipt(order, Decision.BUSY, -1);
        }
        long recovery = history(source).weaponReady;
        if (!CombatActions.trainedFor(order.action(), source.player().career())) {
            return new Receipt(order, Decision.TRAINING, -1);
        }
        var profile = profile(source, order.action());
        if (profile.isEmpty()) {
            return new Receipt(order, Decision.EQUIPMENT, -1);
        }
        Profile rule = profile.orElseThrow();
        if (!bindingCurrent(source.player(), order, rule)) {
            return new Receipt(order, Decision.ABILITY_CHANGED, -1);
        }
        History trained = history(source);
        if (arena.step < Math.max(trained.abilityReady.getOrDefault(order.action(), 0L),
                DirectionTechniques.school(order.action()).map(school -> trained.schoolReady.getOrDefault(school, 0L)).orElse(0L))) {
            return new Receipt(order, Decision.COOLDOWN, -1);
        }
        if (order.target() instanceof NpcTarget npc && arena.npcEncounters.excludes(npc.id(), source)) {
            return new Receipt(order, Decision.TARGET, -1);
        }
        Decision decision = field.validate(source, order.target(), rule);
        if (decision != Decision.ACCEPTED) {
            return new Receipt(order, decision, -1);
        }
        if (!directionTarget(arena, source, field.player(order.target()), order, rule, arena.step, groups)) {
            return new Receipt(order, Decision.TARGET, -1);
        }
        CombatVitals resources = source.player().combatVitals();
        if (resources.energy() < rule.cost() || resources.health() <= healthCost(source, rule)) {
            return new Receipt(order, Decision.RESOURCE, -1);
        }
        Weapon weapon = order.action() == CombatActionId.ATTACK || rule.effect() == Effect.DOUBLE_STRIKE ? weapon(source) : null;
        Ammunition round = null;
        if (weapon != null && !weapon.ammunition().isEmpty()) {
            round = source.player().ownership().possessions()
                    .ammunition(weapon.ammunition(), reserved(source, arena.wall)).orElse(null);
            if (round == null) {
                return new Receipt(order, Decision.AMMUNITION, -1);
            }
        }
        if (rule.effect() != Effect.BLOCK && rule.effect() != Effect.STANCE) {
            source.breakArrival();
        }
        long start = arena.step;
        if (previous != null) {
            start = previous.due() + previous.weapon().recovery();
        } else if (follow) {
            start = Math.max(start, recovery);
        }
        long due = start + rule.windup();
        if (weapon != null) {
            due = Math.max(due, recovery);
        }
        Visit target = field.player(order.target());
        UUID targetToken = target == null ? null : target.token();
        UUID offHand = weapon == null ? null : CombatActions.offHand(source.player().ownership().possessions().hands()).orElse(null);
        var pending = new Pending(source.playerId(), order, rule, targetToken, source.movementVersion(), due, rule.pulses(), weapon,
                round, offHand, null);
        if (previous == null) {
            arena.pending.put(source.token(), pending);
        } else {
            discardFollowup(arena, source.token(), Decision.REPLACED);
            arena.followups.put(source.token(), pending);
        }
        return new Receipt(order, Decision.ACCEPTED, due);
    }

    /**
     * Verify prerequisites that belong to the current exact group or opponent.
     * @param arena current area and its confirmed group membership
     * @param source original caster
     * @param target original matching player visit, when the action targets one
     * @param order exact original action and target
     * @param profile resolved rule
     * @param step current simulation step
     * @param groups authoritative group memberships for this decision
     * @return whether the directional prerequisite still authorizes the release
     */
    private boolean directionTarget(Arena arena, Visit source, Visit target, Order order, Profile profile, long step,
                                    Map<String, String> groups) {
        return switch (profile.effect()) {
            case INTERCEPT, RECALL, SACRIFICE -> target != source && sameGroup(groups, source, target);
            case GROUP_HEAL, WARD -> target == source || sameGroup(groups, source, target);
            default -> order.action() != CombatActionId.COMBO_FINISH || step < history(source).lockedUntil
                    && arena.combos.containsKey(source.token()) && order.target().equals(arena.combos.get(source.token()).target());
        };
    }

    /**
     * Compare two exact current participants under the same authoritative group snapshot.
     * @param groups current confirmed memberships
     * @param source original participant
     * @param other original other participant
     * @return whether both belong to the same explicit group
     */
    private static boolean sameGroup(Map<String, String> groups, Visit source, Visit other) {
        String group = groups.get(source.playerId());
        return other != null && group != null && group.equals(groups.get(other.playerId()));
    }

    /**
     * Calculate an exact nonlethal expense from the original caster's current maximum life.
     * @param source paying character
     * @param profile current rule
     * @return health charged in addition to energy
     */
    private static int healthCost(Visit source, Profile profile) {
        return profile.effect() == Effect.SACRIFICE
                ? (int) Math.ceilDiv(15L * source.player().combatVitals().healthLimit(), 100L) : profile.healthCost();
    }

    /** @param actor currently admitted player
     * @return registered category of a confirmed attack weapon
     */
    private static Weapon weapon(Visit actor) {
        return CombatActions.weapon(actor.player().ownership().possessions().hands().get(Hand.MAIN)).orElseThrow();
    }

    /**
     * Read exact currently reserved trade pieces for source selection and for release validation.
     * @param source current shooter
     * @param now trusted wall time of this phase
     * @return unavailable exact source pieces
     */
    private Set<UUID> reserved(Visit source, Instant now) {
        var trade = visits.tradeHold(source, now);
        return trade == null ? Set.of() : trade.items();
    }

    /**
     * Complete a waiting follow-up once without spending resources.
     * @param arena exact area load
     * @param token original source visit
     * @param decision final interruption or replacement
     */
    private void discardFollowup(Arena arena, UUID token, Decision decision) {
        Pending removed = arena.followups.remove(token);
        if (removed != null) {
            remember(new Release(removed.source(), removed.order(), arena.step, decision));
        }
    }

    /**
     * Read the profile strictly from possession service's confirmed state.
     * @param actor currently admitted player
     * @param action typed action reference
     * @return current equipment-dependent rule, if available
     */
    private Optional<Profile> profile(Visit actor, CombatActionId action) {
        return CombatActions.resolve(action, actor.player().ownership().possessions().hands(), actor.player().career());
    }

    /**
     * Project abilities backed by either the currently confirmed weapon or permanent class.
     * @param player owning character of a current visit
     * @return ordinary weapon action followed by the primary class technique when available
     */
    private static List<Ability> abilities(Player player) {
        var hands = player.ownership().possessions().hands();
        return DirectionTechniques.available(player.career()).stream()
                .flatMap(action -> CombatActions.resolve(action, hands, player.career()).stream()
                .flatMap(rule -> ability(player, action, rule).stream())).toList();
    }

    /**
     * Read the exact current primary ability source at an already resolved rule.
     * @param player character whose rank and source authorized the technique
     * @param action registered rule under evaluation
     * @param profile current confirmed equipment or class-dependent profile
     * @return exact private binding, or empty for a rule outside the shortcut catalogue
     */
    private static Optional<Ability> ability(Player player, CombatActionId action, Profile profile) {
        if (action == CombatActionId.ATTACK) {
            var hands = player.ownership().possessions().hands();
            String secondary = CombatActions.offHand(hands).map(UUID::toString).orElse("");
            return CombatActions.weapon(hands.get(Hand.MAIN)).map(weapon -> new Ability(action, weapon.name(),
                    equipmentKey(profile), secondary, player.weaponPractice().rank(weapon), false));
        }
        String secondary = profile.effect() == Effect.DOUBLE_STRIKE
                ? CombatActions.offHand(player.ownership().possessions().hands()).map(UUID::toString).orElse("") : "";
        return player.career().filter(career -> career.profession().technique() == action || DirectionTechniques.active(career).contains(action))
                .map(career -> new Ability(action, career.profession().name() + "/" + career.active(), equipmentKey(profile),
                        secondary, DirectionTechniques.rank(career, action), profile.effect().selfOnly()
                                || profile.effect() == Effect.HEAL || profile.effect() == Effect.AURA || profile.effect() == Effect.WARD));
    }

    /**
     * Encode the stable original piece without requiring an item for empty-hand or pure class actions.
     * @param profile current confirmed rule
     * @return exact equipment UUID or an empty key
     */
    private static String equipmentKey(Profile profile) {
        return profile.equipment() == null ? "" : profile.equipment().toString();
    }

    /**
     * Revalidate a rendered shortcut using the authoritative rule and source under the combat monitor.
     * @param player owner of the shortcut
     * @param order exact original request
     * @param profile current lawful rule
     * @return whether the request is unbound or the exact ranked binding still exists
     */
    private static boolean bindingCurrent(Player player, Order order, Profile profile) {
        return order.binding() == null || ability(player, order.action(), profile).filter(order.binding()::equals).isPresent();
    }

    /**
     * Find the state of a running area.
     * @param area current area handle
     * @return clock and transient state for this area
     * @throws IllegalStateException if the area has not advanced before
     */
    private Arena startedArena(Area area) {
        Arena arena = arenas.get(area);
        if (arena == null || arena.step < 0) {
            throw new IllegalStateException("Combat clock has not started in the current area");
        }
        return arena;
    }

    /**
     * Find or create the personal state for a canonical player identity.
     * @param visit current actor
     * @return personal replay and timing state
     */
    private History history(Visit visit) {
        return history.computeIfAbsent(visit.playerId(), ignored -> new History());
    }

    /**
     * Retain a confirmed result for the actor that issued the order.
     * @param outcome one evaluated action phase
     */
    private void remember(Release outcome) {
        History ledger = history.get(outcome.source());
        if (ledger != null) {
            if (ledger.outcomes.size() >= OUTCOME_LIMIT) {
                ledger.outcomes.removeFirst();
            }
            ledger.outcomes.addLast(outcome);
        }
    }

    /**
     * Clamp one health state after aggregating damage and healing from the whole step.
     * @param initial health before the step
     * @param healing sum of healing in the step
     * @param damage sum of damage in the step
     * @param maximum health limit
     * @return final health bounded by zero and the maximum
     */
    private static int healthAfter(int initial, long healing, long damage, int maximum) {
        return (int) Math.clamp(initial + healing - damage, 0, maximum);
    }

    /** An explicit target whose role is checked against the selected server rule. */
    public sealed interface Target permits NpcTarget, PlayerTarget {
    }

    /**
     * Address of a placed NPC, resolved only inside the actor's current area.
     * @param id stable NPC identity
     */
    public record NpcTarget(UUID id) implements Target {
        /** Require an actual NPC identity. */
        public NpcTarget {
            Objects.requireNonNull(id, "NPC ID");
        }
    }

    /**
     * Address of an allied player, resolved only among current members of the area.
     * @param id canonical player ID as returned by the visit
     */
    public record PlayerTarget(String id, UUID visit) implements Target {
        /** Require an actual player identity. */
        public PlayerTarget {
            Objects.requireNonNull(id, "player ID");
        }

        /**
         * Reference the current same-area character in a domain exercise.
         * @param id canonical player address
         */
        public PlayerTarget(String id) {
            this(id, null);
        }
    }

    /**
     * Immutable payload submitted by the trusted server caller.
     * @param id request UUID reused for retries
     * @param action registered action key
     * @param target exact typed target
     * @param followup whether to queue one replaceable follow-up weapon attack
     * @param observation original private wire alias, zero on a server-authorized action without an alias
     * @param binding exact ranked shortcut source for a bound action, or null for ordinary orders
     */
    public record Order(UUID id, CombatActionId action, Target target, boolean followup, long observation, Ability binding) {
        /** Reject missing request fields before validation. */
        public Order {
            Objects.requireNonNull(id, "order ID");
            Objects.requireNonNull(action, "action ID");
            Objects.requireNonNull(target, "target");
        }

        /**
         * Construct an immediate command.
         * @param id request UUID
         * @param action registered action
         * @param target exact target
         */
        public Order(UUID id, CombatActionId action, Target target) {
            this(id, action, target, false, 0, null);
        }

        /**
         * Construct a server-authorized action without an external observation alias.
         * @param id request UUID
         * @param action registered action
         * @param target exact target
         * @param followup whether to queue one replaceable next attack
         */
        public Order(UUID id, CombatActionId action, Target target, boolean followup) {
            this(id, action, target, followup, 0, null);
        }

        /**
         * Construct the established unbound action using a current private target alias.
         * @param id request UUID
         * @param action registered action
         * @param target exact target
         * @param followup whether to queue one replaceable next attack
         * @param observation private target alias or zero
         */
        public Order(UUID id, CombatActionId action, Target target, boolean followup, long observation) {
            this(id, action, target, followup, observation, null);
        }
    }

    /**
     * Owner-only source and available rank for one private shortcut.
     *
     * <p>The shortcut preserves the entire value. Equal rank from another item or specialization
     * does not authorize an old shortcut. The number describes the confirmed available rule,
     * while normal action admission still checks the exact target, cost and timing.</p>
     * @param action registered primary rule
     * @param source weapon family or permanent profession and active direction
     * @param equipment exact required piece ID or empty
     * @param offHand exact participating off-hand piece ID or empty
     * @param rankTenths confirmed weapon practice or active class rule rank in tenths
     * @param selfAllowed whether the primary action can use the caster as its target
     */
    public record Ability(CombatActionId action, String source, String equipment, String offHand,
                          int rankTenths, boolean selfAllowed) { }

    /**
     * Original response to an order, stable even when the action has released or canceled.
     * @param order original request
     * @param decision original acceptance or rejection
     * @param dueStep first intended release or -1 on rejection
     */
    public record Receipt(Order order, Decision decision, long dueStep) {
    }

    /**
     * Outcome of a scheduled release or channel pulse in the current step.
     * @param source canonical acting player
     * @param order associated original order
     * @param step decided simulation step
     * @param result ACCEPTED for a released effect, otherwise the release failure
     * @param damage actual lost health credited to this release
     * @param healing effective healing credited to this release
     * @param weapon confirmed weapon category or empty for a non-weapon action
     * @param ammunition units consumed by this release
     * @param weaponUses exact weapon categories that did effective damage
     */
    public record Release(String source, Order order, long step, Decision result,
                          int damage, int healing, String weapon, int ammunition, List<String> weaponUses) {
        /** Store only an immutable private release result. */
        public Release {
            weaponUses = List.copyOf(weaponUses);
        }
        /**
         * Record a phase decision without delivered effects.
         * @param source canonical acting player
         * @param order associated original order
         * @param step decided simulation step
         * @param result observed phase result
         */
        public Release(String source, Order order, long step, Decision result) {
            this(source, order, step, result, 0, 0, "", 0, List.of());
        }
    }

    /**
     * Private account projection independent of the current personal view key.
     * @param step latest exact area step
     * @param resources current health and technique pool
     * @param locked current personal combat lock
     * @param revival exact currently offered revival or null
     * @param receipt original acceptance of the queried own order, or null
     * @param ammunitionBooked whether the exact order already durably consumed a round
     * @param outcomes recent private results
     * @param effects currently effective owner-only display rows
     * @param ratings confirmed effective combat attribute ratings
     * @param pending own phases retained by this exact visit, without target identities
     * @param revivalReady current exact offer can return at the checked start
     * @param practiceBooked whether the queried order earned a persisted skill increase
     * @param practice confirmed private ranks by ordinary family
     * @param abilities currently available private ranked bindings
     */
    public record PersonalCombat(long step, CombatVitals resources, boolean locked, RevivalOffer revival,
                                 Receipt receipt, boolean ammunitionBooked, List<Release> outcomes,
                                 List<VisibleAura> effects, Map<String, Integer> ratings,
                                 List<PendingAction> pending, boolean revivalReady, boolean practiceBooked,
                                 Map<String, Integer> practice, List<Ability> abilities) { }

    /**
     * Current source-owned phase without a target identity.
     * @param order exact original private action UUID
     * @param technique registered action being prepared
     * @param dueStep next eligible release step
     * @param followup whether the action waits behind another phase
     */
    public record PendingAction(UUID order, CombatActionId technique, long dueStep, boolean followup) { }

    /**
     * Ordinary attack guidance for one already identified NPC.
     * @param decision live equipment and target geometry outcome
     * @param range current attack range in cardinal cells, or null if no equipment profile applies
     * @param protectedPath whether the map protects any cell of this harmful segment
     */
    record AttackHint(Decision decision, Integer range, boolean protectedPath) { }

    /**
     * Immutable area effects of a completed authoritative simulation step.
     * @param areaId canonical area address of every effect in this step
     * @param step exact logical step
     * @param releases player-facing release decisions
     * @param contributions actual applied damage or effective healing associated with one NPC encounter
     * @param defeated NPCs which changed from living to defeated during the step
     * @param usage original staged resource expenditure and defense amounts by canonical character
     */
    public record SimulationStep(AreaId areaId, long step, List<Release> releases,
                                 List<NpcContribution> contributions, List<NpcSubject> defeated, Map<String, StepUsage> usage) {
        /** Capture immutable decision data for consumption outside simulation locks. */
        public SimulationStep {
            releases = List.copyOf(releases);
            contributions = List.copyOf(contributions);
            defeated = List.copyOf(defeated);
            usage = Map.copyOf(usage);
        }
    }

    /**
     * Absolute expenditures from an exact completed phase, before passive recovery or healing.
     * @param resource class resource units charged
     * @param life life spent directly as a technique expense
     * @param protection damage stopped by an active block, stance or finite ward
     */
    public record StepUsage(int resource, int life, long protection) { }

    /**
     * Stable NPC facts at the moment of combat accounting.
     * @param id exact UUID of the original actor
     * @param templateId persisted template address
     * @param level level chosen when that actor was created
     */
    public record NpcSubject(UUID id, String templateId, int level) {
        /**
         * Capture a placed actor independently of later movement and respawn.
         * @param npc actor being accounted
         */
        private NpcSubject(Npc npc) {
            this(npc.npcId(), npc.templateId(), npc.level());
        }
    }

    /**
     * Effective contribution attributed to a canonical player of the resolved visit.
     * @param npc exact NPC subject
     * @param playerId canonical character address
     * @param kind damage or healing contribution
     * @param amount actual health lost or restored, or one confirmed provocation
     */
    public record NpcContribution(NpcSubject npc, String playerId, ContributionKind kind, int amount) {
    }

    /** Kind of effective contribution captured by the phase accountant. */
    public enum ContributionKind {
        /** Actual health lost, with overkill excluded. */
        DAMAGE,
        /** Effective healing share of an associated encounter. */
        HEALING,
        /** Actual ward units consumed by a confirmed attack against a current participant. */
        PROTECTION,
        /** The NPC actually accepted a temporary forced-target binding. */
        PROVOCATION;

        /** @return whether the contribution supports a participant without a hostile action */
        public boolean support() {
            return this == HEALING || this == PROTECTION;
        }
    }

    /**
     * Unique offer for one death, retaining the personal tail deadline.
     * @param id exact offer identity
     * @param earliestStep first eligible step on the shared simulation clock
     */
    public record RevivalOffer(UUID id, long earliestStep) {
    }

    /** Outcome of validating an order or one scheduled release. */
    public enum Decision {
        /** The requested phase can proceed. */
        ACCEPTED,
        /** The source can no longer act. */
        DEAD,
        /** An earlier accepted order still owns the actor's action slot. */
        BUSY,
        /** A new follow-up replaced this waiting command before payment. */
        REPLACED,
        /** The confirmed class does not authorize the selected technique. */
        TRAINING,
        /** The required confirmed weapon or shield is missing or changed. */
        EQUIPMENT,
        /** The source or available rank captured by this shortcut changed before use. */
        ABILITY_CHANGED,
        /** The requested target is absent, inactive, dead, or ineligible for this rule. */
        TARGET,
        /** The hostile or allied reach is too short. */
        RANGE,
        /** The targets' confirmed elevation difference exceeds the effect's reach. */
        HEIGHT,
        /** The line crosses raised or blocked terrain or a closed gate. */
        BLOCKED,
        /** A harmful segment touches or enters settlement protection. */
        PROTECTED,
        /** Not enough energy for the current phase. */
        RESOURCE,
        /** This ability remains inside its personal post-release cooldown. */
        COOLDOWN,
        /** Maximum simultaneous authorized aura sources already apply to this exact actor. */
        EFFECT_LIMIT,
        /** The originally selected lawful stack or quiver is unavailable. */
        AMMUNITION,
        /** The batch was proven uncommitted, so the projectile did not release. */
        AMMUNITION_BOOKING,
        /** Durable projectile cost for this order was already confirmed in an earlier runtime. */
        RELEASE_RECORDED,
        /** The identifier already names a different confirmed possession change. */
        ORDER_CONFLICT,
        /** The bound visit changed or a channeler moved. */
        INTERRUPTED,
        /** The exact order was canceled by its confirmed earlier visit. */
        CANCELLED
    }

    /**
     * Due release inputs retained after an ambiguous store response.
     * @param step original ordered phase
     * @param now original phase timestamp
     * @param groups original confirmed group snapshot
     * @param participants exact tokens present before the phase
     * @param shots exact versioned charges and already decided rejections
     */
    private record ShotPhase(long step, Instant now, Map<String, String> groups, Set<UUID> participants, Map<UUID, Shot> shots) { }

    /**
     * Orders and effects for one load of an area. Entries contain identities rather than area or visit objects.
     */
    private static final class Arena {
        /** Last completed step, or -1 before initialization. */
        private long step = -1;
        /** Most recent prepared boss exclusion, also used during local travel catch-up. */
        private Optional<String> bossPlacement = Optional.empty();
        /** Wall time associated with the last completed phase. */
        private Instant wall = Instant.EPOCH;
        /** Detached due phase retained until the exact ammunition write can be verified. */
        private ShotPhase awaitingShots;
        /** Membership tokens at the last completed step, used to detect a continuing area. */
        private Set<UUID> members = Set.of();
        /** Latest order per active visit token, in acceptance order. */
        private final Map<UUID, Pending> pending = new LinkedHashMap<>();
        /** One waiting replacement action for each exact active source visit. */
        private final Map<UUID, Pending> followups = new HashMap<>();
        /** Active blocks keyed by visit token, with exclusive end steps. */
        private final Map<UUID, Block> blocks = new HashMap<>();
        /** Confirmed current group memberships, renewed before releasing actions in each step. */
        private Map<String, String> groups = Map.of();
        /** Exact opponents contacted by each duelist during their current combat tail. */
        private final Map<UUID, Combo> combos = new HashMap<>();
        /** Current wards, interception links, concealment and recall for this exact area load. */
        private final DirectionEffects directions = new DirectionEffects();
        /** Threat from each exact visit against each active opponent. */
        private final Map<NpcTarget, Map<UUID, Long>> threat = new HashMap<>();
        /** Eligible circles and effective credits for currently active encounters. */
        private final Map<UUID, RewardEligibility> rewards = new HashMap<>();
        /** Counterattacks selected from the previous step in attack order. */
        private List<Counter> counters = List.of();
        /** Visible releases from already confirmed dragon counterattacks. */
        private final Map<UUID, Long> bites = new HashMap<>();
        /** Visible releases from confirmed swings and blocks of exact current visits. */
        private final Map<UUID, Gesture> gestures = new HashMap<>();
        /** Registered field worlds, threats and transient hunting deadlines for this area load only. */
        private final NpcEncounters npcEncounters = new NpcEncounters();

        /**
         * Withdraw the bound block presentation without touching any later released attack.
         * @param token original exact visit token
         */
        private void removeBlockGesture(UUID token) {
            var gesture = gestures.get(token);
            if (gesture != null && gesture.action() == CombatActionId.BLOCK) {
                gestures.remove(token);
            }
        }
    }

    /** Transient personal state retained across visits. */
    private static final class History {
        /** Original order decisions for replay in this server process. */
        private final Map<UUID, Receipt> receipts = new HashMap<>();
        /** Bounded private result stream, preserved when the same character re-enters. */
        private final ArrayDeque<Release> outcomes = new ArrayDeque<>();
        /** Completed cancellations keyed by order UUID and bound to the exact visit token. */
        private final Map<UUID, UUID> cancellations = new HashMap<>();
        /** Exclusive step of the personal combat tail. */
        private long lockedUntil;
        /** Wall time of the latest confirmed effect extending this character's combat tail. */
        private Instant lastCombat;
        /** First inclusive personal weapon start after the previous earned release. */
        private long weaponReady;
        /** Earliest step for each released technique with its own cooldown. */
        private final Map<CombatActionId, Long> abilityReady = new EnumMap<>(CombatActionId.class);
        /** Independent cooldown cutoffs for the three mage schools. */
        private final Map<School, Long> schoolReady = new EnumMap<>(School.class);
        /** Earliest step this player can receive arrival rest again. */
        private long nextArrival;
        /** Current offer if one has been issued for this death. */
        private RevivalOffer offer;
    }

    /** Independent transient effects keyed by exact membership tokens of this loaded area. */
    private static final class DirectionEffects {
        /** Maximum one current protective budget per recipient. */
        private final Map<UUID, Support> wards = new HashMap<>();
        /** Maximum one original guard redirect per recipient, consumed before any ward. */
        private final Map<UUID, Support> intercepts = new HashMap<>();
        /** Exclusive step of the stance belonging to an original exact shield. */
        private final Map<UUID, Block> stances = new HashMap<>();
        /** Exclusive step of each currently concealed visit. */
        private final Map<UUID, Long> concealed = new HashMap<>();
        /** Active ranger targets for individual authorized sources. */
        private final Map<UUID, Mark> marks = new HashMap<>();
        /** Pending offers keyed by the exact defeated character's visit. */
        private final Map<UUID, Recall> recalls = new HashMap<>();

        /**
         * Withdraw effects belonging to a replaced, departed or dead source or beneficiary.
         * @param token original token
         */
        private void depart(UUID token) {
            wards.entrySet().removeIf(entry -> entry.getKey().equals(token) || entry.getValue().source().equals(token));
            intercepts.entrySet().removeIf(entry -> entry.getKey().equals(token) || entry.getValue().source().equals(token));
            stances.remove(token);
            concealed.remove(token);
            marks.remove(token);
            recalls.entrySet().removeIf(entry -> entry.getKey().equals(token) || entry.getValue().source().equals(token));
        }

        /**
         * Remove effects that lost their original source, route or exclusive expiry.
         * @param field current confirmed actors
         * @param step current simulation step
         */
        private void expire(Battlefield field, long step) {
            wards.entrySet().removeIf(entry -> !available(field, entry.getValue(), step) || !field.tokens.containsKey(entry.getKey()));
            intercepts.entrySet().removeIf(entry -> !available(field, entry.getValue(), step) || !field.tokens.containsKey(entry.getKey()));
            stances.entrySet().removeIf(entry -> {
                Visit owner = field.tokens.get(entry.getKey());
                return owner == null || step >= entry.getValue().expires()
                        || CombatActions.resolve(CombatActionId.SHIELD_STANCE, owner.player().ownership().possessions().hands(),
                                owner.player().career()).filter(rule -> entry.getValue().equipment().equals(rule.equipment())).isEmpty();
            });
            concealed.entrySet().removeIf(entry -> step >= entry.getValue() || !field.tokens.containsKey(entry.getKey()));
            marks.entrySet().removeIf(entry -> {
                Visit owner = field.tokens.get(entry.getKey());
                Npc marked = field.npcs.get(entry.getValue().target());
                return owner == null || step >= entry.getValue().until() || marked == null || !marked.vulnerable()
                        || !CombatActions.trainedFor(CombatActionId.RANGER_MARK, owner.player().career());
            });
            recalls.entrySet().removeIf(entry -> step >= entry.getValue().until()
                    || !field.tokens.containsKey(entry.getKey()) || !field.tokens.containsKey(entry.getValue().source()));
        }

        /**
         * Check the confirmed original living source and its currently granted action.
         * @param field current actors
         * @param effect source-bound directional effect
         * @param step current simulation step
         * @return whether the effect may be considered for this phase
         */
        private static boolean available(Battlefield field, Support effect, long step) {
            Visit source = field.tokens.get(effect.source());
            return source != null && source.player().combatVitals().alive() && step < effect.until()
                    && CombatActions.trainedFor(effect.action(), source.player().career());
        }
    }

    /**
     * Finite support from one exact original active visit.
     * @param source original active source
     * @param action exact grant that must remain active
     * @param until exclusive end step
     * @param amount remaining protection or one redirect link
     */
    private record Support(UUID source, CombatActionId action, long until, int amount) { }

    /**
     * Original opposing actor marked by one exact ranger.
     * @param target exact currently authorized NPC identity
     * @param until exclusive end step
     */
    private record Mark(NpcTarget target, long until) { }

    /**
     * Bounded rhythm built by one duelist's confirmed hits during an active combat tail.
     * @param target original opponent eligible for the finisher
     * @param points one point per effective hit, with a cap of five
     */
    private record Combo(NpcTarget target, int points) { }

    /**
     * Temporary in-area recall over one current exact death.
     * @param source original authorized caster
     * @param offer exact original paid offer
     * @param until exclusive end step
     */
    private record Recall(UUID source, RevivalOffer offer, long until) { }

    /**
     * Validation inputs retained for a scheduled order.
     * @param source canonical actor ID for the release result
     * @param order original player request
     * @param profile initial rule including any required piece UUID
     * @param targetToken initial target visit or null for a stable NPC identity
     * @param movementVersion source confirmed movement counter before preparing the action
     * @param due step on which the next release must be evaluated
     * @param remaining number of releases yet to be processed
     * @param weapon confirmed category for an ordinary weapon attack, or null for a separate technique
     * @param round original compatible stack and quiver, or null for a nonprojectile phase
     * @param offHand exact second blade, or null if only the main hand participates
     * @param center fixed center bound at the first successful field release, or null before it releases
     */
    private record Pending(String source, Order order, Profile profile, UUID targetToken, long movementVersion,
                           long due, int remaining, Weapon weapon, Ammunition round, UUID offHand, Cell center) {
        /**
         * Retain the same paid channel and fixed anchor across its remaining pulses.
         * @param fixedCenter center chosen when the action originally released, or null for a moving-target action
         * @return the next pulse after a successful release
         */
        private Pending next(Cell fixedCenter) {
            return new Pending(source, order, profile, targetToken, movementVersion, due + profile.interval(),
                    remaining - 1, weapon, round, offHand, fixedCenter);
        }
    }

    /**
     * Active defensive effect.
     * @param equipment confirmed shield required to benefit from the effect
     * @param expires exclusive step of expiry
     */
    private record Block(UUID equipment, long expires) {
    }

    /**
     * A placed NPC's revenge against one exact active visit in the next step.
     * @param npc selected responding NPC
     * @param target token of the player who prompted it
     */
    private record Counter(NpcTarget npc, UUID target) {
    }

    /** Current actors and cell validation for one area, stable while the combat operation holds both monitors. */
    private static final class Battlefield {
        /** Live area being simulated. */
        private final Area area;
        /** Players keyed by canonical character ID in this area only. */
        private final Map<String, Visit> players;
        /** Players keyed by exact membership token. */
        private final Map<UUID, Visit> tokens;
        /** Placed NPCs of this particular independent run. */
        private final Map<NpcTarget, Npc> npcs;

        /**
         * Resolve only objects of this live area and its memberships.
         * @param area current area
         * @param members current active visits of the area
         */
        private Battlefield(Area area, List<Visit> members) {
            this.area = area;
            players = members.stream().collect(Collectors.toMap(Visit::playerId, Function.identity(),
                    (first, duplicate) -> first, LinkedHashMap::new));
            tokens = members.stream().collect(Collectors.toMap(Visit::token, Function.identity()));
            npcs = area.npcs().stream().filter(npc -> npc.placement().isPresent())
                    .collect(Collectors.toMap(npc -> new NpcTarget(npc.npcId()), Function.identity()));
        }

        /**
         * Find an allied player target in the current membership.
         * @param target requested typed target
         * @return active visit or null for an unavailable or NPC target
         */
        private Visit player(Target target) {
            if (!(target instanceof PlayerTarget player)) {
                return null;
            }
            Visit member = players.get(player.id());
            return member != null && (player.visit() == null || player.visit().equals(member.token())) ? member : null;
        }

        /**
         * Check target role and resolve positions for the registered action.
         * @param source actual acting player
         * @param target requested typed target
         * @param profile registered equipment profile
         * @return decision before spending energy
         */
        private Decision validate(Visit source, Target target, Profile profile) {
            return validate(source, target, profile, null);
        }

        /**
         * Recheck the original target and use the fixed release center if this is a later field pulse.
         * @param source current caster
         * @param target original bound actor
         * @param profile confirmed rule
         * @param center fixed cell from the first release, or null for the original target's current cell
         * @return authoritative decision before paying the pulse
         */
        private Decision validate(Visit source, Target target, Profile profile, Cell center) {
            Cell from = source.location().cell();
            Effect effect = profile.effect();
            Cell anchor;
            if (effect.hostile()) {
                Npc npc = target instanceof NpcTarget npcTarget ? npcs.get(npcTarget) : null;
                if (!hostileTarget(npc, profile)) {
                    return Decision.TARGET;
                }
                anchor = npc.placement().orElseThrow().position();
            } else {
                Visit recipient = player(target);
                if (recipient == null || recipient.player().combatVitals().alive() == (effect == Effect.RECALL)
                        || effect.selfOnly() && recipient != source) {
                    return Decision.TARGET;
                }
                anchor = recipient.location().cell();
            }
            if (center == null) {
                return reach(from, anchor, profile.range(), effect.hostile());
            }
            Decision original = fieldLink(from, anchor, effect.hostile());
            return original == Decision.ACCEPTED ? reach(from, center, profile.range(), effect.hostile()) : original;
        }

        /**
         * Recheck the original target independently of the field's fixed range and recipients.
         * The anchor can leave the field radius. An obstruction or a harmful protected segment ends the channel.
         * @param from current caster cell
         * @param anchor current cell of the original target
         * @param harmful whether settlement protection applies
         * @return whether the exact original targeting link remains lawful
         */
        private Decision fieldLink(Cell from, Cell anchor, boolean harmful) {
            if (!area.clearCombatLine(from, anchor)) {
                return Decision.BLOCKED;
            }
            return harmful && !area.map().allowsHarm(from, anchor) ? Decision.PROTECTED : Decision.ACCEPTED;
        }

        /**
         * Capture the release location of the validated original target.
         * @param target original NPC or exact player target
         * @return confirmed cell used for the remainder of this field
         */
        private Cell center(Target target) {
            return target instanceof NpcTarget npc ? npcs.get(npc).placement().orElseThrow().position()
                    : player(target).location().cell();
        }

        /**
         * Check game distance, line through terrain and gates, and the harmful protection segment.
         * @param from acting character's cell
         * @param to target cell
         * @param range maximum allowed Manhattan distance
         * @param harmful whether settlement protection applies
         * @return decision for this directed action
         */
        private Decision reach(Cell from, Cell to, int range, boolean harmful) {
            Decision geometry = spatialReach(area, from, to, range);
            return geometry == Decision.ACCEPTED && harmful && !area.map().allowsHarm(from, to)
                    ? Decision.PROTECTED : geometry;
        }
    }

    /**
     * All releases in one step. Validation reads the same pre-effect health and each resource change is staged
     * before publishing the shared outcome. Defense applies before damage and final health decides death once.
     */
    private final class Turn {
        /** Runtime state for this area load. */
        private final Arena arena;
        /** Current participants after movement confirmation. */
        private final Battlefield field;
        /** Authoritative step which all decisions share. */
        private final long step;
        /** Wall time shared by all timed effects in this phase. */
        private final Instant now;
        /** Pending actions after this step, in the existing acceptance order. */
        private final Map<UUID, Pending> nextPending = new LinkedHashMap<>();
        /** Active blocks after expiry and this step's releases. */
        private final Map<UUID, Block> activeBlocks = new HashMap<>();
        /** Per-player sums of effects and resources to publish at the end of the step. */
        private final Map<Visit, PlayerEffects> players = new LinkedHashMap<>();
        /** Exact actors whose single due release converts its actual credited damage into healing. */
        private final Map<Visit, UUID> draining = new LinkedHashMap<>();
        /** Summed damage by placed NPC. */
        private final Map<NpcTarget, Long> npcDamage = new LinkedHashMap<>();
        /** Effective combat values captured from confirmed progression and equipment. */
        private final Map<Visit, CombatRatings.Rating> ratings = new HashMap<>();
        /** Exact per-NPC shield budgets as consumed by this step in acceptance order. */
        private final Map<NpcTarget, NpcDefense> defenses = new LinkedHashMap<>();
        /** Planned threat contributions for this step's legal attacks. */
        private final Map<NpcTarget, Map<UUID, Long>> threatIncreases = new LinkedHashMap<>();
        /** Exact per-source raw weapon shares used only to credit effective practice after the wound cap. */
        private final Map<NpcTarget, Map<UUID, Map<Weapon, Long>>> handShares = new HashMap<>();
        /** User-visible decisions when pending releases are evaluated. */
        private final List<Release> releases = new ArrayList<>();
        /** Exact legal strikes and provocations supplied to the NPC encounter phase. */
        private final List<NpcEncounters.Strike> strikes = new ArrayList<>();
        /** Effective healing shares attributed to their exact source and recipient visits. */
        private final List<NpcEncounters.Healing> heals = new ArrayList<>();
        /** Immutable effective damage and healing inputs for later consumers. */
        private final List<NpcContribution> contributions = new ArrayList<>();
        /** Actual effect and selected weapon credited to each releasing player in this step. */
        private final Map<String, Delivered> delivered = new HashMap<>();
        /** Lawful projectiles and the confirmed cost of each failable release, keyed by exact source visit. */
        private final Map<UUID, Shot> shots = new LinkedHashMap<>();
        /** Actual living-to-defeated transitions from the staged effects. */
        private final List<NpcSubject> defeated = new ArrayList<>();

        /**
         * Capture members of the exact current area after movement.
         * @param arena current area state before this step
         * @param area current area handle
         * @param members active visits after movement
         * @param step shared logical simulation step
         * @param now authoritative time associated with the phase
         */
        private Turn(Arena arena, Area area, List<Visit> members, long step, Instant now) {
            this.arena = arena;
            field = new Battlefield(area, members);
            this.step = step;
            this.now = now;
        }

        /**
         * Validate due projectiles exactly once against the unchanged shared pre-effect state.
         * @param now authoritative wall time for possession and reservation purposes
         */
        private void prepareShots(Instant now) {
            arena.pending.forEach((token, phase) -> {
                if (phase.round() == null || phase.due() > step) {
                    return;
                }
                Visit source = field.tokens.get(token);
                Decision decision = stillPreparing(source, phase);
                if (decision == Decision.ACCEPTED) {
                    decision = validateRelease(source, phase);
                }
                shots.put(token, decision == Decision.ACCEPTED ? prepareShot(source, phase, now) : new Shot(decision, null));
            });
        }

        /**
         * Stage the exact original compatible unit from the already confirmed ownership version.
         * @param source authorized shooter
         * @param phase due and validated action
         * @param now trusted time used for this receipt
         * @return the detached complete actor candidate, or an exact rejection
         */
        private Shot prepareShot(Visit source, Pending phase, Instant now) {
            Player player = source.player();
            var before = player.ownership();
            var round = phase.round();
            if (before.possessions().receipt(phase.order().id()).isPresent()) {
                return new Shot(Decision.ORDER_CONFLICT, null);
            }
            var operation = new PossessionReceipt.Order(phase.order().id(), PossessionReceipt.Action.FIRE_AMMUNITION,
                    round.stack(), round.quiver(), 0);
            try {
                var spent = before.possessions().consumeAmmunition(round, phase.weapon().ammunition(), reserved(source, now));
                var receipt = new PossessionReceipt(operation, PossessionReceipt.Result.APPLIED, round.stack(),
                        Math.incrementExact(spent.revision()), now);
                var ownership = new Player.Ownership(Math.incrementExact(before.snapshotVersion()), spent.confirmed(receipt));
                CombatVitals values = player.combatVitals();
                return new Shot(Decision.ACCEPTED, new Persistence.AmmoCharge(player, ownership,
                        values.withValues(values.health(), values.energy() - releaseCost(source, phase))));
            } catch (IllegalArgumentException unavailable) {
                return new Shot(Decision.AMMUNITION, null);
            }
        }

        /**
         * Resolve the complete area phase and produce event data for processing outside world locks.
         * @param areaId canonical area address
         * @param occupants current physical occupants including newer visits during catch-up
         * @param now trusted wall clock
         * @param groups current group IDs keyed by canonical player address
         * @param templates prepared templates keyed by placement
         * @param driveWorld whether the server provided complete replacement inputs
         * @return applied outcomes from this exact step
         */
        private SimulationStep resolve(AreaId areaId, List<Visit> occupants, Instant now, Map<String, String> groups,
                                       Map<String, NpcTemplate> templates, boolean driveWorld) {
            arena.groups = Map.copyOf(groups);
            arena.directions.expire(field, step);
            arena.combos.keySet().removeIf(token -> {
                Visit owner = field.tokens.get(token);
                return owner == null || !owner.player().combatVitals().alive() || step >= history(owner).lockedUntil;
            });
            arena.bites.values().removeIf(start -> step - start >= BITE_STEPS);
            arena.gestures.values().removeIf(gesture -> step - gesture.start() >= gesture.duration());
            collectActiveBlocks();
            collectAuras();
            arena.pending.forEach(this::release);
            arena.counters.forEach(this::counter);
            applyVitals(now, driveWorld);
            Map<UUID, Set<UUID>> legacy = legacyContacts();
            applyThreat();
            var npcTick = arena.npcEncounters.tick(field.area, List.copyOf(field.players.values()), occupants, step, now,
                    driveWorld ? templates : Map.of(), groups, strikes, heals, legacy);
            var counters = new ArrayList<>(arena.counters);
            npcTick.swings().forEach(swing -> counters.add(new Counter(new NpcTarget(swing.npc()), swing.player())));
            arena.counters = List.copyOf(counters);
            npcTick.healing().forEach(heal -> {
                var target = new NpcTarget(heal.npc());
                Map<UUID, Long> oldThreat = arena.threat.get(target);
                if (oldThreat != null) {
                    oldThreat.merge(heal.player(), (long) heal.amount(), Long::sum);
                }
                contribute(target, heal.player(), ContributionKind.HEALING, heal.amount());
            });
            npcTick.provocations().forEach(provocation -> {
                var target = new NpcTarget(provocation.npc());
                contribute(target, provocation.player(), ContributionKind.PROVOCATION, 1);
                recognizeOffence(field.npcs.get(target), field.tokens.get(provocation.player()), now);
            });
            publishPractice();
            recordRewardContributions(groups, now);
            activeBlocks.keySet().removeIf(token -> !alive(token));
            arena.pending.clear();
            arena.pending.putAll(nextPending);
            arena.blocks.clear();
            arena.blocks.putAll(activeBlocks);
            arena.members = Set.copyOf(field.tokens.keySet());
            arena.step = step;
            arena.wall = now;
            var results = releases.stream().map(result -> {
                var effect = delivered.get(result.source());
                return effect == null || result.result() != Decision.ACCEPTED ? result
                        : new Release(result.source(), result.order(), result.step(), result.result(),
                                effect.damage, effect.healing.getOrDefault(result.order().id(), 0), effect.weapon, effect.ammunition,
                                effect.credited.stream().map(Weapon::name).toList());
            }).toList();
            results.forEach(CombatService.this::remember);
            var usage = new LinkedHashMap<String, StepUsage>();
            players.forEach((actor, effects) -> usage.put(actor.playerId(),
                    new StepUsage(effects.energySpent, effects.healthSpent, effects.protection)));
            return new SimulationStep(areaId, step, results, contributions, defeated, usage);
        }

        /**
         * Publish each original successful weapon phase after its effective health losses are known.
         * The highest qualifying opponent level sets the ceiling when a family hit multiple actors.
         */
        private void publishPractice() {
            for (var release : releases) {
                if (release.result() != Decision.ACCEPTED || release.order().action() != CombatActionId.ATTACK) {
                    continue;
                }
                Visit visit = field.players.get(release.source());
                Delivered effect = delivered.get(release.source());
                if (visit != null && effect != null && !effect.practiceOpponents.isEmpty()) {
                    var previous = visit.player().weaponPractice();
                    var confirmed = previous.advance(release.order().id(), effect.practiceOpponents);
                    if (confirmed != previous) {
                        visits.publishWeaponPractice(visit, confirmed);
                    }
                }
            }
        }

        /**
         * Recognize an offender from the original living resident's current visual position.
         * @param witness actual protected NPC subject before loss or replacement
         * @param source participant whose already authorized event was effective
         * @param now authoritative release time
         */
        private void recognizeOffence(Npc witness, Visit source, Instant now) {
            if (factionReports == null || witness == null || source == null || !witness.vulnerable()
                    || witness.factionProtection().isEmpty()) {
                return;
            }
            if (NpcEncounters.recognizes(field.area, witness, source)) {
                arena.npcEncounters.report(witness, source.playerId(), step)
                        .ifPresent(encounter -> factionReports.observed(source, witness, encounter, now));
            }
        }

        /**
         * Remember actual contributors and capture any victory in the same area publication as the defeat.
         * @param groups confirmed current group IDs keyed by canonical character address
         * @param now authoritative time when this defeat is actually confirmed in the simulation
         */
        private void recordRewardContributions(Map<String, String> groups, Instant now) {
            var ordered = new ArrayList<>(contributions);
            ordered.sort(Comparator.comparing(contribution -> contribution.kind().support()));
            for (NpcContribution contribution : ordered) {
                var eligibility = arena.rewards.computeIfAbsent(contribution.npc().id(), ignored -> new RewardEligibility());
                var contributor = field.players.get(contribution.playerId());
                var career = contributor.player().career();
                var body = field.npcs.get(new NpcTarget(contribution.npc().id()));
                eligibility.credit(contribution.playerId(), groups.get(contribution.playerId()), contribution.amount(), step,
                        !contribution.kind().support(), career.map(Career::level).orElse(1),
                        career.map(Career::profession).orElse(Profession.WARRIOR), body != null && body.lootAccess().openDragon());
            }
            for (NpcSubject subject : defeated) {
                RewardEligibility eligibility = arena.rewards.remove(subject.id());
                if (eligibility != null) {
                    var body = field.npcs.get(new NpcTarget(subject.id()));
                    if (body.summon().isEmpty()) {
                        includeProximity(eligibility, body, groups);
                        var witnesses = eligibility.witnesses();
                        if (!witnesses.isEmpty()) {
                            String placement = body.placement().map(Npc.Placement::id).orElse("");
                            field.area.recordDefeat(new NpcDefeat(subject.id(), subject.templateId(), subject.level(),
                                    eligibility.recipients(), placement, Optional.of(now), witnesses, eligibility.firstCircleRecipients()));
                        }
                    }
                }
            }
            arena.rewards.keySet().removeIf(id -> !arena.threat.containsKey(new NpcTarget(id))
                    && arena.npcEncounters.opponent(id).isEmpty());
        }

        /**
         * Seal eligible current group members by direct distance at the moment of this ordinary defeat.
         * @param eligibility original effective contribution circles
         * @param body exact defeated occupant with the captured authored proximity allowance
         * @param groups current confirmed connected social groups
         */
        private void includeProximity(RewardEligibility eligibility, Npc body, Map<String, String> groups) {
            int radius = body.lootAccess().partyRadius();
            var placement = body.placement();
            if (radius == 0 || placement.isEmpty() || arena.bossPlacement.filter(placement.orElseThrow().id()::equals).isPresent()) {
                return;
            }
            Cell origin = placement.orElseThrow().position();
            for (Visit member : field.players.values()) {
                Cell cell = member.location().cell();
                long dx = (long) origin.x() - cell.x();
                long dy = (long) origin.y() - cell.y();
                if (member.player().combatVitals().alive() && !field.area.map().isProtected(cell)
                        && dx * dx + dy * dy <= (long) radius * radius) {
                    var career = member.player().career();
                    eligibility.includeNearby(member.playerId(), groups.get(member.playerId()),
                            career.map(Career::level).orElse(1), career.map(Career::profession).orElse(Profession.WARRIOR));
                }
            }
        }

        /** Carry forward timed defense only for a living visit still using the bound piece. */
        private void collectActiveBlocks() {
            arena.blocks.forEach((token, block) -> {
                Visit actor = field.tokens.get(token);
                if (block.expires() > step && actor != null && actor.player().combatVitals().alive()
                        && profile(actor, CombatActionId.BLOCK).map(Profile::equipment).filter(block.equipment()::equals).isPresent()) {
                    activeBlocks.put(token, block);
                } else {
                    arena.removeBlockGesture(token);
                }
            });
        }

        /** Complete previous due cursors before any newly released aura can refresh or suppress them. */
        private void collectAuras() {
            for (var actor : field.players.values()) {
                var old = actor.player().combatEffects();
                if (old.inactive()) {
                    continue;
                }
                var staged = playerEffects(actor);
                if (!actor.player().combatVitals().alive()) {
                    staged.timeline = CombatEffects.empty();
                    continue;
                }
                var advanced = equippedEffects(actor).advance(now);
                staged.timeline = advanced.remaining();
                for (var pulse : advanced.pulses()) {
                    boolean past = Duration.between(pulse.due(), now).compareTo(Duration.ofNanos(STEP_NANOS)) >= 0;
                    var source = field.tokens.get(pulse.visit());
                    UUID credit = source != null && source.playerId().equals(pulse.source()) ? source.token() : null;
                    switch (pulse.kind()) {
                        case RESTORATION -> {
                            if (past) {
                                staged.earlierHealing += pulse.amount();
                            } else {
                                staged.healSources.merge(new HealingOrigin(credit, pulse.id()), (long) pulse.amount(), Long::sum);
                            }
                        }
                        case RESOURCE -> staged.recovery += pulse.amount();
                    }
                }
            }
        }

        /**
         * Use the candidate timeline when earlier deadlines or another aura affected the same recipient this step.
         * @param target original authorized target
         * @return staged or unchanged effect timeline
         */
        private CombatEffects timeline(Visit target) {
            var staged = players.get(target);
            return staged == null || staged.timeline == null ? target.player().combatEffects() : staged.timeline;
        }

        /**
         * Retain a future phase, end an interrupted action, or stage a due release.
         * @param token original source visit token
         * @param pending previously accepted action
         */
        private void release(UUID token, Pending pending) {
            Visit source = field.tokens.get(token);
            Decision result = stillPreparing(source, pending);
            if (result == Decision.ACCEPTED && pending.due() > step) {
                nextPending.put(token, pending);
                return;
            }
            if (result == Decision.ACCEPTED) {
                var shot = shots.get(token);
                if (pending.round() == null) {
                    result = validateRelease(source, pending);
                } else {
                    result = shot == null ? Decision.AMMUNITION_BOOKING : shot.decision();
                    if (result == Decision.ACCEPTED) {
                        source.player().publishOwnership(shot.charge().ownership());
                        delivered.computeIfAbsent(source.playerId(), ignored -> new Delivered()).ammunition = 1;
                    }
                }
            }
            if (result == Decision.ACCEPTED) {
                Cell center = pending.center();
                if (pending.profile().effect().fixedCenter() && center == null) {
                    center = field.center(pending.order().target());
                }
                stage(source, pending, center);
                if (pending.remaining() > 1) {
                    nextPending.put(token, pending.next(center));
                }
            }
            releases.add(new Release(pending.source(), pending.order(), step, result));
            Pending followup = arena.followups.remove(token);
            if (followup != null) {
                if (result == Decision.ACCEPTED) {
                    nextPending.put(token, followup);
                } else {
                    releases.add(new Release(followup.source(), followup.order(), step, Decision.INTERRUPTED));
                }
            }
        }

        /**
         * Detect interruptions that invalidate even a phase which is still waiting.
         * @param source exact original visit, null when replaced or departed
         * @param pending previously accepted action
         * @return whether the preparing action may continue
         */
        private Decision stillPreparing(Visit source, Pending pending) {
            if (source == null || (pending.profile().pulses() > 1
                    && source.movementVersion() != pending.movementVersion())) {
                return Decision.INTERRUPTED;
            }
            if (!source.player().combatVitals().alive()) {
                return Decision.DEAD;
            }
            Visit target = field.player(pending.order().target());
            return pending.targetToken() != null && (target == null || !pending.targetToken().equals(target.token()))
                    ? Decision.INTERRUPTED : Decision.ACCEPTED;
        }

        /**
         * Check confirmed equipment, reach, eligibility and payment from the pre-effect state.
         * @param source original active visit
         * @param pending due action or channel pulse
         * @return whether this release may spend energy and stage its effect
         */
        private Decision validateRelease(Visit source, Pending pending) {
            if (pending.order().target() instanceof NpcTarget npc && arena.npcEncounters.excludes(npc.id(), source)) {
                return Decision.TARGET;
            }
            Profile rule = pending.profile();
            if (!CombatActions.trainedFor(pending.order().action(), source.player().career())) {
                return Decision.TRAINING;
            }
            var offHand = CombatActions.offHand(source.player().ownership().possessions().hands()).orElse(null);
            if (profile(source, pending.order().action()).filter(rule::equals).isEmpty()
                    || pending.weapon() != null && !Objects.equals(pending.offHand(), offHand)) {
                return Decision.EQUIPMENT;
            }
            if (!bindingCurrent(source.player(), pending.order(), rule)) {
                return Decision.ABILITY_CHANGED;
            }
            Decision decision = field.validate(source, pending.order().target(), rule, pending.center());
            if (decision != Decision.ACCEPTED) {
                return decision;
            }
            if (!directionTarget(arena, source, field.player(pending.order().target()), pending.order(), rule, step, arena.groups)) {
                return Decision.TARGET;
            }
            if (rule.effect().lasting() && !timeline(field.player(pending.order().target()))
                    .accepts(CombatEffects.Kind.RESTORATION, source.playerId(), rule.equipment())) {
                return Decision.EFFECT_LIMIT;
            }
            CombatVitals resources = source.player().combatVitals();
            return resources.energy() >= releaseCost(source, pending) && resources.health() > healthCost(source, rule)
                    ? Decision.ACCEPTED : Decision.RESOURCE;
        }

        /**
         * Record a lawful action without changing any actor's visible resources or health yet.
         * @param source player whose action passed validation
         * @param pending accepted action with its fixed rule
         * @param center original release center during a field pulse, otherwise null
         */
        private void stage(Visit source, Pending pending, Cell center) {
            Profile rule = pending.profile();
            var payment = playerEffects(source);
            payment.energySpent += releaseCost(source, pending);
            payment.healthSpent += healthCost(source, rule);
            if (rule.cooldown() > 0) {
                history(source).abilityReady.put(pending.order().action(), step + rule.cooldown());
            }
            DirectionTechniques.school(pending.order().action())
                    .ifPresent(school -> history(source).schoolReady.put(school, step + (rule.cooldown() > 0 ? rule.cooldown() : 1)));
            if (rule.effect().hostile()) {
                arena.directions.concealed.remove(source.token());
            }
            if (pending.weapon() != null) {
                history(source).weaponReady = step + pending.weapon().recovery();
                delivered.computeIfAbsent(source.playerId(), ignored -> new Delivered()).weapon = pending.weapon().name();
                arena.gestures.put(source.token(), new Gesture(CombatActionId.ATTACK, step, SWING_STEPS));
            }
            switch (rule.effect()) {
                case DAMAGE, DRAIN, DOUBLE_STRIKE, SPIRIT -> {
                    var target = (NpcTarget) pending.order().target();
                    strike(source, target, pending);
                    payment.extendsTail = true;
                    if (rule.effect() == Effect.DRAIN) {
                        draining.put(source, pending.order().id());
                    }
                }
                case AREA_DAMAGE -> {
                    hostileField(source, pending, center);
                    payment.extendsTail = true;
                }
                case PROVOKE -> {
                    var target = (NpcTarget) pending.order().target();
                    strikes.add(new NpcEncounters.Strike(target.id(), source.token(), 0, true));
                    playerEffects(source).extendsTail = true;
                }
                case HEAL, SACRIFICE -> heal(source, field.player(pending.order().target()), pending.order().id(), rule.amount());
                case AREA_HEAL, GROUP_HEAL -> field.players.values().stream().filter(target -> target.player().combatVitals().alive())
                        .filter(target -> rule.effect() != Effect.GROUP_HEAL || source == target || sameGroup(arena.groups, source, target))
                        .filter(target -> field.reach(center, target.location().cell(), FIELD_RADIUS, false) == Decision.ACCEPTED)
                        .forEach(target -> heal(source, target, pending.order().id(), rule.amount()));
                case BLOCK -> {
                    activeBlocks.put(source.token(), new Block(rule.equipment(), step + rule.amount()));
                    arena.gestures.put(source.token(), new Gesture(CombatActionId.BLOCK, step, rule.amount()));
                }
                case STANCE -> arena.directions.stances.put(source.token(), new Block(rule.equipment(), step + rule.amount()));
                case AURA, BOUND_AURA -> installAura(source, pending);
                case INTERCEPT -> arena.directions.intercepts.put(pending.targetToken(),
                        new Support(source.token(), pending.order().action(), step + rule.amount(), 1));
                case WARD -> installWard(source, field.player(pending.order().target()), pending, rule.cooldown());
                case PARTY_WARD -> partyTargets(source).forEach(target -> installWard(source, target, pending, rule.cooldown()));
                case PARTY_HEAL -> partyTargets(source).forEach(target -> heal(source, target, pending.order().id(), rule.amount()));
                case RECALL -> arena.directions.recalls.put(pending.targetToken(),
                        new Recall(source.token(), new RevivalOffer(pending.order().id(), step), step + rule.amount()));
                case STEALTH -> arena.directions.concealed.put(source.token(), step + rule.amount());
                case MARK -> arena.directions.marks.put(source.token(), new Mark((NpcTarget) pending.order().target(), step + rule.amount()));
            }
            if (pending.order().action() == CombatActionId.COMBO_FINISH) {
                arena.combos.remove(source.token());
            }
        }

        /**
         * Select current living allies within the caster's effect radius and current line.
         * @param source original paladin
         * @return current caster and qualifying group members
         */
        private java.util.stream.Stream<Visit> partyTargets(Visit source) {
            return field.players.values().stream().filter(visit -> visit.player().combatVitals().alive())
                    .filter(visit -> visit == source || sameGroup(arena.groups, source, visit))
                    .filter(visit -> field.reach(source.location().cell(), visit.location().cell(), 15, false) == Decision.ACCEPTED);
        }

        /**
         * Assign a finite budget to one exact beneficiary for the current guard source.
         * @param source original living caster
         * @param target approved recipient
         * @param pending approved directional action
         * @param duration lifetime in simulation steps
         */
        private void installWard(Visit source, Visit target, Pending pending, long duration) {
            arena.directions.wards.put(target.token(),
                    new Support(source.token(), pending.order().action(), step + duration, pending.profile().amount()));
        }

        /**
         * Re-evaluate the recipients of the same harmful field against current area conditions.
         * @param source original authorized caster
         * @param pending confirmed pulse and rule
         * @param center unchanged release center
         */
        private void hostileField(Visit source, Pending pending, Cell center) {
            field.npcs.entrySet().stream()
                    .filter(entry -> entry.getValue().vulnerable() && !arena.npcEncounters.excludes(entry.getKey().id(), source))
                    .filter(entry -> field.reach(center, entry.getValue().placement().orElseThrow().position(),
                            FIELD_RADIUS, true) == Decision.ACCEPTED)
                    .sorted(Comparator.comparing(entry -> entry.getKey().id()))
                    .forEach(entry -> strike(source, entry.getKey(), pending));
        }

        /**
         * Stage requested healing for allocation after all current damage has been rated.
         * @param source confirmed origin used for effective healing credit
         * @param recipient living target that passed the recipient rule
         * @param order exact original healing or drain order
         * @param amount requested amount before the health cap
         */
        private void heal(Visit source, Visit recipient, UUID order, int amount) {
            if (amount > 0) {
                playerEffects(recipient).healSources.merge(new HealingOrigin(source.token(), order), (long) amount, Long::sum);
            }
        }

        /**
         * Install the aura with its exact portable caster or personal equipment source.
         * @param source current caster
         * @param pending approved order and equipment rule
         */
        private void installAura(Visit source, Pending pending) {
            Visit target = field.player(pending.order().target());
            Profile rule = pending.profile();
            CombatEffects.Aura aura = rule.effect() == Effect.BOUND_AURA
                    ? CombatEffects.Aura.fromEquipment(pending.order().id(), CombatEffects.Kind.RESTORATION,
                            source.playerId(), source.token(), rule.equipment(), rule.amount(), now, AURA_INTERVAL_MILLIS, AURA_INTERVALS)
                    : new CombatEffects.Aura(pending.order().id(), CombatEffects.Kind.RESTORATION,
                            source.playerId(), source.token(), rule.amount(), now, AURA_INTERVAL_MILLIS, AURA_INTERVALS);
            playerEffects(target).timeline = timeline(target).install(aura);
        }

        /**
         * Determine whether a weapon or technique uses the magical mitigation and stat allocation.
         * @param pending exact original release rule
         * @return whether the attack is magical
         */
        private boolean magical(Pending pending) {
            return pending.order().action() == CombatActionId.FIREBALL || pending.order().action() == CombatActionId.FIRE_SCHOOL
                    || pending.profile().effect() == Effect.SPIRIT || pending.weapon() == Weapon.WAND
                    || pending.profile().effect() == Effect.DRAIN || pending.profile().effect() == Effect.AREA_DAMAGE;
        }

        /**
         * Stage physical or magical harm with the exact current NPC defense and lawful same-area protector.
         * @param source original attacker visit
         * @param target original bound NPC
         * @param pending approved phase with the original equipment and action
         */
        private void strike(Visit source, NpcTarget target, Pending pending) {
            var npc = field.npcs.get(target);
            NpcDefense authored = npc.balance().map(stats -> new NpcDefense(0, 100 * stats.armor(),
                    100 * stats.resistance(), 0, 0, "", 0)).orElse(npc.defense());
            NpcDefense defense = defenses.getOrDefault(target, authored);
            var protector = protector(npc, defense);
            deliverHit(source.token(), target, protector, defense, magical(pending), ratedHit(source, npc, pending, false), pending.weapon());
            if (canStrikeOffHand(source, pending)) {
                deliverHit(source.token(), target, protector, defenses.getOrDefault(target, defense),
                        false, ratedHit(source, npc, pending, true), Weapon.DAGGER);
            }
        }

        /**
         * Rate one hand against the current finite shield before crediting its effective damage.
         * @param source original authorized actor token
         * @param target original NPC
         * @param protector optional lawful distinct redirect target
         * @param defense current remaining defense budget
         * @param magical whether magic resistance applies
         * @param hit independently rated weapon or spell
         * @param weapon actual confirmed hand category, or null for an independent technique
         */
        private void deliverHit(UUID source, NpcTarget target, NpcTarget protector, NpcDefense defense, boolean magical,
                                DamageResolution.Hit hit, Weapon weapon) {
            var targetNpc = field.npcs.get(target);
            int dodge = targetNpc.balance().map(Stats::dodge).orElse(0);
            if (dodge > 0 && roll(source.hashCode() ^ target.id().hashCode() ^ Long.hashCode(step) ^ 0x7be6d13a) < 100 * dodge) {
                strikes.add(new NpcEncounters.Strike(target.id(), source, 0, false));
                return;
            }
            var impact = DamageResolution.resolve(hit, defense.rate(magical, protector != null));
            if (impact.absorbed() > 0) {
                defenses.put(target, defense.spend(impact.absorbed()));
            }
            stageDamage(target, source, impact.target(), weapon);
            if (protector != null) {
                stageDamage(protector, source, impact.redirected(), weapon);
            }
        }

        /**
         * Read the exact distinct, reachable and currently vulnerable protector of an authored NPC.
         * @param target original living NPC
         * @param defense current defense profile identifying an optional placement
         * @return matching current protector or null
         */
        private NpcTarget protector(Npc target, NpcDefense defense) {
            if (defense.protector().isEmpty()) {
                return null;
            }
            Cell at = target.placement().orElseThrow().position();
            return field.npcs.entrySet().stream().filter(entry -> entry.getValue() != target && entry.getValue().vulnerable())
                    .filter(entry -> entry.getValue().placement().filter(place -> place.id().equals(defense.protector())
                            && field.reach(at, place.position(), 2, true) == Decision.ACCEPTED).isPresent())
                    .map(Map.Entry::getKey).findFirst().orElse(null);
        }

        /**
         * Preserve one approved source weight for subsequent allocation, avoiding threats for zero effective force.
         * @param target actual target or distinct protector
         * @param source exact original visit token
         * @param amount amount inclusive of prior mitigations
         * @param weapon exact applied category if applicable
         */
        private void stageDamage(NpcTarget target, UUID source, int amount, Weapon weapon) {
            if (amount > 0) {
                npcDamage.merge(target, (long) amount, Long::sum);
                threatIncreases.computeIfAbsent(target, ignored -> new LinkedHashMap<>()).merge(source, (long) amount, Long::sum);
                if (weapon != null) {
                    handShares.computeIfAbsent(target, ignored -> new HashMap<>())
                            .computeIfAbsent(source, ignored -> new LinkedHashMap<>()).merge(weapon, (long) amount, Long::sum);
                }
            }
        }

        /**
         * Determine the combined payment for the hands legally participating at this release.
         * @param source original player
         * @param pending approved phase
         * @return action's main cost plus one unit for the separately in-reach blade
         */
        private int releaseCost(Visit source, Pending pending) {
            return pending.profile().cost() + (canStrikeOffHand(source, pending) ? 1 : 0);
        }

        /**
         * Use the same live reach check for the off-hand charge and its corresponding effect.
         * @param source original source
         * @param pending approved ordinary weapon attack
         * @return whether the exact confirmed off hand can participate
         */
        private boolean canStrikeOffHand(Visit source, Pending pending) {
            if (pending.offHand() == null) {
                return false;
            }
            var npc = field.npcs.get((NpcTarget) pending.order().target());
            return field.reach(source.location().cell(), npc.placement().orElseThrow().position(), 1, true) == Decision.ACCEPTED;
        }

        /**
         * Resolve the exact approved ability's base rating, including level and normal weapon critical chance.
         * @param source original attacker visit
         * @param target current NPC subject
         * @param pending approved phase with the original equipment and action
         * @param offHand whether to rate the confirmed independent off-hand blade
         * @return hit inputs before defenses and the simultaneous wound cap
         */
        private DamageResolution.Hit ratedHit(Visit source, Npc target, Pending pending, boolean offHand) {
            CombatRatings.Rating rating = rating(source);
            var stat = magical(pending) ? Career.Attribute.INTELLIGENCE : Career.Attribute.STRENGTH;
            Mark mark = arena.directions.marks.get(source.token());
            int marked = mark != null && mark.target().id().equals(target.npcId()) ? 2 : 0;
            Combo combo = arena.combos.get(source.token());
            int finishing = pending.order().action() == CombatActionId.COMBO_FINISH && combo != null ? 3 * combo.points() : 0;
            int directionalRank = DirectionTechniques.restricted(pending.order().action()) && magical(pending)
                    ? source.player().career().map(career -> DirectionTechniques.rank(career, pending.order().action()) / 10 - 1).orElse(0) : 0;
            int amount = (offHand ? 8 : pending.profile().amount()) + Math.clamp(rating.bonus(stat) / 5, 0, 100)
                    + marked + finishing + directionalRank;
            if (pending.weapon() == null) {
                return new DamageResolution.Hit(amount, 10_000, false, 0, 0, 10_000, 0);
            }
            int steps = source.player().career().map(career ->
                    Math.clamp(career.level() - target.level(), -6, 6)).orElse(0);
            int levelFactor = EffectiveAttributes.scalar(new EffectiveAttributes.Rule(java.math.BigDecimal.valueOf(10_000),
                    List.of(new EffectiveAttributes.Source("level-distance", EffectiveAttributes.Operation.ADD, 500L * steps)),
                    java.math.RoundingMode.UNNECESSARY));
            int roll = roll(source.token().hashCode() ^ target.npcId().hashCode() ^ Long.hashCode(step) ^ (offHand ? 0x51aaa567 : 0));
            int critical = (int) Math.min(7_500, 20L * rating.value(Career.Attribute.DEXTERITY));
            return new DamageResolution.Hit(amount, levelFactor, offHand, roll, critical, 15_000, 0);
        }

        /**
         * Share one checked effective allocation across all effects contacting this exact wearer.
         * @param visit current authorized character
         * @return complete effective values for this phase
         */
        private CombatRatings.Rating rating(Visit visit) {
            return ratings.computeIfAbsent(visit, actor -> CombatRatings.rate(actor.player().career(),
                    actor.player().ownership().possessions().equipped(), visits.equipmentProfile()));
        }

        /**
         * Roll against a reproducible authoring stream or the live phase's original identities.
         * @param basis unique stable input for this live check
         * @return an integer in the half-open basis-point interval
         */
        private int roll(int basis) {
            return rolls == null ? Math.floorMod(basis, 10_000) : rolls.nextInt(10_000);
        }

        /**
         * Resolve the NPC's queued reply against current positions, protection and same-step defense.
         * @param counter selected counter from the preceding step
         */
        private void counter(Counter counter) {
            Npc npc = field.npcs.get(counter.npc());
            Visit target = field.tokens.get(counter.target());
            if (npc == null || !npc.vulnerable() || npc.motion().airborne() || target == null
                    || !target.player().combatVitals().alive() || target.hasArrivalRest(step)) {
                return;
            }
            var placement = field.area.npcPlacement(npc.placement().orElseThrow().id());
            if (NpcEncounters.rule(npc).isPresent() && !placement.habitat().contains(placement.position(), target.location().cell())) {
                return;
            }
            if (field.reach(npc.placement().orElseThrow().position(), target.location().cell(), NpcEncounters.strikeRange(npc), true)
                    == Decision.ACCEPTED) {
                if (NpcEncounters.rule(npc).isPresent()) {
                    arena.bites.put(npc.npcId(), step);
                }
                target = redirect(target, npc);
                PlayerEffects effects = playerEffects(target);
                int block = activeBlocks.containsKey(target.token())
                        ? (int) Math.clamp(5_000L + 100L * rating(target).values().getOrDefault("BLOCK", 0), 0, 10_000) : 0;
                var hit = new DamageResolution.Hit(npc.balance().map(Stats::damage).orElse(COUNTER_DAMAGE), 10_000, false, 0, 0, 10_000, 0);
                var shield = target.player().ownership().possessions().hands().get(Hand.OFF);
                int armor = (int) Math.clamp(50L * rating(target).bonus(Career.Attribute.CONSTITUTION), 0, 2_500);
                if (shield != null && shield.templateId().equals("item:starter-shield")) {
                    armor += 1_000;
                }
                if (arena.directions.stances.containsKey(target.token())) {
                    armor += 1_500;
                }
                var defense = new DamageResolution.Defense(false, 0, block, armor, 0, false, 0, 0, 0);
                int damage = DamageResolution.resolve(hit, defense).target();
                int defended = wardedDamage(target, counter.npc(), damage);
                effects.damage += defended;
                effects.protection += (long) hit.amount() - defended;
                effects.extendsTail = true;
                if (damage > 0) {
                    arena.directions.concealed.remove(target.token());
                }
            }
        }

        /**
         * Try exactly one redirect while the original guard remains within ten cells of the hit recipient.
         * @param target original target
         * @param attacker original hostile actor
         * @return reachable current guard or the original target
         */
        private Visit redirect(Visit target, Npc attacker) {
            Support redirect = arena.directions.intercepts.get(target.token());
            Visit guard = linkedSupport(target, redirect, 10);
            if (guard == null) {
                return target;
            }
            var placed = attacker.placement().orElseThrow();
            Cell destination = guard.location().cell();
            var habitat = field.area.npcPlacement(placed.id());
            if (NpcEncounters.rule(attacker).isPresent()
                    && !habitat.habitat().contains(habitat.position(), destination)) {
                return target;
            }
            return field.reach(placed.position(), destination, NpcEncounters.strikeRange(attacker), true) == Decision.ACCEPTED
                    ? guard : target;
        }

        /**
         * Spend only effective incoming damage against a finite current ward after redirection and mitigation.
         * @param target actor actually hit
     * @param attacker original hostile actor
         * @param amount applied damage before ward absorption
         * @return damage remaining after real absorption
         */
        private int wardedDamage(Visit target, NpcTarget attacker, int amount) {
            Support ward = arena.directions.wards.get(target.token());
            int range = ward != null && ward.action() == CombatActionId.PALADIN_GUARD ? 15 : 6;
            Visit source = linkedSupport(target, ward, range);
            if (source == null) {
                return amount;
            }
            int used = Math.min(amount, ward.amount());
            if (used > 0) {
                contribute(attacker, source.token(), ContributionKind.PROTECTION, used);
            }
            if (used == ward.amount()) {
                arena.directions.wards.remove(target.token());
            } else {
                arena.directions.wards.put(target.token(), new Support(ward.source(), ward.action(), ward.until(), ward.amount() - used));
            }
            return amount - used;
        }

        /**
         * Resolve the live original support source and recheck its group and path to the exact recipient.
         * @param target currently hit actor
         * @param effect original support binding, if present
         * @param range permitted current distance
         * @return current lawful support source, or null
         */
        private Visit linkedSupport(Visit target, Support effect, int range) {
            if (effect == null || !DirectionEffects.available(field, effect, step)) {
                return null;
            }
            Visit source = field.tokens.get(effect.source());
            if (source != target && !sameGroup(arena.groups, source, target)) {
                return null;
            }
            return field.reach(source.location().cell(), target.location().cell(), range, false) == Decision.ACCEPTED ? source : null;
        }

        /**
         * Access accumulated effects for a player in this step.
         * @param actor affected actor in the current membership
         * @return private sum for the actor
         */
        private PlayerEffects playerEffects(Visit actor) {
            return players.computeIfAbsent(actor, ignored -> new PlayerEffects());
        }

        /**
         * Publish one health state and actual applied contributions per actor after collecting every effect.
         * @param now authoritative wall clock for fixed-clock waits
         * @param driveWorld whether to apply ordinary scheduled passive resource recovery
         */
        private void applyVitals(Instant now, boolean driveWorld) {
            defenses.forEach((id, defense) -> field.npcs.get(id).publishDefense(defense));
            npcDamage.forEach((id, damage) -> {
                Npc npc = field.npcs.get(id);
                int before = npc.health();
                int after = healthAfter(before, 0, damage, npc.maxHealth());
                boolean practice = practiceEnabled && npc.summon().isEmpty() && npc.placement()
                        .filter(placement -> arena.bossPlacement.filter(placement.id()::equals).isEmpty()).isPresent();
                allocate(threatIncreases.get(id), damage, before - after, (token, amount) -> {
                    if (amount > 0) {
                        strikes.add(new NpcEncounters.Strike(id.id(), token, amount, false));
                        recognizeOffence(npc, field.tokens.get(token), now);
                    }
                    contribute(id, token, ContributionKind.DAMAGE, amount);
                    Visit source = field.tokens.get(token);
                    if (source != null) {
                        if (CombatActions.trainedFor(CombatActionId.COMBO_FINISH, source.player().career())
                                && releases.stream().anyMatch(release -> release.source().equals(source.playerId())
                                        && release.order().action() == CombatActionId.ATTACK
                                        && release.order().target().equals(id))) {
                            arena.combos.compute(source.token(), (tokenKey, previous) -> new Combo(id,
                                    previous == null || !previous.target().equals(id) ? 1 : Math.min(5, previous.points() + 1)));
                        }
                        var actual = delivered.computeIfAbsent(source.playerId(), ignored -> new Delivered());
                        actual.damage += amount;
                        var weapons = handShares.getOrDefault(id, Map.of()).getOrDefault(token, Map.of());
                        long totalWeapon = weapons.values().stream().mapToLong(Long::longValue).sum();
                        allocate(weapons, totalWeapon, amount, (weapon, share) -> {
                            if (share > 0) {
                                actual.credited.add(weapon);
                                if (practice) {
                                    actual.practiceOpponents.merge(weapon, npc.level(), Math::max);
                                }
                            }
                        });
                        long reflected = (long) amount * npc.defense().reflection() / DamageResolution.BASIS;
                        if (reflected > 0) {
                            playerEffects(source).damage += reflected;
                        }
                    }
                });
                npc.confirmImpact(after, step);
                if (before > 0 && after == 0) {
                    defeated.add(new NpcSubject(npc));
                    field.area.markFixedNpcWait(npc, now);
                }
            });
            draining.forEach((source, order) -> {
                Delivered actual = delivered.get(source.playerId());
                if (actual != null) {
                    heal(source, source, order, DamageResolution.drainHealing(actual.damage, DRAIN_RATE));
                }
            });
            if (driveWorld && step % SECOND == 0) {
                for (var actor : field.players.values()) {
                    if (actor.player().combatVitals().alive() && actor.player().career().isPresent()
                            && actor.player().combatVitals().energy() < actor.player().combatVitals().resourceLimit()
                            && step >= history(actor).lockedUntil && !arena.pending.containsKey(actor.token())
                            && !playerEffects(actor).extendsTail) {
                        playerEffects(actor).recovery++;
                    }
                }
            }
            players.forEach((actor, effects) -> {
                CombatVitals before = actor.player().combatVitals();
                long requested = effects.healSources.values().stream().mapToLong(Long::longValue).sum();
                int startHealth = healthAfter(before.health() - effects.healthSpent, effects.earlierHealing, 0, before.healthLimit());
                int nextHealth = healthAfter(startHealth, requested, effects.damage, before.healthLimit());
                int withoutHealing = healthAfter(startHealth, 0, effects.damage, before.healthLimit());
                allocate(effects.healSources, requested, nextHealth - withoutHealing, (origin, amount) -> {
                    if (amount > 0 && origin.visit() != null) {
                        heals.add(new NpcEncounters.Healing(origin.visit(), actor.token(), amount));
                        var source = field.tokens.get(origin.visit());
                        if (source != null) {
                            delivered.computeIfAbsent(source.playerId(), ignored -> new Delivered()).healing
                                    .merge(origin.order(), amount, Integer::sum);
                        }
                    }
                });
                int nextEnergy = (int) Math.min(before.resourceLimit(),
                        (long) before.energy() - effects.energySpent + effects.recovery);
                History state = history(actor);
                if (effects.extendsTail) {
                    state.lockedUntil = Math.max(state.lockedUntil, step + TAIL);
                    if (state.lastCombat == null || now.isAfter(state.lastCombat)) {
                        state.lastCombat = now;
                    }
                }
                CombatEffects updated = nextHealth == 0 ? CombatEffects.empty() : timeline(actor);
                if (before.health() != nextHealth || before.energy() != nextEnergy || actor.player().combatEffects() != updated) {
                    visits.publishCombat(actor, before.withValues(nextHealth, nextEnergy), updated);
                }
                if (before.alive() && nextHealth == 0) {
                    arena.directions.depart(actor.token());
                    arena.combos.remove(actor.token());
                    arena.gestures.remove(actor.token());
                    Pending lost = nextPending.remove(actor.token());
                    if (lost != null) {
                        releases.add(new Release(actor.playerId(), lost.order(), step, Decision.DEAD));
                    }
                    state.offer = new RevivalOffer(UUID.randomUUID(), state.lockedUntil);
                }
            });
        }

        /**
         * Allocate effective units proportionally in stable release order, including rounding remainders.
         * @param requests requested weights in stable allocation order
         * @param <K> authorized key being credited
         * @param total sum of requested units
         * @param effective actual units applied
         * @param record destination for each actor's share
         */
        private <K> void allocate(Map<K, Long> requests, long total, int effective,
                                  java.util.function.BiConsumer<K, Integer> record) {
            long requested = 0;
            int delivered = 0;
            if (total <= 0) {
                return;
            }
            for (var entry : requests.entrySet()) {
                requested += entry.getValue();
                int upto = (int) (requested * effective / total);
                record.accept(entry.getKey(), upto - delivered);
                delivered = upto;
            }
        }

        /**
         * Add a positive actual contribution to the immutable step report.
         * @param id target or associated NPC
         * @param token responsible exact visit token
         * @param kind kind of accounted effect
         * @param amount actual credited units
         */
        private void contribute(NpcTarget id, UUID token, ContributionKind kind, int amount) {
            Visit source = field.tokens.get(token);
            Npc subject = field.npcs.get(id);
            if (source != null && subject != null && amount > 0) {
                contributions.add(new NpcContribution(new NpcSubject(subject), source.playerId(), kind, amount));
            }
        }

        /** @return legacy fight contacts for effective healing, including an opponent defeated in this phase */
        private Map<UUID, Set<UUID>> legacyContacts() {
            var contacts = new HashMap<UUID, Set<UUID>>();
            arena.threat.forEach((npc, threats) -> {
                if (field.npcs.containsKey(npc)) {
                    Set<UUID> eligible = contacts.computeIfAbsent(npc.id(), ignored -> new HashSet<>());
                    threats.keySet().stream().filter(this::alive)
                            .filter(token -> history(field.tokens.get(token)).lockedUntil > step).forEach(eligible::add);
                }
            });
            threatIncreases.forEach((npc, threats) -> {
                if (NpcEncounters.rule(field.npcs.get(npc)).isEmpty()) {
                    contacts.computeIfAbsent(npc.id(), ignored -> new HashSet<>()).addAll(threats.keySet());
                }
            });
            return contacts;
        }

        /** Refresh threat for legacy stationary counterattacks. Registered world rules own their own encounters. */
        private void applyThreat() {
            threatIncreases.forEach((npc, increases) -> {
                if (NpcEncounters.rule(field.npcs.get(npc)).isEmpty()) {
                    Map<UUID, Long> current = arena.threat.computeIfAbsent(npc, ignored -> new LinkedHashMap<>());
                    increases.forEach((token, amount) -> current.merge(token, amount, Long::sum));
                }
            });
            arena.threat.entrySet().removeIf(entry -> {
                Npc npc = field.npcs.get(entry.getKey());
                if (npc == null || npc.health() == 0) {
                    return true;
                }
                entry.getValue().keySet().removeIf(token -> !alive(token)
                        || history(field.tokens.get(token)).lockedUntil <= step);
                return entry.getValue().isEmpty();
            });
            var nextCounters = new ArrayList<Counter>();
            for (NpcTarget npc : threatIncreases.keySet()) {
                Map<UUID, Long> current = arena.threat.get(npc);
                if (current != null) {
                    current.entrySet().stream().max(Map.Entry.comparingByValue())
                            .map(entry -> new Counter(npc, entry.getKey())).ifPresent(nextCounters::add);
                }
            }
            arena.counters = List.copyOf(nextCounters);
        }

        /**
         * Check whether one exact membership still exists and is alive after effects.
         * @param token original visit token
         * @return whether it is still an active living visit
         */
        private boolean alive(UUID token) {
            Visit member = field.tokens.get(token);
            return member != null && member.player().combatVitals().alive();
        }
    }

    /** Aggregated effects for one player, staged privately until the entire step is decided. */
    private record Shot(Decision decision, Persistence.AmmoCharge charge) { }

    /** Effective outcome data collected before publication of one player phase. */
    private static final class Delivered {
        /** Effective hostile application. */
        private int damage;
        /** Effective healing by original order, including auras which can overlap a different release. */
        private final Map<UUID, Integer> healing = new LinkedHashMap<>();
        /** Weapon category released for this player's order. */
        private String weapon = "";
        /** Weapon categories that actually affected health. */
        private final Set<Weapon> credited = new java.util.LinkedHashSet<>();
        /** Eligible highest opponent level for each distinct family that actually took health. */
        private final Map<Weapon, Integer> practiceOpponents = new EnumMap<>(Weapon.class);
        /** Ammunition removed as part of this phase. */
        private int ammunition;
    }

    /**
     * Original source used for both effective healing credit and its exact visible release.
     * @param visit current authorized source visit, or null when the portable aura no longer has one
     * @param order original order that requested the healing
     */
    private record HealingOrigin(UUID visit, UUID order) { }

    /** Accumulated resources and effects for one actor within one phase. */
    private static final class PlayerEffects {
        /** Requested healing shares by original order and source, in lawful release order. */
        private final Map<HealingOrigin, Long> healSources = new LinkedHashMap<>();
        /** Sum of damage after block reductions. */
        private long damage;
        /** Energy due for the actor's current phase, if any. */
        private int energySpent;
        /** Additional nonlethal health payment captured with the other release costs. */
        private int healthSpent;
        /** Actual incoming damage stopped before health allocation in the current phase. */
        private long protection;
        /** Health added by historical due effects before the current damage phase. */
        private long earlierHealing;
        /** Energy added by a due effect or ordinary idle recovery. */
        private int recovery;
        /** Complete detached remaining timing and source state, when affected. */
        private CombatEffects timeline;
        /** Whether a legal harmful release refreshed the personal tail. */
        private boolean extendsTail;
    }
}
