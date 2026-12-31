package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.NpcHabitat;
import de.jadventure.business.world.area.NpcHabitat.Respawn;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcBalance.Stats;
import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.npc.behavior.NpcBehaviorRegistry;
import de.jadventure.business.world.npc.behavior.NpcFieldRule;
import de.jadventure.business.world.npc.behavior.NpcHuntProfile;
import de.jadventure.business.world.npc.behavior.NpcHuntTiming;
import de.jadventure.business.world.player.GridMovement;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Keep transient NPC threat, targeting, tactics and pursuit state for an area's exact live load.
 *
 * <p>Advance the encounter on the area's step with the currently admitted occupants and eligible participants. The
 * encounter checks perception and behavior rules before emitting NPC actions. A departure removes the visit's encounter
 * state and an unloaded area does not carry its old threat into the next load. An authored hunt profile keeps only
 * its wall-clock rest and regeneration schedule on the actor.</p>
 *
 * <p>{@link CombatService} coordinates the enclosing combat phase and the confirmed outcomes of those actions.</p>
 */
final class NpcEncounters {
    /** Simulation steps per second. */
    private static final long STEPS_PER_SECOND = 20;
    /** Quiet interval separating consecutive altercations with a resident without field behavior. */
    private static final long STATIC_INCIDENT_QUIET = 10 * STEPS_PER_SECOND;
    /** Brief passive interval after a legal return or respawn. */
    private static final long REST_STEPS = 3 * STEPS_PER_SECOND;
    /** Recent lawful hunting actions count for this long while the performer remains in the habitat. */
    private static final long HUNT_WINDOW = 20 * STEPS_PER_SECOND;
    /** Maximum range for a registered NPC's ordinary strike. */
    private static final int STRIKE_RANGE = 2;
    /** Count only failed due movement opportunities until one correction may be attempted. */
    private static final int CORRECTION_THRESHOLD = 20;
    /** Aggregated local results from actual simulation movement. */
    private final NpcMovementCorrections corrections = new NpcMovementCorrections();
    /** Closed server rules used to derive profiles from NPC behavior references. */
    private static final NpcBehaviorRegistry RULES = NpcBehaviorRegistry.builtIns();
    /** Per-actor runtime encounters, including briefly passive returning actors. */
    private final Map<UUID, Encounter> encounters = new HashMap<>();

    /**
     * Mark the first recognized offence by a character in this resident's current encounter.
     * @param resident original living witness before a possible lethal impact
     * @param owner identified canonical character
     * @param step confirmed step of the recognized effective offence
     * @return exact encounter key for a new report, empty when already recognized in this encounter
     */
    Optional<UUID> report(Npc resident, String owner, long step) {
        var encounter = encounters.computeIfAbsent(resident.npcId(), ignored -> new Encounter());
        if (rule(resident).isEmpty()) {
            if (encounter.incidentAttempt != null && step - encounter.staticIncidentStep >= STATIC_INCIDENT_QUIET) {
                encounter.reported.clear();
                encounter.incidentAttempt = null;
            }
            encounter.staticIncidentStep = step;
        }
        if (!encounter.reported.add(owner)) {
            return Optional.empty();
        }
        if (encounter.incidentAttempt == null) {
            encounter.incidentAttempt = UUID.randomUUID();
        }
        return Optional.of(encounter.incidentAttempt);
    }

    /**
     * Check the witness's own confirmed sight, including its configured identification range.
     * @param area exact loaded area shared by witness and offender
     * @param resident original living witness
     * @param offender exact visit that caused the effective offence
     * @return whether the resident recognizes the offender at release
     */
    static boolean recognizes(Area area, Npc resident, Visit offender) {
        int sight = rule(resident).map(fieldRule -> fieldRule.profile(resident.behavior().orElseThrow().reference().parameters()).sight())
                .orElse(3);
        return new TerrainSight(area, cell(resident)).sees(offender.location().cell(), sight);
    }
    /** Earliest simulation deadlines for defeated actors, discarded on unload. */
    private final Map<UUID, HuntWait> waiting = new HashMap<>();
    /** Latest lawful release by exact visit in a named hunting area. */
    private final Map<String, Map<UUID, Long>> recent = new HashMap<>();

    /**
     * Resolve a typed field implementation for a registered NPC.
     * @param npc exact actor
     * @return configured field rule, empty for an older gate-only or stationary actor
     */
    static Optional<NpcFieldRule> rule(Npc npc) {
        return npc.behavior().flatMap(RULES::fieldRule);
    }

    /**
     * Read the captured NPC range while preserving existing unbalanced actors.
     * @param npc exact currently placed actor
     * @return ordinary strike reach in cells
     */
    static int strikeRange(Npc npc) {
        return npc.balance().map(Stats::reach).orElse(STRIKE_RANGE);
    }

    /**
     * Use the captured movement cadence for balanced opponents.
     * @param resident actor and its registered movement behavior
     * @return number of logical steps between movement opportunities
     */
    private static int movementInterval(Resident resident) {
        return resident.npc().balance().map(Stats::movementSteps).orElse(resident.profile().interval());
    }

    /**
     * Read threat for a specific opponent and visit while the step's locks are held.
     * @param npc target identity
     * @param token exact actor membership
     * @return recorded threat, zero outside an encounter
     */
    long threat(UUID npc, UUID token) {
        Encounter state = encounters.get(npc);
        return state == null ? 0 : state.threat.getOrDefault(token, 0L);
    }

    /**
     * Read the exact current selected opponent of a registered actor.
     * @param npc placed actor identity
     * @return exact visit token, empty outside an active encounter
     */
    Optional<UUID> opponent(UUID npc) {
        return Optional.ofNullable(encounters.get(npc)).map(state -> state.target);
    }

    /**
     * Check whether this player voluntarily left the current attempt.
     * @param npc exact NPC identity
     * @param visit exact prospective participant
     * @return whether the player cannot join this encounter
     */
    boolean excludes(UUID npc, Visit visit) {
        Encounter state = encounters.get(npc);
        return state != null && (state.departed.contains(visit.playerId())
                || (state.lostTarget && !state.threat.containsKey(visit.token())));
    }

    /**
     * End the transient behavior of only the targets reset by their original boss encounter.
     * @param retired exact old or reset actor identities
     */
    void discard(Set<UUID> retired) {
        retired.forEach(id -> {
            encounters.remove(id);
            waiting.remove(id);
        });
    }

    /**
     * Release an exact former visit from every running NPC encounter it engaged.
     * @param visit player who has durably left the source area
     */
    void depart(Visit visit) {
        UUID token = visit.token();
        for (Encounter state : encounters.values()) {
            if (state.threat.remove(token) != null || token.equals(state.target)) {
                state.departed.add(visit.playerId());
            }
            if (token.equals(state.target)) {
                state.target = null;
                state.lostTarget = true;
            }
            if (token.equals(state.forced)) {
                state.forced = null;
            }
        }
        recent.values().forEach(releases -> releases.remove(token));
    }

    /**
     * Apply post-combat decisions and prepare later hostile releases using the same area data.
     * @param area current loaded area
     * @param participants eligible members for this simulation step
     * @param occupants actual living occupiers, including later visits during catch-up
     * @param step current logical step
     * @param now authoritative wall clock for fixed replacement and authored hunt deadlines
     * @param templates pre-resolved NPC templates by placement ID
     * @param groups authoritative group IDs by canonical player address
     * @param strikes lawful harmful releases from this step
     * @param heals effective healing shares from this step
     * @param legacyContacts currently engaged visit tokens of gate-only NPCs
     * @return NPC responses, effective healing and successful provocations from this step
     */
    Tick tick(Area area, List<Visit> participants, List<Visit> occupants, long step, Instant now,
              Map<String, NpcTemplate> templates, Map<String, String> groups, List<Strike> strikes, List<Healing> heals,
              Map<UUID, Set<UUID>> legacyContacts) {
        var battle = new Field(area, participants, occupants);
        var attemptedProvocations = recordStrikes(battle, strikes, step);
        List<HealingCredit> healing = recordHealing(battle, heals, legacyContacts);
        var swings = new ArrayList<Swing>();
        for (Resident resident : battle.residents.values()) {
            Npc npc = resident.npc();
            if (npc.summon().filter(Npc.Summoned::dormant).isPresent()) {
                continue;
            }
            if (npc.health() == 0) {
                encounters.remove(npc.npcId());
                replaceIfDue(battle, resident, step, now, templates, groups);
            } else {
                if (npc.motion() == Motion.WAITING && battle.open(cell(npc), npc, false)) {
                    npc.confirmMotion(cell(npc), Motion.IDLE, npc.waypoint(), step);
                }
                if (npc.motionStartStep() < 0) {
                    npc.confirmMotion(cell(npc), npc.motion(), npc.waypoint(), step);
                }
                if (npc.motion() != Motion.WAITING && resident.rule() != null) {
                    active(battle, resident, step, now).ifPresent(swings::add);
                }
            }
        }
        recent.values().forEach(actions -> actions.keySet().removeIf(token -> !battle.members.containsKey(token)
                || step - actions.get(token) >= HUNT_WINDOW));
        recent.values().removeIf(Map::isEmpty);
        var provocations = new ArrayList<Provocation>();
        attemptedProvocations.forEach((npc, player) -> {
            var encounter = encounters.get(npc);
            if (encounter != null && player.equals(encounter.target)) {
                provocations.add(new Provocation(npc, player));
            }
        });
        return new Tick(List.copyOf(swings), healing, List.copyOf(provocations));
    }

    /**
     * Apply threat and hunt activity only after a lawful release.
     * @param field confirmed actors and area
     * @param strikes accepted player releases
     * @param step current simulation step
     * @return final provocation requested for each NPC at this step
     */
    private Map<UUID, UUID> recordStrikes(Field field, List<Strike> strikes, long step) {
        var provocations = new LinkedHashMap<UUID, UUID>();
        for (Strike strike : strikes) {
            Resident resident = field.residents.get(strike.npc());
            Visit player = field.members.get(strike.player());
            if (resident == null || player == null || excludes(strike.npc(), player)) {
                continue;
            }
            Respawn respawn = resident.placement().habitat().respawn();
            if (respawn.kind() == RespawnKind.HUNT && field.members.containsKey(strike.player())) {
                recent.computeIfAbsent(respawn.huntArea(), ignored -> new HashMap<>()).put(strike.player(), step);
            }
            if (resident.rule() == null) {
                continue;
            }
            Encounter state = encounters.computeIfAbsent(strike.npc(), ignored -> new Encounter());
            state.threat.merge(strike.player(), Math.max(1L, strike.damage()), NpcEncounters::addThreat);
            if (strike.provocation()) {
                state.forced = strike.player();
                state.forceUntil = step + 2 * STEPS_PER_SECOND;
                provocations.put(strike.npc(), strike.player());
            }
            state.restUntil = step;
        }
        return provocations;
    }

    /**
     * Divide effective healing only among NPC encounters involving the healed player at this step.
     * @param field confirmed participants and residents
     * @param heals effective healing shares
     * @param legacyContacts recent valid fight contacts for stationary gate-only actors
     * @return per-encounter healing contributions for the immutable combat report
     */
    private List<HealingCredit> recordHealing(Field field, List<Healing> heals, Map<UUID, Set<UUID>> legacyContacts) {
        var credited = new ArrayList<HealingCredit>();
        for (Healing heal : heals) {
            Visit healer = field.members.get(heal.player());
            if (healer == null) {
                continue;
            }
            List<Resident> engaged = field.residents.values().stream().filter(resident -> {
                UUID npc = resident.npc().npcId();
                Encounter fight = encounters.get(npc);
                return !excludes(npc, healer) && ((fight != null && fight.threat.containsKey(heal.recipient()))
                        || legacyContacts.getOrDefault(npc, Set.of()).contains(heal.recipient()));
            }).toList();
            for (int i = 0; i < engaged.size(); i++) {
                UUID npc = engaged.get(i).npc().npcId();
                int share = heal.amount() / engaged.size() + (i < heal.amount() % engaged.size() ? 1 : 0);
                if (share > 0) {
                    Encounter state = encounters.get(npc);
                    if (state != null) {
                        state.threat.merge(heal.player(), (long) share, NpcEncounters::addThreat);
                    }
                    credited.add(new HealingCredit(npc, heal.player(), share));
                }
            }
        }
        return List.copyOf(credited);
    }

    /**
     * Select a target, dispatch the registered intent and confirm movement or a later NPC response.
     * @param field exact active area and occupants
     * @param resident actor and its current map and rule inputs
     * @param step current logical step
     * @param now authoritative wall clock for the active profile
     * @return possible request for a lawful response next step
     */
    private Optional<Swing> active(Field field, Resident resident, long step, Instant now) {
        Npc npc = resident.npc();
        if (npc.motion() == Motion.LANDING && step - npc.motionStartStep() < Npc.LANDING_STEPS) {
            return Optional.empty();
        }
        Encounter state = encounters.computeIfAbsent(npc.npcId(), ignored -> {
            var fresh = new Encounter();
            if (npc.motion() == Motion.RESTING) {
                fresh.restUntil = step + REST_STEPS;
            }
            return fresh;
        });
        Cell from = cell(npc);
        if (npc.motion() == Motion.RESTING) {
            if (resident.profile().hunt().isPresent()) {
                var profile = resident.profile().hunt().orElseThrow();
                var rest = npc.huntTiming().orElseGet(() -> schedule(npc, NpcHuntTiming.Kind.REST, now, profile.restSeconds()));
                if (now.isBefore(rest.dueAt())) {
                    return Optional.empty();
                }
                state.restUntil = 0;
                npc.confirmMotion(from, Motion.IDLE, npc.waypoint(), step);
            } else if (step >= state.restUntil) {
                npc.confirmMotion(from, Motion.IDLE, npc.waypoint(), step);
            }
        }
        Visit target = npc.motion() == Motion.RETURNING ? null : select(field, resident, state, step);
        if (target == null && npc.motion() != Motion.FLYING && npc.motion() != Motion.RETURNING
                && (state.target != null || state.lostTarget || npc.motion() == Motion.CHASING
                || !resident.placement().habitat().contains(resident.placement().position(), from))) {
            state.clear();
            npc.confirmMotion(from, Motion.RETURNING, npc.waypoint(), step);
        }
        UUID selected = target == null ? null : target.token();
        if (!java.util.Objects.equals(state.target, selected)) {
            state.blocked = 0;
        }
        state.target = selected;
        if (target != null) {
            state.lostTarget = false;
            enlist(field, resident, state, target);
        }
        var observation = new NpcFieldRule.Observation(npc.motion(), target != null,
                !resident.placement().habitat().patrol().isEmpty(), field.open(from, npc, false), step);
        NpcFieldRule.Intent intent = resident.rule().decide(observation);
        if (intent == NpcFieldRule.Intent.RETURN) {
            returnHome(field, resident, state, step, now);
            return Optional.empty();
        }
        if (intent == NpcFieldRule.Intent.CHASE) {
            if (chase(field, resident, state, target, step)) {
                return Optional.empty();
            }
            if (inStrikeRange(field, npc, target) && step >= state.nextSwing) {
                state.nextSwing = step + npc.balance().map(Stats::attackSteps).orElse((int) STEPS_PER_SECOND);
                return Optional.of(new Swing(npc.npcId(), target.token()));
            }
        } else if (npc.motion() == Motion.LANDING || step % movementInterval(resident) == 0
                || intent == NpcFieldRule.Intent.LAND || intent == NpcFieldRule.Intent.FIRE
                || (intent == NpcFieldRule.Intent.FLY && !npc.motion().airborne())) {
            idle(field, resident, intent, step);
        }
        return Optional.empty();
    }

    /**
     * Select a reachable and visible target from threats or initial lawful proximity.
     * @param field current participants and terrain
     * @param resident the NPC and configured rules
     * @param state this NPC's latest encounter state
     * @param step current logical step
     * @return valid selected visit or null
     */
    private Visit select(Field field, Resident resident, Encounter state, long step) {
        var candidates = new LinkedHashMap<UUID, Visit>();
        for (Visit visit : field.members.values()) {
            if (!visit.hasArrivalRest(step) && !excludes(resident.npc().npcId(), visit)
                    && (state.threat.containsKey(visit.token()) || (state.target == null && state.threat.isEmpty()
                    && resident.profile().aggressive() && step >= state.restUntil
                    && NpcHabitat.distance(cell(resident.npc()), visit.location().cell()) <= 3)) && (visit.token().equals(state.target) ? perceives(field, resident, visit) : eligible(field, resident, visit))) {
                candidates.put(visit.token(), visit);
            }
        }
        state.threat.keySet().retainAll(candidates.keySet());
        if (step < state.forceUntil && candidates.containsKey(state.forced)) {
            return candidates.get(state.forced);
        }
        state.forced = null;
        Visit current = candidates.get(state.target);
        Visit best = candidates.values().stream().min(Comparator
                .<Visit>comparingLong(visit -> state.threat.getOrDefault(visit.token(), 0L)).reversed()
                .thenComparingLong(visit -> NpcHabitat.distance(cell(resident.npc()), visit.location().cell()))
                .thenComparing(Visit::playerId)).orElse(null);
        if (best == null) {
            return null;
        }
        if (current != null && current != best) {
            long previous = state.threat.getOrDefault(current.token(), 0L);
            int threshold = NpcHabitat.distance(cell(resident.npc()), best.location().cell()) <= 2 ? 110 : 130;
            int extra = threshold - 100;
            long required = previous / 100 * extra + Math.ceilDiv(previous % 100 * extra, 100);
            if (state.threat.getOrDefault(best.token(), 0L) - previous < required) {
                return current;
            }
        }
        state.threat.putIfAbsent(best.token(), 1L);
        return best;
    }

    /**
     * Validate perception, area, protection and a route to a legal attack cell.
     * @param field exact current area
     * @param resident NPC and its habitat
     * @param visit candidate opponent
     * @return whether the opponent is a legal reachable choice now
     */
    private boolean eligible(Field field, Resident resident, Visit visit) {
        Cell from = cell(resident.npc());
        Cell to = visit.location().cell();
        return perceives(field, resident, visit) && (NpcHabitat.distance(from, to) <= strikeRange(resident.npc())
                || approach(field, resident, to).isPresent());
    }

    /**
     * Retain a selected opponent through short occupancy stalls only while the normal access rules still permit the fight.
     * @param field current terrain and authorized occupants
     * @param resident actor and its current habitat
     * @param visit exact selected opponent
     * @return whether the living opponent is still visible and legally eligible by geometry
     */
    private boolean perceives(Field field, Resident resident, Visit visit) {
        Cell from = cell(resident.npc());
        Cell to = visit.location().cell();
        return visit.player().combatVitals().alive() && resident.placement().habitat().contains(resident.placement().position(), from)
                && resident.placement().habitat().contains(resident.placement().position(), to)
                && NpcHabitat.distance(from, to) <= resident.profile().sight() && field.area.map().allowsHarm(from, to)
                && field.area.clearLine(from, to);
    }

    /**
     * Pick a shortest available approach without occupying the target's cell or crossing protected cells.
     * @param field current occupancy and terrain
     * @param resident NPC with a bounded territory
     * @param target legal opponent cell
     * @return first step of a usable path
     */
    private Optional<Cell> approach(Field field, Resident resident, Cell target) {
        return approachRoute(field, resident, target).filter(route -> !route.isEmpty()).map(java.util.Deque::getFirst);
    }

    /**
     * Separate an unreachable goal from an incomplete search that exhausted its work budget.
     * @param field current terrain and authorized occupancy
     * @param resident moving opponent
     * @param target legal opposing cell
     * @return ordinary bounded route outcome
     */
    private Optional<java.util.Deque<Cell>> approachRoute(Field field, Resident resident, Cell target) {
        return GridMovement.routeTo(cell(resident.npc()), cell -> !cell.equals(target)
                        && NpcHabitat.distance(cell, target) <= strikeRange(resident.npc())
                        && field.area.map().allowsHarm(cell, target) && field.area.clearLine(cell, target),
                cell -> available(field, resident, cell, false, true));
    }

    /**
     * Check available ground/air traversal in the authored habitat.
     * @param field current area
     * @param resident NPC with authored bounds
     * @param cell requested step
     * @param airborne whether it can ignore physical occupants
     * @param hostile whether protected terrain is forbidden
     * @return whether traversal is legal
     */
    private boolean available(Field field, Resident resident, Cell cell, boolean airborne, boolean hostile) {
        return resident.placement().habitat().contains(resident.placement().position(), cell)
                && (!hostile || !field.area.map().isProtected(cell)) && field.open(cell, resident.npc(), airborne);
    }

    /**
     * Recruit at most the initial actor's configured number of compatible, visible helpers.
     * A returning actor is unavailable through {@link Npc#vulnerable()}. Check prior withdrawals and
     * other active fights before counting a candidate against the caller's remaining places.
     * @param field current actors and terrain
     * @param origin actor independently starting a fight
     * @param state its private encounter state
     * @param opponent target also reachable to recruited helpers
     */
    private void enlist(Field field, Resident origin, Encounter state, Visit opponent) {
        if (state.called || origin.profile().helpers() == 0) {
            return;
        }
        state.called = true;
        field.residents.values().stream().filter(other -> other != origin && other.rule() != null
                && other.profile().packMember() && other.npc().vulnerable() && other.npc().motion() != Motion.RESTING
                && !excludes(other.npc().npcId(), opponent)
                && NpcHabitat.distance(cell(origin.npc()), cell(other.npc())) <= origin.profile().callRadius()
                && field.area.clearLine(cell(origin.npc()), cell(other.npc())) && eligible(field, other, opponent))
                .filter(other -> {
                    Encounter peer = encounters.get(other.npc().npcId());
                    return peer == null || (!peer.lostTarget && peer.target == null && peer.threat.isEmpty());
                }).limit(origin.profile().helpers()).forEach(other -> {
                    Encounter peer = encounters.computeIfAbsent(other.npc().npcId(), ignored -> new Encounter());
                    peer.threat.put(opponent.token(), 1L);
                    peer.called = true;
                });
    }

    /**
     * Move up to one confirmed step toward a reachable opponent.
     * @param field current terrain and players
     * @param resident actor in pursuit
     * @param target exact current opponent
     * @param step current simulation step
     * @param state current encounter and blockage count
     * @return whether a correction consumed this movement opportunity
     */
    private boolean chase(Field field, Resident resident, Encounter state, Visit target, long step) {
        Npc npc = resident.npc();
        Cell position = cell(npc);
        if (inStrikeRange(field, npc, target)) {
            state.blocked = 0;
        } else if (step % movementInterval(resident) == 0) {
            Cell goal = target.location().cell();
            var route = approachRoute(field, resident, goal);
            if (route.isPresent() && !route.orElseThrow().isEmpty()) {
                position = route.orElseThrow().getFirst();
                state.blocked = 0;
            } else if (route.isPresent() && ++state.blocked == CORRECTION_THRESHOLD) {
                var repair = correct(field, resident, goal, true);
                corrections.record(step, position, npc.npcId(), true, repair.isPresent());
                state.blocked = 0;
                if (repair.isPresent()) {
                    npc.confirmMotion(repair.orElseThrow(), Motion.CHASING, npc.waypoint(), step);
                } else {
                    state.clear();
                    npc.confirmMotion(position, Motion.RETURNING, npc.waypoint(), step);
                }
                return true;
            }
        }
        npc.confirmMotion(position, Motion.CHASING, npc.waypoint(), step);
        return false;
    }

    /**
     * Choose a legal nearby correction at the target or home without crossing hard terrain or protection boundaries.
     * @param field current ground, gates and people
     * @param resident actor with its exact habitat
     * @param goal selected opponent or required home
     * @param chase whether the result must be a lawful attack position
     * @return nearest admissible correction, or empty when the safe checks deny it
     */
    private Optional<Cell> correct(Field field, Resident resident, Cell goal, boolean chase) {
        Npc npc = resident.npc();
        Cell from = cell(npc);
        if (!field.area.map().terrain().isWalkable(from) || !field.area.map().terrain().isWalkable(goal)) {
            return Optional.empty();
        }
        int range = chase ? strikeRange(npc) : 1;
        var choices = new ArrayList<Cell>();
        for (int y = goal.y() - range; y <= goal.y() + range; y++) {
            for (int x = goal.x() - range; x <= goal.x() + range; x++) {
                var cell = new Cell(x, y);
                if (NpcHabitat.distance(cell, goal) <= range && NpcHabitat.distance(cell, goal) < NpcHabitat.distance(from, goal)
                        && (!chase || !cell.equals(goal)) && available(field, resident, cell, false, true)
                        && field.area.map().allowsHarm(from, cell) && field.area.clearLine(from, cell)
                        && (!chase || field.area.map().allowsHarm(cell, goal) && field.area.clearLine(cell, goal))) {
                    choices.add(cell);
                }
            }
        }
        return choices.stream().min(Comparator.comparingLong((Cell cell) -> NpcHabitat.distance(from, cell))
                .thenComparingInt(Cell::y).thenComparingInt(Cell::x));
    }

    /**
     * Export only the current and previous hour's anonymous correction totals.
     * @param step latest local simulation step
     * @return anonymized CSV diagnostic body
     */
    String corrections(long step) {
        return corrections.export(step);
    }

    /**
     * Check protected segments and current gates before scheduling a free-range NPC strike.
     * @param field area and occupancy
     * @param npc actor
     * @param target opponent
     * @return whether the current positions allow a response
     */
    private boolean inStrikeRange(Field field, Npc npc, Visit target) {
        Cell from = cell(npc);
        Cell to = target.location().cell();
        return !npc.motion().airborne() && NpcHabitat.distance(from, to) <= strikeRange(npc)
                && field.area.map().allowsHarm(from, to) && field.area.clearLine(from, to);
    }

    /**
     * Clear hostile effects while returning and refill fully only after a physically valid arrival.
     * @param field current terrain and actors
     * @param resident returning NPC
     * @param state NPC's transient encounter state
     * @param step current simulation step after combat accounting
     * @param now authoritative wall clock for the next recovery deadline
     */
    private void returnHome(Field field, Resident resident, Encounter state, long step, Instant now) {
        Npc npc = resident.npc();
        Cell from = cell(npc);
        Cell home = resident.placement().position();
        Cell next = from;
        var profile = resident.profile().hunt();
        int returnInterval = Math.max(movementInterval(resident), profile.map(NpcHuntProfile::returnSteps).orElse(0));
        if (!from.equals(home) && step % returnInterval == 0
                && field.area.map().terrain().isWalkable(home) && field.area.map().terrain().isWalkable(from)) {
            var path = GridMovement.route(from, home, cell -> field.open(cell, npc, false));
            if (path.isPresent() && !path.orElseThrow().isEmpty()) {
                next = path.orElseThrow().getFirst();
                state.blocked = 0;
            } else if (path.isPresent() && ++state.blocked == CORRECTION_THRESHOLD) {
                var repaired = correct(field, resident, home, false);
                corrections.record(step, from, npc.npcId(), false, repaired.isPresent());
                next = repaired.orElse(from);
                state.blocked = 0;
            }
        }
        if (next.equals(home) && field.open(home, npc, false)) {
            npc.setHealth(npc.maxHealth());
            rest(npc, next, resident.profile(), state, step, now);
            state.departed.clear();
            state.lostTarget = false;
            state.blocked = 0;
        } else {
            npc.confirmMotion(next, Motion.RETURNING, npc.waypoint(), step);
            if (profile.isPresent()) {
                regenerate(npc, profile.orElseThrow(), now);
            } else if (step % STEPS_PER_SECOND == 0) {
                healReturning(npc, 25);
            }
        }
    }

    /**
     * Start one exact rest interval at a confirmed home cell for a returning or replacement actor.
     * @param npc exact NPC now occupying its home
     * @param home checked home cell
     * @param profile current actor's already-validated registered settings
     * @param encounter private transient state for this identity
     * @param step current combat step
     * @param now authoritative wall clock
     */
    private static void rest(Npc npc, Cell home, NpcFieldRule.Profile profile, Encounter encounter, long step, Instant now) {
        npc.confirmMotion(home, Motion.RESTING, 0, step);
        if (profile.hunt().isPresent()) {
            schedule(npc, NpcHuntTiming.Kind.REST, now, profile.hunt().orElseThrow().restSeconds());
        } else {
            encounter.restUntil = step + REST_STEPS;
        }
    }

    /**
     * Heal only once on a due authored return interval. Time spent outside an active area cannot queue extra ticks.
     * @param npc exact still-returning actor
     * @param profile its captured hunt settings
     * @param now authoritative wall clock
     */
    private static void regenerate(Npc npc, NpcHuntProfile profile, Instant now) {
        if (profile.regenPercent() == 0) {
            return;
        }
        var next = npc.huntTiming().orElseGet(() -> schedule(npc, NpcHuntTiming.Kind.REGENERATION, now, profile.regenSeconds()));
        if (!now.isBefore(next.dueAt())) {
            healReturning(npc, profile.regenPercent());
            schedule(npc, NpcHuntTiming.Kind.REGENERATION, now, profile.regenSeconds());
        }
    }

    /**
     * Increase returning health by a bounded fraction without exceeding the confirmed maximum.
     * @param npc exact returning actor
     * @param percent positive proportion of maximum health
     */
    private static void healReturning(Npc npc, int percent) {
        npc.setHealth((int) Math.min(npc.maxHealth(), npc.health() + Math.max(1L, npc.maxHealth() * (long) percent / 100)));
    }

    /**
     * Save the deadline on its exact actor so reopening the area does not restart this interval.
     * @param npc bound owner of the timer
     * @param kind authorized current motion phase
     * @param now original scheduling instant
     * @param seconds configured bounded duration
     * @return deadline that was published on the owner
     */
    private static NpcHuntTiming schedule(Npc npc, NpcHuntTiming.Kind kind, Instant now, int seconds) {
        var timing = NpcHuntTiming.after(kind, now, seconds);
        npc.confirmHuntTiming(timing);
        return timing;
    }

    /**
     * Apply a non-combat patrol, landing or harmless display intent.
     * @param field area and confirmed actors
     * @param resident exact NPC in its placement
     * @param intent registered decision
     * @param step current logical step
     */
    private void idle(Field field, Resident resident, NpcFieldRule.Intent intent, long step) {
        Npc npc = resident.npc();
        Cell from = cell(npc);
        switch (intent) {
            case LAND -> npc.confirmMotion(from, Motion.LANDING, npc.waypoint(), step);
            case FIRE -> npc.confirmMotion(from, Motion.FIRE, npc.waypoint(), step);
            case PATROL, FLY -> {
                boolean fly = intent == NpcFieldRule.Intent.FLY;
                List<Cell> waypoints = resident.placement().habitat().patrol();
                if (!waypoints.isEmpty()) {
                    int index = npc.waypoint() % waypoints.size();
                    Cell destination = waypoints.get(index);
                    Cell next = nextStep(field, resident, from, destination, fly).orElse(from);
                    int future = next.equals(destination) ? (index + 1) % waypoints.size() : index;
                    npc.confirmMotion(next, fly ? Motion.FLYING : Motion.PATROL, future, step);
                }
            }
            case WAIT -> {
                if (npc.motion() != Motion.RESTING) {
                    npc.confirmMotion(from, Motion.IDLE, npc.waypoint(), step);
                }
            }
            case RETURN, CHASE -> throw new IllegalStateException("Encounter intent requires an opponent or home");
        }
    }

    /**
     * Return the first usable cardinal patrol or home step.
     * @param field area and physical occupancy
     * @param resident moving NPC
     * @param from current confirmed cell
     * @param to requested waypoint
     * @param fly whether ground occupants can be passed over
     * @return first step of the route, empty if unavailable or reached
     */
    private Optional<Cell> nextStep(Field field, Resident resident, Cell from, Cell to, boolean fly) {
        return GridMovement.route(from, to, cell -> available(field, resident, cell, fly, false))
                .filter(route -> !route.isEmpty()).map(java.util.Deque::getFirst);
    }

    /**
     * Check both respawn clocks and replenish only the current defended placement at its free home.
     * @param field area and present occupants
     * @param resident defeated placement occupant
     * @param step current logical step
     * @param now authoritative real time
     * @param templates prepared templates from the current map
     * @param groups active caller-supplied group IDs
     */
    private void replaceIfDue(Field field, Resident resident, long step, Instant now,
                              Map<String, NpcTemplate> templates, Map<String, String> groups) {
        Npc npc = resident.npc();
        NpcPlacement placement = resident.placement();
        Respawn policy = placement.habitat().respawn();
        UUID successor;
        switch (policy.kind()) {
            case FIXED -> {
                field.area.markFixedNpcWait(npc, now);
                var wait = field.area.npcWait(placement.id()).orElseThrow();
                successor = now.isBefore(wait.dueAt()) ? null : wait.successor();
            }
            case HUNT -> {
                HuntWait wait = waiting.computeIfAbsent(npc.npcId(), ignored ->
                        new HuntWait(step, step + policy.seconds() * STEPS_PER_SECOND, UUID.randomUUID()));
                long units = Math.max(1L, huntingUnits(field, policy.huntArea(), step, groups));
                long eligible = wait.started + Math.max(policy.minimumSeconds() * STEPS_PER_SECOND,
                        (policy.seconds() * STEPS_PER_SECOND + units - 1) / units);
                wait.due = Math.min(wait.due, eligible);
                successor = step >= wait.due ? wait.successor : null;
            }
            case NONE -> successor = null;
            default -> throw new IllegalStateException("Unknown NPC respawn policy");
        }
        NpcTemplate template = templates.get(placement.id());
        if (successor != null && template != null && field.open(placement.position(), npc, false)) {
            field.area.replaceNpc(npc, template, successor).ifPresent(replacement -> {
                waiting.remove(npc.npcId());
                rule(replacement).ifPresent(replacementRule -> rest(replacement, placement.position(),
                        replacementRule.profile(replacement.behavior().orElseThrow().reference().parameters()),
                        encounters.computeIfAbsent(successor, ignored -> new Encounter()), step, now));
            });
        }
    }

    /**
     * Count distinct eligible groups and solo hunters currently in the named area's habitats.
     * @param field exact current area and participating visits
     * @param region named authored hunt region
     * @param step simulation time limiting recent releases
     * @param groups canonical group IDs by player
     * @return distinct eligible hunting units
     */
    private long huntingUnits(Field field, String region, long step, Map<String, String> groups) {
        Map<UUID, Long> releases = recent.getOrDefault(region, Map.of());
        List<NpcPlacement> habitats = field.area.map().npcPlacements().stream()
                .filter(item -> item.habitat().respawn().huntArea().equals(region)).toList();
        return field.members.values().stream().filter(visit -> visit.player().combatVitals().alive()
                && releases.containsKey(visit.token()) && step - releases.get(visit.token()) < HUNT_WINDOW
                && habitats.stream().anyMatch(placement -> placement.habitat().contains(placement.position(), visit.location().cell())))
                .map(visit -> groups.containsKey(visit.playerId()) ? "group:" + groups.get(visit.playerId()) : visit.playerId())
                .distinct().count();
    }

    /**
     * Accumulate nonnegative threat without overflowing in an unusually long encounter.
     * @param previous recorded total
     * @param amount added effective units
     * @return bounded new total
     */
    private static long addThreat(long previous, long amount) {
        return previous + Math.min(amount, Long.MAX_VALUE - previous);
    }

    /**
     * Read the confirmed position of a placed actor.
     * @param npc placed actor
     * @return confirmed cell
     */
    private static Cell cell(Npc npc) {
        return npc.placement().orElseThrow().position();
    }

    /**
     * One lawful release against a placed NPC.
     * @param npc exact NPC UUID
     * @param player exact responsible visit token
     * @param damage effective credited damage
     * @param provocation whether the release forced target choice
     */
    record Strike(UUID npc, UUID player, int damage, boolean provocation) {
    }

    /**
     * One effective healing share credited after accounting.
     * @param player responsible visit token
     * @param recipient healed visit token
     * @param amount actual health saved or restored
     */
    record Healing(UUID player, UUID recipient, int amount) {
    }

    /**
     * Healing assigned to one currently engaged opponent.
     * @param npc engaged NPC identity
     * @param player healer's exact token
     * @param amount effective share credited to this encounter
     */
    record HealingCredit(UUID npc, UUID player, int amount) {
    }

    /**
     * A later hostile response requiring revalidation at release.
     * @param npc exact NPC identity
     * @param player exact target visit token
     */
    record Swing(UUID npc, UUID player) {
    }

    /**
     * A lawful provocation that obtained or renewed the confirmed target binding.
     * @param npc provoked NPC identity
     * @param player selected visit token
     */
    record Provocation(UUID npc, UUID player) {
    }

    /**
     * Result of the NPC phase, while externally visible combat events remain separate.
     * @param swings due responses to carry into the next combat step
     * @param healing effective healing shares assigned to active encounters
     * @param provocations confirmed provocation effects
     */
    record Tick(List<Swing> swings, List<HealingCredit> healing, List<Provocation> provocations) {
    }

    /**
     * Resolved placement and optional field rule for one NPC.
     * @param npc exact placed actor
     * @param placement current authored placement
     * @param rule optional registered movement behavior
     * @param profile applied profile, null for a legacy stationary actor
     */
    private record Resident(Npc npc, NpcPlacement placement, NpcFieldRule rule, NpcFieldRule.Profile profile) {
        /**
         * Resolve the live rule and validated parameters of one placed actor.
         * @param area owning area with the current map definition
         * @param npc actor with its exact saved behavior reference
         * @return validated observation input
         */
        private static Resident of(Area area, Npc npc) {
            NpcPlacement placement = area.npcPlacement(npc.placement().orElseThrow().id());
            NpcFieldRule rule = NpcEncounters.rule(npc).orElse(null);
            return new Resident(npc, placement, rule, rule == null ? null
                    : rule.profile(npc.behavior().orElseThrow().reference().parameters()));
        }
    }

    /** Confirmed current participants, geometry and placed NPCs for one resolution phase. */
    private static final class Field {
        /** Current area. */
        private final Area area;
        /** Exact active visits participating in this step. */
        private final Map<UUID, Visit> members;
        /** Current living player cells, excluding NPCs checked directly from the area. */
        private final Set<Cell> occupied;
        /** Placed NPCs in area publication order. */
        private final Map<UUID, Resident> residents = new LinkedHashMap<>();

        /**
         * Read membership and occupancy under the existing area and visit locks.
         * @param area exact live area
         * @param participants eligible visits for this step
         * @param occupants current physical occupants including newer visits
         */
        private Field(Area area, List<Visit> participants, List<Visit> occupants) {
            this.area = area;
            members = participants.stream().collect(Collectors.toMap(Visit::token, Function.identity(),
                    (first, duplicate) -> first, LinkedHashMap::new));
            occupied = occupants.stream().filter(visit -> visit.player().combatVitals().alive())
                    .map(visit -> visit.location().cell()).collect(Collectors.toUnmodifiableSet());
            area.npcs().stream().filter(npc -> npc.placement().isPresent())
                    .forEach(npc -> residents.put(npc.npcId(), Resident.of(area, npc)));
        }

        /**
         * Check area terrain, gates and current physical occupancy.
         * @param cell checked cell
         * @param except the actor moving on its own square
         * @param airborne whether this actor presently ignores ground occupancy
         * @return whether the cell permits arrival
         */
        private boolean open(Cell cell, Npc except, boolean airborne) {
            return area.isCellOpen(cell) && (airborne || (!occupied.contains(cell) && !area.blocksNpc(cell, except)));
        }
    }

    /** Transient combat and rest state for one exact NPC identity. */
    private static final class Encounter {
        /** Identified offenders already issued a personal incident in this attempt. */
        private final Set<String> reported = new HashSet<>();
        /** Shared authoritative key of this attempt, allocated only for a recognized offence. */
        private UUID incidentAttempt;
        /** Most recent recognized offence against a resident without a separate fight lifecycle. */
        private long staticIncidentStep;
        /** Threat amounts by exact current player visit. */
        private final Map<UUID, Long> threat = new LinkedHashMap<>();
        /** Player identities that left the area during this attempt. */
        private final Set<String> departed = new HashSet<>();
        /** Currently selected exact target. */
        private UUID target;
        /** Voluntary departure requires continued old threat or a complete return and reset. */
        private boolean lostTarget;
        /** Forced target until the exclusive deadline. */
        private UUID forced;
        /** Exclusive step of provocation. */
        private long forceUntil;
        /** Next normal response step. */
        private long nextSwing;
        /** Exclusive end of a legacy actor's passive period on this loaded logical clock. */
        private long restUntil;
        /** Whether the encounter has already used its call or was recruited. */
        private boolean called;
        /** Failed active movement opportunities for the selected target or home. */
        private int blocked;

        /** End the encounter and discard its transient hostile effects and bindings. */
        private void clear() {
            threat.clear();
            reported.clear();
            incidentAttempt = null;
            target = null;
            forced = null;
            forceUntil = 0;
            nextSwing = 0;
            called = false;
            blocked = 0;
        }
    }

    /** Transient simulation clock and reserved successor of a hunted placement. */
    private static final class HuntWait {
        /** Exact starting step of this wait in this area load. */
        private final long started;
        /** Deadline may move earlier as lawful hunters contribute and never moves later. */
        private long due;
        /** Identity for the next local replacement. */
        private final UUID successor;

        /**
         * Start a fresh wait when an affected actor dies or is first seen dead after reload.
         * @param started current simulation step
         * @param due original deadline
         * @param successor identity reserved during this loaded wait
         */
        private HuntWait(long started, long due, UUID successor) {
            this.started = started;
            this.due = due;
            this.successor = successor;
        }
    }
}
