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
import java.util.UUID;

/**
 * A bounded objective and its immutable exchange receipts for one accepted assignment.
 *
 * <p>A run keeps the accepted objective together with its original offer, onset, deadline and
 * confirmed progress. Use {@link #phase(Instant)} for a read-time projection. Victory proofs
 * are checked against the NPC template, area and original time via
 * {@link #matchesVictory(String, AreaId, Instant)}. The owning {@link QuestBook} persists the
 * receipts and scopes access to the character.</p>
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
     * @param ending optional final receipt
     * @throws IllegalArgumentException if a receipt or proof contradicts the run
     */
    QuestRun(UUID id, QuestDefinition definition, Receipt acceptance, List<UUID> proofs, Optional<Receipt> ending) {
        super(id.toString());
        this.definition = Objects.requireNonNull(definition);
        this.acceptance = Objects.requireNonNull(acceptance);
        this.proofs = List.copyOf(proofs);
        this.ending = Objects.requireNonNull(ending);
        if (acceptance.action() != Action.ACCEPT || !acceptance.run().equals(id)
                || this.proofs.size() > definition.objective().required()
                || new HashSet<>(this.proofs).size() != this.proofs.size()) {
            throw new IllegalArgumentException("Invalid quest acceptance or proof history");
        }
        if (ending.filter(receipt -> !receipt.run().equals(id) || receipt.action() == Action.ACCEPT
                || receipt.at().isBefore(acceptance.at()) || !receipt.at().isBefore(deadline())
                || (receipt.action() == Action.COMPLETE && (!ready() || receipt.experience() != definition.terms().experience())))
                .isPresent()) {
            throw new IllegalArgumentException("Invalid quest ending");
        }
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
        return active(occurred) && occurred.isAfter(acceptance.at())
                && objective.supplier().equals(template) && objective.area().equals(area);
    }

    /** @return whether enough distinct proofs fulfill this objective */
    public boolean ready() {
        return proofs.size() == definition.objective().required();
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
     * @return updated run
     */
    QuestRun prove(UUID proof) {
        var next = new ArrayList<>(proofs);
        next.add(proof);
        return new QuestRun(id(), definition, acceptance, next, ending);
    }

    /**
     * Stage the single terminal outcome of the exact accepted run.
     * @param receipt committed close or completion
     * @return terminal run
     */
    QuestRun close(Receipt receipt) {
        return new QuestRun(id(), definition, acceptance, proofs, Optional.of(receipt));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("definition", definition.attributes());
        attributes.put("acceptance", acceptance.attributes());
        attributes.put("proofs", proofs.stream().map(UUID::toString).toList());
        ending.ifPresent(receipt -> attributes.put("ending", receipt.attributes()));
    }

    /** The three actions that need an explicit preview and confirmation. */
    public enum Action {
        /** Create a run with a pinned definition. */
        ACCEPT,
        /** Close the exact run without payout. */
        ABANDON,
        /** Book payout when every proof is present. */
        COMPLETE
    }

    /** Effective phase of an authorized journal line. */
    public enum Phase {
        /** At least one proof remains to be acquired. */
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
     */
    public record Receipt(UUID order, UUID offer, UUID run, Action action, Instant at, long experience, int reputation,
                          int standingChange) {
        /** Validate bounds and keep payouts exclusive to completion. */
        public Receipt {
            Objects.requireNonNull(order);
            Objects.requireNonNull(offer);
            Objects.requireNonNull(run);
            Objects.requireNonNull(action);
            Objects.requireNonNull(at);
            if (experience < 0 || (action != Action.COMPLETE && (experience != 0 || standingChange != 0))
                    || reputation < -1000 || reputation > 1000 || standingChange < -1000 || standingChange > 1000) {
                throw new IllegalArgumentException("Invalid quest receipt benefits");
            }
        }

        /** @return complete persisted decision */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("order", order.toString(), "offer", offer.toString(), "run", run.toString(),
                    "action", action.name(), "at", at.toString(), "experience", experience, "reputation", reputation,
                    "standingChange", standingChange));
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
                            ? map.require("standingChange", BigInteger.class).intValueExact() : 0);
        }
    }
}
