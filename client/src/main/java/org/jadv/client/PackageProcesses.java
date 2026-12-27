package org.jadv.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

/** One launch owns only its own processes, temporary profile and native extraction directories. */
@Accessors(fluent = true)
final class PackageProcesses implements AutoCloseable {
    /** Delete only after the actual children exit. */
    @Getter(AccessLevel.PACKAGE)
    private final Path directory;
    /** The child JVMs in start order, with the local server started last. */
    private final ArrayList<Process> children = new ArrayList<>();
    /** Prevent a new process after a concurrent terminal shutdown starts. */
    private boolean closed;

    /** Allocate a unique private work directory.
     * @throws IOException on a failed allocation
     */
    PackageProcesses() throws IOException { directory = Files.createTempDirectory("jadventure-"); }

    /** Start and own a child without racing cleanup.
     * @param builder original child command
     * @return the owned child process
     * @throws IOException when a child cannot start
     */
    synchronized Process start(ProcessBuilder builder) throws IOException {
        if (closed) throw new IOException("Spielprogramm wird beendet.");
        var child = builder.start();
        children.add(child);
        return child;
    }

    /** Stop only owned children and retain their files when any exit cannot be confirmed. */
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        boolean ended = true;
        for (Process child : children.reversed()) if (child.isAlive()) child.destroy();
        for (Process child : children.reversed()) {
            try {
                if (!child.waitFor(5, TimeUnit.SECONDS)) {
                    child.destroyForcibly();
                    if (!child.waitFor(3, TimeUnit.SECONDS)) ended = false;
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                ended = false;
            }
        }
        if (!ended) {
            System.err.println("Arbeitsverzeichnis wegen unbestätigtem Prozessende erhalten: " + directory);
            return;
        }
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException unavailable) {
            System.err.println("Arbeitsverzeichnis konnte nicht entfernt werden: " + directory);
        }
    }
}
