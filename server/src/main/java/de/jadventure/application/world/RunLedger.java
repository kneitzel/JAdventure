package de.jadventure.application.world;

import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.reward.NpcDefeat;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Stage authored private-run progress as part of confirmed victory booking.
 *
 * <p>Resolve the run rules from the loaded area's map and validate the referenced entries, gates and stages. A
 * qualifying defeat can prepare a gate change in the detached area candidate and an updated run book for the caller's
 * atomic commit. {@link RewardService} owns that commit and {@link RunService} owns run admission and termination.</p>
 */
final class RunLedger {
    /** All commands operate on explicit detached snapshots. */
    private RunLedger() { }

    /**
     * Restore current private map configuration independently of any booked run.
     * @param persistence ordinary attribute loader
     * @param map exact offline map address
     * @return originally configured entrance and stages, if present
     * @throws IOException if a saved catalogue cannot be restored
     */
    static Optional<RunDefinition> definition(Persistence persistence, String map) throws IOException {
        List<RunDefinition> definitions;
        try {
            RunCatalog catalog = persistence.load(RunCatalog.ADDRESS);
            definitions = catalog.definitions();
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
        return definitions.stream().filter(definition -> definition.mapId().equals(map)).findFirst();
    }

    /**
     * Stage a required milestone only from the actual original defeated exemplar in this load.
     * The caller holds the area, reward and private booking monitors in that order.
     * @param persistence shared snapshot loader
     * @param live actual original area
     * @param candidate detached copy receiving the stage's exact shared change
     * @param areaId actual area address
     * @param defeat original witnessed NPC defeat
     * @param now time used for this confirmed victory
     * @return changed index or suppression of an already paid milestone
     * @throws IOException if saved configuration or the index cannot be read
     */
    static StageResult stage(Persistence persistence, Area live, Area candidate, AreaId areaId, NpcDefeat defeat, Instant now)
            throws IOException {
        if (!(live instanceof Instance)) {
            return StageResult.ORDINARY;
        }
        RunBook book = persistence.runBook();
        var bound = book.run(areaId);
        if (bound.isEmpty()) {
            return StageResult.ORDINARY;
        }
        var run = bound.orElseThrow();
        if (!run.openAt(now)) {
            return new StageResult(null, true, 0, Set.of());
        }
        var definition = definition(persistence, run.mapId());
        if (definition.isEmpty()) {
            return StageResult.ORDINARY;
        }
        var options = definition.orElseThrow();
        validate(options, live);
        String placement = defeat.placement().isEmpty() ? live.npcs().stream().filter(npc -> npc.npcId().equals(defeat.npc()))
                .flatMap(npc -> npc.placement().stream()).map(de.jadventure.business.world.npc.Npc.Placement::id).findFirst().orElse("")
                : defeat.placement();
        var stage = options.stages().stream().filter(rule -> rule.placement().equals(placement)).findFirst();
        if (stage.isEmpty()) {
            return StageResult.ORDINARY;
        }
        var milestone = stage.orElseThrow();
        if (run.objectives().contains(milestone.placement())) {
            return new StageResult(null, true, 0, Set.of());
        }
        int bonus = 0;
        Set<String> removed = Set.of();
        if (milestone.boss() && run.attempt().filter(attempt -> attempt.boss().equals(defeat.npc())).isPresent()
                && run.attempt().orElseThrow().encounter().isPresent()) {
            var attempt = run.attempt().orElseThrow();
            var encounter = attempt.encounter().orElseThrow();
            var bodies = BossEncounters.ownedSummons((Instance) live, attempt.id());
            var defeated = bodies.stream().filter(body -> body.health() == 0)
                    .map(body -> body.summon().orElseThrow().slot()).collect(Collectors.toSet());
            bonus = encounter.rule().summons().stream().filter(slot -> defeated.contains(slot.id()))
                    .mapToInt(de.jadventure.business.world.dungeon.BossEncounter.Summon::experience).sum();
            removed = live.npcs().stream().filter(body -> body.summon()
                    .filter(owner -> owner.attempt().equals(attempt.id()) || owner.dormant()).isPresent())
                    .map(body -> body.placement().orElseThrow().id()).collect(Collectors.toUnmodifiableSet());
            BossEncounters.restoreGate((Instance) candidate, encounter, now);
            ((Instance) candidate).stageSummons(java.util.List.of(), removed);
        }
        if (!milestone.opens().isEmpty()) {
            candidate.setGateOpen(milestone.opens(), true, now);
        }
        var required = options.stages().stream().map(RunDefinition.Stage::placement).collect(Collectors.toSet());
        var confirmed = run.confirm(milestone.placement(), required, now.plusSeconds(options.limits().exit()));
        if (milestone.boss()) {
            confirmed = confirmed.attempt(Optional.empty());
        }
        return new StageResult(book.update(confirmed), false, bonus, removed);
    }

    /**
     * Check definition references against the one current offline map used by this area.
     * @param definition catalogued instance rules
     * @param area the current map load
     * @throws IllegalArgumentException if the configuration references invalid entries, gates or placements
     */
    static void validate(RunDefinition definition, Area area) {
        var map = area.map();
        if (!map.id().equals(definition.mapId()) || map.entry(definition.entry()).isEmpty()) {
            throw new IllegalArgumentException("Private run arrival is not configured in the current map");
        }
        for (var door : definition.doors()) {
            if (!map.gates().containsKey(door.gate())) {
                throw new IllegalArgumentException("Private run door is not configured in the current map");
            }
        }
        for (var stage : definition.stages()) {
            var bossSite = area.npcPlacement(stage.placement());
            stage.encounter().ifPresent(encounter -> encounter.validateMap(map, bossSite.position(), gate -> definition.doors().stream()
                    .anyMatch(door -> door.gate().equals(gate) && door.personal())));
            if (!stage.opens().isEmpty() && (!map.gates().containsKey(stage.opens()) || definition.doors().stream()
                    .anyMatch(door -> door.gate().equals(stage.opens()) && door.personal()))) {
                throw new IllegalArgumentException("A run stage requires a shared gate");
            }
        }
    }

    /**
     * Optional stage root and ordinary payout authority for the same victory batch.
     * @param runs staged private index, or null for a victory without a milestone change
     * @param suppress whether this milestone already paid or the exact run is terminal
     * @param experience bounded award rolled into the one original boss victory
     * @param removed exact owned summon placements withdrawn by the completed boss
     */
    record StageResult(RunBook runs, boolean suppress, int experience, Set<String> removed) {
        /** Normal rewards for a victory outside private milestone rules. */
        private static final StageResult ORDINARY = new StageResult(null, false, 0, Set.of());
    }
}
