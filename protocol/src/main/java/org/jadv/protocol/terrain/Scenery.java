package org.jadv.protocol.terrain;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Original built-in landscape models and their symbols in restricted terrain views. */
public enum Scenery {
    /** Stone well in the human village. */
    HUMAN_WELL("humanwell", 'Q', .58, false),
    /** Timber-framed house. */
    TIMBER_HOUSE("timberhouse", 'H', 1.45, true),
    /** Orc village fire. */
    ORC_FIRE("orcfire", 'J', .55, false),
    /** Segment of a pointed timber palisade. */
    ORC_PALISADE("orcpalisade", 'L', .52, true),
    /** Sheltered house of the orc settlement. */
    ORC_HUT("orchut", 'U', 1.4, true),
    /** Broad-leaved tree. */
    TREE("tree", 'A', .48, true),
    /** Stone outcrop. */
    ROCK("rock", 'B', .58, true);

    /** Presets indexed by their exact authoring names. */
    private static final Map<String, Scenery> KINDS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Scenery::kind, Function.identity()));
    /** Presets indexed by their released marker. */
    private static final Map<Character, Scenery> SYMBOLS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Scenery::symbol, Function.identity()));

    /** Model name in the authoring format. */
    private final String kind;
    /** Stable marker in the personal map. */
    private final char symbol;
    /** Model radius in metres as built in the client. */
    private final double nominalRadius;
    /** Default optical behaviour unless overridden at the placement. */
    private final boolean blocksVision;

    /**
     * @param kind exact model name
     * @param symbol restricted-view marker
     * @param nominalRadius visual radius in metres
     * @param blocksVision default optical behaviour
     */
    Scenery(String kind, char symbol, double nominalRadius, boolean blocksVision) {
        this.kind = kind;
        this.symbol = symbol;
        this.nominalRadius = nominalRadius;
        this.blocksVision = blocksVision;
    }

    /** @return exact model name */
    public String kind() { return kind; }
    /** @return released marker */
    public char symbol() { return symbol; }
    /** @return model radius in metres as built in the client */
    public double nominalRadius() { return nominalRadius; }
    /** @return default optical behaviour */
    public boolean blocksVision() { return blocksVision; }

    /**
     * @param kind authored name
     * @return the project's built-in model, or null
     */
    public static Scenery byKind(String kind) { return KINDS.get(kind); }

    /**
     * @param symbol released marker
     * @return the matching model, or null for ground or legacy scenery
     */
    public static Scenery bySymbol(char symbol) { return SYMBOLS.get(symbol); }
}
