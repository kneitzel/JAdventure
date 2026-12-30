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
        this(ownerKey(character), List.of(), Map.of(), Set.of(), 0);
    }

    /**
     * Restore only consistent personal state for the original owner.
     * @param attributes stored book with runs and faction standing
     * @throws IllegalArgumentException if personal IDs, pins or faction fields are invalid
     */
    @RestoreConstructor
    QuestBook(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.objects("runs", QuestRun.class), readFactions(attributes),
                Set.copyOf(attributes.map().requireList("pins", String.class).stream().map(UUID::fromString).toList()),
                attributes.map().snapshotVersion());
    }

    /**
     * Stage or restore a complete book and verify identity invariants across its runs.
     * @param owner bare canonical player key
     * @param runs all accepted personal assignments
     * @param factions validated private standing
     * @param pins exact selected run identities
     * @param snapshotVersion durable commit sequence
     * @throws IllegalArgumentException if the same identity is reused or state cannot be restored
     */
    private QuestBook(String owner, List<QuestRun> runs, Map<String, Integer> factions, Set<UUID> pins, long snapshotVersion) {
        super(ownerKey("player:" + owner));
        this.runs = List.copyOf(runs);
        this.factions = Map.copyOf(factions);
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
        return runs.stream().flatMap(run -> Stream.concat(Stream.of(run.acceptance()), run.ending().stream()));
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
        return standing(definition.terms().faction()) >= definition.terms().minimumReputation()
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
        next.add(new QuestRun(receipt.run(), definition, receipt, List.of(), Optional.empty()));
        var standing = new LinkedHashMap<>(factions);
        standing.putIfAbsent(definition.terms().faction(), 0);
        return next(next, standing, pins, receipt.at());
    }

    /**
     * Stage a final decision and its exact resulting faction value.
     * @param receipt original close or completion decision
     * @return next complete book
     * @throws IllegalArgumentException if the run is no longer active or eligible
     */
    public QuestBook close(Receipt receipt) {
        QuestRun run = run(receipt.run()).filter(candidate -> candidate.active(receipt.at()))
                .orElseThrow(() -> new IllegalArgumentException("Quest unavailable"));
        var standing = new LinkedHashMap<>(factions);
        var faction = run.definition().terms().faction();
        if (receipt.action() == Action.COMPLETE) {
            var terms = run.definition().terms();
            if (!run.ready() || standing(faction) < terms.minimumReputation()
                    || receipt.reputation() != reputationAfter(run.definition(), receipt.at())
                    || receipt.standingChange() != receipt.reputation() - standing(faction)) {
                throw new IllegalArgumentException("Quest unavailable");
            }
            standing.put(faction, receipt.reputation());
        }
        return replace(run.close(receipt), standing, receipt.at());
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
        var next = new ArrayList<QuestRun>(runs.size());
        boolean changed = false;
        for (QuestRun run : runs) {
            if (!run.ready() && run.matchesVictory(template, area, occurred) && !run.proofs().contains(proof)) {
                next.add(run.prove(proof));
                changed = true;
            } else {
                next.add(run);
            }
        }
        return changed ? new QuestBook(name(), next, factions, pins, Math.incrementExact(snapshotVersion)) : this;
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
     * Replace exactly one accepted run while keeping every other chapter and its original order.
     * @param changed staged replacement
     * @param nextFactions staged faction standing
     * @param now authoritative confirmation time
     * @return next version
     */
    private QuestBook replace(QuestRun changed, Map<String, Integer> nextFactions, Instant now) {
        return next(runs.stream().map(run -> run.id().equals(changed.id()) ? changed : run).toList(), nextFactions, pins, now);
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
        return new QuestBook(name(), nextRuns, nextFactions, activePins(nextRuns, nextPins, now), Math.incrementExact(snapshotVersion));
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
        attributes.put("pins", pins.stream().sorted().map(UUID::toString).toList());
        if (snapshotVersion > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, snapshotVersion);
        }
    }
}
