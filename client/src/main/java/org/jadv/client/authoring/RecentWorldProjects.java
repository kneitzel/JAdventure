package org.jadv.client.authoring;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.jadv.client.window.ProfileFile;
import org.jadv.protocol.message.Game;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.WRITE;

/** Recent authoring projects stored in the separate local editor profile. */
public final class RecentWorldProjects {
    /** Enough paths for the initial project chooser without an unbounded history. */
    private static final int LIMIT=10;
    /** Maximum byte length of a settings file read from disk. */
    private static final int BYTES=65_536;
    /** The only supported entry point for a source project. */
    private static final String WORLD="World.json";
    /** One atomically replaced preference in the editor profile. */
    private final Path file;

    /** @param file preference file within the editor profile */
    public RecentWorldProjects(Path file) {
        this.file=file.toAbsolutePath().normalize();
    }

    /** @return distinct existing projects, most recently opened first */
    List<Path> entries() {
        try {
            var json=Game.JSON.readTree(ProfileFile.read(file,BYTES));
            if (json==null || !json.isArray()) return List.of();
            var projects=new LinkedHashSet<Path>();
            for (var entry:json) {
                if (!entry.isTextual()) continue;
                try {
                    Path value=Path.of(entry.asText());
                    if (value.isAbsolute() && namedWorld(value) && Files.isRegularFile(value))
                        projects.add(value.toRealPath());
                } catch (IOException | InvalidPathException ignored) {
                    // A removed or unreadable project does not prevent opening the remaining entries.
                }
                if (projects.size()>=LIMIT) break;
            }
            return List.copyOf(projects);
        } catch (IOException corrupt) {
            return List.of();
        }
    }

    /** @param worldJson successfully opened project entry point
     * @throws IOException if the local editor settings cannot be updated */
    void opened(Path worldJson) throws IOException {
        var path=worldJson.toRealPath();
        if (!namedWorld(path) || !Files.isRegularFile(path)) throw new IOException("World.json ist keine Projektdatei.");
        var mutex=file.resolveSibling(file.getFileName()+".lock");
        synchronized (RecentWorldProjects.class) {
            try {
                ProfileFile.create(mutex,new byte[0]);
            } catch (FileAlreadyExistsException existing) {
                // Both editor windows use the same local update lock.
            }
            try (var channel=FileChannel.open(mutex,WRITE,NOFOLLOW_LINKS);var locked=channel.tryLock()) {
                if (locked==null) throw new IOException("Die Projektliste wird gerade gespeichert.");
                var next=new ArrayList<>(entries());
                next.remove(path);
                next.addFirst(path);
                var output=next.stream().limit(LIMIT).map(Path::toString).toList();
                ProfileFile.write(file,Game.JSON.writeValueAsBytes(output));
            }
        }
    }

    /** @param path candidate source @return whether the entry names a World.json file */
    private static boolean namedWorld(Path path) { return path.getFileName()!=null && WORLD.equals(path.getFileName().toString()); }
}
