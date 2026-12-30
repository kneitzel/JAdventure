package de.jadventure.business.world.reward;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * A private claim identified by the original piece offered in it.
 *
 * <p>The complete {@link ItemPiece} identity lets an owner request the original award.
 * Ordinary and quest-scoped deadlines use authoritative time. A permanent required claim has no stored deadline. The {@link RewardBook}
 * tracks whether that ID has already been collected.</p>
 */
@Getter
@Accessors(fluent = true)
public final class LootClaim extends GameObject {
    /** Piece transferred unchanged at collection. */
    @StoredAttribute("piece")
    private final ItemPiece piece;
    /** Quality selected before offering this piece. */
    @StoredAttribute("quality")
    private final Quality quality;
    /** Exclusive collection deadline, or the largest instant for a permanent required claim. */
    @ManualAttributes("expiresAt")
    private final Instant expiresAt;
    /** Whether the item is required in its own quest workflow and protected from ordinary loot filters. */
    @ManualAttributes("required")
    private final boolean required;

    /**
     * Create one confirmed ordinary claim.
     * @param piece reserved original piece
     * @param quality selected reward quality
     * @param expiresAt exclusive collection deadline
     */
    public LootClaim(ItemPiece piece, Quality quality, Instant expiresAt) {
        this(piece, quality, expiresAt, false);
    }

    /**
     * Capture a required item with no expiration.
     * @param piece reserved original piece
     * @param quality confirmed reward quality
     * @return the owner's permanent protected claim
     */
    public static LootClaim required(ItemPiece piece, Quality quality) {
        return required(piece, quality, Instant.MAX);
    }

    /**
     * Capture a required item subject only to its own quest lifetime.
     * @param piece reserved original piece
     * @param quality confirmed reward quality
     * @param expiresAt quest-specific deadline, or the largest instant for a permanent claim
     * @return protected claim independent of ordinary loot rules and preferences
     */
    public static LootClaim required(ItemPiece piece, Quality quality, Instant expiresAt) {
        return new LootClaim(piece, quality, expiresAt, true);
    }

    /**
     * Check the persisted claim policy before exposing the piece.
     * @param piece original detached piece
     * @param quality confirmed reward quality
     * @param expiresAt exact deadline, or the largest instant for a permanent required claim
     * @param required whether this item is protected from ordinary loot preferences
     */
    private LootClaim(ItemPiece piece, Quality quality, Instant expiresAt, boolean required) {
        super(piece.pieceId().toString());
        this.piece = piece;
        this.quality = Objects.requireNonNull(quality, "loot quality");
        this.expiresAt = Objects.requireNonNull(expiresAt, "loot expiry");
        this.required = required;
        if (!required && permanent()) {
            throw new IllegalArgumentException("An ordinary claim requires a finite expiry");
        }
    }

    /**
     * Restore this claim and its original piece together.
     * @param attributes saved claim
     * @param piece saved piece value
     * @param quality saved quality value
     * @throws IllegalArgumentException if its saved address differs from the piece
     */
    @RestoreConstructor
    LootClaim(Attributes attributes, ItemPiece piece, Quality quality) {
        this(piece, quality, attributes.map().values().containsKey("expiresAt")
                        ? Instant.parse(attributes.require("expiresAt", String.class)) : Instant.MAX,
                attributes.valueOr("required", Boolean.class, false));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Claim identity differs from its piece");
        }
    }


    /** @return whether the protected claim has no collection deadline */
    public boolean permanent() {
        return Instant.MAX.equals(expiresAt);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        if (!permanent()) {
            attributes.put("expiresAt", expiresAt.toString());
        }
        if (required) {
            attributes.put("required", true);
        }
    }

    /** Quality of a reserved reward. */
    public enum Quality {
        /** Raw material from its independent award. */
        MATERIAL,
        /** Starter-grade equipment. */
        GREY,
        /** Ordinary white-quality equipment. */
        WHITE,
        /** Improved green equipment. */
        GREEN,
        /** Rare blue equipment. */
        BLUE,
        /** High-grade silver equipment. */
        SILVER,
        /** Exceptional gold equipment. */
        GOLD
    }
}
