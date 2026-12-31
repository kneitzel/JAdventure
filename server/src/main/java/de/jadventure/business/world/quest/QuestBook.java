package de.jadventure.business.world.quest;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.quest.QuestRun.Action;
import de.jadventure.business.world.quest.QuestRun.Receipt;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Private durable runs, bounded personal pins and faction standing for one canonical character.
 *
 * <p>Locate the book by {@link #address(String)} using the authenticated character. It owns
 * accepted runs, faction standings and pinned guides. The authored choice is shared by
 * {@link QuestCatalog}, but acceptance and completion advance only the owner's book.</p>
 *
 * <p>{@link #prove(UUID, String, AreaId, Instant)} records qualifying confirmed victories
 * for already active runs. Use {@link #receipt(UUID)} or {@link #bookedOffer(UUID)} to look up
 * earlier results without repeating their consequences.</p>
 */
@Getter
@Accessors(fluent = true)
public final class QuestBook extends GameObject {
    /** Maximum positive reputation earned from repeatable help for one faction per UTC day. */
    private static final int DAILY_REPEATABLE_REPUTATION = 60;
    /** Maximum simultaneous open assignments and pinned guides on one account character. */
    public static final int OPEN_LIMIT = 20;
    /** All accepted runs in their original order, including durable history. */
    @ManualAttributes("runs")
    private final List<QuestRun> runs;
    /** Personally discovered faction standing, independent of any public scene. */
    @ManualAttributes("factions")
    private final Map<String, Integer> factions;
    /** Confirmed personal membership ranks, independent of standing. */
    @ManualAttributes("memberships")
    private final Map<String, Integer> memberships;
    /** Personal local warrants and original payment receipts, retained after closure. */
    @ManualAttributes("incidents")
    private final List<FactionIncident> incidents;
    /** Selected guides bound to accepted run IDs. */
    @ManualAttributes("pins")
    private final Set<UUID> pins;
    /** Checked by the atomic store at commit. */
    @ManualAttributes("snapshotVersion")
    private final long snapshotVersion;

    /**
     * Create the first empty personal book for a validated character address.
     * @param character exact canonical owner, including its type
     * @throws IllegalArgumentException if the character address is invalid
     */
    public QuestBook(String character) {
        this(ownerKey(character), List.of(), Map.of(), Map.of(), List.of(), Set.of(), 0);
    }

    /**
     * Restore only consistent personal state for the original owner.
     * @param attributes stored book with runs and faction standing
     * @throws IllegalArgumentException if personal IDs, pins or faction fields are invalid
     */
    @RestoreConstructor
    QuestBook(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.objects("runs", QuestRun.class), readFactions(attributes),
                readMemberships(attributes), attributes.map().values().containsKey("incidents")
                        ? attributes.map().requireList("incidents", AttributeMap.class).stream().map(FactionIncident::read).toList()
                        : List.of(),
                Set.copyOf(attributes.map().requireList("pins", String.class).stream().map(UUID::fromString).toList()),
                attributes.map().snapshotVersion());
    }

    /**
     * Stage or restore a complete book and verify identity invariants across its runs.
     * @param owner bare canonical player key
     * @param runs all accepted personal assignments
     * @param factions validated private standing
     * @param memberships confirmed ranks in current memberships
     * @param incidents private warrants and original settlements
     * @param pins exact selected run identities
     * @param snapshotVersion durable commit sequence
     * @throws IllegalArgumentException if the same identity is reused or state cannot be restored
     */
    private QuestBook(String owner, List<QuestRun> runs, Map<String, Integer> factions, Map<String, Integer> memberships,
                      List<FactionIncident> incidents, Set<UUID> pins, long snapshotVersion) {
        super(ownerKey("player:" + owner));
        this.runs = List.copyOf(runs);
        this.factions = Map.copyOf(factions);
        this.memberships = Map.copyOf(memberships);
        this.incidents = List.copyOf(incidents);
        validateIncidents(this.incidents);
        this.memberships.forEach((faction, rank) -> {
            new VisitorCondition.Facts(faction, 0, rank);
            if (rank == VisitorCondition.NO_RANK) {
                throw new IllegalArgumentException("An absent membership must not be stored");
            }
        });
        this.pins = Set.copyOf(pins);
        this.snapshotVersion = snapshotVersion;
        if (snapshotVersion < 0 || this.pins.size() > OPEN_LIMIT
                || this.runs.stream().map(QuestRun::id).distinct().count() != this.runs.size()
                || !this.runs.stream().filter(run -> run.ending().isEmpty()).map(QuestRun::id).collect(Collectors.toSet())
                        .containsAll(this.pins)
                || reused(Receipt::order) || reused(Receipt::offer)) {
            throw new IllegalArgumentException("Invalid or duplicated private quest history");
        }
        var availableAt = new LinkedHashMap<String, Instant>();
        for (QuestRun run : this.runs) {
            var previous = availableAt.put(run.definition().name(), run.ending().map(Receipt::at).orElseGet(run::deadline));
            if (previous != null && run.acceptance().at().isBefore(previous)) {
                throw new IllegalArgumentException("Overlapping quest runs");
            }
        }
        this.factions.forEach((faction, value) -> {
            QuestDefinition.requireKey(faction);
            if (value < -1000 || value > 1000) {
                throw new IllegalArgumentException("Invalid faction standing");
            }
        });
    }

    /**
     * Resolve the personal snapshot address using the authenticated character.
     * @param character canonical player address
     * @return standalone book address
     */
    public static String address(String character) {
        return "quest-book/" + ownerKey(character);
    }

    /** @return exact standalone address of this book */
    public String address() {
        return "quest-book/" + name();
    }

    /**
     * Resolve the exact owner key used by other personal snapshots.
     * @param character canonical player address
     * @return bare stable player key
     * @throws IllegalArgumentException if the key is not canonical
     */
    private static String ownerKey(String character) {
        if (!character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?")) {
            throw new IllegalArgumentException("Invalid quest owner");
        }
        return character.substring("player:".length());
    }

    /**
     * Read persisted faction values with checked integer conversion.
     * @param attributes saved book fields
     * @return faction values read before checking bounds
     */
    private static Map<String, Integer> readFactions(Attributes attributes) {
        var result = new LinkedHashMap<String, Integer>();
        attributes.require("factions", AttributeMap.class).values().forEach((key, value) -> {
            if (!(value instanceof BigInteger number)) {
                throw new IllegalArgumentException("Invalid saved faction standing");
            }
            result.put(key, number.intValueExact());
        });
        return result;
    }

    /**
     * Restore memberships, with an empty set for books saved before rank was introduced.
     * @param attributes saved book fields
     * @return exact ranks keyed by faction
     */
    private static Map<String, Integer> readMemberships(Attributes attributes) {
        if (!attributes.map().values().containsKey("memberships")) {
            return Map.of();
        }
        var ranks = attributes.require("memberships", AttributeMap.class);
        var result = new LinkedHashMap<String, Integer>();
        ranks.values().keySet().forEach(key -> result.put(key, ranks.require(key, BigInteger.class).intValueExact()));
        return result;
    }

    /**
     * Check durable identities before making any incident or receipt available.
     * @param incidents private restored warrants for this character
     */
    private static void validateIncidents(List<FactionIncident> incidents) {
        var known = new java.util.HashSet<UUID>();
        var orders = new java.util.HashSet<UUID>();
        var offers = new java.util.HashSet<UUID>();
        var encounters = new java.util.HashSet<Map.Entry<UUID, UUID>>();
        for (var incident : incidents) {
            if (!known.add(incident.identity()) || !encounters.add(Map.entry(incident.target(), incident.encounter()))
                    || incident.payment().filter(receipt -> !orders.add(receipt.order()) || !offers.add(receipt.offer())).isPresent()) {
                throw new IllegalArgumentException("Duplicate local incident or settlement identity");
            }
        }
    }

    /**
     * Check uniqueness of one identifier across the original decisions.
     * @param key selected receipt identity
     * @return whether any identity repeats
     */
    private boolean reused(Function<Receipt, UUID> key) {
        var values = new LinkedHashSet<UUID>();
        return receipts().map(key).anyMatch(id -> !values.add(id));
    }

    /** @return original acceptance and closing receipts for all personal runs */
    private Stream<Receipt> receipts() {
        return runs.stream().flatMap(run -> Stream.concat(Stream.concat(Stream.of(run.acceptance()), run.deliveries().stream()),
                run.ending().stream()));
    }

    /**
     * Find the original receipt for a request or quote even after reconnecting.
     * @param order original order identity
     * @return owner-only exact decision
     */
    public Optional<Receipt> receipt(UUID order) {
        return receipts().filter(receipt -> receipt.order().equals(order)).findFirst();
    }

    /**
     * Find the exact result already associated with this offer regardless of a fresh order ID.
     * @param offer previously confirmed offer
     * @return owner-only exact decision
     */
    public Optional<Receipt> bookedOffer(UUID offer) {
        return receipts().filter(receipt -> receipt.offer().equals(offer)).findFirst();
    }

    /**
     * Look up only a run in this book.
     * @param id original run identity
     * @return the owner's accepted assignment if present
     */
    public Optional<QuestRun> run(UUID id) {
        return runs.stream().filter(run -> run.id().equals(id)).findFirst();
    }

    /**
     * Check acceptance eligibility against the current published definition and character's own book.
     * @param definition current authored assignment
     * @param now authoritative offer or confirmation time
     * @return whether the assignment can start now
     */
    public boolean available(QuestDefinition definition, Instant now) {
        return access(definition.terms()) == VisitorCondition.Outcome.PASSED
                && runs.stream().filter(run -> run.active(now)).count() < OPEN_LIMIT
                && runs.stream().filter(run -> run.definition().name().equals(definition.name())).noneMatch(run ->
                    now.isBefore(run.ending().map(Receipt::at).orElseGet(run::deadline))
                            || (!definition.terms().repeatable() && run.phase(now) == QuestRun.Phase.COMPLETED));
    }

    /**
     * Get current confirmed reputation, including the neutral default for a new faction.
     * @param faction authored faction key
     * @return bounded reputation
     */
    public int standing(String faction) {
        return factions.getOrDefault(faction, 0);
    }

    /**
     * Read the authoritative personal facts used by any contact looking at this visitor.
     * @param faction the contact's directed faction key
     * @return the owner's standing and independent membership rank
     */
    public VisitorCondition.Facts facts(String faction) {
        return new VisitorCondition.Facts(faction, standing(faction), memberships.getOrDefault(faction, VisitorCondition.NO_RANK));
    }

    /**
     * Evaluate the condition applied by both acceptance and completion of an authored quest.
     * @param terms exact version of the terms proposed to this visitor
     * @return the shared outcome for current standing and membership
     */
    public VisitorCondition.Outcome access(QuestDefinition.Terms terms) {
        return terms.accessCondition().evaluate(facts(terms.faction()));
    }

    /**
     * Check whether an exact faction can enforce an owner's outstanding warrant here.
     * @param area current jurisdiction of the contact
     * @param faction directed faction of that contact
     * @param now authoritative decision time
     * @return whether at least one incident remains payable in this exact scope
     */
    public boolean hasLocalWarrant(AreaId area, String faction, Instant now) {
        return incidents.stream().anyMatch(incident -> incident.area().equals(area)
                && incident.terms().faction().equals(faction) && incident.active(now));
    }

    /**
     * Stage a new membership rank without altering permanent standing.
     * @param faction faction whose membership is being decided
     * @param rank new rank, zero to leave the faction
     * @return complete personal snapshot for the existing versioned booking
     */
    public QuestBook withMembership(String faction, int rank) {
        var current = facts(faction);
        VisitorCondition.checkRank(rank);
        if (rank == current.rank()) {
            return this;
        }
        var next = new LinkedHashMap<>(memberships);
        applyRank(next, faction, rank);
        return new QuestBook(name(), runs, factions, next, incidents, pins, Math.incrementExact(snapshotVersion));
    }

    /**
     * Record one recognized offence and permanent loss for this exact actor and encounter.
     * @param incident server-confirmed offence against a protected original resident
     * @return staged personal book or the same book when the encounter was already reported
     */
    public QuestBook report(FactionIncident incident) {
        if (incidents.stream().anyMatch(known -> known.target().equals(incident.target())
                && known.encounter().equals(incident.encounter()))) {
            return this;
        }
        if (incident.payment().isPresent()) {
            throw new IllegalArgumentException("A new offence cannot be pre-settled");
        }
        var history = new ArrayList<>(incidents);
        history.add(incident);
        String faction = incident.terms().faction();
        var standings = new LinkedHashMap<>(factions);
        standings.put(faction, Math.max(-1000, standing(faction) - incident.terms().standingLoss()));
        return new QuestBook(name(), runs, standings, memberships, history, pins, Math.incrementExact(snapshotVersion));
    }

    /**
     * Stage a payment receipt for one exact still-payable local warrant.
     * @param identity authorized incident from the current quote
     * @param order unique booking and receipt lookup key
     * @param offer exact quote confirmed by the owning character
     * @param now transaction time used to check the exclusive deadline
     * @return candidate personal book for the combined currency and settlement booking
     */
    public QuestBook settleIncident(UUID identity, UUID order, UUID offer, Instant now) {
        var incident = incidents.stream().filter(row -> row.identity().equals(identity)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown local incident"));
        var settled = incident.settle(order, offer, now);
        var history = incidents.stream().map(row -> row == incident ? settled : row).toList();
        return new QuestBook(name(), runs, factions, memberships, history, pins, Math.incrementExact(snapshotVersion));
    }

    /**
     * Project current faction standing after an eligible completion with its original terms.
     * @param definition accepted quest revision
     * @param now authoritative confirmation time
     * @return bounded standing after applying any remaining daily allowance
     */
    public int reputationAfter(QuestDefinition definition, Instant now) {
        var terms = definition.terms();
        int change = terms.reputation();
        if (terms.repeatable() && change > 0) {
            var day = now.atOffset(ZoneOffset.UTC).toLocalDate();
            long used = runs.stream().filter(run -> run.definition().terms().repeatable()
                            && run.definition().terms().faction().equals(terms.faction()))
                    .flatMap(run -> run.ending().stream())
                    .filter(receipt -> receipt.standingChange() > 0 && receipt.at().atOffset(ZoneOffset.UTC).toLocalDate().equals(day))
                    .mapToLong(Receipt::standingChange).sum();
            change = (int) Math.min(change, Math.max(0, DAILY_REPEATABLE_REPUTATION - used));
        }
        return Math.clamp(standing(terms.faction()) + change, -1000, 1000);
    }

    /**
     * Stage one accepted assignment, preserving older proofs and confirmed history.
     * @param definition exact currently allowed revision
     * @param receipt original acceptance decision
     * @return next full book
     * @throws IllegalArgumentException if the assignment is unavailable or the receipt repeats
     */
    public QuestBook accept(QuestDefinition definition, Receipt receipt) {
        if (!available(definition, receipt.at())) {
            throw new IllegalArgumentException("Quest unavailable");
        }
        var next = new ArrayList<>(runs);
        next.add(new QuestRun(receipt.run(), definition, receipt, List.of(), List.of(), List.of(), Optional.empty()));
        var standing = new LinkedHashMap<>(factions);
        standing.putIfAbsent(definition.terms().faction(), 0);
        return next(next, standing, pins, receipt.at());
    }

    /**
     * Book one original intermediate receipt on its still-open owner-specific run.
     * @param receipt exact confirmed original piece and accepted step
     * @return next private journal including the intermediate booking
     * @throws IllegalArgumentException if the run or its permitted stage no longer matches
     */
    public QuestBook deliver(Receipt receipt) {
        QuestRun current = run(receipt.run()).filter(candidate -> candidate.active(receipt.at()))
                .orElseThrow(() -> new IllegalArgumentException("Quest unavailable"));
        QuestRun changed = current.deliver(receipt);
        var next = runs.stream().map(run -> run.id().equals(changed.id()) ? changed : run).toList();
        return next(next, factions, pins, receipt.at());
    }

    /**
     * Stage a final decision with the exact resulting faction standing and membership.
     * @param receipt original close or completion decision
     * @return next complete book
     * @throws IllegalArgumentException if the run is no longer active or eligible
     */
    public QuestBook close(Receipt receipt) {
        QuestRun run = run(receipt.run()).filter(candidate -> candidate.active(receipt.at()))
                .orElseThrow(() -> new IllegalArgumentException("Quest unavailable"));
        var standing = new LinkedHashMap<>(factions);
        var ranks = new LinkedHashMap<>(memberships);
        var faction = run.definition().terms().faction();
        if (receipt.action() == Action.COMPLETE) {
            var terms = run.definition().terms();
            if (!run.ready() || access(terms) != VisitorCondition.Outcome.PASSED
                    || receipt.reputation() != reputationAfter(run.definition(), receipt.at())
                    || receipt.standingChange() != receipt.reputation() - standing(faction)) {
                throw new IllegalArgumentException("Quest unavailable");
            }
            standing.put(faction, receipt.reputation());
            receipt.membershipRank().ifPresent(rank -> applyRank(ranks, faction, rank));
        }
        var changed = run.close(receipt);
        var next = runs.stream().map(previous -> previous.id().equals(changed.id()) ? changed : previous).toList();
        return new QuestBook(name(), next, standing, ranks, incidents, activePins(next, pins, receipt.at()),
                Math.incrementExact(snapshotVersion));
    }

    /**
     * Apply an already checked membership change to a staged map.
     * @param ranks mutable candidate membership map for one character
     * @param faction exact faction that grants or removes membership
     * @param rank resulting rank, zero for leaving
     */
    private static void applyRank(Map<String, Integer> ranks, String faction, int rank) {
        if (rank == VisitorCondition.NO_RANK) {
            ranks.remove(faction);
        } else {
            ranks.put(faction, rank);
        }
    }

    /**
     * Apply a qualifying victory to assignments that were already active when it occurred.
     * @param proof original defeated exemplar identity
     * @param template confirmed reusable source
     * @param area exact area of the victory
     * @param occurred original event time
     * @return next book if any objective changed, otherwise this book
     */
    public QuestBook prove(UUID proof, String template, AreaId area, Instant occurred) {
        return prove(proof, template, area, occurred, Map.of());
    }

    /**
     * Apply one original event and bind any mandatory personal material in the same journal version.
     * @param proof original defeated exemplar identity
     * @param template confirmed reusable source
     * @param area exact area of the victory
     * @param occurred original event time
     * @param materials exact new private claim IDs keyed by accepted runs with unfilled allocations
     * @return next book if any objective or allocation changed, otherwise this book
     */
    public QuestBook prove(UUID proof, String template, AreaId area, Instant occurred, Map<UUID, UUID> materials) {
        var next = new ArrayList<QuestRun>(runs.size());
        boolean changed = false;
        for (QuestRun run : runs) {
            var material = materials.get(run.id());
            if (material != null && (!run.needsMaterial() || !run.matchesVictory(template, area, occurred))) {
                throw new IllegalArgumentException("Invalid material allocation");
            }
            if (run.matchesVictory(template, area, occurred)
                    && (material != null || run.needsProof() && !run.proofs().contains(proof))) {
                next.add(run.prove(proof, material));
                changed = true;
            } else {
                next.add(run);
            }
        }
        return changed ? new QuestBook(name(), next, factions, memberships, incidents, pins, Math.incrementExact(snapshotVersion)) : this;
    }

    /**
     * Persist a personal guide choice only for a still active assignment.
     * @param id exact personal run
     * @param pinned whether to retain or withdraw its guide
     * @param now authoritative time
     * @return next book or this book when already in the requested state
     * @throws IllegalArgumentException if the run is no longer open or the guide list is full
     */
    public QuestBook pin(UUID id, boolean pinned, Instant now) {
        run(id).filter(run -> run.active(now)).orElseThrow(() -> new IllegalArgumentException("Quest unavailable"));
        var nextPins = activePins(runs, pins, now);
        boolean changed = pinned ? nextPins.add(id) : nextPins.remove(id);
        if (nextPins.size() > OPEN_LIMIT) {
            throw new IllegalArgumentException("Too many personal guides");
        }
        return changed ? next(runs, factions, nextPins, now) : this;
    }

    /**
     * Build the next snapshot, dropping only pins no longer attached to an active run.
     * @param nextRuns staged assignments
     * @param nextFactions staged faction standings
     * @param nextPins requested guide selections
     * @param now effective time used to filter closed and expired guides
     * @return next version
     */
    private QuestBook next(List<QuestRun> nextRuns, Map<String, Integer> nextFactions, Set<UUID> nextPins, Instant now) {
        return new QuestBook(name(), nextRuns, nextFactions, memberships, incidents, activePins(nextRuns, nextPins, now),
                Math.incrementExact(snapshotVersion));
    }

    /**
     * Keep only selections of still available personal guides.
     * @param runs authoritative staged assignments
     * @param selected original or new selections
     * @param now authoritative clock
     * @return mutable collection of active guide selections
     */
    private static Set<UUID> activePins(List<QuestRun> runs, Set<UUID> selected, Instant now) {
        return runs.stream().filter(run -> run.active(now)).map(QuestRun::id).filter(selected::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("runs", runs.stream().map(QuestRun::attributes).toList());
        attributes.put("factions", new AttributeMap(Map.copyOf(factions)));
        if (!memberships.isEmpty()) {
            attributes.put("memberships", new AttributeMap(Map.copyOf(memberships)));
        }
        if (!incidents.isEmpty()) {
            attributes.put("incidents", incidents.stream().map(FactionIncident::attributes).toList());
        }
        attributes.put("pins", pins.stream().sorted().map(UUID::toString).toList());
        if (snapshotVersion > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, snapshotVersion);
        }
    }
}
