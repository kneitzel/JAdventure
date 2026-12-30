package de.jadventure.business.world.exploration;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.Attributes;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Exact fixed terrain remembered by one player in one area.
 *
 * <p>The stored identity combines the canonical player address with the exact {@link AreaId}. Different
 * instances therefore have separate memory even if they share a map. The snapshot contains fixed terrain
 * observations indexed by cell and excludes current occupants or other characters' discoveries.</p>
 */
public final class Exploration extends GameObject {
    /** Canonical character address. */
    @ManualAttributes("playerId")
    private final String playerId;
    /** Canonical zone or instance address. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Last personally seen fixed terrain symbols by packed absolute coordinate. */
    @ManualAttributes("cells")
    private final Map<Integer, Integer> cells;

    /**
     * Capture private terrain knowledge using only personally observed fixed terrain.
     * @param playerId canonical character address
     * @param area canonical area address
     * @param cells known cells, copied on construction
     */
    public Exploration(String playerId, AreaId area, Map<Integer, Integer> cells) {
        super(key(playerId, area));
        this.playerId = playerId;
        this.area = area;
        this.cells = Map.copyOf(cells);
    }

    /**
     * Restore a private terrain snapshot from the normal attribute store.
     * @param attributes saved owner, identity and symbols
     * @throws IllegalArgumentException if any saved cell, symbol, owner or area is inconsistent
     * @throws ArithmeticException if a saved code does not fit in a long
     */
    @RestoreConstructor
    Exploration(Attributes attributes) {
        this(attributes.require("playerId", String.class), new AreaId(attributes.require("area", String.class)),
                readCells(attributes));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Private terrain memory identity mismatch");
        }
    }

    /**
     * Derive a compact, stable file address for this owner and area.
     * @param playerId canonical player identity
     * @param area canonical area address
     * @return dedicated snapshot ID
     */
    public static String id(String playerId, AreaId area) {
        return "exploration/" + key(playerId, area);
    }

    /** @return snapshot address for the encoded owner and area */
    public String id() {
        return "exploration/" + name();
    }

    /**
     * Reject a mismatched snapshot identity even if a derived address collides.
     * @param playerId canonical owner expected by the caller
     * @param area area expected by the caller
     * @return whether the stored identity belongs to the caller
     */
    public boolean belongsTo(String playerId, AreaId area) {
        return this.playerId.equals(playerId) && this.area.equals(area);
    }

    /** @return immutable confirmed terrain memory */
    public Map<Integer, Integer> cells() {
        return cells;
    }

    /**
     * Compute a compact file key from two distinct typed IDs.
     * @param playerId canonical owner
     * @param area canonical area address
     * @return lowercase UUID string used for file addressing
     */
    private static String key(String playerId, AreaId area) {
        return UUID.nameUUIDFromBytes((playerId + "\0" + area.value()).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * Read symbols represented as a packed coordinate followed by a byte of terrain.
     * @param attributes saved data
     * @return private symbols by signed-safe absolute coordinate
     */
    private static Map<Integer, Integer> readCells(Attributes attributes) {
        Map<Integer, Integer> cells = new LinkedHashMap<>();
        for (BigInteger code : attributes.map().requireList("cells", BigInteger.class)) {
            long encoded = code.longValueExact();
            int symbol = (int) (encoded & 0xff);
            long coordinate = encoded >>> 8;
            if (coordinate >= 1L << 30 || (symbol != '.' && symbol != '#' && symbol != '~')
                    || cells.putIfAbsent((int) coordinate, symbol) != null) {
                throw new IllegalArgumentException("Invalid private terrain cell");
            }
        }
        return cells;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("playerId", playerId);
        attributes.put("area", area.value());
        attributes.put("cells", cells.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> ((long) entry.getKey() << 8) | entry.getValue()).toList());
    }
}
