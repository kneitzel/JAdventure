package de.jadventure.world.adapter.file;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.level.model.LevelInstance;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/** Publishes fully written snapshots by atomic rename while holding an exclusive world lock. */
public final class SaveStore implements AutoCloseable {
    /**
     * Original schema 1 ownership record.
     * @param owner player profile
     * @param equipped true if wearing or holding it rather than storing it in the backpack
     */
    record Held(String owner, boolean equipped) {}

    /** Original meadow with independent instances of each item.
     * @param schema previous save format
     * @param content original game content
     * @param revision last published revision
     * @param positions saved players
     * @param stock pieces and timed offers
     * @param replies completed operations
     */
    private record Previous(int schema, String content, long revision, Map<String,Point> positions,
                            ItemStock stock, Map<String,String> replies) {
        /** Pins the original geometry before attaching a permanent run ID.
         * @return upgraded playthrough
         */
        LevelInstance migrate() {
            if (schema != 2 || !"drachenwiese-2".equals(content)) {
                throw new IllegalArgumentException("Unbekannter alter Spielstand");
            }
            return new LevelInstance(3, Game.CONTENT, UUID.randomUUID(), LevelDefinition.meadow(stock.spawns()),
                    revision, positions, stock, replies);
        }
    }

    /** Original save contract, used only during upgrade.
     * @param schema original version
     * @param content original map
     * @param revision last world revision
     * @param positions saved profiles
     * @param items owned pieces by old type ID
     * @param replies completed requests
     */
    private record Legacy(int schema, String content, long revision, Map<String,Point> positions,
                          Map<String,Held> items, Map<String,String> replies) {
        /** Converts exactly the five original offers and preserves all previous results.
         * @return validated replacement
         */
        LevelInstance migrate() {
            if (schema != 1 || !"drachenwiese-1".equals(content)) {
                throw new IllegalArgumentException("Unbekannter alter Spielstand");
            }
            var spawns = ItemSpawn.defaults();
            var unmatched = new HashMap<>(items);
            var pieces = new HashMap<String,ItemInstance>();
            var vacant = new HashMap<String,Long>();
            spawns.forEach((site, spawn) -> {
                var piece = ItemInstance.create(spawn.typeId(), spawn.position(), site);
                if (unmatched.containsKey(spawn.typeId())) {
                    Held held = unmatched.remove(spawn.typeId());
                    if (held == null || held.owner() == null) throw new IllegalArgumentException("Fehlender Besitzer");
                    piece = piece.held(held.owner(), held.equipped());
                    vacant.put(site, 0L);
                }
                pieces.put(piece.id(), piece);
            });
            if (!unmatched.isEmpty()) throw new IllegalArgumentException("Unbekannter alter Gegenstand");
            var stock = new ItemStock(spawns, pieces, vacant);
            return new Previous(2, "drachenwiese-2", revision, positions, stock, replies).migrate();
        }
    }

    /** Permanent save location. */
    private final Path file;
    /** Channel whose lifetime holds the lock independently of snapshot replacement. */
    private final FileChannel lock;
    /** Last successfully read or committed state. */
    private LevelInstance state;

    /**
     * Opens a world directory and refuses to overwrite an unreadable or busy save.
     * @param directory isolated save directory
     * @param level selected definition, pinned to this save
     * @throws UncheckedIOException on I/O failure
     * @throws IllegalStateException if another process owns the save
     */
    public SaveStore(Path directory, LevelDefinition level) {
        file = directory.resolve("drachenwiese.json");
        try {
            Files.createDirectories(directory);
            lock = FileChannel.open(directory.resolve("drachenwiese.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                if (lock.tryLock() == null) throw new IllegalStateException("Spielstand wird bereits verwendet");
                if (Files.notExists(file)) {
                    var positions = new HashMap<>(level.starts());
                    positions.remove("Drache");
                    state = new LevelInstance(3, Game.CONTENT, UUID.randomUUID(), level, 0, positions,
                            ItemStock.fresh(level.spawns()), Map.of());
                    write(state);
                } else {
                    var reader = Game.JSON.reader()
                            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                            .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                            .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
                    var root = reader.readTree(Files.readAllBytes(file));
                    int schema = root.path("schema").asInt();
                    state = switch (schema) {
                        case 1 -> reader.forType(Legacy.class).<Legacy>readValue(root).migrate();
                        case 2 -> reader.forType(Previous.class).<Previous>readValue(root).migrate();
                        case 3 -> reader.forType(LevelInstance.class).readValue(root);
                        default -> throw new IOException("Unbekanntes Speicherformat");
                    };
                    if (!state.level().equals(level)) {
                        throw new IOException("Spielstand passt nicht zum Level");
                    }
                    if (schema < 3) {
                        Path backup = file.resolveSibling("drachenwiese.schema" + schema + ".json");
                        if (Files.notExists(backup)) Files.copy(file, backup);
                        if (Files.mismatch(file, backup) != -1) throw new IOException("Abweichende Sicherung");
                        write(state);
                    }
                }
            } catch (IOException | RuntimeException e) {
                lock.close();
                throw e;
            }
        } catch (OverlappingFileLockException e) {
            throw new IllegalStateException("Spielstand wird bereits verwendet", e);
        } catch (IOException e) {
            throw new UncheckedIOException("Spielstand nicht lesbar: " + file, e);
        }
    }

    /**
     * Reads the current committed snapshot.
     * @return immutable save
     */
    public LevelInstance current() {
        return state;
    }

    /**
     * Commits changes to location, item ownership and operation result as a single unit.
     * A failed write leaves the old snapshot in effect.
     * @param revision last processed world revision
     * @param positions currently connected players' locations
     * @param stock proposed complete ownership and timer snapshot
     * @param operation player-scoped item request key, null for a position-only checkpoint
     * @param result response to replay with the corresponding operation
     * @throws UncheckedIOException on a failed write or atomic move
     */
    public void save(long revision, Map<String, Point> positions, ItemStock stock,
              String operation, String result) {
        save(revision,positions,stock,operation,result,state.openDoors());
    }

    /** @param revision last processed world revision
     * @param positions currently connected locations
     * @param stock confirmed inventory and timers
     * @param operation original request
     * @param result durable response
     * @param doors all confirmed door openings for this playthrough */
    public void save(long revision,Map<String,Point> positions,ItemStock stock,String operation,String result,
              Map<String,java.util.Set<String>> doors) {
        var all = new HashMap<>(state.positions());
        all.putAll(positions);
        var replies = new HashMap<>(state.replies());
        if (operation != null) replies.put(operation, result);
        write(new LevelInstance(3, Game.CONTENT, state.id(), state.level(), revision, all, stock, replies,doors));
    }

    /** Installs a validated new state only after its atomic replacement succeeds.
     * @param updated proposed snapshot
     */
    private void write(LevelInstance updated) {
        Path pending = file.resolveSibling("drachenwiese.tmp");
        try {
            ByteBuffer data = ByteBuffer.wrap(Game.JSON.writeValueAsBytes(updated));
            try (var out = FileChannel.open(pending, StandardOpenOption.WRITE,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            state = updated;
        } catch (IOException e) {
            throw new UncheckedIOException("Spielstand nicht speicherbar: " + file, e);
        }
    }

    /** Releases exclusive ownership of the save directory. */
    @Override public void close() {
        try {
            lock.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
