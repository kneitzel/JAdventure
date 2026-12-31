package de.jadventure.business.world.area;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.Attributes;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A renewable ground location whose state is guarded by the owning area's monitor.
 *
 * <p>A site uses its {@link ItemPlacement} to select a template and position. A successful removal
 * reserves the replacement identity and a refill deadline. Both values survive a reload, so a retry
 * uses the same successor. Callers observe the site through {@link View}, which can describe an empty
 * location while the deadline is pending.</p>
 */
public final class FindSite extends GameObject {
    /** Current piece or null while waiting for the refill deadline. */
    @ManualAttributes("piece")
    private ItemPiece piece;
    /** Reserved replacement and its deadline, absent while a piece is present. */
    @ManualAttributes({"refillAt", "replacementId"})
    private Refill refill;

    /**
     * Start a site with its initial piece from the map's template.
     * @param placement configuration in the area's map
     * @param template reusable state of the initial piece
     */
    FindSite(ItemPlacement placement, ItemTemplate template) {
        super(placement.id());
        requireTemplate(placement, template);
        this.piece = new ItemPiece(template);
    }

    /**
     * Restore either the original piece or its pending deadline.
     * @param attributes saved placement and exclusive state
     * @throws IllegalArgumentException if the saved site state is incompatible
     * @throws java.time.format.DateTimeParseException if the saved deadline is not a UTC instant
     */
    @RestoreConstructor
    FindSite(Attributes attributes) {
        super(attributes);
        ItemPlacement.requireId(name());
        boolean occupied = attributes.map().values().containsKey("piece");
        boolean waiting = attributes.map().values().containsKey("refillAt");
        boolean reserved = attributes.map().values().containsKey("replacementId");
        if (!stackSize().isEmpty() || occupied == waiting || waiting != reserved) {
            throw new IllegalArgumentException("Invalid saved find site: " + name());
        }
        if (occupied) {
            piece = attributes.object("piece", ItemPiece.class);
        } else {
            String saved = attributes.require("replacementId", String.class);
            UUID replacementId = UUID.fromString(saved);
            if (!replacementId.toString().equals(saved)) {
                throw new IllegalArgumentException("Non-canonical replacement ID: " + saved);
            }
            refill = new Refill(Instant.parse(attributes.require("refillAt", String.class)), replacementId);
        }
    }

    /**
     * Capture the ground location without exposing this mutable game object.
     * @param placement configuration resolved from the current map
     * @return immutable view of the current site state
     */
    View view(ItemPlacement placement) {
        return new View(placement, Optional.ofNullable(piece), Optional.ofNullable(refill).map(Refill::at));
    }

    /**
     * Check the piece ID already in use at this site, whether present or reserved.
     * @return the active or pending piece identity
     */
    UUID pieceId() {
        return piece == null ? refill.pieceId() : piece.pieceId();
    }

    /**
     * Detach the exact piece, starting the delay only for the successful removal.
     * @param pieceId identity expected by the caller
     * @param now controlled authoritative time of removal
     * @param refillSeconds delay authored in the current map
     * @return detached piece if the expected identity was present
     * @throws java.time.DateTimeException if the refill deadline is outside the instant range
     */
    Optional<ItemPiece> take(UUID pieceId, Instant now, int refillSeconds) {
        if (piece == null || !piece.pieceId().equals(pieceId)) {
            return Optional.empty();
        }
        var next = new Refill(now.plusSeconds(refillSeconds), UUID.randomUUID());
        ItemPiece removed = piece;
        piece = null;
        refill = next;
        return Optional.of(removed);
    }

    /**
     * Check whether the waiting period has elapsed.
     * @param now controlled authoritative time
     * @return whether the site is empty and its deadline reached
     */
    boolean refillDue(Instant now) {
        return refill != null && !refill.at().isAfter(now);
    }

    /**
     * Publish one replacement for a due site.
     * @param placement configuration resolved from the current map
     * @param template current reusable state for the replacement
     * @param now controlled authoritative time
     * @return newly created piece, if the site was due
     * @throws IllegalArgumentException if the template does not match the placement
     */
    Optional<ItemPiece> refill(ItemPlacement placement, ItemTemplate template, Instant now) {
        if (!refillDue(now)) {
            return Optional.empty();
        }
        requireTemplate(placement, template);
        piece = new ItemPiece(template, refill.pieceId());
        refill = null;
        return Optional.of(piece);
    }

    /**
     * Verify the template that belongs to the site.
     * @param placement configuration resolved from the current map
     * @param template definition resolved for the placement
     * @throws IllegalArgumentException if the template is incompatible
     */
    private static void requireTemplate(ItemPlacement placement, ItemTemplate template) {
        if (!placement.templateId().equals(template.id())) {
            throw new IllegalArgumentException("Wrong item template for " + placement.id());
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        if (piece == null) {
            attributes.put("refillAt", refill.at().toString());
            attributes.put("replacementId", refill.pieceId().toString());
        } else {
            attributes.put("piece", piece.attributes());
        }
    }

    /**
     * One read-only observation of the placed ground state.
     * @param placement ground location and refill settings
     * @param piece current piece, when present
     * @param refillAt pending refill deadline, when waiting
     */
    public record View(ItemPlacement placement, Optional<ItemPiece> piece, Optional<Instant> refillAt) {
    }

    /**
     * An absolute deadline and the replacement identity used after a retry or restoration.
     * @param at earliest permitted refill time
     * @param pieceId reserved identity used when materializing the replacement
     */
    private record Refill(Instant at, UUID pieceId) {
    }
}
