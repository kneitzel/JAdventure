package de.jadventure.world.inventory;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/**
 * An offer at a named site in one world.
 * @param typeId stable catalog key
 * @param position original drop position
 * @param respawnSeconds positive delay after pickup, null for a one-time offer
 */
public record ItemSpawn(String typeId, Point position, Long respawnSeconds) {
    /** Strict reader for keyed server definitions. */
    private static final ObjectReader READER = Game.JSON.readerFor(new TypeReference<Map<String,ItemSpawn>>() {})
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    /** Reject unknown types, invalid positions and unusable delays before opening a game. */
    public ItemSpawn {
        ItemInstance.validate(typeId, position);
        if (respawnSeconds != null && (respawnSeconds <= 0 || respawnSeconds > Integer.MAX_VALUE)) {
            throw new IllegalArgumentException("Ungültige Respawn-Frist");
        }
    }

    /** Reads the packaged one-time offers.
     * @return default sites
     */
    public static Map<String,ItemSpawn> defaults() {
        try (var in = Objects.requireNonNull(Game.class.getResourceAsStream("/spawns.json"))) {
            return Map.copyOf(READER.readValue(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads a complete alternative set for a separate save.
     * @param file trusted local server configuration
     * @return sites by stable key
     */
    public static Map<String,ItemSpawn> load(Path file) {
        try {
            return Map.copyOf(READER.readValue(file.toFile()));
        } catch (IOException e) {
            throw new UncheckedIOException("Ungültige Fundstellen: " + file, e);
        }
    }
}
