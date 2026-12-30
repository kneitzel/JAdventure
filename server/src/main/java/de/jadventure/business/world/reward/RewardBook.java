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
    /** Version checked by atomic snapshot commits. */
    @ManualAttributes("snapshotVersion")
    private final long snapshotVersion;

    /** Create an empty, uncommitted ledger. */
    public RewardBook() {
        this(List.of(), Set.of(), Map.of(), 0);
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
     * @param snapshotVersion durable commit sequence
     * @throws IllegalArgumentException if victories or claims are duplicated or a consumption is unknown
     */
    private RewardBook(List<VictoryReceipt> victories, Set<UUID> collected, Map<String, Long> questExperience,
                       long snapshotVersion) {
        super("world");
        this.victories = List.copyOf(victories);
        this.collected = Set.copyOf(collected);
        this.questExperience = Map.copyOf(questExperience);
        this.snapshotVersion = snapshotVersion;
        var defeats = new HashSet<UUID>();
        var pieces = new HashSet<UUID>();
        for (VictoryReceipt victory : this.victories) {
            if (!defeats.add(victory.defeat().npc()) || victory.awards().stream().flatMap(award -> award.claims().stream())
                    .anyMatch(claim -> !pieces.add(claim.piece().pieceId()))) {
                throw new IllegalArgumentException("Duplicate victory or claim");
            }
        }
        if (snapshotVersion < 0 || !pieces.containsAll(collected)) {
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
        var next = new ArrayList<>(victories);
        next.add(receipt);
        return new RewardBook(next, collected, questExperience, Math.incrementExact(snapshotVersion));
    }

    /**
     * Report expired and consumed claims only by the absence of an available result.
     * @param character authorized owner
     * @param now authoritative current time
     * @return the owner's currently open claims
     */
    public List<LootClaim> claims(String character, Instant now) {
        return awards(character).flatMap(award -> award.claims().stream())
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
        if (!character.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || amount < 0) {
            throw new IllegalArgumentException("Invalid quest experience");
        }
        Math.addExact(experience(character), amount);
        var next = new LinkedHashMap<>(questExperience);
        next.merge(character, amount, Math::addExact);
        return new RewardBook(victories, collected, next, Math.incrementExact(snapshotVersion));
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
        return new RewardBook(victories, next, questExperience, Math.incrementExact(snapshotVersion));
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
        if (!questExperience.isEmpty()) {
            attributes.put("questExperience", new AttributeMap(Map.copyOf(questExperience)));
        }
        if (snapshotVersion != 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, snapshotVersion);
        }
    }
}
