package de.jadventure.world.content.level;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Scenery;

/** Projects the original built-in scenery of one authored map. */
final class AuthoredScenery {
    /**
     * @param appearance original built-in model
     * @param radius authored footprint in metres
     */
    private record Model(Scenery appearance, double radius) {}

    /** Authoring references and effective fields. */
    private final WorldProject project;
    /** Effective fields of the authoring snapshot. */
    private final ContentGraph graph;
    /** Complete map bounds, independent of which chunk contributes a placement. */
    private final AuthoredTerrain.Bounds map;
    /** Footprints in order of their authored placements. */
    private final List<Obstacle> objects = new ArrayList<>();
    /** Map-local placement identities. */
    private final Set<String> keys = new HashSet<>();
    /** Visible marker cells must identify at most one fixture. */
    private final Set<Integer> centres = new HashSet<>();
    /** The same model reference may be used for several placements. */
    private final Map<String, Model> models = new HashMap<>();

    /**
     * @param project authored references
     * @param graph checked effective fields
     * @param map complete map bounds
     */
    AuthoredScenery(WorldProject project, ContentGraph graph, AuthoredTerrain.Bounds map) {
        this.project = project;
        this.graph = graph;
        this.map = map;
    }

    /** @return original placements checked against this map's bounds */
    List<Obstacle> objects() { return List.copyOf(objects); }

    /**
     * @param owner owning map or chunk definition
     * @param placements placements contributed by that definition
     * @param area technical rectangle owning their centres
     */
    void add(WorldProject.Definition owner, JsonNode placements, AuthoredTerrain.Bounds area) {
        for (var entry : placements) {
            String key = entry.path("key").asText();
            String field = "objects." + key;
            if (!keys.add(key)) throw AuthoredTerrain.invalid(owner, field, "Doppelter Objektname auf der Karte");
            var position = entry.path("position");
            if (position.has("facing")) {
                throw AuthoredTerrain.invalid(owner, field + ".position", "Dieses Kartenobjekt hat eine feste Ausrichtung");
            }
            if (position.isObject()) position = position.path("position");
            double x = position.path(0).asDouble(Double.NaN);
            double y = position.path(1).asDouble(Double.NaN);
            var model = models.computeIfAbsent(entry.path("model").asText(), this::model);
            double radius = model.radius();
            if (!area.contains(x, y) || x - radius < 0 || y - radius < 0 || x + radius > map.width()
                    || y + radius > map.height()) {
                throw AuthoredTerrain.invalid(owner, field + ".position", "Objekt oder sein Radius liegt außerhalb des zulässigen Bereichs");
            }
            if (!centres.add((int) y * map.width() + (int) x)) {
                throw AuthoredTerrain.invalid(owner, field + ".position", "Zwei Objektmittelpunkte liegen im selben Feld");
            }
            objects.add(new Obstacle(model.appearance().kind(), x, y, radius, entry.path("collides").asBoolean(true),
                    entry.path("blocksVision").asBoolean(model.appearance().blocksVision())));
        }
    }

    /**
     * @param reference typed model of an authored placement
     * @return approved original built-in model and its footprint
     */
    private Model model(String reference) {
        var definition = project.resolve(WorldProject.Kind.MODELS, reference).definition();
        var fields = graph.effective(definition.id()).values();
        var appearance = Scenery.byKind(fields.path("visual").asText());
        if (appearance == null || fields.has("file") || !fields.path("animations").isEmpty()) {
            throw AuthoredTerrain.invalid(definition, "visual", "Kartenobjekt benötigt ein eingebautes Originalmodell");
        }
        double radius = fields.path("radius").asDouble(Double.NaN);
        if (!(radius > 0 && radius <= 64)) {
            throw AuthoredTerrain.invalid(definition, "radius", "Objektradius muss über null und höchstens 64 m betragen");
        }
        return new Model(appearance, radius);
    }
}
