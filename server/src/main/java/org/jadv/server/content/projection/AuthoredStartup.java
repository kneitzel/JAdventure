package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import de.jadventure.world.combat.HomeRecovery;
import de.jadventure.world.combat.model.CombatLevels;
import de.jadventure.world.combat.model.WeaponPractice;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.content.level.AuthoredPosition;
import de.jadventure.world.content.level.AuthoredSafety;
import de.jadventure.world.content.level.AuthoredTerrain;
import de.jadventure.world.encounter.EncounterPlan;
import de.jadventure.world.encounter.SpawnDemand;
import de.jadventure.world.encounter.model.NpcBudget;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Runtime projection of authored levels and public start assignments from a checked world package. */
public final class AuthoredStartup {
    /** Server race identifiers and their matching authoring files. */
    private static final List<String> RACES = List.of("Human", "Orc");
    /** Readiness deadline, active protection and renewal delay for the standard profile. */
    private static final Quiet DEFAULT_QUIET=new Quiet(1_000,3_000,30_000);

    /**
     * @param target stable authored destination level
     * @param landing exact point in the destination
     * @param facing optional heading in degrees at the destination
     */
    public record Passage(String target,Point landing,Double facing) {}

    /**
     * @param waitMillis maximum wait for the destination view to be ready
     * @param durationMillis how long ordinary NPC acquisition is suppressed
     * @param cooldownMillis minimum time between grants of arrival quiet
     */
    public record Quiet(long waitMillis,long durationMillis,long cooldownMillis) {}

    /** @param trigger closed departure rectangle @param passage its checked destination */
    public record Exit(AuthoredArea trigger,Passage passage) {}

    /**
     * @param key stable runtime key derived from the level UUID
     * @param title public label from the default world language
     * @param geometry map layout shared by all levels referencing that map version
     * @param start local default arrival or the exact assigned start, nullable for levels with neither
     * @param facing explicitly authored initial heading, or null
     * @param revival validated local revival point, if authored
     * @param safety level-local settlement rules and checked enemy areas
     * @param exits validated own-entry exits in declaration order
     * @param quiet arrival timing for this destination
     * @param residents complete checked slots and authored search geography
     * @param encounters checked encounter bindings between exact slots of this level
     */
    public record Level(String key, String title, AuthoredTerrain geometry, Point start, Double facing, Point revival,
                 AuthoredSafety safety,List<Exit> exits,Quiet quiet,AuthoredPopulation.Resolved residents,
                 List<EncounterPlan> encounters) {
        /** Freeze the projected exit and slot order. */
        public Level {
            exits=List.copyOf(exits);
            encounters=List.copyOf(encounters);
        }

        /** @return whether the simulation needs to collect own-movement segments for exits */
        public boolean hasPassages() { return !exits.isEmpty(); }

        /**
         * @param from point before one accepted segment of the character's own movement
         * @param to point after that movement
         * @return the first declared exit entered from outside, or null
         */
        public Passage passage(Point from,Point to) {
            if (from==null || to==null || from.equals(to)) return null;
            for (var exit:exits) {
                var trigger=exit.trigger();
                if (!trigger.contains(from) && trigger.crosses(from,to,0)) return exit.passage();
            }
            return null;
        }

        /**
         * @param resolved exits checked against their source and destination geometry
         * @return level with its immutable own-entry exits
         */
        private Level withExits(List<Exit> resolved) {
            return new Level(key,title,geometry,start,facing,revival,safety,resolved,quiet,residents,encounters);
        }

        /**
         * @param arrival location and heading selected by an authored race or class
         * @return level with the selected start
         */
        private Level withArrival(AuthoredPosition arrival) {
            return new Level(key,title,geometry,arrival.point(),arrival.facing(),revival,safety,exits,quiet,residents,encounters);
        }

        /** @param resolved validated inhabitants and areas @param bindings checked encounters
         * @return level with its immutable population and encounter bindings */
        private Level withPopulation(AuthoredPopulation.Resolved resolved,List<EncounterPlan> bindings) {
            return new Level(key,title,geometry,start,facing,revival,safety,exits,quiet,resolved,bindings);
        }

        /** @return runtime population slots without cartography */
        public List<Population.Slot> population() { return residents.slots(); }

        /** @return fixed checked areas for the quest guidance policy */
        public List<AuthoredPopulation.Ground> questGrounds() { return residents.grounds(); }

        /** @return an independent terrain reader over the immutable map layout */
        public Terrain newTerrain() { return geometry.newTerrain(); }

        /** @return the terrain for a newly activated level */
        public Terrain terrain() { return newTerrain(); }

        /** @return whether the level defines a settlement protection rule */
        public boolean hasProtection() { return safety.hasProtection(); }

        /** @param point local position @return whether it is protected, including on the boundary */
        public boolean protectedAt(Point point) { return safety.protectedAt(point); }

        /**
         * @param from segment start
         * @param to segment end
         * @param radius moving footprint in metres
         * @return whether the segment or footprint touches protection
         */
        public boolean protectedSegment(Point from,Point to,double radius) { return safety.protectedSegment(from,to,radius); }

        /**
         * @param other another projected level
         * @return whether its map geometry is unchanged
         */
        public boolean sameTerrain(Level other) { return geometry.same(other.geometry); }
    }


    /**
     * @param fallback the default arrival of this race
     * @param overrides alternatives keyed by permanent class
     */
    private record RaceStart(Level fallback, Map<String, Level> overrides) {
        /** Freeze the projected class choices. */
        RaceStart { overrides=Map.copyOf(overrides); }
    }

    /** Each public level is addressable independently of current start assignments. */
    private final Map<String, Level> levels;
    /** Private levels are available only to callers with an independently authorized run. */
    private final Map<String, Level> privateLevels;
    /** Default and alternative arrivals for each playable race. */
    private final Map<String, RaceStart> starts;
    /** Layouts by map identity, retained when a release changes other definitions. */
    private final Map<UUID, AuthoredTerrain> maps;
    /** Effective starter inventory and ordinary equipment budget. */
    private final AuthoredKits.Projection equipment;
    /** Effective offensive level adjustment, absent when the world has no authored combat factors. */
    private final CombatLevels combatLevels;
    /** Published weapon practice curve, absent when the authored world has no weapon practice profile. */
    private final WeaponPractice weaponPractice;
    /** Recovery values inherited from the active world balancing profile. */
    private final HomeRecovery homeRecovery;
    /** Hunting activity rules inherited from the active world balancing profile. */
    private final SpawnDemand.Profile spawnDemand;
    /** Personal victory tables resolved from the active release. */
    private final AuthoredLoot.Projection loot;
    /** Immutable dialogues of the currently activated release. */
    private final AuthoredDialogue.Projection dialogues;
    /** Validated local merchant inventory and prices. */
    private final AuthoredMarket.Projection market;
    /** Digest of the active package, or null for a preflight projection. */
    private final String fingerprint;

    /**
     * @param levels public levels indexed by stable runtime identifier
     * @param privateLevels private levels indexed separately
     * @param starts levels and race-specific arrival points indexed by playable race
     * @param maps immutable projected map layouts
     * @param equipment effective starter inventory and balancing projection
     * @param combatLevels released offensive level adjustment, or null if unspecified
     * @param weaponPractice released weapon exercise curve, or null if unspecified
     * @param homeRecovery released recovery and movement timings
     * @param spawnDemand released hunting activity rules
     * @param loot released ordinary personal reward profile
     * @param dialogues validated authored quest offers and service stops
     * @param market validated local merchant profiles
     * @param fingerprint active package digest
     */
    private AuthoredStartup(Map<String, Level> levels,Map<String, Level> privateLevels,Map<String, RaceStart> starts,
                            Map<UUID, AuthoredTerrain> maps, AuthoredKits.Projection equipment,
                            CombatLevels combatLevels, WeaponPractice weaponPractice, HomeRecovery homeRecovery,
                            SpawnDemand.Profile spawnDemand,
                            AuthoredLoot.Projection loot,AuthoredDialogue.Projection dialogues,
                            AuthoredMarket.Projection market,String fingerprint) {
        this.levels = Map.copyOf(levels);
        this.privateLevels=Map.copyOf(privateLevels);
        this.starts = Map.copyOf(starts);
        this.maps = Map.copyOf(maps);
        this.equipment=equipment;
        this.combatLevels=combatLevels;
        this.weaponPractice=weaponPractice;
        this.homeRecovery=homeRecovery;
        this.spawnDemand=spawnDemand;
        this.loot=loot;
        this.dialogues=dialogues;
        this.market=market;
        this.fingerprint = fingerprint;
    }

    /**
     * @param snapshot active full package read from the database
     * @return runtime starting levels and points for its world
     * @throws IOException if the world cannot be projected
     */
    public static AuthoredStartup load(ContentPackage.Snapshot snapshot) throws IOException {
        return load(snapshot, null);
    }

    /**
     * @param snapshot active full package read from the database
     * @param previous last projected active package, if available
     * @return runtime starting levels and points with unchanged caches retained
     * @throws IOException if the world cannot be projected
     */
    public static AuthoredStartup load(ContentPackage.Snapshot snapshot, AuthoredStartup previous) throws IOException {
        if (snapshot.edition().mode() != ContentPackage.Mode.FULL) {
            throw new IOException("Die Startwelt benötigt einen Vollbestand.");
        }
        String fingerprint = snapshot.edition().fingerprint();
        if (previous != null && fingerprint.equals(previous.fingerprint)) return previous;
        return check(WorldProject.fromDefinitions(snapshot.edition().definitions()), fingerprint,
                previous == null ? Map.of() : previous.maps);
    }

    /**
     * Checks the same effective authored values for preflight and server startup.
     * @param project structurally checked authoring snapshot
     * @return runtime start areas with concrete ground and positions
     * @throws IOException if references, terrain or race start points cannot be resolved
     */
    public static AuthoredStartup check(WorldProject project) throws IOException {
        return check(project, null, Map.of());
    }

    /**
     * @param project checked source
     * @param fingerprint optional active package digest
     * @param previous map layouts that can be retained
     * @return projected authored entry points
     * @throws IOException if references, terrain or race start points cannot be resolved
     */
    private static AuthoredStartup check(WorldProject project, String fingerprint,
                                         Map<UUID, AuthoredTerrain> previous) throws IOException {
        var reader = new Reader(project, previous);
        var problems = new LinkedHashSet<>(reader.graph.problems());
        reader.checkChunks(problems);
        var levels = reader.levels("PUBLIC",problems);
        var privateLevels=reader.levels("PRIVATE",problems);
        reader.checkExits(levels,privateLevels,problems);
        fillPrivateArrivals(levels,privateLevels);
        var starts = new LinkedHashMap<String, RaceStart>();
        for (String race : RACES) {
            var start = reader.race(race, levels, problems);
            if (start==null) continue;
            starts.put(race.toLowerCase(Locale.ROOT), start);
        }
        // A coordinate-only level can also supply a default while it has a current assignment.
        for (var start : starts.values()) fillArrival(levels,start.fallback());
        for (var start : starts.values()) {
            for (var vocation : Vocation.HUMAN) {
                var alternative=start.overrides().get(vocation.key());
                if (alternative!=null) fillArrival(levels,alternative);
            }
        }
        var balance=reader.balance(problems);
        var loot=AuthoredLoot.read(project,reader.graph,balance,reader.language,problems);
        var market=AuthoredMarket.read(project,reader.graph,reader.language,problems);
        NpcBudget npcBudget=null;
        try { npcBudget=NpcBudget.fromProfile(balance); }
        catch (IllegalArgumentException invalid) { problems.add("World.json balance.npcCombat: "+invalid.getMessage()); }
        reader.populate(levels,privateLevels,starts,loot,npcBudget,problems);
        var equipment=AuthoredKits.read(project,reader.graph,problems);
        CombatLevels combatLevels=null;
        WeaponPractice weaponPractice=null;
        HomeRecovery recovery=HomeRecovery.standard();
        var spawnDemand=SpawnDemand.Profile.standard();
        try {
            var combat=balance.path("combat");
            if (combat.has("damageStep") || combat.has("cap")) combatLevels=CombatLevels.fromProfile(combat);
            if (balance.has("weaponPractice")) weaponPractice=WeaponPractice.fromProfile(balance.get("weaponPractice"));
            recovery=HomeRecovery.fromProfile(balance.path("returnHome"),balance.path("spawn"));
            spawnDemand=SpawnDemand.Profile.fromProfile(balance.path("spawn"));
        } catch (IllegalArgumentException invalid) {
            problems.add("World.json balance: "+invalid.getMessage());
        }
        var dialogues=AuthoredDialogue.read(project,reader.graph,problems);
        if (!problems.isEmpty()) throw new IOException(String.join("\n", problems));
        return new AuthoredStartup(levels,privateLevels,starts,reader.maps,equipment,combatLevels,weaponPractice,recovery,spawnDemand,
                loot,dialogues,market,fingerprint);
    }

    /**
     * Supplies an internal entry for private levels without an authored Arrival point.
     * The catalogues and their checked passages retain their original declaration order.
     */
    private static void fillPrivateArrivals(Map<String,Level> levels,Map<String,Level> privateLevels) {
        for (var catalogue:List.of(levels,privateLevels)) {
            for (var source:catalogue.values()) {
                for (var exit:source.exits()) {
                    var passage=exit.passage();
                    privateLevels.computeIfPresent(passage.target(),(key,destination)->destination.start()!=null
                            ? destination : destination.withArrival(new AuthoredPosition(passage.landing(),passage.facing())));
                }
            }
        }
    }

    /**
     * @param levels levels indexed by stable runtime identifier
     * @param assigned exact arrival when the level itself has no arrival
     */
    private static void fillArrival(Map<String, Level> levels, Level assigned) {
        levels.computeIfPresent(assigned.key(),(key,level)->level.start()==null ? assigned : level);
    }

    /** @return checked authored levels in stable order for the release's hunting projection */
    public List<Level> huntingLevels() {
        return levels.values().stream().sorted(java.util.Comparator.comparing(Level::key)).toList();
    }

    /** @return validated active dialogue definitions by their service placement */
    public AuthoredDialogue.Projection dialogues() { return dialogues; }

    /** @return digest of the edition used to resolve persistent starts */
    public String fingerprint() { return fingerprint; }

    /** @param vocation released class key @return starter inventory, null for a legacy class definition */
    public AuthoredKits.Kit kit(String vocation) { return equipment.kits().get(vocation); }

    /** @return the shared ordinary equipment budget, absent for unprofiled legacy worlds */
    public ItemBudget itemBudget() { return equipment.budget(); }

    /** @param fields effective item fields @param appraisal checked valuation, when present
     * @return the checked global level or the explicitly authored legacy level */
    static int itemLevel(JsonNode fields,ItemBudget.Appraisal appraisal) {
        if (appraisal!=null) return appraisal.level();
        var level=fields.path("itemLevel");
        return level.isIntegralNumber() && level.canConvertToInt()?level.intValue():0;
    }

    /** @param key authoring quality @return the corresponding individual equipment quality */
    static Craft.Quality itemQuality(String key) {
        return switch (key) {
            case "GRAY" -> Craft.Quality.POOR;
            case "WHITE" -> Craft.Quality.COMMON;
            case "GREEN" -> Craft.Quality.UNCOMMON;
            case "BLUE" -> Craft.Quality.RARE;
            case "SILVER" -> Craft.Quality.EPIC;
            case "GOLD" -> Craft.Quality.LEGENDARY;
            default -> throw new IllegalArgumentException("Unbekannte Gegenstandsqualität: "+key);
        };
    }

    /** @return the released offensive level adjustment, absent for worlds without authored combat factors */
    public CombatLevels combatLevels() { return combatLevels; }

    /** @return the released weapon exercise curve, absent on an older authored profile */
    public WeaponPractice weaponPractice() { return weaponPractice; }

    /** @return the released recovery policy for a newly activated area */
    public HomeRecovery homeRecovery() { return homeRecovery; }

    /** @return the active hunting activity and deadline policy */
    public SpawnDemand.Profile spawnDemand() { return spawnDemand; }

    /** @return current effective ordinary loot and experience tables */
    public AuthoredLoot.Projection loot() { return loot; }

    /** @return current effective authored merchants */
    public AuthoredMarket.Projection market() { return market; }

    /**
     * @param stableKey runtime level identifier
     * @return available level or null
     */
    public Level level(String stableKey) { return levels.get(stableKey); }

    /**
     * @param stableKey runtime level identifier from an authorized run
     * @return the private level or null
     */
    public Level privateLevel(String stableKey) { return privateLevels.get(stableKey); }

    /**
     * @param raceId playable server race identifier
     * @return assigned level and default race point or null for an unknown race
     */
    public Level start(String raceId) { return start(raceId, ""); }

    /**
     * @param raceId playable server race identifier
     * @param vocation permanent runtime class identifier
     * @return the class override within the race, its default, or null for an unknown race
     */
    public Level start(String raceId, String vocation) {
        var race=starts.get(raceId);
        return race==null ? null : race.overrides().getOrDefault(vocation,race.fallback());
    }

    /**
     * @param raceId playable server race identifier
     * @return assigned default race point or null for an unknown race
     */
    Point point(String raceId) {
        var level = start(raceId);
        return level == null ? null : level.start();
    }

    /** @return start level key for the server's first activation */
    public String defaultKey() { return start("human").key(); }

    /** Resolves effective values and shares one immutable layout for each used map. */
    private static final class Reader {
        /** Resolvable authoring snapshot. */
        private final WorldProject project;
        /** Inheritance, effective fields and verified references. */
        private final ContentGraph graph;
        /** Locale providing the displayed level names. */
        private final String language;
        /** Portal endpoints need an aggression projection even when they have no protection. */
        private final Set<UUID> transitions;
        /** Cached terrain by stable map identity, independent of level identity. */
        private final Map<UUID, AuthoredTerrain> maps = new HashMap<>();
        /** The active immutable map layouts prior to projection. */
        private final Map<UUID, AuthoredTerrain> previous;

        /**
         * @param project structurally checked authoring snapshot
         * @param previous map layouts from the active package
         */
        private Reader(WorldProject project, Map<UUID, AuthoredTerrain> previous) {
            this.project = project;
            this.previous = previous;
            graph = ContentGraph.check(project);
            language = project.definitions().getFirst().data().path("defaultLocale").asText();
            transitions=readTransitions();
        }

        /** @param problems collector for unsupported balancing definitions
         * @return inherited fields of the selected profile, or a missing node for a legacy world */
        private JsonNode balance(Set<String> problems) {
            var link=project.definitions().getFirst().data().path("balance");
            if (!link.isTextual()) return MissingNode.getInstance();
            try {
                var definition=project.resolve(WorldProject.Kind.BALANCING,link.textValue()).definition();
                return graph.effective(definition.id()).values();
            } catch (IllegalArgumentException invalid) {
                problems.add("World.json balance: "+invalid.getMessage());
            }
            return MissingNode.getInstance();
        }

        /** @return levels from which a declared portal departs or into which it arrives */
        private Set<UUID> readTransitions() {
            var routes=new LinkedHashSet<UUID>();
            for (var definition:project.definitions()) {
                if (definition.kind()!=WorldProject.Kind.LEVELS) continue;
                var fields=graph.effective(definition.id()).values();
                if (fields.has("exit")) addTransition(routes,definition.id(),fields.get("exit"));
                for (var exit:fields.path("exits")) addTransition(routes,definition.id(),exit);
            }
            return Set.copyOf(routes);
        }

        /**
         * @param routes portal endpoints in discovery order
         * @param source departing level
         * @param exit declared portal
         */
        private void addTransition(Set<UUID> routes,UUID source,JsonNode exit) {
            routes.add(source);
            try {
                routes.add(project.resolve(WorldProject.Kind.LEVELS,exit.path("to").asText()).definition().id());
            } catch (IllegalArgumentException invalid) {
                // The graph and positioned exit check report invalid references with their full source paths.
            }
        }

        /** Reject an incomplete grid in the package, even when it has no starting level yet.
         * @param problems collector for invalid chunk layouts
         */
        private void checkChunks(Set<String> problems) {
            for (var definition : project.definitions()) {
                if (definition.kind() != WorldProject.Kind.MAPS
                        || !AuthoredTerrain.chunked(graph.effective(definition.id()).values())) continue;
                try {
                    terrain(definition);
                } catch (IllegalArgumentException invalid) {
                    problems.add(invalid.getMessage());
                }
            }
        }

        /**
         * @param definition referenced map
         * @return shared immutable terrain source
         */
        private AuthoredTerrain terrain(WorldProject.Definition definition) {
            return maps.computeIfAbsent(definition.id(), id -> {
                var layout = AuthoredTerrain.read(project, graph, definition);
                var old = previous.get(id);
                return old != null && layout.same(old) ? old : layout;
            });
        }

        /**
         * @param visibility declared access type
         * @param problems collector for unsupported terrain and local arrivals
         * @return levels of this access type, independent of start assignments
         */
        private Map<String, Level> levels(String visibility,Set<String> problems) {
            var result=new LinkedHashMap<String, Level>();
            for (var definition : project.definitions()) {
                if (definition.kind()!=WorldProject.Kind.LEVELS) continue;
                var fields=graph.effective(definition.id()).values();
                if (!visibility.equals(fields.path("visibility").asText())) continue;
                if ("PRIVATE".equals(visibility) && !fields.has("map")
                        && fields.path("encounters").isEmpty() && !transitions.contains(definition.id())) continue;
                try {
                    var level=level(definition,fields,problems);
                    result.put(level.key(),level);
                } catch (IllegalArgumentException invalid) {
                    problems.add(definition.path()+": "+invalid.getMessage());
                }
            }
            return result;
        }

        /**
         * @param definition level with its stable identity
         * @param fields effective authoring values
         * @param problems collector for unsupported terrain, protection and arrivals
         * @return geometry and the independently authored local entry points
         */
        private Level level(WorldProject.Definition definition, JsonNode fields, Set<String> problems) {
            var map=project.resolve(WorldProject.Kind.MAPS,fields.path("map").asText()).definition();
            var geometry=terrain(map);
            var ground=geometry.newTerrain();
            var safety=AuthoredSafety.read(definition,fields,graph,ground,transitions.contains(definition.id()),problems);
            var points=fields.path("points");
            Point revival=null;
            if (fields.has("reviveAt")) {
                String name=fields.path("reviveAt").asText();
                if (!points.has(name)) throw new IllegalArgumentException("reviveAt: Benannter Wiederbelebungspunkt fehlt: "+name);
                revival=AuthoredPosition.named(points.get(name)).point();
                if (!Navigation.supportsPlacement(ground,revival,Game.PLAYER_RADIUS)) {
                    throw new IllegalArgumentException("reviveAt: Wiederbelebungspunkt außerhalb begehbarer Karte.");
                }
                if (safety.hasProtection() && !safety.protectedAt(revival)) {
                    throw new IllegalArgumentException("reviveAt: Wiederbelebungspunkt liegt außerhalb der Schutzzone.");
                }
            } else if (safety.hasProtection()) {
                throw new IllegalArgumentException("reviveAt: Schutzzone benötigt einen benannten Wiederbelebungspunkt.");
            }
            var arrival=points.has("Arrival") ? AuthoredPosition.named(points.get("Arrival")) : new AuthoredPosition(null,null);
            if (arrival.point()!=null) {
                if (!Navigation.supportsPlacement(ground,arrival.point(),Game.PLAYER_RADIUS)) {
                    if (safety.hasProtection() || "PRIVATE".equals(fields.path("visibility").asText())) {
                        throw new IllegalArgumentException("points.Arrival: Ankunftspunkt außerhalb begehbarer Karte.");
                    }
                    arrival=new AuthoredPosition(null,null);
                } else if (safety.hasProtection()) {
                    checkStart(safety,arrival.point(),"points.Arrival");
                }
            }
            for (JsonNode service : fields.path("services")) {
                if (!Navigation.supportsPlacement(ground,AuthoredArea.coordinate(service.path("position")),Game.PLAYER_RADIUS)) {
                    throw new IllegalArgumentException("services."+service.path("key").asText()
                            +": Dienst außerhalb begehbarer Karte");
                }
            }
            return new Level("authored-"+definition.id(),fields.path("name").path(language).asText(),
                    geometry,arrival.point(),arrival.facing(),revival,safety,List.of(),quiet(fields.path("arrivalQuiet")),
                    AuthoredPopulation.Resolved.EMPTY,List.of());
        }

        /**
         * @param levels checked public levels with their exact passages
         * @param privateLevels checked private levels with their exact passages
         * @param starts checked defaults and class-specific starts
         * @param loot effective personal gear, material and experience rules
         * @param budget checked combat budgets, null for older worlds
         * @param problems collector for unsatisfied placements
         */
        private void populate(Map<String, Level> levels,Map<String, Level> privateLevels,Map<String, RaceStart> starts,
                              AuthoredLoot.Projection loot,NpcBudget budget,Set<String> problems) {
            var encounters=new AuthoredEncounters(project,graph,language,budget);
            var arrivals=new HashMap<String,Set<Point>>();
            for (var catalogue:List.of(levels,privateLevels)) {
                for (var level:catalogue.values()) {
                    reserve(arrivals,level.key(),level.start());
                    reserve(arrivals,level.key(),level.revival());
                    for (var exit:level.exits()) reserve(arrivals,exit.passage().target(),exit.passage().landing());
                }
            }
            for (var choice:starts.values()) {
                reserve(arrivals,choice.fallback().key(),choice.fallback().start());
                for (var alternative:choice.overrides().values()) reserve(arrivals,alternative.key(),alternative.start());
            }
            for (var definition:project.definitions()) {
                if (definition.kind()!=WorldProject.Kind.LEVELS) continue;
                String key="authored-"+definition.id();
                boolean privateLevel=privateLevels.containsKey(key);
                var catalogue=privateLevel?privateLevels:levels;
                catalogue.computeIfPresent(key,(id,level)->{
                    var terrain=level.newTerrain();
                    var entries=arrivals.getOrDefault(id,Set.of());
                    var residents=AuthoredPopulation.resolve(definition,graph,project,language,terrain,level.safety(),entries,loot,budget,problems);
                    var bindings=encounters.resolve(definition,terrain,level.safety(),entries,privateLevel,residents.slots(),problems);
                    return level.withPopulation(residents,bindings);
                });
            }
            starts.replaceAll((key,choice)->{
                var alternatives=new LinkedHashMap<String,Level>();
                choice.overrides().forEach((vocation,level)->alternatives.put(vocation,assigned(levels,level)));
                return new RaceStart(assigned(levels,choice.fallback()),alternatives);
            });
        }

        private static Level assigned(Map<String,Level> levels,Level assignment) {
            return levels.get(assignment.key()).withArrival(new AuthoredPosition(assignment.start(),assignment.facing()));
        }

        /**
         * @param arrivals known reservations by stable level
         * @param key arrival level
         * @param point exact reserved point, when present
         */
        private static void reserve(Map<String,Set<Point>> arrivals,String key,Point point) {
            if (point!=null) arrivals.computeIfAbsent(key,unused->new LinkedHashSet<>()).add(point);
        }

        /**
         * @param levels already projected public destinations
         * @param privateLevels already projected private destinations
         * @param problems collector for invalid portal fields
         */
        private void checkExits(Map<String, Level> levels,Map<String, Level> privateLevels,Set<String> problems) {
            if (transitions.isEmpty()) return;
            var destinations=new HashMap<>(levels);
            destinations.putAll(privateLevels);
            for (var definition:project.definitions()) {
                if (definition.kind()!=WorldProject.Kind.LEVELS) continue;
                var fields=graph.effective(definition.id()).values();
                if (!fields.has("exit") && fields.path("exits").isEmpty()) continue;
                try {
                    var source=destination(definition,destinations,problems);
                    var resolved=new ArrayList<Exit>();
                    if (fields.has("exit")) {
                        var exit=checkExit(source,fields.get("exit"),definition.path()+" exit",destinations,problems);
                        if (exit!=null) resolved.add(exit);
                    }
                    var exits=fields.path("exits");
                    for (int i=0;i<exits.size();i++) {
                        var exit=checkExit(source,exits.get(i),definition.path()+" exits["+i+"]",destinations,problems);
                        if (exit!=null) resolved.add(exit);
                    }
                    levels.computeIfPresent(source.key(),(key,level)->level.withExits(resolved));
                    privateLevels.computeIfPresent(source.key(),(key,level)->level.withExits(resolved));
                } catch (IllegalArgumentException invalid) {
                    problems.add(definition.path()+": "+invalid.getMessage());
                }
            }
        }

        /**
         * @param definition authored public or private portal destination
         * @param destinations already projected levels
         * @param problems collector for invalid destination metadata
         * @return the destination for preflight only
         */
        private Level destination(WorldProject.Definition definition,Map<String, Level> destinations,Set<String> problems) {
            return destinations.computeIfAbsent("authored-"+definition.id(),unused->
                    level(definition,graph.effective(definition.id()).values(),problems));
        }

        /**
         * @param source departing level
         * @param exit effective exit definition
         * @param field owning path in the departing level
         * @param destinations cached portal projections
         * @param problems collector for invalid source or target geometry
         * @return the immutable exit, or null on invalid metadata
         */
        private Exit checkExit(Level source,JsonNode exit,String field,Map<String, Level> destinations,Set<String> problems) {
            AuthoredArea rectangle=null;
            try {
                var shape=AuthoredArea.rectangle(exit.path("rect"));
                if (!shape.on(source.newTerrain())) throw new IllegalArgumentException("Ausgang außerhalb der Karte.");
                source.safety().checkDeparture(shape);
                rectangle=shape;
            } catch (IllegalArgumentException invalid) {
                problems.add(field+".rect: "+invalid.getMessage());
            }
            try {
                var target=project.resolve(WorldProject.Kind.LEVELS,exit.path("to").asText());
                var level=destination(target.definition(),destinations,problems);
                if (source.key().equals(level.key())) throw new IllegalArgumentException("Übergang benötigt ein anderes Zielgebiet.");
                if (target.fragment()==null) throw new IllegalArgumentException("Ankunftspunkt fehlt.");
                var points=graph.effective(target.definition().id()).values().path("points");
                var arrival=AuthoredPosition.position(points,target.fragment());
                if (!Navigation.supportsPlacement(level.newTerrain(),arrival.point(),Game.PLAYER_RADIUS)) {
                    throw new IllegalArgumentException("Ankunftspunkt außerhalb begehbarer Karte.");
                }
                level.safety().checkArrival(arrival.point(),exit.path("to").asText(),exit.path("allowDangerousArrival").asBoolean());
                return rectangle==null ? null : new Exit(rectangle,new Passage(level.key(),arrival.point(),arrival.facing()));
            } catch (IllegalArgumentException invalid) {
                problems.add(field+".to: "+invalid.getMessage());
                return null;
            }
        }

        /**
         * @param race name of the race definition file
         * @param levels public level catalogue
         * @param problems collector for missing or invalid start assignments
         * @return default and class-specific starts, or null if unavailable
         */
        private RaceStart race(String race, Map<String, Level> levels, Set<String> problems) {
            String prefix="Races/"+race+".json start.";
            JsonNode start;
            try {
                var definition=project.resolve(WorldProject.Kind.RACES,race).definition();
                start=graph.effective(definition.id()).values().path("start");
            } catch (IllegalArgumentException missing) {
                problems.add(prefix+"default: "+missing.getMessage());
                return null;
            }
            Level fallback=null;
            try {
                fallback=site(start.path("default"),levels);
            } catch (IllegalArgumentException invalid) {
                problems.add(prefix+"default: "+invalid.getMessage());
            }
            var overrides=new LinkedHashMap<String, Level>();
            for (var override : start.path("byClass").properties()) {
                try {
                    var vocation=vocation(override.getKey());
                    var assigned=site(override.getValue(),levels);
                    if (overrides.putIfAbsent(vocation,assigned)!=null) {
                        throw new IllegalArgumentException("Mehrere Startpunkte für dieselbe Klasse");
                    }
                } catch (IllegalArgumentException invalid) {
                    problems.add(prefix+"byClass."+override.getKey()+": "+invalid.getMessage());
                }
            }
            return fallback==null ? null : new RaceStart(fallback,overrides);
        }

        /**
         * @param reference typed class path in a race override
         * @return the permanent server class key, as in the local scenario runner
         */
        private String vocation(String reference) {
            var definition=project.resolve(WorldProject.Kind.CLASSES,reference).definition();
            return AuthoredPosition.vocation(definition,graph.effective(definition.id()).values());
        }

        /**
         * @param reference JSON reference to a named point or exact coordinates
         * @param levels public level catalogue
         * @return the level with its assigned exact coordinates
         * @throws IllegalArgumentException for unopened or unsuitable terrain and positions
         */
        private Level site(JsonNode reference, Map<String, Level> levels) {
            if (!reference.isTextual()) throw new IllegalArgumentException("Startpunkt fehlt");
            var link=project.resolve(WorldProject.Kind.LEVELS,reference.textValue());
            var definition=link.definition();
            var level=levels.get("authored-"+definition.id());
            if (level==null || link.fragment()==null) {
                throw new IllegalArgumentException("Öffentlicher Level mit Startpunkt erforderlich: "+reference.textValue());
            }
            var points=graph.effective(definition.id()).values().path("points");
            var arrival=AuthoredPosition.position(points,link.fragment());
            if (!Navigation.supportsPlacement(level.newTerrain(),arrival.point(),Game.PLAYER_RADIUS)) {
                throw new IllegalArgumentException("Startpunkt außerhalb begehbarer Karte: "+reference.textValue());
            }
            checkStart(level.safety(),arrival.point(),reference.textValue());
            return level.withArrival(arrival);
        }
    }

    /** @param fields effective optional arrival quiet settings @return checked destination timing */
    private static Quiet quiet(JsonNode fields) {
        if (fields.isMissingNode()) return DEFAULT_QUIET;
        return new Quiet(millis(fields,"waitMillis",DEFAULT_QUIET.waitMillis(),0),
                millis(fields,"durationMillis",DEFAULT_QUIET.durationMillis(),1),
                millis(fields,"cooldownMillis",DEFAULT_QUIET.cooldownMillis(),1));
    }

    /**
     * @param fields effective timing object
     * @param field interval name
     * @param fallback default when the interval is absent
     * @param minimum permitted duration in milliseconds
     * @return a representable interval
     */
    private static long millis(JsonNode fields,String field,long fallback,long minimum) {
        if (!fields.has(field)) return fallback;
        var value=fields.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<minimum) {
            throw new IllegalArgumentException("arrivalQuiet."+field+": Millisekunden als Ganzzahl ab "+minimum+" erforderlich.");
        }
        return value.longValue();
    }

    /**
     * @param safety target level protection and effective enemy reach
     * @param point exact race or level start
     * @param field context for an authoring diagnostic
     */
    private static void checkStart(AuthoredSafety safety,Point point,String field) {
        if (safety.hasProtection() && !safety.protectedAt(point)) {
            throw new IllegalArgumentException(field+": Startpunkt liegt außerhalb der Schutzzone.");
        }
        safety.checkArrival(point,field,false);
    }

}
