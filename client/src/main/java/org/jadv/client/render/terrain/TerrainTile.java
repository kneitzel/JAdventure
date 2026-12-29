package org.jadv.client.render.terrain;

import java.util.Map;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.Surface;

/**
 * Shared interpretation of a released field. Only the server determines which fields are visible.
 * @param symbol authorised fixed value
 * @param colour base RGB, already desaturated for memory
 * @param memory whether this is an earlier observation
 * @param height decorative relief in metres
 * @param walkable leave the movement plane clear
 * @param opaque mark full cover independently of walkability
 * @param appearance original authored ground detail family, if present
 */
public record TerrainTile(char symbol, int colour, boolean memory, float height, boolean walkable, boolean opaque,
                   String appearance) {
    /** Common background for undisclosed, evicted and unresolved terrain. */
    public static final int DARK = 0x0f202a;

    /**
     * Resolve only the requested field. Unknown symbols never trigger a resource lookup outside the visit.
     * @param patch filtered display
     * @param index row-major position within this patch
     * @param surfaces confirmed definitions in the current realm
     * @return renderable tile, or null until both field and definition are available
     */
    public static TerrainTile read(Patch patch, int index, Map<Character, Surface> surfaces) {
        char symbol = patch.cells().charAt(index);
        if (symbol == '?') return null;
        boolean memory = patch.remembered(index);
        if (Surface.dynamic(symbol)) {
            var surface = surfaces.get(symbol);
            if (surface == null || surface.symbol() != symbol) return null;
            int rgb = Integer.parseInt(surface.colour(), 1, 7, 16);
            return new TerrainTile(symbol, shade(rgb, memory), memory, Math.min(2, surface.height() / 100f),
                    surface.walkable(), surface.light() == 0, surface.id());
        }
        boolean opaque = symbol == '#' || symbol == 'f';
        return new TerrainTile(symbol, shade(builtInColour(symbol), memory), memory, 0, !opaque && symbol != '~', opaque, "");
    }

    /** Look up the fixed palette without consulting either view's terrain or resource cache.
     * @param symbol terrain character
     * @return canonical colour or a neutral colour for a custom character
     */
    public static int builtInColour(char symbol) {
        var ground = BuildKit.Ground.find(symbol);
        if (ground != null) return ground.colour();
        return switch (symbol) {
            case '.' -> 0x699664;
            case 'w', 'p' -> 0xd3a26b;
            case '~' -> 0x35899a;
            case '=' -> 0xb6814b;
            case 'f' -> 0x315e4c;
            case 'A' -> 0x416747;
            case 'B' -> 0x806f61;
            case 'Q' -> 0x5d8295;
            case 'H' -> 0xa77b5c;
            case 'J' -> 0xc36d37;
            case 'L', 'U' -> 0x845d43;
            case '#', 'c', 'r' -> 0x596066;
            case 'h', 't', 's', 'd', 'm' -> 0x945a48;
            default -> 0x54656b;
        };
    }

    /**
     * Keep terrain differences visible in memory even on very dark or very bright fields.
     * @param rgb unmodified display colour
     * @param memory whether a grey tone is required
     * @return RGB for both projections
     */
    private static int shade(int rgb, boolean memory) {
        if (!memory) return rgb;
        int brightness = ((rgb >> 16) + 2 * (rgb >> 8 & 255) + (rgb & 255)) / 4;
        return (58 + brightness / 2) * 0x010101;
    }
}
