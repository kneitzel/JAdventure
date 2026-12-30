package de.jadventure.business.world.reward;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;

import java.time.Instant;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Durable original victory awards and the consumption of their personal claims.
 *
 * <p>Index the original {@link VictoryReceipt} by the defeat UUID so a retry can recover the same
 * awards. {@link #claims(String, Instant)} returns the owner's unexpired and unconsumed loot.
 * {@link #collect(UUID)} stages consumption and must be saved together with the verified
 * inventory intake. The book also accumulates confirmed quest experience.</p>
 */
public final class RewardBook extends GameObject {
    /** Original confirmations in booking order. */
    @ManualAttributes("victories")
    private final List<VictoryReceipt> victories;
    /** Source piece identities already handed over to their owner. */
    @ManualAttributes("collected")
    private final Set<UUID> collected;
    /** Cumulative experience from confirmed personal quests, keyed by canonical character. */
    @ManualAttributes("questExperience")
    private final Map<String, Long> questExperience;
    /** Exact personal quest pieces and the original decisions that awarded them. */
    @ManualAttributes("questItems")
    private final List<QuestItem> questItems;
    /** Owner-only minimum accepted optional grade, absent for the default floor. */
    @ManualAttributes("lootFloors")
    private final Map<String, Integer> lootFloors;
    /** Original collection results retained independently of the current open inbox. */
    @ManualAttributes("batches")
    private final List<LootBatch> batches;
    /** Version checked by atomic snapshot commits. */
    @ManualAttributes("snapshotVersion")
    private final long snapshotVersion;

    /** Create an empty, uncommitted ledger. */
    public RewardBook() {
        this(List.of(), Set.of(), Map.of(), List.of(), Map.of(), List.of(), 0);
    }

    /**
     * Restore the authoritative reward ledger.
     * @param attributes saved victory data and consumption history
     * @throws IllegalArgumentException if the saved identities or consumed claims are inconsistent
     */
    @RestoreConstructor
    RewardBook(Attributes attributes) {
        this(attributes.objects("victories", VictoryReceipt.class), Set.copyOf(attributes.map()
                .requireList("collected", String.class).stream().map(UUID::fromString).toList()), readQuestExperience(attributes),
                attributes.map().values().containsKey("questItems") ? attributes.map().requireList("questItems", AttributeMap.class)
                        .stream().map(row -> QuestItem.read(row, attributes.resolver())).toList() : List.of(),
                readFloors(attributes), attributes.map().values().containsKey("batches")
                        ? attributes.map().requireList("batches", AttributeMap.class).stream().map(LootBatch::read).toList() : List.of(),
                attributes.map().snapshotVersion());
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Unexpected reward ledger name");
        }
    }

    /**
     * Build an immutable ledger and validate its cross-references.
     * @param victories original awarded defeats
     * @param collected consumed claims
     * @param questExperience cumulative quest experience
     * @param questItems exact independently awarded quest items in booking order
     * @param lootFloors independently stored private optional equipment preferences
     * @param batches original receipt bindings and their outcomes
     * @param snapshotVersion durable commit sequence
     * @throws IllegalArgumentException if victories or claims are duplicated or a consumption is unknown
     */
    private RewardBook(List<VictoryReceipt> victories, Set<UUID> collected, Map<String, Long> questExperience,
                       List<QuestItem> questItems, Map<String, Integer> lootFloors, List<LootBatch> batches, long snapshotVersion) {
        super("world");
        this.victories = List.copyOf(victories);
        this.collected = Set.copyOf(collected);
        this.questExperience = Map.copyOf(questExperience);
        this.questItems = List.copyOf(questItems);
        this.lootFloors = Map.copyOf(lootFloors);
        this.batches = List.copyOf(batches);
        this.snapshotVersion = snapshotVersion;
        var defeats = new HashSet<UUID>();
        var pieces = new HashSet<UUID>();
        for (VictoryReceipt victory : this.victories) {
            if (!defeats.add(victory.defeat().npc()) || victory.awards().stream().flatMap(award -> award.claims().stream())
                    .anyMatch(claim -> !pieces.add(claim.piece().pieceId()))) {
                throw new IllegalArgumentException("Duplicate victory or claim");
            }
        }
        if (batches.stream().map(batch -> batch.owner() + "/" + batch.order()).distinct().count() != batches.size()
                || batches.stream().anyMatch(batch -> batch.status() != LootBatch.Status.APPLIED
                        || !this.collected.containsAll(batch.claimed()))
                || lootFloors.entrySet().stream().anyMatch(entry -> !validFloor(entry.getKey(), entry.getValue()))
                || questItems.stream().anyMatch(award -> !pieces.add(award.claim().piece().pieceId()))
                || questItems.stream().map(item -> List.of(item.owner(), item.order(), item.claim().required()))
                .distinct().count() != questItems.size()
                || snapshotVersion < 0 || !pieces.containsAll(collected)) {
            throw new IllegalArgumentException("Invalid reward collection record");
        }
    }

    /**
     * Restore cumulative quest rewards, defaulting to zero for older reward books.
     * @param attributes saved reward book
     * @return checked owner-to-experience amounts
     * @throws IllegalArgumentException if a quest recipient or experience format is invalid
     * @throws ArithmeticException if an amount does not fit
     */
    private static Map<String, Long> readQuestExperience(Attributes attributes) {
        var result = new LinkedHashMap<String, Long>();
        var values = attributes.valueOr("questExperience", AttributeMap.class, new AttributeMap(Map.of()));
        values.values().forEach((character, value) -> {
            if (!character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?")
                    || !(value instanceof BigInteger amount) || amount.signum() < 0) {
                throw new IllegalArgumentException("Invalid quest experience");
            }
            result.put(character, amount.longValueExact());
        });
        return result;
    }

    /**
     * Find the recorded original payout even after a lost response or restart.
     * @param id defeated NPC identity
     * @return original distribution if confirmed
     */
    public Optional<VictoryReceipt> victory(UUID id) {
        return victories.stream().filter(victory -> victory.defeat().npc().equals(id)).findFirst();
    }

    /**
     * Stage one new victory for a batch commit.
     * @param receipt complete original distribution
     * @return next version of the book
     * @throws IllegalArgumentException if the ledger already contains that victory or one of its pieces
     */
    public RewardBook confirm(VictoryReceipt receipt) {
        return confirm(receipt, List.of());
    }

    /**
     * Stage the original optional rewards and separate required quest items in one version.
     * @param receipt complete original optional distribution with all witnessed participants
     * @param required independently authorized required pieces issued by the same event
     * @return one detached next version
     */
    public RewardBook confirm(VictoryReceipt receipt, List<QuestItem> required) {
        var next = new ArrayList<>(victories);
        next.add(receipt);
        var allQuestItems = new ArrayList<>(questItems);
        allQuestItems.addAll(required);
        return new RewardBook(next, collected, questExperience, allQuestItems, lootFloors, batches, Math.incrementExact(snapshotVersion));
    }

    /**
     * Report expired and consumed claims only by the absence of an available result.
     * @param character authorized owner
     * @param now authoritative current time
     * @return the owner's currently open claims
     */
    public List<LootClaim> claims(String character, Instant now) {
        return Stream.concat(awards(character).flatMap(award -> award.claims().stream()),
                questItems.stream().filter(award -> award.owner().equals(character)).map(QuestItem::claim))
                .filter(claim -> now.isBefore(claim.expiresAt()) && !collected.contains(claim.piece().pieceId())).toList();
    }

    /**
     * Select only this character's already collected claims from qualifying original victories.
     * @param character authorized recipient
     * @param source predicate selecting original victories for the current operation
     * @return exact piece IDs originally awarded to and collected by that character
     */
    public Set<UUID> collectedPieces(String character, Predicate<VictoryReceipt> source) {
        return victories.stream().filter(source).flatMap(victory -> victory.awards().stream())
                .filter(award -> award.name().equals(character)).flatMap(award -> award.claims().stream())
                .map(claim -> claim.piece().pieceId()).filter(collected::contains).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Sum confirmed experience independently of any active session.
     * @param character authorized owner
     * @return total experience from witnessed victories and confirmed quests
     * @throws ArithmeticException if a stored total cannot be represented
     */
    public long experience(String character) {
        return awards(character).map(VictoryReceipt.Award::experience)
                .reduce(questExperience.getOrDefault(character, 0L), Math::addExact);
    }

    /**
     * Stage experience to be committed with one original quest completion receipt.
     * @param character authorized recipient
     * @param amount amount promised by the embedded quest definition
     * @return updated cumulative reward book
     * @throws IllegalArgumentException if the canonical recipient or amount is invalid
     * @throws ArithmeticException if cumulative experience or the version cannot fit
     */
    public RewardBook awardQuest(String character, long amount) {
        return awardQuest(character, amount, Optional.empty());
    }

    /**
     * Stage original quest experience and an exact private equipment claim in the same version.
     * @param character authorized recipient
     * @param amount amount promised by the embedded quest definition
     * @param item optional exact equipment already chosen in the confirmed private offer
     * @return staged new reward ledger
     * @throws IllegalArgumentException if the character or original reward binding is invalid
     */
    public RewardBook awardQuest(String character, long amount, Optional<QuestItem> item) {
        if (item.filter(award -> !award.owner().equals(character)).isPresent() || !character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || amount < 0) {
            throw new IllegalArgumentException("Invalid quest experience");
        }
        Math.addExact(experience(character), amount);
        var next = new LinkedHashMap<>(questExperience);
        next.merge(character, amount, Math::addExact);
        var awards = new ArrayList<>(questItems);
        item.ifPresent(awards::add);
        return new RewardBook(victories, collected, next, awards, lootFloors, batches, Math.incrementExact(snapshotVersion));
    }

    /**
     * Stage consumption of a validated claim together with the recipient's inventory.
     * @param piece id of the claim's original piece
     * @return next ledger version
     * @throws IllegalArgumentException if the claim was already collected or does not exist
     */
    public RewardBook collect(UUID piece) {
        var next = new HashSet<>(collected);
        if (!next.add(piece)) {
            throw new IllegalArgumentException("Reward claim already collected");
        }
        return new RewardBook(victories, next, questExperience, questItems, lootFloors, batches, Math.incrementExact(snapshotVersion));
    }

    /**
     * Resolve the personal minimum optional equipment grade.
     * @param owner canonical authorized character
     * @return lowest accepted grade, or the default accepting all grades
     */
    public int minimumQuality(String owner) {
        return lootFloors.getOrDefault(owner, 0);
    }

    /**
     * Stage one optional equipment preference without exposing or changing other owners.
     * @param owner exact canonical character
     * @param floor lowest accepted grade or the decline-all sentinel
     * @return next version or this ledger when the same preference was already confirmed
     */
    public RewardBook minimumQuality(String owner, int floor) {
        if (!validFloor(owner, floor)) {
            throw new IllegalArgumentException("Invalid loot preference");
        }
        if (floor == minimumQuality(owner)) {
            return this;
        }
        var next = new LinkedHashMap<>(lootFloors);
        if (floor == 0) {
            next.remove(owner);
        } else {
            next.put(owner, floor);
        }
        return new RewardBook(victories, collected, questExperience, questItems, next, batches, Math.incrementExact(snapshotVersion));
    }

    /**
     * Read only the original receipt belonging to this owner and order.
     * @param owner authoritative character
     * @param order exact original collector order
     * @return prior private decision or empty if absent or foreign
     */
    public Optional<LootBatch> batch(String owner, UUID order) {
        return batches.stream().filter(batch -> batch.owner().equals(owner) && batch.order().equals(order)).findFirst();
    }

    /**
     * Retain the last applied batch hint while the owner still has open claims.
     * @param owner authoritative character
     * @param now current authoritative time
     * @return last successful original hint when any pending claims still exist
     */
    public Optional<Boolean> moreClaims(String owner, Instant now) {
        if (claims(owner, now).isEmpty()) {
            return Optional.empty();
        }
        return batches.reversed().stream().filter(batch -> batch.owner().equals(owner) && batch.status() == LootBatch.Status.APPLIED)
                .findFirst().map(LootBatch::more);
    }

    /**
     * Stage one exact private collector result together with all corresponding claim consumptions.
     * @param receipt original decision already authorized against the current inbox and inventory
     * @return changed version to book atomically
     */
    public RewardBook collect(LootBatch receipt) {
        if (receipt.status() != LootBatch.Status.APPLIED || batch(receipt.owner(), receipt.order()).isPresent()) {
            throw new IllegalArgumentException("Loot batch must deliver pieces under a previously unseen order");
        }
        var next = new HashSet<>(collected);
        if (receipt.claimed().stream().anyMatch(piece -> !next.add(piece))) {
            throw new IllegalArgumentException("Loot claim already collected");
        }
        var originals = new ArrayList<>(batches);
        originals.add(receipt);
        return new RewardBook(victories, next, questExperience, questItems, lootFloors, originals, Math.incrementExact(snapshotVersion));
    }

    /**
     * Validate a minimum optional grade against the canonical owner namespace.
     * @param owner stored or currently authorized owner
     * @param minimum checked requested floor
     * @return whether the entry may be saved
     */
    private static boolean validFloor(String owner, int minimum) {
        return owner.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") && minimum >= 0 && minimum <= NpcLoot.DECLINE_ALL;
    }

    /**
     * Read only recorded private preferences, defaulting to acceptance on older snapshots.
     * @param attributes saved reward book
     * @return mutable detached map that the constructor validates and freezes
     */
    private static Map<String, Integer> readFloors(Attributes attributes) {
        var floors = new LinkedHashMap<String, Integer>();
        var values = attributes.valueOr("lootFloors", AttributeMap.class, new AttributeMap(Map.of()));
        values.values().forEach((owner, value) -> {
            if (!(value instanceof BigInteger minimum)) {
                throw new IllegalArgumentException("Invalid loot preference");
            }
            floors.put(owner, minimum.intValueExact());
        });
        return floors;
    }

    /**
     * Recover the original completion reward even after its collection or expiry.
     * @param owner exact private recipient
     * @param order original authorized quest decision already resolved by the quest service
     * @return exact original equipment identity if the decision awarded one
     */
    public Optional<UUID> questItem(String owner, UUID order) {
        return questItems.stream().filter(award -> award.owner().equals(owner) && award.order().equals(order)
                        && !award.claim().required())
                .map(award -> award.claim().piece().pieceId()).findFirst();
    }

    /**
     * Find the exact required delivery piece earned by the owner for a specific accepted run.
     * @param owner original authorized recipient
     * @param run exact accepted run identity, rather than a caller-selected completion order
     * @return original required claim identity even if it has already been collected
     */
    public Optional<UUID> requiredQuestItem(String owner, UUID run) {
        return questItems.stream().filter(award -> award.owner().equals(owner) && award.order().equals(run) && award.claim().required())
                .map(award -> award.claim().piece().pieceId()).findFirst();
    }

    /**
     * Original private quest claim and the immutable booking that established its owner.
     * @param owner canonical authorized character
     * @param order original quest decision or independent mandatory material allocation
     * @param claim exact equipment or material offered to the witness
     */
    public record QuestItem(String owner, UUID order, LootClaim claim) {
        /** @return original saved reward and booking binding */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("owner", owner, "order", order.toString(), "claim", claim.attributes()));
        }

        /**
         * Resolve the exact private equipment receipt using the ordinary object decoder.
         * @param row saved reward binding
         * @param resolver configured normal attribute decoder
         * @return restored original quest reward
         */
        private static QuestItem read(AttributeMap row, Attributes.Resolver resolver) {
            return new QuestItem(row.require("owner", String.class), UUID.fromString(row.require("order", String.class)),
                    resolver.restore(row.require("claim", AttributeMap.class), LootClaim.class));
        }
    }

    /**
     * Select only one owner's awards for a projection.
     * @param character canonical character ID
     * @return original awards for that character
     */
    private Stream<VictoryReceipt.Award> awards(String character) {
        return victories.stream().flatMap(victory -> victory.awards().stream())
                .filter(award -> award.name().equals(character));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("victories", victories.stream().map(VictoryReceipt::attributes).toList());
        attributes.put("collected", collected.stream().sorted().map(UUID::toString).toList());
        if (!questItems.isEmpty()) {
            attributes.put("questItems", questItems.stream().map(QuestItem::attributes).toList());
        }
        if (!questExperience.isEmpty()) {
            attributes.put("questExperience", new AttributeMap(Map.copyOf(questExperience)));
        }
        if (!lootFloors.isEmpty()) {
            attributes.put("lootFloors", new AttributeMap(Map.copyOf(lootFloors)));
        }
        if (!batches.isEmpty()) {
            attributes.put("batches", batches.stream().map(LootBatch::attributes).toList());
        }
        if (snapshotVersion != 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, snapshotVersion);
        }
    }
}
