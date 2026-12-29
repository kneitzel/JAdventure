package org.jadv.protocol.terrain;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/** Stable catalogue of the original outdoor and interior assets shared by editor and game. */
public final class BuildKit {
    /** Resource prefix local to the reviewed protocol archive. */
    private static final String ROOT = "build-kit/";

    /** Catalogue only. */
    private BuildKit() {}

    /** Ground brushes in the order shown after the legacy terrain controls. */
    public enum Ground {
        /** The existing original grass. */ GRASS('g', "grass", "Gras", 0x699664),
        /** Dry bare ground. */ EARTH('E', "earth", "Erde", 0x826149),
        /** Small loose stones. */ GRAVEL('G', "gravel", "Kies", 0xc5b99b),
        /** Regular outdoor stones. */ PAVING('P', "paving", "Pflaster", 0xa48972),
        /** Exposed walkable rock. */ ROCK('R', "rock", "Fels", 0x777e89),
        /** Wet-looking ground. */ MUD('M', "mud", "Schlamm", 0x503b37),
        /** Walkable edge beside water. */ SHORE('S', "shore", "Uferübergang", 0xa59c78),
        /** Larger interior masonry tiles. */ FLAGSTONES('F', "flagstones", "Steinplatten", 0x909a8c),
        /** Indoor wooden floor. */ PLANKS('W', "planks", "Holzdielen", 0x805536);

        /** Cached alphabet lookup without allocating arrays when reading a terrain cell. */
        private static final Map<Character, Ground> BY_SYMBOL =
                Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Ground::symbol, g -> g));

        /** Character persisted in the map raster. */
        private final char symbol;
        /** Stable catalogue and asset identifier. */
        private final String id;
        /** Visible brush label. */
        private final String label;
        /** Representative sRGB colour for small maps and history. */
        private final int colour;

        /**
         * @param symbol persisted raster character
         * @param id stable catalogue key and file basename
         * @param label visible brush title
         * @param colour representative sRGB colour
         */
        Ground(char symbol, String id, String label, int colour) {
            this.symbol = symbol;
            this.id = id;
            this.label = label;
            this.colour = colour;
        }

        /** @return persisted raster character */
        public char symbol() { return symbol; }

        /** @return stable catalogue key */
        public String id() { return id; }

        /** @return visible brush title */
        public String label() { return label; }

        /** @return representative sRGB colour */
        public int colour() { return colour; }

        /** @return bundled tile path, or null for the existing procedural grass */
        public String imageResource() { return this == GRASS ? null : ROOT + "ground/" + id + ".png"; }

        /**
         * @param symbol raster character
         * @return matching build-kit brush or null
         */
        public static Ground find(int symbol) {
            return symbol >= 'A' && symbol <= 'z' ? BY_SYMBOL.get((char) symbol) : null;
        }
    }

    /**
     * Named reusable shapes. Coordinates use metres with Y up, X along the reference edge and +Z in front.
     * Each model's origin is its attachment point on the edge. The catalogue contains appearance only.
     */
    public enum Piece {
        /** Straight stone wall. */ STRAIGHT_WALL("straight-wall", "Gerade Wand"),
        /** Right-angle stone wall. */ WALL_CORNER("wall-corner", "Ecke"),
        /** Unlocked open entrance. */ PASSAGE("passage", "Offener Durchgang"),
        /** Trim around a doorway. */ DOORFRAME("doorframe", "Türrahmen"),
        /** Wooden door leaf. */ DOOR("door", "Tür"),
        /** Cloth hanging. */ BANNER("banner", "Banner"),
        /** Brass holder with a decorative torch. */ TORCH_HOLDER("torch-holder", "Fackelhalter"),
        /** A recessed masonry ornament. */ NICHE("niche", "Nische");

        /** Cached exact key lookup for placements. */
        private static final Map<String, Piece> BY_ID =
                Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Piece::id, p -> p));

        /** Stable catalogue identifier and model basename. */
        private final String id;
        /** Visible piece label. */
        private final String label;

        /**
         * @param id stable catalogue key and model basename
         * @param label visible name
         */
        Piece(String id, String label) {
            this.id = id;
            this.label = label;
        }

        /** @return stable catalogue key */
        public String id() { return id; }

        /** @return visible piece name */
        public String label() { return label; }

        /** @return classpath path of the original GLB */
        public String modelResource() { return ROOT + "pieces/" + id + ".glb"; }

        /**
         * @param id stable catalogue key or null
         * @return corresponding piece or null
         */
        public static Piece find(String id) { return id == null ? null : BY_ID.get(id); }
    }

    /**
     * @param symbol candidate terrain code
     * @return true for a paintable, built-in raster cell
     */
    public static boolean terrainSymbol(int symbol) {
        return "w~=".indexOf(symbol) >= 0 || Ground.find(symbol) != null;
    }
}
