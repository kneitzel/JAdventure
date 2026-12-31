package de.jadventure.client;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Store local server registrations, tool layout and shortcuts by character profile.
 *
 * <p>The profile combines a loopback port and hero UUID. Persisted preferences affect
 * presentation and local key bindings only. Server authentication, selected hero
 * and possession checks remain with the account flow. Mutating a file-backed
 * instance commits the preference update before replacing the current settings.
 * Use the same profile when reading layout and creating a {@link DesktopLayout}
 * so the camera and docked tools reflect the intended character.</p>
 */
final class DesktopPreferences {
    /** Number of explicitly registered local endpoints retained by the desktop. */
    private static final int SERVER_LIMIT = 20;
    /** Serialize in-process writers before they acquire the stable cross-process lock file. */
    private static final Object FILE_MUTATIONS = new Object();
    /** Maximum persisted character arrangements. */
    private static final int PROFILE_LIMIT = 200;
    /** Number of individually assignable function keys. */
    static final int SHORTCUT_COUNT = 12;
    /** Exact local preferences file. */
    private final Path file;
    /** Registration order, independent of successful sign-in. */
    private final List<Integer> ports = new ArrayList<>();
    /** Confirmed arrangement by endpoint and character. */
    private final Map<Profile, Map<Tool, Panel>> layouts = new LinkedHashMap<>();
    /** Exact item or explicit template binding for each saved function key. */
    private final Map<Profile, Map<Integer, Shortcut>> shortcuts = new LinkedHashMap<>();

    /**
     * Load recognized preference values from an isolated local file.
     * @param file preferences file
     * @throws IOException if existing preferences cannot be read
     */
    DesktopPreferences(Path file) throws IOException {
        this.file = file.toAbsolutePath().normalize();
        if (Files.notExists(this.file)) {
            return;
        }
        var values = new Properties();
        try (var input = Files.newInputStream(this.file)) {
            values.load(input);
        }
        for (String endpoint : values.getProperty("servers", "").split(",")) {
            int port = port(endpoint);
            if (port > 0 && !ports.contains(port) && ports.size() < SERVER_LIMIT) {
                ports.add(port);
            }
        }
        for (String key : values.stringPropertyNames().stream().sorted().toList()) {
            var fields = key.split("\\.");
            if (fields.length == 4 && ports.contains(port(fields[1]))) {
                if ("tool".equals(fields[0])) {
                    loadPanel(fields, values.getProperty(key), values.getProperty("panel" + key.substring(4), ""));
                } else if ("shortcut".equals(fields[0])) {
                    loadShortcut(fields, values.getProperty(key));
                }
            }
        }
    }

    /** Create an in-memory arrangement after a settings read error. */
    DesktopPreferences() {
        file = null;
    }

    /**
     * Interpret one supported local port or address without selecting it.
     * @param address plain port or IPv4 loopback or localhost with a port
     * @return valid port, or zero for unsupported addresses
     */
    static int port(String address) {
        String value = address.strip().replaceFirst("^(localhost|127\\.0\\.0\\.1):", "");
        if (!value.matches("[0-9]{1,5}")) {
            return 0;
        }
        int port = Integer.parseInt(value);
        return port <= 65535 ? port : 0;
    }

    /** {@return the order of explicitly registered local endpoints} */
    List<Integer> servers() {
        return List.copyOf(ports);
    }

    /**
     * Retain a selected local endpoint after the transport has negotiated.
     * @param port new verified endpoint, or explicit launcher endpoint
     * @throws IOException if the local preferences cannot be written
     */
    void register(int port) throws IOException {
        update(current -> current.registerLocal(port));
    }

    /**
     * Add the endpoint to the settings currently protected by the document lock.
     * @param port new verified endpoint, or explicit launcher endpoint
     */
    private void registerLocal(int port) {
        if (ports.contains(port)) {
            return;
        }
        if (ports.size() == SERVER_LIMIT) {
            var removed = ports.removeFirst();
            layouts.keySet().removeIf(profile -> profile.port() == removed);
            shortcuts.keySet().removeIf(profile -> profile.port() == removed);
        }
        ports.add(port);
    }

    /**
     * Get one tool dock for a character.
     * @param profile active local endpoint and exact selected character
     * @param tool displayed panel
     * @return stored arrangement or the regular default
     */
    Dock dock(Profile profile, Tool tool) {
        return panel(profile, tool).dock();
    }

    /**
     * Get the complete arrangement of one tool for a character.
     * @param profile active local endpoint and exact selected character
     * @param tool displayed panel
     * @return stored arrangement or the tool's normal default
     */
    Panel panel(Profile profile, Tool tool) {
        var defaults = switch (tool) {
            case TASCHEN -> Panel.defaults(Dock.FLOATING).withDock(Dock.HIDDEN).withPosition(250, 50);
            case WERTE -> Panel.defaults(Dock.FLOATING).withDock(Dock.HIDDEN).withPosition(750, 50);
            case EFFEKTE -> Panel.defaults(Dock.FLOATING).withDock(Dock.HIDDEN).withPosition(750, 950);
            case KURZBEFEHLE -> Panel.defaults(Dock.FLOATING).withDock(Dock.HIDDEN).withPosition(250, 950);
            default -> Panel.defaults(tool.initial);
        };
        var saved = layouts.get(profile);
        if (saved == null) {
            return defaults;
        }
        return saved.getOrDefault(tool, tool.social() ? defaults.withDock(Dock.HIDDEN) : defaults);
    }

    /**
     * Advance one tool through the original dock cycle.
     * @param profile active local endpoint and exact selected character
     * @param tool panel to move
     * @throws IOException if the local preferences cannot be written
     */
    void move(Profile profile, Tool tool) throws IOException {
        change(profile, tool, panel -> panel.withDock(panel.dock().next()));
    }

    /**
     * Change one tool from the latest saved settings under the file lock.
     * @param profile active local endpoint and exact selected character
     * @param tool panel to change
     * @param revision operation on that tool's current arrangement
     * @throws IOException if the local preferences cannot be written
     */
    void change(Profile profile, Tool tool, UnaryOperator<Panel> revision) throws IOException {
        update(current -> current.changeLocal(profile, tool, revision));
    }

    /**
     * Restore defaults by removing only the specified character's arrangement.
     * @param profile active local endpoint and exact selected character
     * @throws IOException if the local preferences cannot be written
     */
    void reset(Profile profile) throws IOException {
        update(current -> current.layouts.remove(profile));
    }

    /**
     * Read a binding for this exact character and local endpoint.
     * @param profile active server and selected character
     * @param number function key number from 1 to 12
     * @return saved binding or null if unassigned
     */
    Shortcut shortcut(Profile profile, int number) {
        return shortcuts.getOrDefault(profile, Map.of()).get(number);
    }

    /**
     * Save or remove one binding based on the latest file under the shared lock.
     * @param profile active server and selected character
     * @param number function key number from 1 to 12
     * @param binding new exact binding or null to clear it
     * @throws IllegalArgumentException if the number is not a function key
     * @throws IOException if the local preferences cannot be written
     */
    void shortcut(Profile profile, int number, Shortcut binding) throws IOException {
        if (number < 1 || number > SHORTCUT_COUNT) {
            throw new IllegalArgumentException("Invalid function key number");
        }
        update(current -> current.changeShortcut(profile, number, binding));
    }

    /**
     * Apply one key change to the protected profile values.
     * @param profile active server and selected character
     * @param number validated function key number
     * @param binding new exact binding or null to clear it
     */
    private void changeShortcut(Profile profile, int number, Shortcut binding) {
        if (binding == null) {
            var bindings = shortcuts.get(profile);
            if (bindings != null) {
                bindings.remove(number);
                if (bindings.isEmpty()) {
                    shortcuts.remove(profile);
                }
            }
            return;
        }
        registerLocal(profile.port());
        if (!shortcuts.containsKey(profile) && shortcuts.size() == PROFILE_LIMIT) {
            shortcuts.remove(shortcuts.keySet().iterator().next());
        }
        shortcuts.computeIfAbsent(profile, ignored -> new HashMap<>()).put(number, binding);
    }

    /**
     * Revise a single tool in the most recent committed profile arrangement.
     * @param profile active local endpoint and exact selected character
     * @param tool panel to revise
     * @param revision operation on its current preference
     */
    private void changeLocal(Profile profile, Tool tool, UnaryOperator<Panel> revision) {
        registerLocal(profile.port());
        if (!layouts.containsKey(profile) && layouts.size() == PROFILE_LIMIT) {
            layouts.remove(layouts.keySet().iterator().next());
        }
        Panel next = revision.apply(panel(profile, tool));
        layouts.computeIfAbsent(profile, ignored -> {
            var panels = new EnumMap<Tool, Panel>(Tool.class);
            panels.put(Tool.GRUPPE, Panel.defaults(Tool.GRUPPE.initial));
            panels.put(Tool.CHAT, Panel.defaults(Tool.CHAT.initial));
            return panels;
        }).put(tool, next);
    }

    /**
     * Apply one local choice to the latest file while holding a separate, stable file lock.
     * @param mutation one endpoint or tool change
     * @throws IOException if the file, lock or atomic write cannot be accessed
     */
    private void update(Consumer<DesktopPreferences> mutation) throws IOException {
        if (file == null) {
            mutation.accept(this);
            return;
        }
        synchronized (FILE_MUTATIONS) {
            Files.createDirectories(file.getParent());
            Path lockFile = file.resolveSibling(file.getFileName() + ".lock");
            try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.lock()) {
                var current = new DesktopPreferences(file);
                mutation.accept(current);
                current.save();
                ports.clear();
                ports.addAll(current.ports);
                layouts.clear();
                layouts.putAll(current.layouts);
                shortcuts.clear();
                shortcuts.putAll(current.shortcuts);
            }
        }
    }

    /**
     * Load a single well-formed panel without carrying forward unknown keys.
     * @param fields validated namespace and split property key
     * @param value saved dock key
     * @param options optional extended preferences
     */
    private void loadPanel(String[] fields, String value, String options) {
        try {
            Profile profile = new Profile(port(fields[1]), UUID.fromString(fields[2]));
            Tool tool = Tool.valueOf(fields[3]);
            Dock dock = Dock.valueOf(value);
            if (layouts.containsKey(profile) || layouts.size() < PROFILE_LIMIT) {
                layouts.computeIfAbsent(profile, ignored -> new EnumMap<>(Tool.class)).put(tool, Panel.parse(dock, options));
            }
        } catch (IllegalArgumentException obsolete) {
            // Profile or tool no longer matches an understood local value.
        }
    }

    /**
     * Load a recognized exact or template binding without repairing an invalid selector.
     * @param fields validated namespace and split property key
     * @param value saved selector including its type flag
     */
    private void loadShortcut(String[] fields, String value) {
        try {
            Profile profile = new Profile(port(fields[1]), UUID.fromString(fields[2]));
            int number = Integer.parseInt(fields[3]);
            if (number >= 1 && number <= SHORTCUT_COUNT
                    && (shortcuts.containsKey(profile) || shortcuts.size() < PROFILE_LIMIT)) {
                var binding = Shortcut.parse(value);
                shortcuts.computeIfAbsent(profile, ignored -> new HashMap<>()).put(number, binding);
            }
        } catch (IllegalArgumentException obsolete) {
            // A malformed local key or selector cannot become an action.
        }
    }

    /**
     * Atomically publish the supported subset of local choices after a complete write.
     * @throws IOException if the private preferences cannot be saved
     */
    private void save() throws IOException {
        var values = new Properties();
        values.setProperty("servers", String.join(",", ports.stream().map(Object::toString).toList()));
        layouts.forEach((profile, tools) -> tools.forEach((tool, panel) -> {
            String suffix = "." + profile.port() + "." + profile.hero() + "." + tool.name();
            values.setProperty("tool" + suffix, panel.dock().name());
            values.setProperty("panel" + suffix, panel.options());
        }));
        shortcuts.forEach((profile, bindings) -> bindings.forEach((number, binding) ->
                values.setProperty("shortcut." + profile.port() + "." + profile.hero() + "." + number,
                        binding.options())));
        Files.createDirectories(file.getParent());
        Path staged = Files.createTempFile(file.getParent(), ".desktop-", ".tmp");
        try {
            try (var output = Files.newOutputStream(staged)) {
                values.store(output, "JAdventure Desktop");
            }
            Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    /**
     * Local layout key for the same figure when it returns on the same endpoint.
     * @param port registered loopback port
     * @param hero stable roster selection
     */
    record Profile(int port, UUID hero) { }

    /**
     * Exact owned equipment identity or a separately chosen template selector.
     * @param reference exact piece UUID or item template ID
     * @param byTemplate whether the user allows a matching piece to substitute
     */
    record Shortcut(String reference, boolean byTemplate) {
        /** Same address syntax as the registered item definitions. */
        private static final Pattern TEMPLATE = Pattern.compile("item:[a-z0-9][a-z0-9_-]*");

        /** Validate the selector without converting invalid exact IDs into templates. */
        Shortcut {
            if (byTemplate) {
                if (!TEMPLATE.matcher(reference).matches()) {
                    throw new IllegalArgumentException("Invalid shortcut template");
                }
            } else if (!UUID.fromString(reference).toString().equals(reference)) {
                throw new IllegalArgumentException("Invalid shortcut piece");
            }
        }

        /**
         * Parse a stored binding with its explicit mode.
         * @param value stored preference
         * @return validated selector
         * @throws IllegalArgumentException if the selector cannot be parsed
         */
        private static Shortcut parse(String value) {
            if (value.startsWith("template:")) {
                return new Shortcut(value.substring("template:".length()), true);
            }
            if (value.startsWith("piece:")) {
                return new Shortcut(value.substring("piece:".length()), false);
            }
            throw new IllegalArgumentException("Unknown shortcut mode");
        }

        /** {@return persistent representation preserving the distinction between both modes} */
        private String options() {
            return (byTemplate ? "template:" : "piece:") + reference;
        }
    }

    /** Native tool panels and their initial dock sides. */
    enum Tool {
        /** Private, confirmed carried pieces. */
        INVENTAR(Dock.RIGHT),
        /** Current exact scene selection. */
        ZIEL(Dock.LEFT),
        /** Own current position and observed combat state. */
        STATUS(Dock.RIGHT),
        /** Confirmed hand slots of the active character. */
        AUSRUESTUNG(Dock.HIDDEN),
        /** Confirmed details of the selected character. */
        CHARAKTER(Dock.HIDDEN),
        /** Observations released to the current visit. */
        UMGEBUNG(Dock.HIDDEN),
        /** System messages from the current visit. */
        EREIGNISSE(Dock.HIDDEN),
        /** Current personal exploration window and confirmed position. */
        KARTE(Dock.HIDDEN),
        /** Confirmed current group, members and private invitations. */
        GRUPPE(Dock.LEFT),
        /** Visit-bound messages and the local composer. */
        CHAT(Dock.BOTTOM),
        /** Confirmed personal quest journal and decision recovery. */
        JOURNAL(Dock.HIDDEN),
        /** Confirmed pinned tasks and their released hints. */
        AUFGABEN(Dock.HIDDEN),
        /** Known personal faction standing. */
        FRAKTIONEN(Dock.HIDDEN),
        /** Confirmed own containers, their contents and load. */
        TASCHEN(Dock.HIDDEN),
        /** Confirmed effective attributes and resource thresholds. */
        WERTE(Dock.HIDDEN),
        /** Active personal effects with any explicitly released source. */
        EFFEKTE(Dock.HIDDEN),
        /** Local function-key equipment bindings for this character. */
        KURZBEFEHLE(Dock.HIDDEN);

        /** Initial position before a profile moves the tool. */
        private final Dock initial;

        /**
         * Set the initial pane placement.
         * @param initial initial native dock
         */
        Tool(Dock initial) {
            this.initial = initial;
        }

        /** {@return whether the panel is initially visible only for new arrangements} */
        private boolean social() {
            return this == GRUPPE || this == CHAT;
        }
    }

    /** Permitted desktop docking points. */
    enum Dock {
        /** Dock on the left of the world view. */
        LEFT,
        /** Dock on the right of the world view. */
        RIGHT,
        /** Dock across the bottom of the world view. */
        BOTTOM,
        /** Hide this panel until it is enabled in the tool strip. */
        HIDDEN,
        /** A freely positioned panel that overlays the camera. */
        FLOATING;

        /** {@return next placement in the original dock cycle} */
        Dock next() {
            return switch (this) {
                case LEFT -> RIGHT;
                case RIGHT -> BOTTOM;
                case BOTTOM, FLOATING -> HIDDEN;
                case HIDDEN -> LEFT;
            };
        }
    }

    /**
     * A tool's saved geometry and presentation, independent of framebuffer dimensions.
     * @param dock current placement or hidden marker
     * @param previousDock visible placement to restore after hiding
     * @param x horizontal position in thousandths of the available free movement
     * @param y vertical position in thousandths of the available free movement
     * @param size scale as a percentage of the nominal tool dimensions
     * @param opacity background opacity as a percentage
     * @param collapsed whether the title is the only content shown
     * @param grouped whether the tool shares a tabbed dock with peers at the same edge
     */
    record Panel(Dock dock, Dock previousDock, int x, int y, int size, int opacity, boolean collapsed, boolean grouped) {
        /** Largest normalized floating coordinate. */
        static final int POSITION_LIMIT = 1000;

        /** Normalize persisted values before any geometry is computed. */
        Panel {
            if (dock != Dock.HIDDEN) {
                previousDock = dock;
            } else if (previousDock == Dock.HIDDEN) {
                previousDock = Dock.LEFT;
            }
            x = Math.clamp(x, 0, POSITION_LIMIT);
            y = Math.clamp(y, 0, POSITION_LIMIT);
            size = Math.clamp(size, 80, 125);
            opacity = Math.clamp(opacity, 35, 100);
        }

        /**
         * Fill in geometry and appearance for fresh and legacy records.
         * @param dock original dock property
         * @return default arrangement at that dock
         */
        static Panel defaults(Dock dock) {
            return new Panel(dock, Dock.LEFT, 500, 300, 100, 100, false, false);
        }

        /**
         * Read optional extended properties, retaining the dock if they are damaged or missing.
         * @param dock basic dock property
         * @param options comma-delimited appearance and position
         * @return recognized settings
         */
        private static Panel parse(Dock dock, String options) {
            String[] fields = options.split(",", -1);
            if (fields.length == 7) {
                try {
                    return new Panel(dock, Dock.valueOf(fields[0]), Integer.parseInt(fields[1]), Integer.parseInt(fields[2]),
                            Integer.parseInt(fields[3]), Integer.parseInt(fields[4]), Boolean.parseBoolean(fields[5]),
                            Boolean.parseBoolean(fields[6]));
                } catch (IllegalArgumentException obsolete) {
                    return defaults(dock);
                }
            }
            return defaults(dock);
        }

        /** {@return extended properties kept separate from the original dock key} */
        private String options() {
            return previousDock.name() + "," + x + "," + y + "," + size + "," + opacity + "," + collapsed + "," + grouped;
        }

        /**
         * Choose a dock, optionally hiding this tool without losing its last visible placement.
         * @param next desired dock or hidden marker
         * @return revised arrangement
         */
        Panel withDock(Dock next) {
            return new Panel(next, previousDock, x, y, size, opacity, collapsed, grouped);
        }

        /**
         * Set the preferred position of a floating tool.
         * @param left horizontal movement in thousandths
         * @param top vertical movement in thousandths
         * @return revised arrangement
         */
        Panel withPosition(int left, int top) {
            return new Panel(dock, previousDock, left, top, size, opacity, collapsed, grouped);
        }

        /**
         * Set the relative tool size.
         * @param percent desired size percentage
         * @return revised arrangement
         */
        Panel withSize(int percent) {
            return new Panel(dock, previousDock, x, y, percent, opacity, collapsed, grouped);
        }

        /**
         * Set the panel background opacity.
         * @param percent desired opacity percentage
         * @return revised arrangement
         */
        Panel withOpacity(int percent) {
            return new Panel(dock, previousDock, x, y, size, percent, collapsed, grouped);
        }

        /**
         * Choose between a full panel and its title.
         * @param value whether to keep only the title visible
         * @return revised arrangement
         */
        Panel withCollapsed(boolean value) {
            return new Panel(dock, previousDock, x, y, size, opacity, value, grouped);
        }

        /**
         * Choose whether this tool shares a tabbed dock at its current edge.
         * @param value whether to combine with other opted-in tools
         * @return revised arrangement
         */
        Panel withGrouped(boolean value) {
            return new Panel(dock, previousDock, x, y, size, opacity, collapsed, value);
        }

        /** {@return the hidden arrangement or the most recent visible placement} */
        Panel toggleVisibility() {
            return withDock(dock == Dock.HIDDEN ? previousDock : Dock.HIDDEN);
        }
    }
}
