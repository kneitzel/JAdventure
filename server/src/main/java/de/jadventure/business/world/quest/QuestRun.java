package de.jadventure.business.world.quest;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * A bounded objective and its immutable exchange receipts for one accepted assignment.
 *
 * <p>A run keeps the accepted objective together with its original offer, onset, deadline and
 * confirmed progress. Use {@link #phase(Instant)} for a read-time projection. Victory proofs
 * are checked against the NPC template, area and original time via
 * {@link #matchesVictory(String, AreaId, Instant)}. The owning {@link QuestBook} persists the
 * receipts and scopes access to the character. Allocated material IDs remain bound to the run even when the owner
 * stores a piece, so there is no replacement allocation by freeing a carried slot.</p>
 */
@Getter
@Accessors(fluent = true)
public final class QuestRun extends GameObject {
    /** Exact accepted definition, embedded to survive revisions or removal. */
    @ManualAttributes("definition")
    private final QuestDefinition definition;
    /** First confirmed acceptance and original binding to the offered revision. */
    @ManualAttributes("acceptance")
    private final Receipt acceptance;
    /** Confirmed source identities, independent of the ordinary loot decision. */
    @ManualAttributes("proofs")
    private final List<UUID> proofs;
    /** Exact mandatory material claims allocated by original qualifying victories. */
    @ManualAttributes("materialClaims")
    private final List<UUID> materialClaims;
    /** Individually booked originals accepted as intermediate deliveries on this same assignment. */
    @ManualAttributes("deliveries")
    private final List<Receipt> deliveries;
    /** Original terminal receipt, empty for an ongoing or expired assignment. */
    @ManualAttributes("ending")
    private final Optional<Receipt> ending;

    /**
     * Restore a run and cross-check its original acceptance, proofs and ending.
     * @param attributes saved accepted quest and proof history
     * @throws IllegalArgumentException if the saved ID, receipt or proofs are inconsistent
     */
    @RestoreConstructor
    QuestRun(Attributes attributes) {
        this(UUID.fromString(attributes.require("name", String.class)),
                attributes.object("definition", QuestDefinition.class),
                Receipt.read(attributes.require("acceptance", AttributeMap.class)), attributes.map()
                        .requireList("proofs", String.class).stream().map(UUID::fromString).toList(),
                attributes.map().values().containsKey("materialClaims")
                        ? attributes.map().requireList("materialClaims", String.class).stream().map(UUID::fromString).toList() : List.of(),
                attributes.map().values().containsKey("deliveries")
                        ? attributes.map().requireList("deliveries", AttributeMap.class).stream().map(Receipt::read).toList() : List.of(),
                Optional.ofNullable(attributes.valueOr("ending", AttributeMap.class, null)).map(Receipt::read));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Noncanonical quest run ID");
        }
    }

    /**
     * Restore the immutable domain state for one run or append one authorized change.
     * @param id stable run ID
     * @param definition pinned authored content
     * @param acceptance exact opening receipt
     * @param proofs confirmed original evidence
     * @param materialClaims exact personal claim IDs already allocated, including any stored pieces
     * @param deliveries ordered intermediate receipts for original pieces
     * @param ending optional final receipt
     * @throws IllegalArgumentException if a receipt or proof contradicts the run
     */
    QuestRun(UUID id, QuestDefinition definition, Receipt acceptance, List<UUID> proofs, List<UUID> materialClaims,
             List<Receipt> deliveries, Optional<Receipt> ending) {
        super(id.toString());
        this.definition = Objects.requireNonNull(definition);
        this.acceptance = Objects.requireNonNull(acceptance);
        this.proofs = List.copyOf(proofs);
        this.materialClaims = List.copyOf(materialClaims);
        this.deliveries = List.copyOf(deliveries);
        this.ending = Objects.requireNonNull(ending);
        if (acceptance.action() != Action.ACCEPT || !acceptance.run().equals(id)
                || this.proofs.size() > definition.objective().required()
                || new HashSet<>(this.proofs).size() != this.proofs.size()) {
            throw new IllegalArgumentException("Invalid quest acceptance or proof history");
        }
        validateDeliveries();
        if (ending.filter(receipt -> !receipt.run().equals(id) || !receipt.action().terminal()
                || receipt.at().isBefore(acceptance.at()) || !receipt.at().isBefore(deadline())
                || !this.deliveries.isEmpty() && receipt.at().isBefore(this.deliveries.getLast().at())
                || (receipt.action() == Action.COMPLETE && (!ready()
                || definition.deliveryPlan() != null && !definition.acceptsTurnIn(receipt.recipient()) || receipt.experience() != definition.terms().experience()
                || !receipt.membershipRank().equals(definition.terms().awardedRank()))))
                .isPresent()) {
            throw new IllegalArgumentException("Invalid quest ending");
        }
    }

    /**
     * Check the persisted sequence against its original letter, interval and permitted material count.
     * @throws IllegalArgumentException if the restored run contains a foreign or duplicate delivery
     */
    private void validateDeliveries() {
        var plan = definition.deliveryPlan();
        boolean letter = plan != null && !plan.letter().isEmpty();
        if (letter != acceptance.piece().isPresent() || (plan == null && !deliveries.isEmpty())
                || deliveries.stream().flatMap(receipt -> receipt.piece().stream()).distinct().count() != deliveries.size()
                || new HashSet<>(materialClaims).size() != materialClaims.size()
                || materialClaims.stream().anyMatch(id -> acceptance.piece().filter(id::equals).isPresent())
                || plan == null && !materialClaims.isEmpty()
                || plan != null && (materialClaims.size() > plan.required() || materialDelivered() > materialClaims.size())
                || deliveries.stream().skip(letter ? 1 : 0).anyMatch(receipt -> receipt.piece().filter(materialClaims::contains).isEmpty())) {
            throw new IllegalArgumentException("Invalid staged delivery history");
        }
        Instant previous = acceptance.at();
        for (Receipt receipt : deliveries) {
            if (receipt.action() != Action.DELIVER || receipt.piece().isEmpty() || !receipt.run().equals(id())
                    || receipt.at().isBefore(previous) || !receipt.at().isBefore(deadline())) {
                throw new IllegalArgumentException("Invalid staged delivery receipt");
            }
            previous = receipt.at();
        }
        if (letter && !deliveries.isEmpty() && !deliveries.getFirst().piece().equals(acceptance.piece())) {
            throw new IllegalArgumentException("Original letter must be recorded before material deliveries");
        }
    }

    /** @return whether the exact issued letter is still expected before the hunting stage */
    public boolean letterPending() {
        return acceptance.piece().isPresent() && deliveries.isEmpty();
    }

    /** @return number of confirmed original material arrivals, excluding the issued letter */
    public int materialDelivered() {
        return Math.max(0, deliveries.size() - (acceptance.piece().isPresent() ? 1 : 0));
    }

    /** @return whether an original win can still allocate a mandatory material for this accepted run */
    public boolean needsMaterial() {
        var plan = definition.deliveryPlan();
        return plan != null && !letterPending() && materialClaims.size() < plan.required();
    }

    /** @return whether the actual victory stage still expects another confirmed proof */
    public boolean needsProof() {
        return !letterPending() && proofs.size() < definition.objective().required();
    }

    /** @return exact run identity */
    public UUID id() {
        return acceptance.run();
    }

    /** @return exclusive deadline from the embedded terms and confirmed acceptance */
    public Instant deadline() {
        return acceptance.at().plusSeconds(definition.terms().timeLimit());
    }

    /**
     * Check the exclusive expiry boundary at the authoritative server time.
     * @param now time of the operation
     * @return whether the run is currently open to new decisions
     */
    public boolean active(Instant now) {
        return ending.isEmpty() && !now.isBefore(acceptance.at()) && now.isBefore(deadline());
    }

    /**
     * Check the source, area and original event time against this accepted run.
     * @param template confirmed reusable source
     * @param area exact area of the victory
     * @param occurred original event time
     * @return whether the victory matches the conditions of this run
     */
    public boolean matchesVictory(String template, AreaId area, Instant occurred) {
        var objective = definition.objective();
        Instant onset = acceptance.piece().isPresent() && !deliveries.isEmpty() ? deliveries.getFirst().at() : acceptance.at();
        return !letterPending() && active(occurred) && occurred.isAfter(onset)
                && objective.supplier().equals(template) && objective.area().equals(area);
    }

    /** @return whether all required proofs, original letter and material deliveries are confirmed */
    public boolean ready() {
        return !letterPending() && !needsProof() && (definition.deliveryPlan() == null
                || materialDelivered() == definition.deliveryPlan().required());
    }

    /**
     * Project current state without expiring or mutating a saved object during a read.
     * @param now authoritative server time
     * @return current or terminal phase
     */
    public Phase phase(Instant now) {
        return ending.map(receipt -> receipt.action() == Action.COMPLETE ? Phase.COMPLETED : Phase.ABANDONED)
                .orElseGet(() -> !now.isBefore(deadline()) ? Phase.EXPIRED : ready() ? Phase.READY : Phase.ACTIVE);
    }

    /**
     * Append a verified original event with on-time occurrence and no replay across runs.
     * @param proof exact durable defeat identity
     * @param material separately allocated original claim, or null when no material was needed
     * @return updated run including the personal proof and any allocated material
     */
    QuestRun prove(UUID proof, UUID material) {
        var next = new ArrayList<>(proofs);
        if (needsProof() && !next.contains(proof)) {
            next.add(proof);
        }
        var claims = new ArrayList<>(materialClaims);
        if (material != null) {
            claims.add(material);
        }
        return new QuestRun(id(), definition, acceptance, next, claims, deliveries, ending);
    }

    /**
     * Append one original confirmed intermediate booking without paying or closing the quest.
     * @param receipt exact authorized delivery, validated by the owning service
     * @return same run with the persisted original booking
     */
    QuestRun deliver(Receipt receipt) {
        var next = new ArrayList<>(deliveries);
        next.add(receipt);
        return new QuestRun(id(), definition, acceptance, proofs, materialClaims, next, ending);
    }

    /**
     * Stage the single terminal outcome of the exact accepted run.
     * @param receipt committed close or completion
     * @return terminal run
     */
    QuestRun close(Receipt receipt) {
        return new QuestRun(id(), definition, acceptance, proofs, materialClaims, deliveries, Optional.of(receipt));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("definition", definition.attributes());
        attributes.put("acceptance", acceptance.attributes());
        attributes.put("proofs", proofs.stream().map(UUID::toString).toList());
        if (!materialClaims.isEmpty()) {
            attributes.put("materialClaims", materialClaims.stream().map(UUID::toString).toList());
        }
        if (!deliveries.isEmpty()) {
            attributes.put("deliveries", deliveries.stream().map(Receipt::attributes).toList());
        }
        ending.ifPresent(receipt -> attributes.put("ending", receipt.attributes()));
    }

    /** Exact choices that require their own private preview and confirmation. */
    public enum Action {
        /** Create a run with a pinned definition. */
        ACCEPT,
        /** Close the exact run without payout. */
        ABANDON,
        /** Book payout when every proof is present. */
        COMPLETE,
        /** Book an individually confirmed material or letter while keeping the run open. */
        DELIVER;

        /** @return whether this choice ends the active assignment */
        public boolean terminal() {
            return this == COMPLETE || this == ABANDON;
        }
    }

    /** Effective phase of an authorized journal line. */
    public enum Phase {
        /** The letter, a qualifying proof or a required original delivery is still outstanding. */
        ACTIVE,
        /** The assignment is ready to turn in. */
        READY,
        /** The original payout has already been booked. */
        COMPLETED,
        /** The original participant withdrew from the assignment. */
        ABANDONED,
        /** The run reached its exclusive deadline. */
        EXPIRED
    }

    /**
     * Original confirmed decision visible only through its owner's quest book.
     * @param order idempotent request identity
     * @param offer exact preview identity
     * @param run original accepted identity
     * @param action accepted choice
     * @param at effective time of the booking
     * @param experience actual booked experience
     * @param reputation original faction standing after the choice
     * @param standingChange applied faction change for this decision
     * @param membershipRank explicit resulting membership rank when the accepted terms changed it
     * @param piece issued original letter on acceptance, or exact piece consumed on partial delivery
     * @param recipient exact authored choice for the final payout of a staged run, or empty for legacy receipts
     */
    public record Receipt(UUID order, UUID offer, UUID run, Action action, Instant at, long experience, int reputation,
                          int standingChange, OptionalInt membershipRank, Optional<UUID> piece, String recipient) {
        /** Validate bounds and keep payouts exclusive to completion. */
        public Receipt {
            Objects.requireNonNull(order);
            Objects.requireNonNull(offer);
            Objects.requireNonNull(run);
            Objects.requireNonNull(action);
            Objects.requireNonNull(at);
            Objects.requireNonNull(membershipRank);
            Objects.requireNonNull(piece);
            if (!recipient.isEmpty()) {
                de.jadventure.business.world.npc.NpcTemplate.requireId(recipient);
            }
            membershipRank.ifPresent(rank -> VisitorCondition.checkRank(rank));
            if (experience < 0 || (action != Action.COMPLETE && (experience != 0 || standingChange != 0 || membershipRank.isPresent()))
                    || reputation < -1000 || reputation > 1000 || standingChange < -1000 || standingChange > 1000
                    || action == Action.DELIVER && piece.isEmpty() || action.terminal() && piece.isPresent()
                    || action != Action.COMPLETE && !recipient.isEmpty()) {
                throw new IllegalArgumentException("Invalid quest receipt benefits");
            }
        }

        /**
         * Construct the established receipt shape without an issued or partially delivered piece.
         * @param order stable request identity
         * @param offer checked preview
         * @param run original accepted assignment
         * @param action checked decision
         * @param at decision time
         * @param experience original payout
         * @param reputation confirmed standing
         * @param standingChange applied faction change
         * @param membershipRank newly confirmed membership, if any
         */
        public Receipt(UUID order, UUID offer, UUID run, Action action, Instant at, long experience, int reputation,
                       int standingChange, OptionalInt membershipRank) {
            this(order, offer, run, action, at, experience, reputation, standingChange, membershipRank, Optional.empty(), "");
        }

        /**
         * Create a receipt for terms that do not alter membership.
         * @param order idempotent request identity
         * @param offer exact preview identity
         * @param run original accepted identity
         * @param action accepted choice
         * @param at effective time of the booking
         * @param experience actual booked experience
         * @param reputation original faction standing after the choice
         * @param standingChange applied faction change for this decision
         */
        public Receipt(UUID order, UUID offer, UUID run, Action action, Instant at, long experience, int reputation, int standingChange) {
            this(order, offer, run, action, at, experience, reputation, standingChange, OptionalInt.empty());
        }

        /** @return complete persisted decision */
        private AttributeMap attributes() {
            var stored = new java.util.LinkedHashMap<String, Object>(Map.of("order", order.toString(), "offer", offer.toString(), "run", run.toString(),
                    "action", action.name(), "at", at.toString(), "experience", experience, "reputation", reputation,
                    "standingChange", standingChange));
            membershipRank.ifPresent(rank -> stored.put("membershipRank", rank));
            piece.ifPresent(id -> stored.put("piece", id.toString()));
            if (!recipient.isEmpty()) {
                stored.put("recipient", recipient);
            }
            return new AttributeMap(stored);
        }

        /**
         * Resolve the original immutable receipt without interpreting a new request.
         * @param map saved decision
         * @return validated receipt
         */
        private static Receipt read(AttributeMap map) {
            return new Receipt(UUID.fromString(map.require("order", String.class)), UUID.fromString(map.require("offer", String.class)),
                    UUID.fromString(map.require("run", String.class)), Action.valueOf(map.require("action", String.class)),
                    Instant.parse(map.require("at", String.class)), map.require("experience", BigInteger.class).longValueExact(),
                    map.require("reputation", BigInteger.class).intValueExact(),
                    map.values().containsKey("standingChange")
                            ? map.require("standingChange", BigInteger.class).intValueExact() : 0,
                    map.values().containsKey("membershipRank") ? OptionalInt.of(map.require("membershipRank", BigInteger.class).intValueExact())
                            : OptionalInt.empty(), map.values().containsKey("piece")
                            ? Optional.of(UUID.fromString(map.require("piece", String.class))) : Optional.empty(),
                    map.values().containsKey("recipient") ? map.require("recipient", String.class) : "");
        }
    }
}
