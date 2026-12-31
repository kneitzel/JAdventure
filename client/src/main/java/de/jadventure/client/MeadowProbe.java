package de.jadventure.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/**
 * Drive a running native meadow window for local acceptance checks.
 *
 * <p>Use the supplied exchange directory for command and observation files. Dispatch
 * input through the same desktop path as normal interaction and record the
 * confirmed result separately. The probe checks the real input path without
 * inventing scene changes or bypassing the server projection.</p>
 */
final class MeadowProbe {
    /** Temporary test folder with one submitted command and one render observation. */
    private final Path directory;
    /** Last observation published by this process. */
    private String previous = "";

    /**
     * Use an explicitly supplied local directory for the packaged process probe.
     * @param directory isolated harness folder
     */
    MeadowProbe(Path directory) {
        this.directory = directory;
    }

    /**
     * Queue at most one prepared test command for the next SDL poll.
     * @param dispatch supplier of native events on the desktop thread
     */
    void input(Consumer<String[]> dispatch) {
        Path command = directory.resolve("command");
        if (!Files.exists(command)) {
            return;
        }
        try {
            String[] arguments = Files.readString(command).strip().split(" ");
            Files.delete(command);
            dispatch.accept(arguments);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read the local window probe", failure);
        }
    }

    /**
     * Confirm a native event was received and forwarded to the session.
     * @param action accepted SDL action
     */
    void dispatched(String action) {
        try {
            Files.writeString(directory.resolve("dispatched"), action);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot acknowledge native meadow input", failure);
        }
    }

    /**
     * Report the observed scene after rendering a frame.
     * @param observation visible markers and confirmed game state
     */
    void observe(String observation) {
        if (observation.equals(previous)) {
            return;
        }
        try {
            Path pending = directory.resolve("observation.tmp");
            Files.writeString(pending, observation);
            Files.move(pending, directory.resolve("observation"), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            previous = observation;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot publish the local window probe", failure);
        }
    }
}
