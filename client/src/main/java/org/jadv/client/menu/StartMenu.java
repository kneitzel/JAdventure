package org.jadv.client.menu;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.connection.LocalGameCertificate;

/** Navigation and launch settings, independent of the window and any network session. */
public final class StartMenu {
    /** Each page owns a single ordered list for drawing, tabbing and hit testing. */
    public enum Page {
        /** Select the kind of game. */
        HOME("Spiel wählen", "Kontoabenteuer", "Drachenwiese", "Alte Anordnungen", "Beenden"),
        /** A local identity is distinct from an account character. */
        PROFILES("Lokale Figur wählen", "Robin", "Mira", "Zurück"),
        /** No credentials in the selection screen. */
        ACCOUNT("Kontoabenteuer", "Zurück"),
        /** Local entry point before connecting to the meadow. */
        MEADOW("Drachenwiese", "Zurück"),
        /** Terminal state. */
        EXIT("");

        /** Heading above the choices. */
        final String title;
        /** Visible labels, in keyboard order. */
        @lombok.Getter
        private final List<String> choices;

        /** Define the page.
         * @param title heading
         * @param labels interactive choices
         */
        Page(String title, String... labels) {
            this.title = title;
            choices = List.of(labels);
        }
    }

    /** Startup hints, independent of persisted preferences.
     * @param server validated base URI, never contains a credential
     * @param explicitServer an address was supplied on the command line
     * @param meadow preselect the local path
     * @param profile preferred local profile, zero for Robin and one for Mira
     * @param direct enter an explicitly named player after the optional layout question
     * @param pair temporary two-window placement
     * @param models explicit local artwork directory, null for packaged models only
     * @param certificate explicit trust for one local WSS origin, null for ordinary trust
     * @param check exercise the menu in a disposable profile
     */
    public record Options(URI server, boolean explicitServer, boolean meadow, int profile, boolean direct,
                   boolean pair, Path models, LocalGameCertificate certificate, boolean check) {
        /** Reject unknown, repeated and inconsistent arguments before creating any native resources.
         * @param args named options
         * @return validated request
         * @throws IllegalArgumentException for an invalid command line
         */
        public static Options parse(String... args) {
            var names = new HashSet<String>();
            String server = "ws://127.0.0.1:8787";
            Path models = null;
            Path certificate = null;
            int profile = 0;
            for (String arg : args) {
                String[] parts = arg.split("=", 2);
                String name = parts[0];
                if (!names.add(name)) throw new IllegalArgumentException("Doppelte Startoption");
                switch (name) {
                    case "--models" -> {
                        if (parts.length != 2 || parts[1].startsWith("//") || parts[1].startsWith("\\\\")) {
                            throw new IllegalArgumentException("Lokalen Modellordner vollständig angeben");
                        }
                        try {
                            models = Path.of(parts[1]);
                        } catch (java.nio.file.InvalidPathException invalid) {
                            throw new IllegalArgumentException("Ungültiger Modellordner");
                        }
                        if (!models.isAbsolute()) throw new IllegalArgumentException("Absoluten Modellpfad angeben");
                    }
                    case "--server" -> server = parts.length == 2 ? parts[1] : "";
                    case "--server-certificate" -> {
                        try {
                            if (parts.length!=2 || parts[1].startsWith("//") || parts[1].startsWith("\\\\"))
                                throw new IllegalArgumentException();
                            certificate=Path.of(parts[1]);
                        } catch (IllegalArgumentException invalid) {
                            throw new IllegalArgumentException("Lokalen Zertifikatspfad prüfen.");
                        }
                    }
                    case "--player" -> {
                        if (arg.equals("--player=Mira")) profile = 1;
                        else if (!arg.equals("--player=Robin")) throw new IllegalArgumentException("Ungültige Figur");
                    }
                    case "--pair" -> {
                        if (!arg.equals("--pair=true")) throw new IllegalArgumentException("Ungültiger Doppelstart");
                    }
                    case "--meadow", "--check-start" -> {
                        if (!arg.equals(name)) throw new IllegalArgumentException("Unerwarteter Wert");
                    }
                    default -> throw new IllegalArgumentException("Unbekannte Startoption");
                }
            }
            if (names.contains("--pair") && !names.contains("--player")) {
                throw new IllegalArgumentException("Figur für Doppelstart fehlt");
            }
            var origin=AccountConnection.endpoint(server);
            var trust=certificate==null?null:LocalGameCertificate.read(origin,certificate);
            return new Options(origin, names.contains("--server"), names.contains("--player") || names.contains("--meadow"),
                    profile, names.contains("--player"), names.contains("--pair"), models, trust, names.contains("--check-start"));
        }
    }

    /** Current navigation level. */
    @lombok.Getter
    private Page page = Page.HOME;
    /** Highlighted row on this page. */
    @lombok.Getter
    private int selection;
    /** Last selected local identity. */
    private int profile;

    /** Start at the requested mode without opening a connection.
     * @param options validated request
     */
    public StartMenu(Options options) {
        selection = options.meadow() ? 1 : 0;
        profile = options.profile();
    }

    /** Return the selected local name.
     * @return the profile for a local launch
     */
    public String player() {
        return Page.PROFILES.getChoices().get(profile);
    }

    /** Cycle through visible rows.
     * @param step signed increment
     */
    public void move(int step) {
        if (page != Page.EXIT) selection = Math.floorMod(selection + step, page.getChoices().size());
    }

    /** Point to a visible row, ignoring misses and events during shutdown.
     * @param index row at the pointer
     */
    public void hover(int index) {
        if (index >= 0 && index < page.getChoices().size()) selection = index;
    }

    /** Enter a local page without sending a play request.
     * @return whether the window should open layout settings
     */
    public boolean enter() {
        switch (page) {
            case HOME -> {
                if (selection == 2) return true;
                if (selection == 3) back();
                else {
                    page = selection == 0 ? Page.ACCOUNT : Page.PROFILES;
                    selection = page == Page.PROFILES ? profile : 0;
                }
            }
            case PROFILES -> {
                if (selection == 2) back();
                else {
                    profile = selection;
                    page = Page.MEADOW;
                    selection = 0;
                }
            }
            case ACCOUNT, MEADOW -> back();
            case EXIT -> { }
        }
        return false;
    }

    /** Go back one step and restore the row that opened the page. */
    public void back() {
        switch (page) {
            case HOME -> page = Page.EXIT;
            case ACCOUNT, PROFILES -> {
                selection = page == Page.ACCOUNT ? 0 : 1;
                page = Page.HOME;
            }
            case MEADOW -> {
                page = Page.PROFILES;
                selection = profile;
            }
            case EXIT -> { }
        }
    }
}
