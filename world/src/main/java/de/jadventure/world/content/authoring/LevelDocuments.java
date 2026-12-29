package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.content.level.AuthoredHomes;
import de.jadventure.world.content.level.AuthoredPosition;
import de.jadventure.world.content.level.AuthoredSafety;
import de.jadventure.world.content.level.AuthoredTerrain;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Scenery;
import org.jadv.protocol.terrain.Terrain;

import static de.jadventure.world.content.WorldProject.Kind;

/** Offline level editing over the same authored terrain, geometry and placement as the server. */
public final class LevelDocuments {
    /** Independently visible and lockable editor layers. */
    public enum Layer {
        TERRAIN, BUILDINGS, DECORATION, COLLISION, NAVIGATION, NPCS, MOVEMENT, AGGRESSION, PURSUIT,
        MERCHANTS, QUESTS, STARTS, REVIVAL, PASSAGES, TRIGGERS, PROTECTION, PATHS, CORRECTIONS
    }

    /** The points encode centre and radius endpoint, opposite corners, or polygon vertices. */
    public enum Shape { CIRCLE, RECTANGLE, POLYGON }

    /** @param layer display layer @param key local source key @param point position @param label visible name
     * @param definition referenced document, if any */
    public record Marker(Layer layer,String key,Point point,String label,UUID definition) {}

    /** @param race authored race key @param vocation permanent class key @param level destination level
     * @param point resolved arrival @param facing optional heading */
    public record Start(String race,String vocation,UUID level,Point point,Double facing) {}

    /** @param key local source key @param layer display layer @param shape shape type @param points shape geometry
     * @param homes deterministic placement result @param problem reason an area cannot be used, or null */
    public record Area(String key,Layer layer,Shape shape,List<Point> points,List<Point> homes,String problem) {
        /** Store independent geometry and preview lists. */
        public Area { points=List.copyOf(points); homes=List.copyOf(homes); }
    }

    /** @param hour zero-based simulation hour @param x column @param y row @param count successful corrections
     * @param actors distinct NPC incarnations in this cell in this hour */
    public record Correction(long hour,int x,int y,long count,int actors) {}

    /** @param hour zero-based simulation hour @param count successful corrections
     * @param actors distinct NPC incarnations across the level in this hour */
    public record Hour(long hour,long count,int actors) {}

    /** Reads whether a cell uses the effective authored road material. */
    @FunctionalInterface
    public interface PathTiles {
        /** @param x column @param y row @return whether the cell belongs to the path layer */
        boolean at(int x,int y);
    }

    /** @param level document UUID @param title local display title @param terrain effective terrain reader
     * @param markers point layers @param areas shape layers @param starts all resolved project starts
     * @param problems level and related reference diagnostics @param corrections imported correction cells
     * @param correctionHours summary for those cells @param pathTiles authored path reader */
    public record View(UUID level,String title,Terrain terrain,List<Marker> markers,List<Area> areas,List<Start> starts,
                       List<String> problems,List<Correction> corrections,List<Hour> correctionHours,PathTiles pathTiles) {
        /** Store independent overlay and diagnostic lists. */
        public View {
            markers=List.copyOf(markers); areas=List.copyOf(areas); starts=List.copyOf(starts);
            problems=List.copyOf(problems); corrections=List.copyOf(corrections); correctionHours=List.copyOf(correctionHours);
        }

        /** @param x column @param y row @return whether the cell uses an authored road material */
        public boolean pathAt(int x,int y) { return pathTiles.at(x,y); }
    }

    private record Report(List<Correction> cells,List<Hour> hours) {
        private static final Report EMPTY=new Report(List.of(),List.of());
    }

    private record Document(WorldProject project,ContentGraph graph,WorldProject.Definition level,
                            WorldProject.Definition map,JsonNode fields,Terrain terrain) {
        String path() { return level.path(); }
    }

    private record Site(UUID level,String pointName,AuthoredPosition position) {}
    private record ClassStart(Start start,String pointName) {}
    private record Passage(String key,JsonNode data) {}
    private record Group(String key,JsonNode fields,JsonNode npc,AuthoredHomes.Request request) {}
    private record PopulationPreview(List<Area> bounds,List<Marker> homes) {}

    private final WorldDocuments documents;
    private final Map<UUID,Report> reports=new HashMap<>();

    /** @param documents editor session owning the shared draft and history */
    public LevelDocuments(WorldDocuments documents) { this.documents=java.util.Objects.requireNonNull(documents); }

    /** @param level selected level @return the effective terrain and independent overlay layers
     * @throws IOException if the draft cannot be read as a positioned level */
    public View view(UUID level) throws IOException {
        var current=read(project(),level);
        var problems=new LinkedHashSet<String>();
        var graph=current.graph();
        graph.problems().stream().filter(message->message.startsWith(current.path()+" ")
                || message.startsWith(current.map().path()+" ")).forEach(problems::add);
        var markers=new ArrayList<Marker>();
        var areas=new ArrayList<Area>();
        var allStarts=starts(current.project(),graph,problems);
        var safety=safety(current,problems);
        points(current,safety,allStarts,markers,problems);
        var arrivals=arrivals(current,allStarts,problems);
        var population=population(current,safety,arrivals,markers,problems);
        areas.addAll(population.bounds());
        markers.addAll(population.homes());
        scenery(current,markers,areas);
        passages(current,safety,markers,areas,problems);
        incoming(current,markers);
        for (var protection:safety.protection()) areas.add(area("Schutz "+(1+areas.stream()
                .filter(row->row.layer()==Layer.PROTECTION).count()),Layer.PROTECTION,protection,List.of(),null));
        var report=reports.getOrDefault(level,Report.EMPTY);
        String locale=current.project().definitions().getFirst().data().path("defaultLocale").asText("de");
        return new View(level,current.fields().path("name").path(locale).asText(current.path()),current.terrain(),markers,
                areas,allStarts.stream().map(ClassStart::start).toList(),List.copyOf(problems),report.cells(),report.hours(),pathTiles(current));
    }

    /** @param level level document @param key selected placement @return independently editable effective placement, or null
     * @throws IOException if the draft cannot be parsed */
    public ObjectNode area(UUID level,String key) throws IOException {
        var project=project();
        var fields=ContentGraph.check(project).effective(level).values();
        for (var node:fields.path("areas")) if (key.equals(node.path("key").asText())) return ((ObjectNode)node).deepCopy();
        return null;
    }

    /** @param level selected level @return effective area keys in declaration order
     * @throws IOException if the draft cannot be parsed */
    public List<String> areaKeys(UUID level) throws IOException {
        var source=project();
        var fields=ContentGraph.check(source).effective(level).values();
        return fields.path("areas").valueStream().map(row->row.path("key").asText()).toList();
    }

    /** @param level target level @param area complete authored NPC placement
     * @return the shape, exact available homes and the first contextual placement problem
     * @throws IOException if the existing draft cannot be read */
    public Area preview(UUID level,ObjectNode area) throws IOException {
        var original=project();
        try {
            var definition=find(original,level);
            var baseline=read(original,level);
            var before=diagnostics(baseline);
            var candidate=changed(original,definition,withArea(baseline,area));
            var current=read(candidate,level,baseline.terrain());
            var problems=new LinkedHashSet<String>();
            var starts=starts(candidate,current.graph(),problems);
            var safety=safety(current,problems);
            var population=population(current,safety,arrivals(current,starts,problems),null,problems);
            String key=area.path("key").asText();
            var outline=population.bounds().stream().filter(row->row.layer()==Layer.MOVEMENT && row.key().equals(key))
                    .findFirst().orElseGet(()->area(key,Layer.MOVEMENT,AuthoredArea.read(area),List.of(),null));
            var issue=outline.problem();
            if (issue==null) issue=problems.stream().filter(problem->!before.contains(problem)).findFirst().orElse(null);
            return new Area(key,Layer.MOVEMENT,shape(area),points(area),outline.homes(),issue);
        } catch (IllegalArgumentException | IOException invalid) {
            return invalidArea(area,invalid.getMessage());
        }
    }

    /** @param level target level @param area complete authored NPC placement
     * @return whether the valid placement was staged as one editor action
     * @throws IOException if the draft cannot be read */
    public boolean setArea(UUID level,ObjectNode area) throws IOException {
        synchronized (documents) {
            if (preview(level,area).problem()!=null) return false;
            return documents.edit(level,withArea(read(project(),level),area));
        }
    }

    /** @param level target level @param x cell column @param y cell row @param terrainReference typed terrain reference
     * @return whether the one containing chunk changed
     * @throws IOException if the selected map or terrain is unavailable */
    public boolean paint(UUID level,int x,int y,String terrainReference) throws IOException {
        synchronized (documents) {
            var current=read(project(),level);
            if (x<0 || y<0 || x>=current.terrain().width() || y>=current.terrain().height()) return false;
            current.project().resolve(Kind.TERRAIN,terrainReference);
            int left=x/Terrain.EDGE*Terrain.EDGE,top=y/Terrain.EDGE*Terrain.EDGE;
            var refs=current.graph().effective(current.map().id()).values().path("chunks");
            for (var reference:refs) {
                var chunk=current.project().resolve(Kind.CHUNKS,reference.asText()).definition();
                var effective=current.graph().effective(chunk.id()).values();
                var origin=effective.path("origin");
                if (origin.path(0).asInt(-1)!=left || origin.path(1).asInt(-1)!=top) continue;
                int index=(y-top)*effective.path("size").path(0).asInt()+x-left;
                var cells=(ArrayNode)effective.path("terrain").deepCopy();
                if (cells.get(index).asText().equals(terrainReference)) return false;
                cells.set(index,terrainReference);
                var draft=chunk.data();
                assignList(draft,"terrain",cells);
                return documents.edit(chunk.id(),draft);
            }
            return false;
        }
    }

    /** @param level document owning a named point or service @param marker selected marker @param point new centre
     * @return whether a valid source position was updated @throws IOException if source access fails */
    public boolean moveMarker(UUID level,Marker marker,Point point) throws IOException {
        synchronized (documents) {
            var original=project();
            var current=read(original,level);
            if (!Navigation.supportsPlacement(current.terrain(),point,Game.PLAYER_RADIUS)) return false;
            var changed=current.level().data();
            var name=marker.key();
            switch (marker.layer()) {
                case STARTS, REVIVAL, PASSAGES -> {
                    var existing=current.fields().path("points").path(name);
                    if (existing.isMissingNode()) return false;
                    var entries=(ObjectNode)current.fields().path("points").deepCopy();
                    entries.set(name,movePoint(existing,point));
                    changed.set("points",entries);
                }
                case NPCS, MERCHANTS, QUESTS -> {
                    var entries=(ArrayNode)current.fields().path("services").deepCopy();
                    boolean found=false;
                    for (var entry:entries) if (name.equals(entry.path("key").asText())) {
                        ((ObjectNode)entry).set("position",movePoint(entry.path("position"),point));
                        found=true;
                        break;
                    }
                    if (!found) return false;
                    assignList(changed,"services",entries);
                }
                default -> { return false; }
            }
            var before=diagnostics(current);
            var candidate=read(changed(original,current.level(),changed),level,current.terrain());
            if (diagnostics(candidate).stream().anyMatch(problem->!before.contains(problem))) return false;
            return documents.edit(level,changed);
        }
    }

    /** @return the resolved starts for every supported race and class @throws IOException if source access fails */
    public List<Start> starts() throws IOException {
        var source=project();
        return starts(source,ContentGraph.check(source),new LinkedHashSet<>()).stream().map(ClassStart::start).toList();
    }

    /** @param source bounded JSON diagnostic export for one activation and level
     * @throws IOException if the export is inconsistent or does not belong to this editor project */
    public void loadCorrections(Path source) throws IOException {
        if (Files.size(source)>16L*1024*1024) throw new IOException("Korrekturbericht ist zu groß.");
        var data=WorldProject.JSON.readTree(Files.readAllBytes(source));
        try {
            if (!(data instanceof ObjectNode)) throw malformed();
            UUID id=UUID.fromString(data.path("level").asText());
            var current=read(project(),id);
            if (!data.path("hours").isArray() || !data.path("cells").isArray()) throw malformed();
            var counts=new HashMap<Long,Long>();
            var maxActors=new HashMap<Long,Integer>();
            var hours=new ArrayList<Hour>();
            var cells=new ArrayList<Correction>();
            var seen=new HashSet<List<Long>>();
            for (var row:data.path("cells")) {
                long hour=nonnegative(row,"hour"), count=nonnegative(row,"count");
                int x=Math.toIntExact(nonnegative(row,"x")),y=Math.toIntExact(nonnegative(row,"y"));
                int actors=Math.toIntExact(nonnegative(row,"actors"));
                if (x>=current.terrain().width() || y>=current.terrain().height() || actors==0 || actors>count
                        || !seen.add(List.of(hour,(long)x,(long)y))) throw malformed();
                counts.merge(hour,count,Math::addExact);
                maxActors.merge(hour,actors,Math::max);
                cells.add(new Correction(hour,x,y,count,actors));
            }
            for (var row:data.path("hours")) {
                long hour=nonnegative(row,"hour"),count=nonnegative(row,"count");
                int actors=Math.toIntExact(nonnegative(row,"actors"));
                if (!java.util.Objects.equals(counts.remove(hour),count) || actors<maxActors.get(hour) || actors>count)
                    throw malformed();
                hours.add(new Hour(hour,count,actors));
            }
            if (!counts.isEmpty()) throw malformed();
            cells.sort(Comparator.comparingLong(Correction::hour).reversed().thenComparingInt(Correction::x)
                    .thenComparingInt(Correction::y));
            hours.sort(Comparator.comparingLong(Hour::hour).reversed());
            reports.put(id,new Report(List.copyOf(cells),List.copyOf(hours)));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IOException(invalid.getMessage(),invalid);
        }
    }

    private static long nonnegative(JsonNode row,String field) {
        var value=row.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0) throw malformed();
        return value.longValue();
    }

    private static IllegalArgumentException malformed() { return new IllegalArgumentException("Ungültiger Korrekturbericht."); }

    private WorldProject project() throws IOException { return WorldProject.fromDefinitions(documents.definitions()); }

    private static WorldProject.Definition find(WorldProject source,UUID id) {
        return source.definitions().stream().filter(definition->definition.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Unbekannte Definition "+id));
    }

    private static WorldProject changed(WorldProject source,WorldProject.Definition definition,ObjectNode data) throws IOException {
        return WorldProject.fromDefinitions(source.definitions().stream().map(node->node.id().equals(definition.id())
                ?new WorldProject.Definition(node.kind(),node.id(),node.revision(),node.path(),data):node).toList());
    }

    private static Document read(WorldProject source,UUID id) { return read(source,id,null); }

    private static Document read(WorldProject source,UUID id,Terrain existing) {
        var level=find(source,id);
        if (level.kind()!=Kind.LEVELS) throw new IllegalArgumentException("Ein Level auswählen.");
        var graph=ContentGraph.check(source);
        var fields=graph.effective(id).values();
        var map=source.resolve(Kind.MAPS,fields.path("map").asText()).definition();
        return new Document(source,graph,level,map,fields,existing==null?AuthoredTerrain.read(source,graph,map).newTerrain():existing);
    }

    private static ObjectNode withArea(Document current,ObjectNode area) {
        var data=current.level().data();
        var entries=WorldProject.JSON.createArrayNode();
        String key=area.path("key").asText();
        boolean replaced=false;
        for (var entry:current.fields().path("areas")) {
            boolean same=key.equals(entry.path("key").asText());
            entries.add(same?area.deepCopy():entry.deepCopy());
            replaced|=same;
        }
        if (!replaced) entries.add(area.deepCopy());
        assignList(data,"areas",entries);
        return data;
    }

    private static void assignList(ObjectNode data,String field,ArrayNode entries) {
        data.set(field,entries);
        if (data.path("lists") instanceof ObjectNode operations) {
            operations.remove(field);
            if (operations.isEmpty()) data.remove("lists");
        }
    }

    private static JsonNode movePoint(JsonNode old,Point point) {
        var coordinate=WorldProject.JSON.createArrayNode().add(point.x()).add(point.y());
        if (old instanceof ObjectNode object) return object.deepCopy().set("position",coordinate);
        return coordinate;
    }

    private static Set<String> diagnostics(Document current) {
        var issues=new LinkedHashSet<String>();
        var starts=starts(current.project(),current.graph(),issues);
        var safety=safety(current,issues);
        points(current,safety,starts,new ArrayList<>(),issues);
        population(current,safety,arrivals(current,starts,issues),null,issues);
        passages(current,safety,new ArrayList<>(),new ArrayList<>(),issues);
        return issues;
    }

    private static List<ClassStart> starts(WorldProject source,ContentGraph graph,Set<String> problems) {
        var result=new ArrayList<ClassStart>();
        for (String race:List.of("Human","Orc")) {
            try {
                var definition=source.resolve(Kind.RACES,race).definition();
                var start=graph.effective(definition.id()).values().path("start");
                if (start.isMissingNode()) continue;
                var fallback=site(source,graph,start.path("default").asText());
                var overrides=new HashMap<String,Site>();
                for (var entry:start.path("byClass").properties()) {
                    try {
                        var type=source.resolve(Kind.CLASSES,entry.getKey()).definition();
                        var key=AuthoredPosition.vocation(type,graph.effective(type.id()).values());
                        if (overrides.putIfAbsent(key,site(source,graph,entry.getValue().asText()))!=null)
                            throw new IllegalArgumentException("Mehrere Startpunkte für dieselbe Klasse.");
                    } catch (IllegalArgumentException invalid) {
                        problems.add(definition.path()+" start.byClass."+entry.getKey()+": "+invalid.getMessage());
                    }
                }
                for (var vocation:Vocation.HUMAN) {
                    var assigned=overrides.getOrDefault(vocation.key(),fallback);
                    result.add(new ClassStart(new Start(race.toLowerCase(java.util.Locale.ROOT),vocation.key(),assigned.level(),assigned.position().point(),
                            assigned.position().facing()),assigned.pointName()));
                }
            } catch (IllegalArgumentException invalid) {
                problems.add("Start "+race+": "+invalid.getMessage());
            }
        }
        return result;
    }

    private static Site site(WorldProject source,ContentGraph graph,String reference) {
        var link=source.resolve(Kind.LEVELS,reference);
        var fields=graph.effective(link.definition().id()).values();
        if (link.fragment()==null) throw new IllegalArgumentException("Benannter Punkt oder Koordinaten fehlen: "+reference);
        return new Site(link.definition().id(),link.fragment(),
                AuthoredPosition.position(fields.path("points"),link.fragment()));
    }

    private static List<Passage> exits(JsonNode fields) {
        var exits=new ArrayList<Passage>();
        if (fields.has("exit")) exits.add(new Passage("exit",fields.get("exit")));
        var authored=fields.path("exits");
        for (int i=0;i<authored.size();i++) exits.add(new Passage("exits["+i+"]",authored.get(i)));
        return exits;
    }

    private static boolean leadsTo(WorldProject source,Passage exit,UUID level) {
        try {
            return source.resolve(Kind.LEVELS,exit.data().path("to").asText()).definition().id().equals(level);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static AuthoredSafety safety(Document level,Set<String> problems) {
        var transition=!exits(level.fields()).isEmpty() || level.project().definitions().stream()
                .filter(definition->definition.kind()==Kind.LEVELS)
                .flatMap(definition->exits(level.graph().effective(definition.id()).values()).stream())
                .anyMatch(exit->leadsTo(level.project(),exit,level.level().id()));
        return AuthoredSafety.read(level.level(),level.fields(),level.graph(),level.terrain(),transition,problems);
    }

    private static void points(Document current,AuthoredSafety safety,List<ClassStart> starts,List<Marker> markers,
                               Set<String> problems) {
        var points=current.fields().path("points");
        var id=current.level().id();
        String revive=current.fields().path("reviveAt").asText();
        if (safety.hasProtection() && revive.isBlank()) problems.add(current.path()+" reviveAt: Schutzzone benötigt einen Wiederbelebungspunkt.");
        if (!revive.isBlank()) {
            try {
                var point=AuthoredPosition.position(points,revive).point();
                if (!Navigation.supportsPlacement(current.terrain(),point,Game.PLAYER_RADIUS))
                    throw new IllegalArgumentException("Wiederbelebungspunkt außerhalb begehbarer Karte.");
                if (safety.hasProtection() && !safety.protectedAt(point))
                    throw new IllegalArgumentException("Wiederbelebungspunkt liegt außerhalb der Schutzzone.");
                markers.add(new Marker(Layer.REVIVAL,revive,point,"Wiederbelebung",id));
            } catch (IllegalArgumentException invalid) { problems.add(current.path()+" reviveAt: "+invalid.getMessage()); }
        }
        for (var start:starts) {
            var resolved=start.start();
            if (!resolved.level().equals(id)) continue;
            try {
                if (!"PUBLIC".equals(current.fields().path("visibility").asText()))
                    throw new IllegalArgumentException("Start benötigt einen öffentlichen Level.");
                if (!Navigation.supportsPlacement(current.terrain(),resolved.point(),Game.PLAYER_RADIUS))
                    throw new IllegalArgumentException("Startpunkt außerhalb begehbarer Karte.");
                if (safety.hasProtection() && !safety.protectedAt(resolved.point()))
                    throw new IllegalArgumentException("Startpunkt liegt außerhalb der Schutzzone.");
                safety.checkArrival(resolved.point(),start.pointName(),false);
            } catch (IllegalArgumentException invalid) {
                problems.add(current.path()+" Start "+resolved.race()+"/"+resolved.vocation()+": "+invalid.getMessage());
            }
            markers.add(new Marker(Layer.STARTS,start.pointName(),resolved.point(),resolved.race()+" / "+resolved.vocation(),id));
        }
    }

    private static Set<Point> arrivals(Document current,List<ClassStart> starts,Set<String> problems) {
        var result=new LinkedHashSet<Point>();
        var id=current.level().id();
        for (var start:starts) if (start.start().level().equals(id)) result.add(start.start().point());
        var points=current.fields().path("points");
        for (String name:List.of("Arrival",current.fields().path("reviveAt").asText())) {
            if (points.has(name)) {
                try { result.add(AuthoredPosition.named(points.get(name)).point()); }
                catch (IllegalArgumentException invalid) { problems.add(current.path()+" points."+name+": "+invalid.getMessage()); }
            }
        }
        for (var owner:current.project().definitions()) if (owner.kind()==Kind.LEVELS) {
            for (var exit:exits(current.graph().effective(owner.id()).values())) {
                if (leadsTo(current.project(),exit,id)) {
                    try { result.add(site(current.project(),current.graph(),exit.data().path("to").asText()).position().point()); }
                    catch (IllegalArgumentException invalid) { problems.add(owner.path()+" "+exit.key()+": "+invalid.getMessage()); }
                }
            }
        }
        return result;
    }

    private static PopulationPreview population(Document current,AuthoredSafety safety,Set<Point> arrivals,
                                                  List<Marker> services,Set<String> problems) {
        var occupied=new ArrayList<AuthoredHomes.Occupied>();
        for (var point:arrivals) occupied.add(new AuthoredHomes.Occupied(point,Game.PLAYER_RADIUS));
        services(current,safety,occupied,services,problems);
        var areas=new ArrayList<Area>();
        var homes=new ArrayList<Marker>();
        var groups=new ArrayList<Group>();
        for (var source:current.fields().path("areas")) {
            String key=source.path("key").asText();
            try {
                var npc=placement(current,key);
                var shape=AuthoredArea.read(source);
                if (!shape.on(current.terrain())) throw new IllegalArgumentException("Aufenthaltsbereich liegt außerhalb der Karte.");
                int count=source.path("count").asInt();
                if (count<=0) throw new IllegalArgumentException("Anzahl muss positiv sein.");
                var request=new AuthoredHomes.Request(shape,count,AuthoredArea.number(source.path("spacing")),
                        source.path("confined").asBoolean(),Game.PLAYER_RADIUS,npc.path("protected").asBoolean());
                groups.add(new Group(key,source,npc,request));
            } catch (IllegalArgumentException invalid) {
                problems.add(current.path()+" areas."+key+": "+invalid.getMessage());
                areas.add(invalidArea(source,invalid.getMessage()));
            }
        }
        groups.sort(Comparator.comparingDouble((Group group)->group.request().room()).thenComparing(Group::key));
        for (var group:groups) {
            var request=group.request();
            var placed=AuthoredHomes.place(request,current.terrain(),safety,occupied);
            String problem=null;
            if (placed.size()!=request.count()) {
                problem="Nur "+placed.size()+" von "+request.count()+" freien Plätzen mit dem geforderten Abstand gefunden.";
                problems.add(current.path()+" areas."+group.key()+": "+problem);
            }
            areas.add(new Area(group.key(),Layer.MOVEMENT,shape(group.fields()),points(group.fields()),placed,problem));
            if (problem!=null) continue;
            UUID npc=current.project().resolve(Kind.NPCS,group.fields().path("npc").asText()).definition().id();
            for (int i=0;i<placed.size();i++) {
                var home=placed.get(i);
                occupied.add(new AuthoredHomes.Occupied(home,request.footprint()));
                homes.add(new Marker(Layer.NPCS,group.key(),home,group.key()+" "+(i+1),npc));
                String positionKey=group.key()+" "+(i+1);
                range(areas,positionKey,Layer.MOVEMENT,home,request.confined()?0:group.npc().path("roam").asDouble());
                range(areas,positionKey,Layer.PURSUIT,home,group.npc().path("chase").asDouble());
                if (AuthoredSafety.aggression(group.npc()).equals("PROXIMITY"))
                    range(areas,positionKey,Layer.AGGRESSION,home,group.npc().path("radius").asDouble());
            }
        }
        return new PopulationPreview(areas,homes);
    }

    private static void services(Document current,AuthoredSafety safety,List<AuthoredHomes.Occupied> occupied,
                                 List<Marker> markers,Set<String> problems) {
        for (var service:current.fields().path("services")) {
            String key=service.path("key").asText();
            try {
                var npc=placement(current,key);
                var home=AuthoredArea.coordinate(service.path("position"));
                if (!AuthoredHomes.fits(home,Game.PLAYER_RADIUS,npc.path("protected").asBoolean(),current.terrain(),safety,occupied))
                    throw new IllegalArgumentException("Fester Platz ist blockiert, belegt oder unerlaubt.");
                occupied.add(new AuthoredHomes.Occupied(home,Game.PLAYER_RADIUS));
                    if (markers==null) continue;
                markers.add(new Marker(Layer.NPCS,key,home,key,
                        current.project().resolve(Kind.NPCS,service.path("npc").asText()).definition().id()));
                if (service.has("vendor")) markers.add(new Marker(Layer.MERCHANTS,key,home,key,
                        current.project().resolve(Kind.VENDORS,service.path("vendor").asText()).definition().id()));
                if (service.has("dialog")) markers.add(new Marker(Layer.QUESTS,key,home,key,
                        current.project().resolve(Kind.DIALOGS,service.path("dialog").asText()).definition().id()));
            } catch (IllegalArgumentException invalid) { problems.add(current.path()+" services."+key+": "+invalid.getMessage()); }
        }
    }

    private static JsonNode placement(Document current,String key) {
        return current.graph().placement(current.level().id(),key)
                .orElseThrow(()->new IllegalArgumentException("NPC-Platzierung ist unvollständig.")).values();
    }

    private static PathTiles pathTiles(Document current) {
        var map=current.graph().effective(current.map().id()).values();
        String route=map.path("path").path("terrain").asText("terrain:Path");
        UUID material;
        try { material=current.project().resolve(Kind.TERRAIN,route).definition().id(); }
        catch (IllegalArgumentException none) { return (x,y)->false; }
        if (map.path("chunks").isEmpty()) {
            String terrain=map.path("terrain").asText(map.path("path").path("terrain").asText());
            boolean all=sameTerrain(current.project(),terrain,material);
            return (x,y)->all && x>=0 && y>=0 && x<current.terrain().width() && y<current.terrain().height();
        }
        var pages=new HashMap<Long,UUID>();
        for (var entry:map.path("chunks")) {
            var definition=current.project().resolve(Kind.CHUNKS,entry.asText()).definition();
            var origin=current.graph().effective(definition.id()).values().path("origin");
            pages.put(pageKey(origin.path(0).asInt()/Terrain.EDGE,origin.path(1).asInt()/Terrain.EDGE),definition.id());
        }
        // Keep road masks only for the recent visible pages, including when a large view pans.
        var cache=new java.util.LinkedHashMap<UUID,java.util.BitSet>(32,.75f,true);
        var referenceKinds=new HashMap<String,Boolean>();
        return (x,y)->{
            if (x<0 || y<0 || x>=current.terrain().width() || y>=current.terrain().height()) return false;
            var id=pages.get(pageKey(x/Terrain.EDGE,y/Terrain.EDGE));
            if (id==null) return false;
            var roads=cache.get(id);
            if (roads==null) {
                var chunk=current.graph().effective(id).values();
                var cells=chunk.path("terrain");
                roads=new java.util.BitSet(Terrain.EDGE*Terrain.EDGE);
                for (int i=0;i<cells.size();i++) {
                    if (referenceKinds.computeIfAbsent(cells.path(i).asText(),ref->sameTerrain(current.project(),ref,material)))
                        roads.set(i);
                }
                if (cache.size()==64) cache.pollFirstEntry();
                cache.put(id,roads);
            }
            int width=Math.min(Terrain.EDGE,current.terrain().width()-x/Terrain.EDGE*Terrain.EDGE);
            return roads.get(y%Terrain.EDGE*width+x%Terrain.EDGE);
        };
    }

    private static long pageKey(int columns,int rows) { return ((long)columns<<32)|Integer.toUnsignedLong(rows); }

    private static boolean sameTerrain(WorldProject project,String reference,UUID id) {
        try { return project.resolve(Kind.TERRAIN,reference).definition().id().equals(id); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    private static void scenery(Document current,List<Marker> markers,List<Area> areas) {
        for (Obstacle object:current.terrain().obstacles()) {
            var point=new Point(object.x(),object.y());
            var preset=object.scenery();
            var layer=preset==Scenery.TIMBER_HOUSE || preset==Scenery.ORC_HUT || preset==Scenery.ORC_PALISADE
                    ?Layer.BUILDINGS:Layer.DECORATION;
            markers.add(new Marker(layer,object.kind(),point,object.kind(),current.map().id()));
            if (object.solid()) range(areas,object.kind(),Layer.COLLISION,point,object.radius());
        }
    }

    private static void passages(Document current,AuthoredSafety safety,List<Marker> markers,List<Area> areas,
                                 Set<String> problems) {
        for (var exit:exits(current.fields())) {
            try {
                var shape=AuthoredArea.rectangle(exit.data().path("rect"));
                var centre=shape.bounds().centre();
                if (!shape.on(current.terrain())) throw new IllegalArgumentException("Übergang liegt außerhalb der Karte.");
                safety.checkDeparture(shape);
                var target=site(current.project(),current.graph(),exit.data().path("to").asText());
                var targetDefinition=find(current.project(),target.level());
                var targetFields=current.graph().effective(target.level()).values();
                var reciprocal=exits(targetFields).stream()
                        .anyMatch(candidate->leadsTo(current.project(),candidate,current.level().id()));
                String back=reciprocal?null:"Rückweg aus "+targetDefinition.path()+" fehlt.";
                if (back!=null) problems.add(current.path()+" "+exit.key()+": "+back);
                markers.add(new Marker(Layer.PASSAGES,exit.key(),centre,"→ "+targetDefinition.path(),target.level()));
                areas.add(new Area(exit.key(),Layer.TRIGGERS,Shape.RECTANGLE,points(exit.data()),List.of(),back));
            } catch (IllegalArgumentException invalid) {
                problems.add(current.path()+" "+exit.key()+": "+invalid.getMessage());
                areas.add(new Area(exit.key(),Layer.TRIGGERS,Shape.RECTANGLE,points(exit.data()),List.of(),invalid.getMessage()));
            }
        }
    }

    private static void incoming(Document current,List<Marker> markers) {
        for (var owner:current.project().definitions()) if (owner.kind()==Kind.LEVELS) {
            for (var exit:exits(current.graph().effective(owner.id()).values())) {
                if (!leadsTo(current.project(),exit,current.level().id())) continue;
                try {
                    var target=site(current.project(),current.graph(),exit.data().path("to").asText());
                    markers.add(new Marker(Layer.PASSAGES,target.pointName(),target.position().point(),
                            "Ankunft aus "+owner.path(),current.level().id()));
                } catch (IllegalArgumentException invalid) {
                    // The passage and arrival checks report the failed source.
                }
            }
        }
    }

    private static void range(List<Area> areas,String key,Layer layer,Point centre,double radius) {
        if (radius>0) areas.add(area(key,layer,new AuthoredArea.Circle(centre,radius),List.of(),null));
    }

    private static Area area(String key,Layer layer,AuthoredArea shape,List<Point> homes,String problem) {
        return switch (shape) {
            case AuthoredArea.Circle circle -> new Area(key,layer,Shape.CIRCLE,List.of(circle.centre(),
                    new Point(circle.centre().x()+circle.radius(),circle.centre().y())),homes,problem);
            case AuthoredArea.Polygon polygon -> new Area(key,layer,Shape.POLYGON,polygon.vertices(),homes,problem);
        };
    }

    private static Area invalidArea(JsonNode area,String problem) {
        List<Point> outline;
        try { outline=points(area); }
        catch (IllegalArgumentException invalid) { outline=List.of(); }
        return new Area(area.path("key").asText(),Layer.MOVEMENT,shape(area),outline,List.of(),problem);
    }

    private static Shape shape(JsonNode area) {
        if (area.has("rect")) return Shape.RECTANGLE;
        if (area.has("polygon")) return Shape.POLYGON;
        return Shape.CIRCLE;
    }

    private static List<Point> points(JsonNode area) {
        return switch (shape(area)) {
            case CIRCLE -> {
                var centre=AuthoredArea.coordinate(area.path("center"));
                yield List.of(centre,new Point(centre.x()+AuthoredArea.number(area.path("radius")),centre.y()));
            }
            case RECTANGLE -> {
                var coordinates=area.path("rect");
                yield List.of(new Point(AuthoredArea.number(coordinates.path(0)),AuthoredArea.number(coordinates.path(1))),
                        new Point(AuthoredArea.number(coordinates.path(2)),AuthoredArea.number(coordinates.path(3))));
            }
            case POLYGON -> area.path("polygon").valueStream().map(AuthoredArea::coordinate).toList();
        };
    }
}
