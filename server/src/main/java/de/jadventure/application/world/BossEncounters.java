package de.jadventure.application.world;

import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.dungeon.BossEncounter;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.dungeon.InstanceRun.Appearance;
import de.jadventure.business.world.dungeon.InstanceRun.Attempt;
import de.jadventure.business.world.dungeon.InstanceRun.EncounterState;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunDefinition.Stage;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.GridMovement;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Stage configured boss changes on one precise private instance and publish only a proven save.
 *
 * <p>Combat supplies an actual hostile contribution to start the attempt. The saved instance owns
 * gates and bodies. The private run owns the original policy, quiet deadline and confirmed summon
 * times. A reset finds bodies by the exact attempt and preserves separate authored inhabitants.</p>
 */
final class BossEncounters {
    /** Application callers provide the exact active area and the already guarded private booking. */
    private BossEncounters() { }

    /**
     * Confirm a configured first attack or advance one existing attempt.
     * @param persistence ordinary server snapshot and atomic booking service
     * @param visits exact current area participants
     * @param live private area held by the caller
     * @param book previously verified private run book
     * @param run original run in that book
     * @param stage configured boss milestone
     * @param boss exact live body for that placement
     * @param now trusted wall clock after resolving the combat phase
     * @param opening retained original hostile opening, or null when servicing an existing attempt
     * @param recoveryCells currently available recovery positions for an original defeated visit
     * @return identities whose prior combat effects must cease at a successful reset
     * @throws IOException if a planned encounter update cannot be proven durable
     */
    static Set<UUID> advance(Persistence persistence, PlayerVisits visits, Instance live, RunBook book, InstanceRun run,
                             Stage stage, Npc boss, Instant now, Opening opening,
                             Function<PlayerVisits.Visit, List<Cell>> recoveryCells) throws IOException {
        var original = run.attempt().orElse(null);
        var rule = original == null ? stage.encounter().orElse(null)
                : original.encounter().map(EncounterState::rule).orElse(null);
        if (rule == null || (original == null && (opening == null || !opening.boss().equals(boss.npcId())))
                || (original != null && !original.boss().equals(boss.npcId()))) {
            return Set.of();
        }
        boolean starting = original == null;
        var attempt = starting ? new Attempt(opening.id(), boss.npcId(), opening.at(),
                Optional.of(new EncounterState(rule, opening.gateWasOpen(), Optional.empty(), java.util.Map.of()))) : original;
        var state = attempt.encounter().orElseThrow();
        String gate = rule.gate();
        boolean closeGate = !gate.isEmpty() && live.isGateOpen(gate) && live.gateCanClose(gate, Instant.MIN);
        Instance candidate = starting || closeGate ? (Instance) persistence.copyArea(live) : null;
        if (closeGate) {
            candidate.setGateOpen(gate, false, now);
        }
        Instance checked = candidate == null ? live : candidate;
        var members = visits.encounterVisitors(run.area(), live);
        boolean active = boss.health() > 0 && members.stream()
                .anyMatch(visit -> eligible(checked, boss, rule, visit, recoveryCells));
        if (!active && state.quietUntil().filter(until -> !now.isBefore(until)).isPresent()) {
            return reset(persistence, visits, live, book, run, stage, attempt, now);
        }
        var quiet = active ? Optional.<Instant>empty() : state.quietUntil().or(() -> Optional.of(now.plusSeconds(rule.quietSeconds())));
        var appearances = new LinkedHashMap<>(state.summons());
        boolean readyToSpawn = active && rule.summons().stream()
                .anyMatch(slot -> due(slot, attempt, appearances, now) && free(checked, slot.home(), members, null));
        if (readyToSpawn && candidate == null) {
            candidate = (Instance) persistence.copyArea(live);
        }
        var changed = new LinkedHashSet<String>();
        if (starting) {
            var obsolete = candidate.npcs().stream().filter(npc -> npc.summon().filter(owner -> owner.dormant()
                    && (rule.reset() != BossEncounter.Reset.RESET || rule.summons().stream()
                    .noneMatch(slot -> sameDormantSlot(npc, owner, slot)))).isPresent())
                    .map(npc -> npc.placement().orElseThrow().id()).collect(java.util.stream.Collectors.toSet());
            candidate.stageSummons(List.of(), obsolete);
            changed.addAll(obsolete);
        }
        if (readyToSpawn) {
            changed.addAll(spawn(persistence, candidate, boss, attempt, members, appearances, now));
        }
        if (starting || closeGate || !quiet.equals(state.quietUntil()) || !changed.isEmpty()) {
            if (candidate != null) {
                candidate.stageEncounter();
            }
            var next = run.attempt(Optional.of(attempt.withEncounter(state.advance(quiet, appearances))));
            publish(persistence, visits, book, live, candidate, next, changed);
        }
        return Set.of();
    }

    /**
     * Preserve the original first confirmed contribution until its exact attempt is durable.
     * @param id reserved attempt ID reused if the first booking fails
     * @param boss exact living or newly defeated target of the original contribution
     * @param at authoritative wall time of that effect, which anchors all root summon timers
     * @param gateWasOpen original condition of the authored local gate
     */
    record Opening(UUID id, UUID boss, Instant at, boolean gateWasOpen) { }

    /**
     * Check a current visitor's position and lawful way to participate, or their still-authorized rescue.
     * @param area current checked instance
     * @param boss exact living encounter body
     * @param policy captured scope
     * @param visit originally admitted visitor on this area load
     * @param recoveryCells currently usable local recovery destinations, including recall at the current position
     * @return whether the visitor can keep the encounter from timing out
     */
    private static boolean eligible(Instance area, Npc boss, BossEncounter policy, PlayerVisits.Visit visit,
                                    Function<PlayerVisits.Visit, List<Cell>> recoveryCells) {
        Cell target = boss.placement().orElseThrow().position();
        var origins = visit.player().combatVitals().alive() ? List.of(visit.location().cell()) : recoveryCells.apply(visit);
        Predicate<Cell> reaches = cell -> near(cell, target) && area.clearCombatLine(cell, target);
        return origins.stream().filter(policy::contains).filter(cell -> area.map().allowsHarm(cell, target))
                .anyMatch(origin -> reaches.test(origin) || GridMovement.routeTo(origin, reaches,
                        cell -> policy.contains(cell) && area.isCellOpen(cell, visit.playerId()) && !area.blocksNpc(cell, null))
                        .filter(route -> !route.isEmpty()).isPresent());
    }

    /**
     * Use a lawful square adjacent to the boss instead of crossing its occupied square.
     * @param first confirmed approach square
     * @param second current boss square
     * @return whether the approach is next to or on that square
     */
    private static boolean near(Cell first, Cell second) {
        return Math.abs((long) first.x() - second.x()) + Math.abs((long) first.y() - second.y()) <= 1;
    }

    /**
     * Select only original unfilled summon slots whose real parent has appeared and whose home is free.
     * @param persistence ordinary checked template reader
     * @param area live instance held stable by the caller
     * @param boss exact original boss supplying the encounter level
     * @param attempt captured attempt and original policy
     * @param members all current exact occupants of this load
     * @param appearances detached spawn confirmations accumulated in authored order
     * @param now trusted wall-clock phase time
     * @return exact changed placement IDs, ordered so the old form is withdrawn before adoption
     * @throws IOException if a configured template cannot be resolved
     */
    private static Set<String> spawn(Persistence persistence, Instance area, Npc boss, Attempt attempt,
                                     List<PlayerVisits.Visit> members, LinkedHashMap<String, Appearance> appearances,
                                     Instant now) throws IOException {
        var changed = new LinkedHashSet<String>();
        for (var slot : attempt.encounter().orElseThrow().rule().summons()) {
            if (!due(slot, attempt, appearances, now) || !free(area, slot.home(), members, null)) {
                continue;
            }
            var waiting = area.npcs().stream().filter(body -> body.summon()
                    .filter(owner -> owner.dormant() && sameDormantSlot(body, owner, slot)).isPresent())
                    .findFirst();
            Npc summon;
            if (waiting.isPresent()) {
                summon = waiting.orElseThrow();
                String previous = summon.placement().orElseThrow().id();
                summon.adoptEncounter(attempt.id());
                area.stageSummons(List.of(summon), Set.of(previous));
                changed.add(previous);
            } else {
                NpcTemplate template = persistence.load(slot.template().replace(':', '/'));
                summon = Npc.atSummon(template, slot, attempt.id(), UUID.randomUUID(), boss.level());
                area.stageSummons(List.of(summon), Set.of());
            }
            appearances.put(slot.id(), new Appearance(summon.npcId(), now));
            changed.add(summon.placement().orElseThrow().id());
        }
        return changed;
    }

    /**
     * Check the exact parent confirmation and the original delay of an unfilled slot.
     * @param slot original configured summon
     * @param attempt captured attempt supplying the initial clock
     * @param appearances prior confirmed and currently staged parent appearances
     * @param now trusted wall clock of the current decision
     * @return whether the captured spawn delay has been reached
     */
    private static boolean due(BossEncounter.Summon slot, Attempt attempt, java.util.Map<String, Appearance> appearances, Instant now) {
        var parent = Optional.ofNullable(appearances.get(slot.parent()));
        var started = slot.parent().isEmpty() ? Optional.of(attempt.started()) : parent.map(Appearance::at);
        return !appearances.containsKey(slot.id()) && started.filter(at -> !now.isBefore(at.plusSeconds(slot.afterSeconds()))).isPresent();
    }

    /**
     * Check that a confirmed sheltered or detached body can actually use its home.
     * @param area exact relevant instance
     * @param home requested placement cell
     * @param members current living or defeated participants
     * @param ignore the body whose own existing occupancy is allowed, or null
     * @return whether the cell permits ground occupancy now
     */
    private static boolean free(Instance area, Cell home, List<PlayerVisits.Visit> members, Npc ignore) {
        return area.isCellOpen(home) && !area.blocksNpc(home, ignore)
                && members.stream().noneMatch(visit -> visit.player().combatVitals().alive() && visit.location().cell().equals(home));
    }

    /**
     * Check whether a dormant body still belongs to the same authored summon slot.
     * @param body dormant body from a reset
     * @param owner original encounter ownership
     * @param slot current candidate for adoption
     * @return whether the template, home and slot agree
     */
    private static boolean sameDormantSlot(Npc body, Npc.Summoned owner, BossEncounter.Summon slot) {
        return body.templateId().equals(slot.template()) && owner.slot().equals(slot.id()) && owner.home().equals(slot.home());
    }

    /**
     * Reset only the boss and bodies owned by the original attempt, preserving the original private run ledger.
     * @param persistence checked snapshot and booking service
     * @param visits exact area visitor registry
     * @param live current owned instance
     * @param book previously read complete private book
     * @param run original run containing the attempt
     * @param stage exact authored placement of the boss
     * @param attempt original active attempt whose previous phase must stop
     * @param now authoritative reset time
     * @return retired exact combat targets, including bodies returned under their original identities
     * @throws IOException if the reset cannot be durably applied
     */
    static Set<UUID> reset(Persistence persistence, PlayerVisits visits, Instance live, RunBook book, InstanceRun run,
                           Stage stage, Attempt attempt, Instant now) throws IOException {
        var state = attempt.encounter().orElseThrow();
        var rule = state.rule();
        var candidate = (Instance) persistence.copyArea(live);
        restoreGate(candidate, state, now);
        var changed = new LinkedHashSet<String>();
        var retired = new LinkedHashSet<UUID>();
        Npc boss = candidate.npcs().stream().filter(npc -> npc.npcId().equals(attempt.boss()) && npc.health() > 0)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("The original boss must be alive before reset"));
        retired.add(boss.npcId());
        changed.add(stage.placement());
        var members = visits.encounterVisitors(run.area(), live);
        var placement = candidate.npcPlacement(stage.placement());
        NpcTemplate template = persistence.load(placement.templateId().replace(':', '/'));
        if (rule.reset() == BossEncounter.Reset.RECREATE) {
            var replacement = candidate.recreateEncounterBoss(stage.placement(), template);
            if (!free(candidate, placement.position(), members, replacement)) {
                replacement.confirmMotion(placement.position(), Npc.Motion.WAITING, 0);
            }
        } else {
            boss.resetEncounterBody(placement.position(), template, !free(candidate, placement.position(), members, boss));
        }
        for (Npc body : ownedSummons(candidate, attempt.id())) {
            var slot = body.placement().orElseThrow().id();
            changed.add(slot);
            retired.add(body.npcId());
            if (rule.reset() == BossEncounter.Reset.RESET) {
                var home = body.summon().orElseThrow().home();
                NpcTemplate definition = persistence.load(body.templateId().replace(':', '/'));
                body.resetEncounterBody(home, definition, true);
                body.waitForEncounter();
            } else {
                candidate.stageSummons(List.of(), Set.of(slot));
            }
        }
        candidate.stageEncounter();
        publish(persistence, visits, book, live, candidate, run.attempt(Optional.empty()), changed);
        return Set.copyOf(retired);
    }

    /**
     * Retrieve only bodies created under this attempt, independently of their ordinary NPC behavior.
     * @param area exact detached or current instance
     * @param attempt original owner of the bodies
     * @return all present summoned bodies, including those already defeated but still in the area
     */
    static List<Npc> ownedSummons(Instance area, UUID attempt) {
        return area.npcs().stream().filter(npc -> npc.summon().filter(value -> value.attempt().equals(attempt)).isPresent()).toList();
    }

    /**
     * Restore the gate only if this original attempt took authority to close it.
     * @param candidate checked detached instance
     * @param state original captured gate and policy
     * @param now authoritative wall clock for gate observations
     */
    static void restoreGate(Instance candidate, EncounterState state, Instant now) {
        String gate = state.rule().gate();
        if (!gate.isEmpty()) {
            candidate.setGateOpen(gate, state.gateWasOpen(), now);
        }
    }

    /**
     * Commit the original run and changed instance together, resolving an ambiguous acknowledgment by reading both.
     * @param persistence ordinary checked batch service
     * @param visits registry responsible for withdrawing an uncertain live load
     * @param book previously read private directory
     * @param live original exact managed instance
     * @param candidate detached instance mutation, or null for a deadline-only change
     * @param next exact run record to confirm
     * @param changed precise set of affected occupants
     * @throws IOException if the decision cannot be proven or committed
     */
    private static void publish(Persistence persistence, PlayerVisits visits, RunBook book, Instance live, Instance candidate,
                                InstanceRun next, Set<String> changed) throws IOException {
        try {
            persistence.commitPrivate(book.update(next), candidate, null);
        } catch (IOException failed) {
            boolean confirmed;
            try {
                confirmed = persistence.runBook().run(next.area()).filter(value -> value.attributes().equals(next.attributes())).isPresent()
                        && (candidate == null || persistence.snapshot(persistence.<Instance>load(PersistenceId.getId(candidate)))
                        .equals(persistence.snapshot(candidate)));
            } catch (IOException | RuntimeException unreadable) {
                visits.withdrawEncounterLoad(live);
                var uncertain = new TravelService.UncertainCommit(failed);
                uncertain.addSuppressed(unreadable);
                throw uncertain;
            }
            if (!confirmed) {
                throw failed;
            }
        }
        if (candidate != null) {
            live.publishEncounter(candidate, changed);
        }
    }
}
