package de.jadventure.business.world.reward;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Objects;

/**
 * A private claim identified by the original piece offered in it.
 *
 * <p>The complete {@link ItemPiece} identity lets an owner request the original award.
 * The claim's absolute expiry is checked against authoritative time. The {@link RewardBook}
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
    /** Exclusive instant through which this ordinary claim can be collected. */
    @StoredAttribute("expiresAt")
    private final Instant expiresAt;

    /**
     * Create one confirmed ordinary claim.
     * @param piece reserved original piece
     * @param quality selected reward quality
     * @param expiresAt exclusive collection deadline
     */
    public LootClaim(ItemPiece piece, Quality quality, Instant expiresAt) {
        super(piece.pieceId().toString());
        this.piece = piece;
        this.quality = Objects.requireNonNull(quality, "loot quality");
        this.expiresAt = Objects.requireNonNull(expiresAt, "loot expiry");
    }

    /**
     * Restore this claim and its original piece together.
     * @param attributes saved claim
     * @param piece saved piece value
     * @param quality saved quality value
     * @param expiresAt saved expiresAt value
     * @throws IllegalArgumentException if its saved address differs from the piece
     */
    @RestoreConstructor
    LootClaim(Attributes attributes, ItemPiece piece, Quality quality, Instant expiresAt) {
        this(piece, quality, expiresAt);
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Claim identity differs from its piece");
        }
    }


    /** Quality of a reserved ordinary reward. */
    public enum Quality {
        /** Raw material from its independent award. */
        MATERIAL,
        /** Ordinary white-quality equipment. */
        WHITE,
        /** Improved equipment from the exclusive equipment roll. */
        GREEN
    }
}
