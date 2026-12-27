package org.jadv.editor;

import javafx.application.Application;

/** Starts a single offline editing session without a player profile. */
public final class EditorLauncher {
    /** Entry point only. */
    private EditorLauncher() {}

    /**
     * Open the bundled example or an explicit local world.
     * @param args optional file path and protected template override
     */
    public static void main(String[] args) {
        Application.launch(WorldEditor.class, args);
    }
}
