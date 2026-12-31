package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.career.Profession;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Expose offline world authoring and isolated gameplay rehearsals.
 *
 * <p>Folder operations receive explicit local paths and delegate to the owner of the file, draft, reconciliation or
 * publication contract. The movement command delegates to {@link MovementRehearsal}, which constructs its own world.
 * The entry point reports errors to the invoking process.</p>
 */
public final class WorldFolderCli {
    /** Prevent instantiation. */
    private WorldFolderCli() {
    }

    /**
     * Run the selected authoring command without starting the network listener.
     * @param args command and arguments described by the usage message
     */
    public static void main(String[] args) {
        try {
            run(args, System.out);
        } catch (IOException | IllegalArgumentException invalid) {
            System.err.println(invalid.getMessage());
            System.exit(1);
        }
    }

    /**
     * Dispatch a local folder operation or an isolated movement rehearsal.
     * @param args command line arguments
     * @param output receiving result or differences
     * @throws IOException if loading or the command fails
     * @throws IllegalArgumentException if command arguments are invalid
     */
    static void run(String[] args, PrintStream output) throws IOException {
        if (args.length == 0) {
            throw usage();
        }
        if (args[0].equals("movement")) {
            MovementRehearsal.run(args, output);
            return;
        }
        int expected = switch (args[0]) {
            case "validate", "edit", "graphical", "status" -> 2;
            case "open", "compare", "export", "balance", "import-v1" -> 3;
            case "import" -> 4;
            case "rename", "preview", "new", "reconcile", "install", "rollback" -> 5;
            case "fight" -> args.length == 10 ? 10 : 9;
            default -> throw usage();
        };
        if (args.length != expected) {
            throw usage();
        }
        if (args[0].equals("import-v1")) {
            Path input = Path.of(args[1]);
            publish(LegacyAuthorWorld.convert(input), args[2], List.of(input.toRealPath()), output);
            return;
        }
        if (args[0].equals("status")) {
            output.println(WorldPublication.status(Path.of(args[1])));
            return;
        }
        if (args[0].equals("install")) {
            output.println(WorldPublication.install(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), args[4]));
            return;
        }
        if (args[0].equals("rollback")) {
            output.println(WorldPublication.rollback(Path.of(args[1]), Path.of(args[2]), WorldAddress.uuid(args[3]), args[4]));
            return;
        }
        if (args[0].equals("new")) {
            WorldAddress id = new WorldAddress(args[2]);
            if (id.objectType() != Map.class) {
                throw new IllegalArgumentException("A new world requires a map ID");
            }
            var map = new Map(id.key(), Integer.parseInt(args[3]), Integer.parseInt(args[4]), new Cell(0, 0), java.util.Map.of());
            var definition = new WorldDefinition(id, UUID.randomUUID(), "Created with the JAdventure V2 editor", "MIT",
                    List.of(), map.attributes());
            publish(new WorldCatalog(UUID.randomUUID(), List.of(definition), List.of()), args[1], List.of(), output);
            return;
        }
        Path sourceRoot = WorldFolder.inputRoot(Path.of(args[1]));
        var source = WorldFolder.read(sourceRoot);
        switch (args[0]) {
            case "balance" -> {
                var other = WorldFolder.read(Path.of(args[2]));
                WorldBalance.checkPublication(source, other);
                output.println("Original " + sourceRoot);
                WorldBalance.report(source, output);
                output.println("Candidate " + args[2]);
                WorldBalance.report(other, output);
            }
            case "fight" -> {
                var setup = new WorldBalance.Setup(new WorldAddress(args[2]), args[3], args[4],
                        Integer.parseInt(args[5]), Long.parseLong(args[6]), Integer.parseInt(args[7]), args[8]);
                if (args.length == 10) {
                    WorldBalance.selectedTrial(source, setup, Profession.valueOf(args[9]), output);
                } else {
                    WorldBalance.fight(source, setup, output);
                }
            }
            case "reconcile" -> {
                Path active = WorldFolder.inputRoot(Path.of(args[2]));
                Path candidate = WorldFolder.inputRoot(Path.of(args[3]));
                publish(WorldReconciliation.combine(source, WorldFolder.read(active), WorldFolder.read(candidate)),
                        args[4], List.of(sourceRoot, active, candidate), output);
            }
            case "preview" -> WorldPreview.run(source, new WorldAddress(args[2]), args[3], Integer.parseInt(args[4]), output);
            case "edit" -> WorldEditor.run(source, sourceRoot,
                    new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), output);
            case "graphical" -> GraphicalWorldEditor.open(source, sourceRoot);
            case "validate" -> output.printf("Valid world %s (%d definitions, %d media)%n",
                    source.identity(), source.definitions().size(), source.media().size());
            case "open" -> {
                var instance = source.open(new WorldAddress(args[2]));
                output.printf("Opened %s (%d × %d, %d NPCs, %d find sites)%n", instance.map().id(),
                        instance.map().width(), instance.map().height(), instance.npcs().size(), instance.findSites().size());
            }
            case "compare" -> {
                var differences = source.differences(WorldFolder.read(Path.of(args[2])));
                if (differences.isEmpty()) {
                    output.println("World packages match");
                } else {
                    differences.forEach(output::println);
                }
            }
            case "export" -> publish(source, args[2], List.of(sourceRoot), output);
            case "import" -> {
                Path incomingRoot = WorldFolder.inputRoot(Path.of(args[2]));
                publish(source.merge(WorldFolder.read(incomingRoot)), args[3], List.of(sourceRoot, incomingRoot), output);
            }
            case "rename" -> {
                var changes = new ArrayList<String>();
                var renamed = source.rename(new WorldAddress(args[2]), new WorldAddress(args[3]), changes);
                publish(renamed, args[4], List.of(sourceRoot), output);
                changes.forEach(output::println);
            }
            default -> throw usage();
        }
    }

    /**
     * Publish a package after validation and report the resulting path.
     * @param catalog validated complete package
     * @param destination new directory
     * @param inputRoots real paths of the input worlds
     * @param output receiving success message
     * @throws IOException if the package cannot be published
     */
    private static void publish(WorldCatalog catalog, String destination, List<Path> inputRoots, PrintStream output)
            throws IOException {
        WorldFolder.publish(catalog, Path.of(destination), inputRoots);
        output.println("Wrote " + destination);
    }

    /**
     * Explain the supported commands and their arguments.
     * @return usage error for an unrecognized invocation
     */
    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("""
                Usage: world-folder validate WORLD
                       world-folder movement [CASE CHARACTER SEED]
                       world-folder import-v1 SOURCE_FOLDER OUTPUT
                       world-folder status REGISTRY
                       world-folder reconcile BASE ACTIVE CANDIDATE OUTPUT
                       world-folder install REGISTRY SNAPSHOTS CANDIDATE EXPECTED_ACTIVATION
                       world-folder rollback REGISTRY SNAPSHOTS ARCHIVED_RELEASE EXPECTED_ACTIVATION
                       world-folder new NEW_WORLD map:KEY WIDTH HEIGHT
                       world-folder edit WORLD
                       world-folder graphical WORLD
                       world-folder preview WORLD map:KEY ENTRY PORT
                       world-folder balance WORLD CANDIDATE
                       world-folder fight WORLD map:KEY ENTRY PLACEMENT LEVEL SEED RUNS bare|class-starter|item:WEAPON [CLASS]
                       world-folder open WORLD map:KEY
                       world-folder compare WORLD OTHER
                       world-folder export WORLD OUTPUT
                       world-folder import WORLD INCOMING OUTPUT
                       world-folder rename WORLD OLD_ID NEW_ID OUTPUT
                """.stripTrailing());
    }
}
