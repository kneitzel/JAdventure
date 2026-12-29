package org.jadv.client.window;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A single-use offer to remove specific old layouts. Preferences carry no deletion authority. */
public final class LayoutPrompt {
    /** All commands in their tab order on each page. */
    @lombok.RequiredArgsConstructor
    public enum Command {
        /** Default decision. */
        KEEP("Behalten"),
        /** Explicit destructive decision. */
        REMOVE("Alte Layouts löschen"),
        /** Toggle only the future question. */
        MUTE("Nicht mehr fragen"),
        /** Scan manually, independently of the preference. */
        SCAN("Jetzt prüfen"),
        /** Enable the next automatic question. */
        ENABLE("Wieder fragen"),
        /** Return without acting. */
        BACK("Zurück"),
        /** Read the next unavailable path. */
        NEXT("Weiter");

        /** Visible German command. */
        @lombok.Getter
        private final String label;
    }

    /** Location of the original layouts, never a game directory. */
    private final Path folder;
    /** Single opt-out setting. */
    private final Path preference;
    /** Shared launcher directory for this pair only, absent for a single launch. */
    private final Path pair;
    /** One offer, discarded when the dialog closes. */
    private LegacyLayouts offer;
    /** Available choices on the current page. */
    @lombok.Getter
    private List<Command> commands = List.of();
    /** Default and keyboard focus. */
    @lombok.Getter
    private int selection;
    /** Pending checkbox, never applied on cancellation. */
    @lombok.Getter
    private boolean muted;
    /** Window title. */
    @lombok.Getter
    private String title = "";
    /** Explanation, with no account identifiers on a question. */
    @lombok.Getter
    private List<String> lines = List.of();
    /** Paths to report after an operation. */
    private List<Path> errors = List.of();
    /** Index of current error. */
    private int error;
    /** Prompt at most once after successful initialisation. */
    private boolean started;

    /** Associate an operating-system profile and optional launcher group.
     * @param home operating-system home
     * @param pair shared temporary pair directory or null for a single start
     */
    public LayoutPrompt(Path home, Path pair) {
        this.pair = pair;
        folder = home.resolve(".jadventure");
        preference = folder.resolve("jme/layout-prompt-v1.txt");
    }

    /** Inspect only after the first frame and claim an automatic question once per launch group. */
    public void started() {
        if (started) return;
        started = true;
        if (!suppressed()) scan(false);
    }

    /** Check the persisted opt-out. Damaged preferences never grant deletion.
     * @return true only for the explicit opt-out
     */
    private boolean suppressed() {
        try {
            return "off".equals(new String(ProfileFile.read(preference, 3), StandardCharsets.US_ASCII));
        } catch (IOException | UnsupportedOperationException failure) {
            report(preference);
            return false;
        }
    }

    /** Elect one of the two launched processes even if the other has already answered.
     * @return true when this process owns this launch group's question
     */
    private boolean claim() {
        if (pair == null) return true;
        Path marker = pair.resolve("layout-prompt.claim");
        try {
            Files.createFile(marker);
            return true;
        } catch (FileAlreadyExistsException other) {
            return false;
        } catch (IOException unavailable) {
            report(marker);
            return false;
        }
    }

    /** Offer the current matches. No identifiers appear before confirmation.
     * @param manual whether this is an explicit request
     */
    private void scan(boolean manual) {
        LegacyLayouts selection = LegacyLayouts.scan(folder);
        if (selection.count() == 0) {
            selection.failures().forEach(LayoutPrompt::report);
            if (manual) {
                if (selection.failures().isEmpty()) result("Keine passenden alten Anordnungen gefunden.");
                else problems(selection.failures());
            }
            return;
        }
        if (!manual && !claim()) return;
        offer = selection;
        muted = false;
        page("Alte Fensteranordnungen löschen?", List.of(
                "Alte Layoutdateien in diesem Benutzerprofil: " + selection.count(),
                "Sie können zu mehreren Spielkonten und zur lokalen",
                "Drachenwiese gehören. JAdventure übernimmt sie nicht.",
                "Spielstände, Figuren und Tastenkürzel bleiben erhalten."),
                Command.KEEP, Command.REMOVE, Command.MUTE);
    }

    /** Open local settings without reading old files. */
    public void settings() {
        dismiss();
        page("Alte Anordnungen", List.of(
                suppressed() ? "Die automatische Nachfrage ist aus." : "Die automatische Nachfrage ist an.",
                "Du kannst jetzt prüfen oder die Nachfrage für den",
                "nächsten Spielstart wieder aktivieren."),
                Command.SCAN, Command.ENABLE, Command.BACK);
    }

    /** Show a page with the first choice selected.
     * @param title heading
     * @param lines explanation
     * @param choices visible commands
     */
    private void page(String title, List<String> lines, Command... choices) {
        this.title = title;
        this.lines = lines;
        commands = List.of(choices);
        selection = 0;
    }

    /** Move keyboard focus without making a decision.
     * @param step signed increment
     */
    public void move(int step) {
        if (active()) selection = Math.floorMod(selection + step, commands.size());
    }

    /** Check whether the background must ignore events.
     * @return whether the modal currently owns all input
     */
    public boolean active() {
        return !commands.isEmpty();
    }

    /** Escape, native close and Back never change the saved preference or the old files. */
    public void dismiss() {
        commands = List.of();
        offer = null;
        muted = false;
        selection = 0;
        errors = List.of();
    }

    /** Execute a complete click or confirmed keyboard choice.
     * @param index row index, ignored on misses
     */
    public void choose(int index) {
        if (index < 0 || index >= commands.size()) return;
        switch (commands.get(index)) {
            case MUTE -> {
                muted = !muted;
                selection = 0;
            }
            case KEEP -> decide(false);
            case REMOVE -> decide(true);
            case BACK -> dismiss();
            case SCAN -> scan(true);
            case ENABLE -> {
                if (save("on")) result("JAdventure fragt beim nächsten Start mit Treffern.");
                else problems(List.of(preference));
            }
            case NEXT -> {
                error++;
                showProblem();
            }
        }
    }

    /** Consume the offer before attempting file operations.
     * @param remove whether this exact selection was confirmed for removal
     */
    private void decide(boolean remove) {
        LegacyLayouts current = offer;
        boolean remember = muted;
        dismiss();
        var failed = new ArrayList<>(remove ? current.removeConfirmed() : current.failures());
        if (remember && !save("off")) failed.add(preference);
        if (!failed.isEmpty()) problems(failed);
    }

    /** Save only the future question preference.
     * @param value on or off
     * @return whether the write completed
     */
    private boolean save(String value) {
        try {
            ProfileFile.write(preference, value.getBytes(StandardCharsets.US_ASCII));
            return true;
        } catch (IOException | UnsupportedOperationException failure) {
            return false;
        }
    }

    /** Show a non-destructive information page.
     * @param message result text
     */
    private void result(String message) {
        page("Alte Anordnungen", List.of(message), Command.BACK);
    }

    /** Keep paths visible after an unsuccessful manual operation.
     * @param paths inaccessible or changed entries
     */
    private void problems(List<Path> paths) {
        errors = List.copyOf(paths);
        errors.forEach(LayoutPrompt::report);
        error = 0;
        showProblem();
    }

    /** Present one failed path at a time. */
    private void showProblem() {
        var detail = List.of("Geändert, unsicher oder nicht zugänglich.",
                "Das Spiel läuft weiter. Details auch im Terminal.", errors.get(error).toString());
        String heading = "Datei prüfen   " + (error + 1) + " / " + errors.size();
        if (error + 1 < errors.size()) page(heading, detail, Command.BACK, Command.NEXT);
        else page(heading, detail, Command.BACK);
    }

    /** Report a path without showing contents.
     * @param path affected profile entry
     */
    private static void report(Path path) {
        System.err.println("Anordnung prüfen: " + path);
    }
}
