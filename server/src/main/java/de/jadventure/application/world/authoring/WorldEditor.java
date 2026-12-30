package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.data.world.JsonAttributeStore;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Run the terminal editing session over a private world draft.
 *
 * <p>The command loop interprets author requests, reports validation failures and delegates changes and history to
 * {@link WorldDraft}. Export operates on the checked candidate through {@link WorldFolder}. Server preview and
 * activation are explicit workflows outside in-memory editing.</p>
 */
final class WorldEditor {
    /** Largest accessible preview window in either direction. */
    private static final int VIEW_SIZE = 24;

    /** Prevent instantiation. */
    private WorldEditor() {
    }

    /**
     * Read editor commands and keep the last valid world after malformed edits.
     * @param source validated input catalog
     * @param sourceRoot canonical root protected from publication
     * @param input interactive or redirected commands
     * @param output command results and diagnostics
     * @throws IOException if the command input cannot be read
     */
    static void run(WorldCatalog source, Path sourceRoot, BufferedReader input, PrintStream output) throws IOException {
        var draft = new WorldDraft(source);
        var inputs = new ArrayList<>(List.of(sourceRoot));
        output.println("Offline world editor. Enter help for commands.");
        for (String line; (line = input.readLine()) != null;) {
            String command = line.strip();
            if (command.equals("quit")) {
                return;
            }
            try {
                if (!command.isEmpty()) {
                    execute(draft, inputs, command.split("\\s+", 2), output);
                }
            } catch (IOException | IllegalArgumentException | ArithmeticException invalid) {
                output.println("Rejected: " + invalid.getMessage());
            }
        }
    }

    /**
     * Dispatch one local command against the checked draft rather than its source files.
     * @param draft validated current project and its history
     * @param inputs opened roots protected against output selection
     * @param command operation and unparsed argument text
     * @param output receiving the result
     * @throws IOException if the edit or local file operation fails
     * @throws IllegalArgumentException if the command is malformed
     */
    private static void execute(WorldDraft draft, List<Path> inputs, String[] command, PrintStream output) throws IOException {
        String argument = command.length == 2 ? command[1] : "";
        switch (command[0]) {
            case "help" -> output.println("list | show ID | view MAP X Y | apply FILE | add FILE | remove ID | rename ID NEW_ID | import WORLD | undo | redo | save NEW_WORLD | quit");
            case "list" -> draft.catalog().definitions().forEach(definition -> output.println(definition.address().value()));
            case "show" -> show(draft.catalog(), new WorldAddress(argument), output);
            case "view" -> {
                String[] parts = arguments(argument, 3);
                view(draft.catalog().open(new WorldAddress(parts[0])).map(),
                        Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), output);
            }
            case "apply" -> {
                draft.apply(Path.of(argument));
                output.println("Applied checked changes");
            }
            case "add" -> {
                draft.add(Path.of(argument));
                output.println("Added checked definition");
            }
            case "remove" -> {
                draft.remove(new WorldAddress(argument));
                output.println("Removed definition");
            }
            case "rename" -> {
                String[] parts = arguments(argument, 2);
                draft.rename(new WorldAddress(parts[0]), new WorldAddress(parts[1])).forEach(output::println);
            }
            case "import" -> {
                Path root = WorldFolder.inputRoot(Path.of(argument));
                draft.merge(WorldFolder.read(root));
                inputs.add(root);
                output.println("Imported checked definitions");
            }
            case "undo" -> output.println(draft.undo() ? "Undone" : "Nothing to undo");
            case "redo" -> output.println(draft.redo() ? "Redone" : "Nothing to redo");
            case "save" -> {
                WorldFolder.publish(draft.catalog(), Path.of(argument), inputs);
                output.println("Wrote " + argument);
            }
            default -> throw new IllegalArgumentException("Unknown editor command: " + command[0]);
        }
    }

    /**
     * Print local and fully resolved values.
     * @param catalog current checked world
     * @param id selected definition
     * @param output receiving the attributes
     * @throws IOException if the definition cannot be formatted
     * @throws IllegalArgumentException if the definition is absent
     */
    private static void show(WorldCatalog catalog, WorldAddress id, PrintStream output) throws IOException {
        var definition = catalog.definitions().stream().filter(entry -> entry.address().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown definition: " + id.value()));
        output.println("Local " + id.value() + " (" + definition.origin() + ", " + definition.license() + ")");
        output.println(JsonAttributeStore.formatAttributes(definition.attributes()));
        output.println("Effective " + id.value());
        output.println(JsonAttributeStore.formatAttributes(catalog.resolved().get(id.storeId())));
    }

    /**
     * Render a bounded terrain window and list overlay identities without hiding the underlying cells.
     * @param map ordinary validated server map
     * @param x west edge of the requested window
     * @param y first row of the requested window
     * @param output receiving cell indices, symbols and overlays
     * @throws IllegalArgumentException if the origin is outside the map
     */
    private static void view(Map map, int x, int y, PrintStream output) {
        if (!map.contains(new Cell(x, y))) {
            throw new IllegalArgumentException("View origin is outside " + map.id());
        }
        for (int row = y; row < Math.min(y + VIEW_SIZE, map.height()); row++) {
            var symbols = new StringBuilder();
            for (int column = x; column < Math.min(x + VIEW_SIZE, map.width()); column++) {
                var cell = new Cell(column, row);
                int symbol = map.terrain().symbol(cell);
                symbols.appendCodePoint(symbol >= 32 ? symbol : '?');
            }
            output.printf("%d %s%n", row, symbols);
        }
        output.println("Entries " + map.entries());
        output.println("Gates " + map.gates());
        map.npcPlacements().forEach(npc -> output.println("NPC " + npc.id() + " " + npc.position() + " " + npc.templateId()));
        map.itemPlacements().forEach(item -> output.println("Item " + item.id() + " " + item.position() + " " + item.templateId()));
        map.transitions().values().forEach(exit -> output.println("Exit " + exit.name() + " " + exit.source() + " " + exit.destination()));
        map.protectionZones().forEach(zone -> output.println("Protection " + zone));
    }

    /**
     * Require an exact arity for commands using structured words.
     * @param text argument text
     * @param count expected number of words
     * @return individual words
     * @throws IllegalArgumentException if an argument is missing or extra
     */
    private static String[] arguments(String text, int count) {
        String[] result = text.split("\\s+");
        if (result.length != count || text.isBlank()) {
            throw new IllegalArgumentException("Expected " + count + " arguments");
        }
        return result;
    }
}
