package de.jadventure.business.world.reward;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Complete durable award distribution for one defeated exemplar.
 *
 * <p>A receipt ties the original {@link NpcDefeat} and confirmation time to one area and a
 * fixed list of recipients. Each {@link Award} carries the confirmed experience and the
 * owner's original loot claims. The {@link RewardBook} stores the result for replay without
 * calculating awards again.</p>
 */
@Getter
@Accessors(fluent = true)
public final class VictoryReceipt extends GameObject {
    /** Original area address. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Defeat and its validated contribution data. */
    @ManualAttributes("defeat")
    private final NpcDefeat defeat;
    /** Time used to calculate the original claims' deadlines. */
    @ManualAttributes("confirmedAt")
    private final Instant confirmedAt;
    /** Original awards including consumed and expired claims. */
    @ManualAttributes("awards")
    private final List<Award> awards;

    /**
     * Capture every participant's award before publishing any result.
     * @param area original area address
     * @param defeat witnessed defeat
     * @param confirmedAt authoritative server time
     * @param awards beneficiaries in the defeat's original order
     * @throws IllegalArgumentException if the benefits differ from eligible contributors
     */
    public VictoryReceipt(AreaId area, NpcDefeat defeat, Instant confirmedAt, List<Award> awards) {
        super(defeat.name());
        this.area = Objects.requireNonNull(area, "victory area");
        this.defeat = defeat;
        this.confirmedAt = Objects.requireNonNull(confirmedAt, "confirmation time");
        this.awards = List.copyOf(awards);
        if (!this.awards.stream().map(Award::name).toList().equals(defeat.contributors().stream()
                .map(NpcDefeat.Contributor::character).toList())) {
            throw new IllegalArgumentException("Victory awards do not match contributors");
        }
        var pieces = new HashSet<UUID>();
        if (this.awards.stream().flatMap(award -> award.claims().stream())
                .anyMatch(claim -> !pieces.add(claim.piece().pieceId()) || !claim.expiresAt().isAfter(confirmedAt))) {
            throw new IllegalArgumentException("Invalid or duplicated victory claim");
        }
    }

    /**
     * Restore the original distribution without rolling any reward again.
     * @param attributes saved victory receipt
     * @throws IllegalArgumentException if the saved victory ID or recipient data is inconsistent
     */
    @RestoreConstructor
    VictoryReceipt(Attributes attributes) {
        this(new AreaId(attributes.require("area", String.class)), attributes.object("defeat", NpcDefeat.class),
                Instant.parse(attributes.require("confirmedAt", String.class)), attributes.objects("awards", Award.class));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Victory identity differs from its defeated NPC");
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("area", area.value());
        attributes.put("defeat", defeat.attributes());
        attributes.put("confirmedAt", confirmedAt.toString());
        attributes.put("awards", awards.stream().map(Award::attributes).toList());
    }

    /** A single beneficiary's experience and original claims in a victory receipt. */
    @Getter
    @Accessors(fluent = true)
    public static final class Award extends GameObject {
        /** Rounded personal experience, calculated once at confirmation. */
        @ManualAttributes("experience")
        private final long experience;
        /** Original material and equipment claims, in roll order. */
        @ManualAttributes("claims")
        private final List<LootClaim> claims;

        /**
         * Capture a beneficiary's part of the durable distribution.
         * @param character canonical character ID
         * @param experience personal experience
         * @param claims reserved personal claims
         * @throws IllegalArgumentException if experience is negative
         */
        public Award(String character, long experience, List<LootClaim> claims) {
            super(character);
            if (experience < 0) {
                throw new IllegalArgumentException("Victory experience cannot be negative");
            }
            this.experience = experience;
            this.claims = List.copyOf(claims);
        }

        /**
         * Read the amount and original claims for the saved beneficiary.
         * @param attributes saved award
         */
        @RestoreConstructor
        Award(Attributes attributes) {
            this(attributes.require("name", String.class), attributes.require("experience", BigInteger.class)
                    .longValueExact(), attributes.objects("claims", LootClaim.class));
        }

        /** {@inheritDoc} */
        @Override
        protected void writeAttributes(Map<String, Object> attributes) {
            super.writeAttributes(attributes);
            attributes.put("experience", experience);
            attributes.put("claims", claims.stream().map(LootClaim::attributes).toList());
        }
    }
}
