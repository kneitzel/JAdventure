package de.jadventure.world.content.cli;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentMerge;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

/** Read-only commands for inspecting an authoring directory without starting the game server. */
public final class ContentCommand {
    /** Writer for effective values and their originating definitions. */
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    /** Utility class. */
    private ContentCommand() {}

    /**
     * Runs the requested check or query, then returns its status to the shell.
     * @param args command, project directory and optional typed reference
     */
    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /**
     * Executes a command using separate result and diagnostic streams.
     * @param args command, project directory and optional typed reference
     * @param out successful command output
     * @param err diagnostic output
     * @return zero on success, one on a project or reference error, two on usage error
     */
    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length>0 && args[0].equals("release")) {
            return WorldReleaseClient.run(args,System.console(),out,err);
        }
        if (!validInvocation(args)) {
            err.println("Usage: world-content check PATH");
            err.println("       world-content show PATH KIND:NAME[#PLACEMENT]");
            err.println("       world-content uses PATH KIND:NAME");
            err.println("       world-content export PATH DEST [--base=PACKAGE] [--select=KIND:NAME] [--media=APPROVALS]");
            err.println("       world-content compare BASE CURRENT INCOMING [--remove=UUID]");
            err.println("       world-content release ADDRESS LOGIN CHARACTER status|publish|preview-fights|rollback|corrections");
            return 2;
        }

        try {
            if (args[0].equals("export")) {
                var edition = export(args);
                out.println("Exported " + edition.definitions().size() + " definitions. Package " + edition.fingerprint());
                return 0;
            }
            if (args[0].equals("compare")) {
                return compare(args, out);
            }
            var project = WorldProject.read(Path.of(args[1]));
            var graph = ContentGraph.check(project);
            var problems = graph.problems();
            if (!problems.isEmpty()) {
                problems.forEach(err::println);
                return 1;
            }

            if (args[0].equals("check")) {
                out.println("Checked " + project.definitions().size() + " definitions.");
            } else {
                var target = resolve(project, args[2]);
                var result = JSON.createObjectNode().put("path", target.definition().path());
                if (args[0].equals("show")) {
                    show(graph, target, result);
                } else {
                    if (target.fragment() != null) {
                        throw new IllegalArgumentException("uses requires a definition reference without a placement");
                    }
                    result.set("uses", JSON.valueToTree(graph.uses(target.definition().id())));
                }
                out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
            }
            return 0;
        } catch (IOException | IllegalArgumentException problem) {
            err.println(problem.getMessage());
            return 1;
        }
    }

    /**
     * @param args supplied command arguments
     * @return whether the command accepts this number of arguments
     */
    private static boolean validInvocation(String[] args) {
        if (args.length == 0) return false;
        return switch (args[0]) {
            case "check" -> args.length == 2;
            case "show", "uses" -> args.length == 3;
            case "export" -> args.length >= 3;
            case "compare" -> args.length >= 4;
            default -> false;
        };
    }

    /**
     * Creates a package at a fresh destination.
     * @param args command and export options
     * @return the verified exported edition
     * @throws IOException if a project, approval input or package cannot be read or written
     */
    private static ContentPackage.Edition export(String[] args) throws IOException {
        var root = Path.of(args[1]);
        var destination = Path.of(args[2]);
        var project = WorldProject.read(root);
        var selected = new LinkedHashSet<UUID>();
        Map<String, String> media = Map.of();
        String base = null;
        for (int index = 3; index < args.length; index++) {
            String[] option = args[index].split("=", 2);
            if (option.length != 2 || option[1].isBlank()) {
                throw new IllegalArgumentException("invalid export option " + args[index]);
            }
            switch (option[0]) {
                case "--base" -> {
                    var edition = ContentPackage.read(Path.of(option[1]));
                    if (edition.mode() != ContentPackage.Mode.FULL
                            || !edition.world().equals(project.definitions().getFirst().id())) {
                        throw new IllegalArgumentException("the base must be a full package of this world");
                    }
                    base = edition.fingerprint();
                }
                case "--select" -> {
                    var reference = resolve(project, option[1]);
                    if (reference.fragment() != null) {
                        throw new IllegalArgumentException("a selection must name a whole definition");
                    }
                    selected.add(reference.definition().id());
                }
                case "--media" -> media = WorldProject.JSON.readValue(Files.readString(Path.of(option[1])),
                        new TypeReference<Map<String, String>>() {});
                default -> throw new IllegalArgumentException("unknown export option " + option[0]);
            }
        }
        return ContentPackage.export(root, destination, base, selected, media);
    }

    /**
     * Prints a three-way plan without changing its inputs.
     * @param args command, three packages and optionally explicitly confirmed removals
     * @param out report destination
     * @return zero for a usable plan, one when conflicts or validation problems remain
     * @throws IOException if an input or report is invalid
     */
    private static int compare(String[] args, PrintStream out) throws IOException {
        var confirmed = new LinkedHashSet<UUID>();
        for (int index = 4; index < args.length; index++) {
            if (!args[index].startsWith("--remove=")) {
                throw new IllegalArgumentException("unknown comparison option " + args[index]);
            }
            confirmed.add(UUID.fromString(args[index].substring("--remove=".length())));
        }
        var plan = ContentMerge.compare(ContentPackage.read(Path.of(args[1])), ContentPackage.read(Path.of(args[2])),
                ContentPackage.read(Path.of(args[3])), confirmed);
        out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(plan));
        return plan.ready() ? 0 : 1;
    }

    /**
     * @param project checked world project
     * @param query explicitly typed reference
     * @return resolved definition and optional placement key
     * @throws IllegalArgumentException if the reference lacks a prefix or cannot be resolved
     */
    private static WorldProject.Reference resolve(WorldProject project, String query) {
        int colon = query.indexOf(':');
        if (colon < 1) throw new IllegalArgumentException("a typed reference with its prefix is required: " + query);
        return project.resolve(WorldProject.Kind.byPrefix(query.substring(0, colon)), query);
    }

    /**
     * @param graph checked world graph
     * @param target requested definition or level placement
     * @param output result to enrich with effective values and their provenance
     * @throws IllegalArgumentException if the requested placement does not exist
     */
    private static void show(ContentGraph graph, WorldProject.Reference target, ObjectNode output) {
        var id = target.definition().id();
        var placement = target.fragment();
        ContentGraph.Effective effective;
        if (placement == null) {
            effective = graph.effective(id);
        } else {
            effective = graph.placement(id, placement).orElseThrow(() ->
                    new IllegalArgumentException("unknown placement " + placement + " in " + target.definition().path()));
            output.put("placement", placement);
        }
        output.set("values", effective.values());
        output.set("origins", JSON.valueToTree(effective.origins()));
    }
}
