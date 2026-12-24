package org.jadv.client;

import javafx.application.Application;
import org.jadv.client.editor.WorldEditor;
import java.util.Arrays;

/** Plain entry point for the packaged JavaFX runtime. */
public final class Launcher {
    /** Launcher only. */
    private Launcher() {}

    /** Opens the game or its profile selector.
     * @param args optional named server and profile arguments
     */
    public static void main(String[] args) {
        var flags = Arrays.asList(args);
        boolean meadow = flags.contains("--meadow") || flags.stream().anyMatch(a -> a.startsWith("--player="));
        Application.launch(flags.contains("--editor") ? WorldEditor.class :
                meadow ? Adventure.class : Login.class, args);
    }
}
