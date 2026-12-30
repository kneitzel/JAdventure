package de.jadventure.facade.game.client.protocol;

import com.google.protobuf.ByteString;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/**
 * Encode the shared coordinates and sparse terrain format of a personal view.
 *
 * <p>The view uses a {@value #SIDE} by {@value #SIDE} local window. Absolute packed
 * points have two unsigned 15-bit axes, east first and north second. Window
 * offsets are row-major. Use {@link #requirePair(int)} on received packed
 * coordinates before decoding them.
 * Sparse terrain entries encode an index and symbol as consecutive little-endian
 * unsigned 16-bit integers. Serialization orders indices, and reading rejects
 * duplicates, disordered indices, unknown symbols and truncated entries.
 * Use {@link #actorKey(VisibleActor)} to retain a visible representation across
 * frames. The observation key is distinct from permission to interact.</p>
 */
public final class ViewWire {
    /** Observation and memory windows use 96 cells on each axis. */
    public static final int SIDE = 96;
    /** Maximum observation and memory mask offset. */
    public static final int CELLS = SIDE * SIDE;
    /** One coordinate axis is encoded in 15 bits. */
    public static final int AXIS_LIMIT = 1 << 15;
    /** Account operation used to fetch personal observation frames. */
    public static final String OPERATION = "frame";
    /** Protocol major understood by both applications. */
    public static final int VERSION = 3;

    /** Prevent instantiation. */
    private ViewWire() { }

    /**
     * Pack two absolute, unsigned 15-bit coordinates.
     * @param x east coordinate
     * @param y north coordinate
     * @return packed cell or dimensions minus one
     * @throws IllegalArgumentException if either coordinate is outside the contract
     */
    public static int pair(int x, int y) {
        if (x < 0 || y < 0 || x >= AXIS_LIMIT || y >= AXIS_LIMIT) {
            throw new IllegalArgumentException("Personal view coordinates exceed the 15-bit axes");
        }
        return x | y << 15;
    }

    /**
     * Validate a packed point before decoding its axes.
     * @param pair generated unsigned point
     * @throws IllegalArgumentException if spare bits are set
     */
    public static void requirePair(int pair) {
        if (pair < 0 || pair >>> 30 != 0) {
            throw new IllegalArgumentException("Invalid personal view coordinate");
        }
    }

    /**
     * Decode the lower axis of a valid packed point.
     * @param pair packed point
     * @return east coordinate
     */
    public static int x(int pair) {
        return pair & (AXIS_LIMIT - 1);
    }

    /**
     * Decode the upper axis of a valid packed point.
     * @param pair packed point
     * @return north coordinate
     */
    public static int y(int pair) {
        return pair >>> 15;
    }

    /**
     * Preserve the released key even when an anonymous actor has no interaction reference.
     * @param actor visible figure
     * @return its visit-local observation key
     */
    public static long actorKey(VisibleActor actor) {
        return actor.getObservation() == 0 ? actor.getReference() : actor.getObservation();
    }

    /**
     * Serialize deterministic little-endian pairs of unsigned 16-bit window index and symbol.
     * @param cells visible or personally recalled symbols indexed in the current window
     * @return ordered sparse stream
     * @throws IllegalArgumentException if the stream would contain invalid indices or symbols
     */
    public static ByteString symbols(Map<Integer, Integer> cells) {
        if (cells.size() > CELLS) {
            throw new IllegalArgumentException("Too many released terrain symbols");
        }
        var bytes = ByteBuffer.allocate(4 * cells.size()).order(ByteOrder.LITTLE_ENDIAN);
        cells.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            int index = entry.getKey();
            int symbol = entry.getValue();
            requireSymbol(index, symbol);
            bytes.putShort((short) index).putShort((short) symbol);
        });
        return ByteString.copyFrom(bytes.flip());
    }

    /**
     * Parse a complete sparse symbol stream and reject malformed changes before applying any field.
     * @param bytes bounded stream in wire order
     * @return ordered immutable cells
     * @throws IllegalArgumentException if indices, sizes or symbols do not follow the contract
     */
    public static List<Symbol> symbols(ByteString bytes) {
        if (bytes.size() > 4 * CELLS || bytes.size() % 4 != 0) {
            throw new IllegalArgumentException("Invalid personal view symbol stream size");
        }
        var input = bytes.asReadOnlyByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
        var cells = new ArrayList<Symbol>(bytes.size() / 4);
        int prior = -1;
        while (input.hasRemaining()) {
            int index = Short.toUnsignedInt(input.getShort());
            int symbol = Short.toUnsignedInt(input.getShort());
            requireSymbol(index, symbol);
            if (index <= prior) {
                throw new IllegalArgumentException("Unordered personal view symbol stream");
            }
            cells.add(new Symbol(index, symbol));
            prior = index;
        }
        return List.copyOf(cells);
    }

    /**
     * Read a bounded little-endian bit mask.
     * @param bytes packed bit mask
     * @return selected offsets in the current window
     * @throws IllegalArgumentException if the mask extends beyond a window
     */
    public static BitSet mask(ByteString bytes) {
        if (bytes.size() > CELLS / 8) {
            throw new IllegalArgumentException("Personal view mask extends past its window");
        }
        return BitSet.valueOf(bytes.asReadOnlyByteBuffer());
    }

    /**
     * Check that a symbol and its index belong to this dialect's released terrain vocabulary.
     * @param index row-major window index
     * @param symbol open ground, opaque wall, or transparent obstruction
     */
    private static void requireSymbol(int index, int symbol) {
        if (index < 0 || index >= CELLS || (symbol != '.' && symbol != '#' && symbol != '~')) {
            throw new IllegalArgumentException("Invalid personal view terrain symbol or index");
        }
    }

    /**
     * One cell released relative to the generated terrain window coordinates.
     * @param index index in a 96 by 96 window
     * @param value terrain symbol
     */
    public record Symbol(int index, int value) { }
}
