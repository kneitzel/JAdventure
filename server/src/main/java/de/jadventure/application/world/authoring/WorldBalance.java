package de.jadventure.application.world.authoring;

import de.jadventure.application.world.CareerService;
import de.jadventure.application.world.CombatService;
import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.RewardService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatActions;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.application.world.Store;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.PrintStream;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Inspect comparable authored values and run isolated game probes before publication.
 *
 * <p>A balance comparison uses the active and candidate catalogs as its two fixed inputs. The fight probe uses a
 * selected authored setup with ordinary V2 movement, combat and rewards. The resulting observations help evaluate the
 * candidate without altering the active world.</p>
 */
final class WorldBalance {
    /** Fixed time origin for author simulations, including reward and respawn clocks. */
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    /** Select the real kit granted to a newly confirmed permanent class. */
    static final String CLASS_STARTER = "class-starter";
    /** A run times out after 600 server steps, or 30 seconds. */
    private static final int TIME_LIMIT = 600;
    /** Maximum runs per class for one command. */
    private static final int MAX_RUNS = 8;

    /** Prevent instantiation. */
    private WorldBalance() {
    }

    /**
     * Reject a new or changed NPC definition or novel placement without a checked budget.
     * Existing legacy templates and placements remain readable and portable unchanged.
     * @param original prior checked state used as the review basis
     * @param candidate new checked world ready for comparison or publication
     * @throws IOException if a changed opponent or placement lacks an approved budget
     */
    static void checkPublication(WorldCatalog original, WorldCatalog candidate) throws IOException {
        var prior = new HashMap<UUID, WorldDefinition>();
        original.definitions().forEach(definition -> prior.put(definition.identity(), definition));
        var oldTemplateIds = new HashMap<String, String>();
        for (WorldDefinition definition : candidate.definitions()) {
            var before = prior.get(definition.identity());
            if (before != null && before.address().objectType() == NpcTemplate.class
                    && definition.address().objectType() == NpcTemplate.class) {
                oldTemplateIds.put(definition.address().value(), before.address().value());
            }
        }
        var previous = new Persistence(original.newIsolatedStore());
        var next = new Persistence(candidate.newIsolatedStore());
        for (WorldDefinition definition : candidate.definitions()) {
            var address = definition.address();
            var matched = prior.get(definition.identity());
            if (address.objectType() == NpcTemplate.class && changesNpc(original, candidate, matched, definition)) {
                NpcTemplate template = next.load(address.storeId());
                requireBudget(template, address.value());
            }
            if (address.objectType() == Map.class) {
                Map map = next.load(address.storeId());
                Map old = matched != null && matched.address().objectType() == Map.class
                        ? previous.load(matched.address().storeId()) : null;
                requireNewPlacementBudgets(oldTemplateIds, next, map, old);
            }
        }
    }

    /**
     * Compare effective NPC attributes, excluding a stable-identity address rename.
     * @param original prior checked world
     * @param candidate current checked world
     * @param prior corresponding identity, when present
     * @param next definition after this authoring step
     * @return whether the definition is new or has changed gameplay attributes
     */
    private static boolean changesNpc(WorldCatalog original, WorldCatalog candidate, WorldDefinition prior, WorldDefinition next) {
        if (prior == null || prior.address().objectType() != NpcTemplate.class) {
            return true;
        }
        AttributeMap current = candidate.resolved().get(next.address().storeId());
        AttributeMap previous = original.resolved().get(prior.address().storeId());
        var values = new LinkedHashMap<>(current.values());
        values.put("key", prior.address().key());
        return !values.equals(previous.values());
    }

    /**
     * Require a budget when a map introduces a new occupant, template binding or level range.
     * @param oldTemplateIds current addresses mapped to their previous stable-identity addresses
     * @param persistence typed loader of the candidate
     * @param map candidate map
     * @param old previous map with this stable identity, or null
     * @throws IOException if a new placement lacks a budget or its NPC cannot be loaded
     */
    private static void requireNewPlacementBudgets(java.util.Map<String, String> oldTemplateIds,
                                                   Persistence persistence, Map map, Map old) throws IOException {
        var oldPlacements = new HashMap<String, Map.NpcPlacement>();
        if (old != null) {
            old.npcPlacements().forEach(placement -> oldPlacements.put(placement.id(), placement));
        }
        for (var placement : map.npcPlacements()) {
            var existing = oldPlacements.get(placement.id());
            String template = placement.templateId();
            if (existing == null || !existing.templateId().equals(oldTemplateIds.get(template))
                    || existing.habitat().minimumLevel() != placement.habitat().minimumLevel()
                    || existing.habitat().maximumLevel() != placement.habitat().maximumLevel()) {
                requireBudget(persistence.load(template.replace(':', '/')), map.id() + "/" + placement.id() + " " + template);
            }
        }
    }

    /**
     * Explain why a changed candidate is ineligible for publication.
     * @param template checked NPC template
     * @param label candidate template or placement path
     * @throws IOException if the template still relies on an absolute health value
     */
    private static void requireBudget(NpcTemplate template, String label) throws IOException {
        if (template.balance().isEmpty()) {
            throw new IOException("A changed NPC or new placement requires a checked budget: " + label);
        }
    }

    /**
     * List the full reference and effective values of each placed and costed level.
     * @param catalog current checked world
     * @param output report destination
     * @throws IOException if a validated definition cannot be restored for the report
     */
    static void report(WorldCatalog catalog, PrintStream output) throws IOException {
        var persistence = new Persistence(catalog.newIsolatedStore());
        for (WorldDefinition definition : catalog.definitions()) {
            if (definition.address().objectType() != Map.class) {
                continue;
            }
            Map map = persistence.load(definition.address().storeId());
            for (var placement : map.npcPlacements()) {
                NpcTemplate template = persistence.load(placement.templateId().replace(':', '/'));
                if (template.balance().isEmpty()) {
                    output.printf("%s/%s %s uses absolute health %d%n", map.id(), placement.id(), template.id(), template.maxHealth());
                    continue;
                }
                output.printf("%s/%s %s %s shares=%s%n", map.id(), placement.id(), template.id(),
                        template.behavior().orElseThrow().id().value(), new java.util.TreeMap<>(template.balance().orElseThrow().shares()));
                for (int level = placement.habitat().minimumLevel(); level <= placement.habitat().maximumLevel(); level++) {
                    var profile = template.assess(level).orElseThrow();
                    output.printf(Locale.ROOT, "  level=%d reference=%s effective=%s behavior=%d offense=%.3f defense=%.3f reach=%.3f%n",
                            level, profile.reference(), profile.effective(), profile.behaviorCost(), profile.offense(),
                            profile.defense(), profile.reach());
                }
            }
        }
    }

    /**
     * Execute the same scenario for every published V2 class and report each fixed run.
     * @param catalog selected checked draft
     * @param setup map, entry, opponent, equipment and deterministic run inputs
     * @param output receiving the reproducible report
     * @throws IOException if the world cannot be loaded or a confirmed result cannot be booked
     * @throws IllegalArgumentException if the scenario is outside the defined limits
     */
    static void fight(WorldCatalog catalog, Setup setup, PrintStream output) throws IOException {
        output.printf("%s %s vs %s level=%d seed=%d runsPerClass=%d limitSteps=%d equipment=%s%n", setup.map().value(),
                setup.entry(), setup.placement(), setup.level(), setup.seed(), setup.runs(), TIME_LIMIT, setup.equipment());
        for (Profession profession : Profession.values()) {
            int victories = 0;
            int defeats = 0;
            var results = new ArrayList<Result>();
            for (int run = 0; run < setup.runs(); run++) {
                Result result = fightOnce(catalog, setup, profession, run);
                results.add(result);
                victories += result.outcome().equals("VICTORY") ? 1 : 0;
                defeats += result.outcome().equals("DEFEAT") ? 1 : 0;
                output.printf("%s run=%d resource=%s %s%n", profession, run + 1, profession.resource(), result);
            }
            output.printf("%s victories=%d defeats=%d timeouts=%d%n", profession, victories, defeats, setup.runs() - victories - defeats);
            output.printf("%s steps=%s survival=%s damage=%s protection=%s resource-cost=%s life-cost=%s%n", profession,
                    spread(results, Result::steps), spread(results, Result::lifeRemaining), spread(results, Result::damage),
                    spread(results, Result::protection), spread(results, Result::resourceSpent), spread(results, Result::lifeSpent));
        }
    }

    /**
     * Show the mean and observed range from the common repeated inputs.
     * @param results actual confirmed runs of one class
     * @param metric value measured before any regeneration where appropriate
     * @return formatted fixed-locale summary with a variation marker above ten percent
     */
    private static String spread(List<Result> results, java.util.function.ToLongFunction<Result> metric) {
        var stats = results.stream().mapToLong(metric).summaryStatistics();
        return String.format(Locale.ROOT, "%.2f[%d..%d]%s", stats.getAverage(), stats.getMin(), stats.getMax(),
                stats.getMax() - stats.getMin() > stats.getAverage() * .10 ? "!" : "");
    }

    /**
     * Compare the ordinary equipment-resolved class rule with accepted releases in one isolated scenario.
     * @param catalog current checked candidate, held fixed throughout the trial
     * @param setup exact source of the map, entry, seed and equipment
     * @param profession single class being compared
     * @param output report destination
     * @throws IOException if the candidate or gameplay result cannot be loaded
     */
    static void selectedTrial(WorldCatalog catalog, Setup setup, Profession profession, PrintStream output) throws IOException {
        checkRunning();
        var persistence = new Persistence(catalog.newIsolatedStore());
        Player profile = player(catalog, persistence, setup, profession);
        var possessions = profile.ownership().possessions();
        var hands = possessions.hands();
        var declared = profession.technique();
        var rule = CombatActions.resolve(declared, hands, profile.career());
        output.printf("%s/%s at %s · level=%d seed=%d · %s %s%n", setup.map().value(), setup.placement(), setup.entry(),
                setup.level(), setup.seed(), profession, profession.resource());
        output.printf("Equipment: %s · main=%s · off=%s · carried=%s%n", setup.equipment(),
                hands.containsKey(Hand.MAIN) ? hands.get(Hand.MAIN).templateId() : "bare",
                hands.containsKey(Hand.OFF) ? hands.get(Hand.OFF).templateId() : "bare",
                possessions.carried().stream().map(ItemPiece::templateId).sorted().toList());
        if (rule.isPresent()) {
            var resolved = rule.orElseThrow();
            output.printf("Resolved technique: %s (%s, range=%d, cost=%d, windup steps=%d)%n",
                    declared.value(), resolved.effect(), resolved.range(), resolved.cost(), resolved.windup());
        } else {
            output.println("Resolved technique: " + declared.value() + " unavailable with these hands");
        }
        for (int run = 0; run < setup.runs(); run++) {
            var result = fightOnce(catalog, setup, profession, run);
            output.printf("Confirmed run %d: %s%n", run + 1, result);
        }
    }

    /**
     * Play one repeatable class trial against the actual placed opponent in a fresh store.
     * @param catalog selected world definition
     * @param setup validated run parameters
     * @param profession selected real class
     * @param run zero-based repeat index
     * @return individual outcome at its terminal step
     * @throws IOException if any ordinary world or reward operation fails
     */
    private static Result fightOnce(WorldCatalog catalog, Setup setup, Profession profession, int run) throws IOException {
        checkRunning();
        long seed = setup.seed() + run;
        var identities = new Random(seed);
        var persistence = new Persistence(catalog.newIsolatedStore());
        var directory = new ObjectManagement(persistence);
        var maps = new WorldMaps(directory, () -> new UUID(identities.nextLong(), identities.nextLong()));
        var visits = new PlayerVisits(directory, maps);
        var rewards = new RewardService(visits, persistence, new PossessionService(visits, persistence), new Random(seed ^ 1));
        var combat = CombatService.forBalanceTrial(visits, rewards, new Random(seed ^ 2));
        var zone = maps.openZone(setup.map().value());
        var area = new AreaId("zone:" + zone.name());
        var target = zone.npcs().stream().filter(npc -> npc.placement().orElseThrow().id().equals(setup.placement())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown NPC placement: " + setup.placement()));
        Player player = player(catalog, persistence, setup, profession);
        var visit = visits.enter(player, area, setup.entry());
        int initialHealth = player.combatVitals().health();
        int steps = 0;
        long nextOrder = 0;
        long protection = 0;
        long resourceSpent = 0;
        long lifeSpent = 0;
        long damage = 0;
        var releases = new TreeMap<CombatActionId, Integer>();
        for (; steps < TIME_LIMIT && target.health() > 0 && player.combatVitals().alive(); steps++) {
            checkRunning();
            var resolution = combat.advance(area, steps, START.plusNanos(steps * CombatService.STEP_NANOS), java.util.Map.of());
            resolution.releases().stream().filter(release -> release.result() == CombatService.Decision.ACCEPTED)
                    .forEach(release -> releases.merge(release.order().action(), 1, Integer::sum));
            damage += resolution.releases().stream().mapToLong(CombatService.Release::damage).sum();
            var usage = resolution.usage().get(visit.playerId());
            if (usage != null) {
                protection += usage.protection();
                resourceSpent += usage.resource();
                lifeSpent += usage.life();
            }
            if (steps < nextOrder || target.health() == 0 || !player.combatVitals().alive()) {
                continue;
            }
            var targetNpc = new CombatService.NpcTarget(target.npcId());
            var receipt = act(combat, visit, player.combatVitals(), profession, targetNpc, steps);
            if (receipt.decision() == CombatService.Decision.ACCEPTED) {
                nextOrder = receipt.dueStep();
            } else if (receipt.decision() == CombatService.Decision.RANGE && steps % 10 == 0) {
                var targetCell = target.placement().orElseThrow().position();
                move(visits, visit, targetCell, steps);
            }
        }
        var award = rewards.inbox(visit, START.plusNanos(steps * CombatService.STEP_NANOS));
        return new Result(target.health() == 0 ? "VICTORY" : player.combatVitals().alive() ? "TIMEOUT" : "DEFEAT",
                target.level(), steps, target.health(), initialHealth - player.combatVitals().health(),
                award.experience(), award.openClaims().size(), player.combatVitals().energy(), player.combatVitals().health(),
                damage, protection, resourceSpent, lifeSpent, releases.toString());
    }

    /**
     * Stop a local rehearsal when its owner closes the associated workbench.
     * @throws InterruptedIOException if the run has been cancelled
     */
    private static void checkRunning() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("The isolated combat trial was cancelled");
        }
    }

    /**
     * Use the real class technique and request a normal attack when it cannot be performed.
     * @param combat isolated service using the ordinary action and equipment registry
     * @param visit confirmed synthetic figure
     * @param vitals confirmed health and current class resource
     * @param profession selected class and technique
     * @param enemy currently placed opponent
     * @param step current simulation time and unique order suffix
     * @return accepted or rejected result from the authoritative combat service
     */
    private static CombatService.Receipt act(CombatService combat, PlayerVisits.Visit visit, CombatVitals vitals,
                                             Profession profession, CombatService.NpcTarget enemy, long step) {
        int wound = vitals.healthLimit() - vitals.health();
        boolean healer = profession == Profession.PRIEST || profession == Profession.PALADIN;
        int healAt = profession == Profession.PRIEST ? 8 : 5;
        boolean heal = healer && wound >= healAt;
        var action = healer && !heal ? CombatActionId.ATTACK : profession.technique();
        CombatService.Target selected = heal ? new CombatService.PlayerTarget(visit.playerId()) : enemy;
        var receipt = combat.submit(visit, new CombatService.Order(new UUID(0, step + 1), action, selected));
        if (action != CombatActionId.ATTACK && (receipt.decision() == CombatService.Decision.RESOURCE
                || receipt.decision() == CombatService.Decision.EQUIPMENT)) {
            return combat.submit(visit, new CombatService.Order(new UUID(1, step + 1), CombatActionId.ATTACK, enemy));
        }
        return receipt;
    }

    /**
     * Prepare a synthetic participant with ordinary career and confirmed equipment attributes.
     * @param catalog candidate definitions for optional stock starter gear
     * @param persistence fully isolated world loader
     * @param setup configured level and optional authored weapon
     * @param profession published class
     * @return fresh participant, with no imported account or progression state
     * @throws IOException if the chosen item template cannot be loaded
     */
    private static Player player(WorldCatalog catalog, Persistence persistence, Setup setup, Profession profession) throws IOException {
        var player = new Player("author-test", new Inventory(List.of()));
        var career = new Career(profession).advance(50L * setup.level() * (setup.level() - 1));
        player.publishCareer(career, career.fullVitals());
        if (setup.equipment().equals(CLASS_STARTER)) {
            var stocked = CareerService.stageStarterKit(starterTemplates(catalog), new Possessions(), profession, "player:author-test");
            player.publishOwnership(new Player.Ownership(0, stocked));
        } else if (!setup.equipment().equals("bare")) {
            var address = new WorldAddress(setup.equipment());
            if (address.objectType() != ItemTemplate.class) {
                throw new IllegalArgumentException("Expected bare or a weapon template address");
            }
            var weapon = new ItemPiece(persistence.<ItemTemplate>load(address.storeId()), new UUID(2, 1));
            if (weapon.kind() != ItemTemplate.Kind.SWORD && weapon.kind() != ItemTemplate.Kind.TWO_HANDED) {
                throw new IllegalArgumentException("The selected equipment is not a weapon");
            }
            player.publishOwnership(new Player.Ownership(0, new Possessions().receive(weapon).equip(weapon.pieceId())));
        }
        return player;
    }

    /**
     * Match the isolated account preview's lookup order for the selected stock starter kit.
     * @param candidate checked candidate with any explicitly authored kit definitions
     * @return read-only loader with approved bundled starter templates as a fallback
     */
    private static Persistence starterTemplates(WorldCatalog candidate) {
        var isolated = candidate.newIsolatedStore();
        var bundled = new JsonAttributeStore(Optional.empty());
        return new Persistence(new Store() {
            /** {@inheritDoc} */
            @Override
            public AttributeMap load(String id) throws IOException {
                try {
                    return isolated.load(id);
                } catch (NoSuchFileException missing) {
                    if (!id.startsWith("item/starter-")) {
                        throw missing;
                    }
                    return bundled.load(id);
                }
            }

            /** {@inheritDoc} */
            @Override
            public void save(String id, AttributeMap attributes) throws IOException {
                throw new IOException("Starter kit templates are read-only: " + id);
            }
        });
    }

    /**
     * Request the first reachable adjacent attack position through the ordinary movement entry point.
     * @param visits authoritative movement service of this world
     * @param visit current synthetic participant visit
     * @param target original opponent position for this step
     * @param step current simulation time
     */
    private static void move(PlayerVisits visits, PlayerVisits.Visit visit, Cell target, long step) {
        for (var cell : List.of(new Cell(target.x() - 1, target.y()), new Cell(target.x() + 1, target.y()),
                new Cell(target.x(), target.y() - 1), new Cell(target.x(), target.y() + 1))) {
            if (visits.requestMove(visit, cell, Gait.RUN, step * CombatService.STEP_NANOS) == PlayerVisits.MoveResult.ACCEPTED) {
                return;
            }
        }
    }

    /**
     * Author-selected controlled combat inputs.
     * @param map authored map identifier
     * @param entry named start
     * @param placement opponent placement ID
     * @param level synthetic player level
     * @param seed initial reproducible roll seed
     * @param runs number of repeats per class
     * @param equipment bare, the class starter kit, or an exact authored weapon identifier
     */
    record Setup(WorldAddress map, String entry, String placement, int level, long seed, int runs, String equipment) {
        /**
         * Enforce one bounded scenario independently of player connections.
         * @throws IllegalArgumentException if the map, synthetic level or run count is invalid
         */
        Setup {
            if (map.objectType() != Map.class || level < 1 || level > Career.CAP || runs < 1 || runs > MAX_RUNS) {
                throw new IllegalArgumentException("Expected a map, player level 1–" + Career.CAP + " and 1–" + MAX_RUNS + " runs");
            }
        }
    }

    /**
     * Per-run report based on resulting confirmed gameplay state.
     * @param outcome victory, defeat or time limit
     * @param opponentLevel actual level drawn by the selected placement
     * @param steps elapsed simulation steps
     * @param npcHealth final target health
     * @param healthLost final health loss of the visitor
     * @param experience booked cumulative experience after this run
     * @param claims number of original open loot claims
     * @param energy remaining class resource
     * @param lifeRemaining confirmed surviving health
     * @param damage actual effective damage
     * @param protection damage stopped by defenses
     * @param resourceSpent sum of original class resource costs before regeneration
     * @param lifeSpent sum of life costs before other effects
     * @param released stable listing of actions actually released
     */
    private record Result(String outcome, int opponentLevel, int steps, int npcHealth, int healthLost, long experience,
                          int claims, int energy, int lifeRemaining, long damage, long protection, long resourceSpent,
                          long lifeSpent, String released) { }
}
