package org.jadv.client;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.authoring.LevelDocuments.Layer;
import de.jadventure.world.content.authoring.LevelDocuments;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jadv.protocol.terrain.Point;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_WHEEL;
import static org.lwjgl.sdl.SDLEvents.SDL_PushEvent;

/** Native editing and persisted-layout checks for the original two village projects. */
public final class WorldEditorLevelCheck extends EditorNativeDriver {
    private static final String HUMAN="Levels/Humans/StartingVillage.json";
    private static final String ORC="Levels/Orcs/StartingVillage.json";
    private static final String HARES="HareGround";
    private static final Point HARE_CENTRE=new Point(50.5,54.5);
    private static final Point PAINT_CELL=new Point(122.5,110.5);
    private static final Path PAINTED_CHUNK=Path.of("Chunks/Humans/StartingVillage/3-3.json");
    private final Path project;
    private final UUID human;
    private final UUID orc;
    private final Path corrections;

    private WorldEditorLevelCheck(Path evidence,Path project) throws Exception {
        super(evidence,project);
        this.project=project;
        human=UUID.fromString(json(project.resolve(HUMAN)).path("id").asText());
        orc=UUID.fromString(json(project.resolve(ORC)).path("id").asText());
        corrections=evidence.resolve("corrections.json");
        Files.writeString(corrections,"""
                {"level":"%s","hours":[{"hour":0,"count":4,"actors":2},{"hour":1,"count":1,"actors":1}],
                 "cells":[{"hour":0,"x":51,"y":55,"count":2,"actors":2},
                          {"hour":0,"x":52,"y":55,"count":2,"actors":1},
                          {"hour":1,"x":51,"y":55,"count":1,"actors":1}]}
                """.formatted(human));
    }

    /** @param args disposable evidence directory and checked bundled world source */
    public static void main(String[] args) throws Exception {
        requirePrivateProfile();
        if (args.length!=2) throw new IllegalArgumentException("output and bundled world source");
        Path evidence=Files.createDirectories(Path.of(args[0]));
        Path folder=evidence.resolve("world");
        copyWorld(Path.of(args[1]),folder);
        var probe=new WorldEditorLevelCheck(evidence,folder);
        probe.modelBeforeEditing();
        probe.launch();
    }

    @Override void scenario() throws Exception {
        openHuman();
        layerControls();
        System.out.println("LEVEL_EDITOR_LAYERS visible-locks and layer toggles");
        shapes();
        System.out.println("LEVEL_EDITOR_SHAPES circle rectangle polygon and invalid preview");
        moveCook();
        paintOnlyOneChunk();
        System.out.println("LEVEL_EDITOR_EDITS one chunk and actual service");
        startsAndCorrections();
        missingReturnInEditor();
        System.out.println("LEVEL_EDITOR_NATIVE shapes=3 layer-visibility-and-locking start-cases=10 corrections-per-hour isolated-chunk missing-return");
    }

    private void modelBeforeEditing() throws Exception {
        var documents=WorldDocuments.open(project);
        var levels=new LevelDocuments(documents);
        var humanView=levels.view(human);
        var starts=humanView.starts();
        require(starts.size()==10,"two races and their five selectable classes: "+starts+" "+humanView.problems());
        var counts=starts.stream().collect(Collectors.groupingBy(start->start.race(),Collectors.counting()));
        require(counts.size()==2 && counts.values().stream().allMatch(count->count==5),"five resolved starts for each race");
        require(starts.stream().map(start->start.vocation()).distinct().count()==5,"five distinct class selectors");
        require(starts.stream().map(start->start.point()).collect(Collectors.toSet())
                .equals(Set.of(new Point(24.5,60.5),new Point(95.5,60.5))),"exact named race starts");
        require(starts.stream().map(start->start.level()).distinct().count()==2,"distinct starting levels");
        require(starts.stream().filter(start->start.level().equals(human)).allMatch(start->Double.valueOf(90).equals(start.facing()))
                && starts.stream().filter(start->start.level().equals(orc)).allMatch(start->Double.valueOf(270).equals(start.facing())),
                "authored start headings remain distinct");
        require(humanView.problems().isEmpty(),"verified sample complaints: "+humanView.problems());
        require(humanView.terrain().width()==128 && humanView.terrain().height()==128
                && !humanView.terrain().solid(24,60) && !humanView.terrain().obstacles().isEmpty(),"navigation and authored blockers");
        require(humanView.pathAt(120,62) && !humanView.pathAt(120,61),"authored road differs from adjacent meadow");
        var markerLayers=humanView.markers().stream().map(LevelDocuments.Marker::layer).collect(Collectors.toSet());
        require(markerLayers.containsAll(Set.of(Layer.NPCS,Layer.MERCHANTS,Layer.QUESTS,Layer.REVIVAL,Layer.STARTS,Layer.DECORATION)),
                "independent authored placements are projected: "+markerLayers);
        var areaLayers=humanView.areas().stream().map(LevelDocuments.Area::layer).collect(Collectors.toSet());
        require(areaLayers.containsAll(Set.of(Layer.TRIGGERS,Layer.MOVEMENT,Layer.PURSUIT,Layer.PROTECTION)),
                "independent shapes are projected: "+areaLayers);
        assertSpacing(levels.preview(human,levels.area(human,HARES)));
        var tiny=levels.area(human,HARES).put("radius",0.7);
        require(levels.preview(human,tiny).problem()!=null,"tiny habitat should diagnose its actual capacity");

        var eastbound=humanView.markers().stream().filter(marker->marker.layer()==Layer.PASSAGES && orc.equals(marker.definition()))
                .findFirst().orElseThrow();
        require(!levels.moveMarker(human,eastbound,new Point(123.5,62.5)) && !documents.dirty(),
                "the origin's outbound marker must not edit a foreign arrival point");
        var withoutReturn=documents.document(orc).orElseThrow().data();
        withoutReturn.remove("exit");
        require(documents.edit(orc,withoutReturn),"removed reverse road for diagnosis");
        var bad=levels.view(human).problems();
        require(bad.stream().anyMatch(problem->problem.toString().contains("Rückweg")),
                "the origin must identify the missing reverse road: "+bad);
        require(documents.undo() && !documents.dirty(),"the bad route was isolated to the local draft");
        levels.loadCorrections(corrections);
        var reviewed=levels.view(human);
        require(reviewed.corrections().size()==3 && reviewed.correctionHours().size()==2,"measured per-cell and per-hour totals");
        var firstHour=reviewed.correctionHours().stream().filter(hour->hour.hour()==0).findFirst().orElseThrow();
        require(firstHour.count()==4 && firstHour.actors()==2,"affected NPCs were deduplicated across metre cells");
        require(levels.view(orc).corrections().isEmpty(),"correction observations stayed with their level");
        System.out.println("LEVEL_EDITOR_MODEL zones=15 spacing=3 all-starts=10 missing-return=diagnosed count=4 unique-NPCs=2");
    }

    private void layerControls() throws Exception {
        for (String layer:List.of("collision","navigation","decoration","merchants","triggers","chase","protection","paths","starts","revive")) {
            layerControl("level-show:"+layer);
            click("level-show:"+layer);
            click("level-show:"+layer);
        }
        var before=Files.readAllBytes(project.resolve(HUMAN));
        selectArea();
        layerControl("level-lock:movement");
        click("level-lock:movement");
        click("level-show:movement");
        click("level-show:movement");
        click("level-tool:circle");
        mapDrag(HARE_CENTRE,new Point(60.5,54.5));
        await("visible locked layer refused a drag",()->rendered(app::levelStatus).contains("entsperrt"));
        if (control("level-apply")!=null) click("level-apply");
        click("save");
        require(Arrays.equals(before,Files.readAllBytes(project.resolve(HUMAN))),"locked layer changed a placed area");
        layerControl("level-lock:movement");
        click("level-lock:movement");
        layerControl("level-show:movement");
        click("level-show:movement");
        click("level-tool:circle");
        mapDrag(HARE_CENTRE,new Point(60.5,54.5));
        await("hidden unlocked layer refused a drag",()->rendered(app::levelStatus).contains("sichtbar"));
        require(Arrays.equals(before,Files.readAllBytes(project.resolve(HUMAN))),"hiding an unlocked layer edited its document");
        layerControl("level-show:movement");
        click("level-show:movement");
    }

    private void shapes() throws Exception {
        selectArea();
        click("level-tool:circle");
        mapDrag(HARE_CENTRE,new Point(60.5,54.5));
        applyAndSave("radius");
        selectArea();
        click("level-tool:rect");
        mapDrag(new Point(43.5,46.5),new Point(59.5,62.5));
        applyAndSave("rect");
        selectArea();
        click("level-tool:polygon");
        for (var point:List.of(new Point(43.5,46.5),new Point(59.5,46.5),new Point(59.5,62.5),new Point(43.5,62.5)))
            mapClick(point);
        click("level-finish");
        capture("polygon-preview");
        applyAndSave("polygon");
        var stable=Files.readAllBytes(project.resolve(HUMAN));
        selectArea();
        click("level-tool:circle");
        mapDrag(HARE_CENTRE,new Point(51.5,54.5));
        await("visible invalid geometry reason",()->rendered(app::levelStatus).contains("von 15 freien"));
        capture("invalid-area-preview");
        if (control("level-apply")!=null) click("level-apply");
        click("save");
        require(Arrays.equals(stable,Files.readAllBytes(project.resolve(HUMAN))),"invalid placement replaced checked level");
        if (control("level-cancel")!=null) click("level-cancel");
    }

    private void applyAndSave(String shape) throws Exception {
        click("level-apply");
        click("save");
        await("saved authored shape "+shape,()->newArea().has(shape) && (!shape.equals("radius") || newArea().path("radius").asDouble()>8.5));
        // Read through the package loader between app frames after the same thread finishes the save.
        var saved=rendered(()->new LevelDocuments(WorldDocuments.open(project)).preview(human,newArea()));
        assertSpacing(saved);
    }

    private void moveCook() throws Exception {
        click("level-tool:move");
        mapDrag(new Point(29.5,61.5),new Point(29.5,62.5));
        await("service placement draft",()->rendered(app::levelStatus).contains("vorgemerkt"));
        click("level-apply");
        click("save");
        await("relocated service saved",()->{
            var service=json(project.resolve(HUMAN)).path("services").valueStream()
                    .filter(entry->entry.path("key").asText().equals("Cook")).findFirst().orElseThrow();
            return Math.abs(service.path("position").get(1).asDouble()-62.5)<0.3;
        });
    }

    private void paintOnlyOneChunk() throws Exception {
        var before=chunks();
        click("level-tool:paint");
        click("level-material:terrain:Path");
        mapClick(PAINT_CELL);
        click("level-apply");
        click("save");
        await("persisted painted terrain",()->json(project.resolve(PAINTED_CHUNK)).path("terrain").get(474).asText().equals("terrain:Path"));
        var after=chunks();
        require(before.keySet().equals(after.keySet()),"unexpected chunk creation or deletion");
        var modified=before.keySet().stream().filter(path->!Arrays.equals(before.get(path),after.get(path))).collect(Collectors.toSet());
        require(modified.equals(Set.of(PAINTED_CHUNK)),"exactly one published chunk changed: "+modified);
        require(rendered(()->new LevelDocuments(WorldDocuments.open(project)).view(human).pathAt(122,110)),
                "path overlay followed the one saved cell");
        capture("level-isolated-chunk");
    }

    private void openHuman() throws Exception {
        replace("filter",HUMAN);
        click("node:"+human);
        settle();
        await("level map or source button",()->control("level-map")!=null || control("level-source")!=null);
        if (control("level-map")!=null) click("level-map");
        click("level-fit");
    }

    private void layerControl(String id) throws Exception {
        click("level-inspector:layers");
        var side=required("level-inspector:layers");
        for (int step=0;step<10 && control(id)==null;step++) {
            rendered(()->{
                try (var event=SDL_Event.calloc()) {
                    event.type(SDL_EVENT_MOUSE_WHEEL).wheel().windowID(app.windowId())
                            .mouse_x((float)side.getCenterX()).mouse_y((float)side.getCenterY()).y(-3);
                    require(SDL_PushEvent(event),"SDL layer scroll dispatch");
                }
                return null;
            });
        }
        required(id);
    }

    private void selectArea() throws Exception {
        click("level-inspector:areas");
        click("level-area:"+HARES);
    }

    private void startsAndCorrections() throws Exception {
        var rows=rendered(()->new LevelDocuments(WorldDocuments.open(project)).view(human).starts());
        for (var start:rows) {
            click("level-inspector:starts");
            click("level-start:"+start.race()+":"+start.vocation());
        }
        openHuman();
        click("level-inspector:corrections");
        replace("level-correction-file",corrections.toString());
        click("level-load-corrections");
        click("level-hour:0");
        settle();
        capture("level-corrections-by-hour");
        click("level-hour:1");
        settle();
        capture("level-corrections-second-hour");
        require(Files.mismatch(evidence.resolve("level-corrections-by-hour.png"),evidence.resolve("level-corrections-second-hour.png"))!=-1,
                "the two selected correction hours render different cells");
    }

    private void missingReturnInEditor() throws Exception {
        byte[] confirmed=Files.readAllBytes(project.resolve(ORC));
        replace("filter",ORC);
        click("node:"+orc);
        settle();
        if (control("level-source")!=null) click("level-source");
        var noReturn=json(project.resolve(ORC));
        noReturn.remove("exit");
        replace("document",noReturn.toPrettyString());
        openHuman();
        click("level-inspector:problems");
        click("level-problem:0");
        await("visible missing return diagnosis",()->rendered(app::levelStatus).contains("Rückweg"));
        capture("level-missing-return");
        click("undo");
        require(Arrays.equals(confirmed,Files.readAllBytes(project.resolve(ORC))),"missing-return fixture stayed local to the draft");
    }

    /** Allows the queued native input, layout and following framebuffer draw to complete. */
    private void settle() throws Exception {
        for (int frame=0;frame<3;frame++) {
            Thread.sleep(25);
            rendered(()->null);
        }
    }

    private void mapClick(Point point) throws Exception {
        var location=rendered(()->app.levelPoint(point));
        click(location.x,location.y);
    }

    private void mapDrag(Point from,Point to) throws Exception {
        var start=rendered(()->app.levelPoint(from));
        var target=rendered(()->app.levelPoint(to));
        drag(start.x,start.y,target.x,target.y);
    }

    private Map<Path,byte[]> chunks() throws Exception {
        var contents=new HashMap<Path,byte[]>();
        try (var files=Files.walk(project.resolve("Chunks"))) {
            for (var chunk:files.filter(Files::isRegularFile).toList()) contents.put(project.relativize(chunk),Files.readAllBytes(chunk));
        }
        return contents;
    }

    private ObjectNode newArea() throws Exception {
        return (ObjectNode)json(project.resolve(HUMAN)).path("areas").valueStream()
                .filter(area->HARES.equals(area.path("key").asText())).findFirst().orElseThrow();
    }

    private static void assertSpacing(LevelDocuments.Area area) {
        require(area.problem()==null && area.homes().size()==15,"placement preview: "+area.problem());
        var homes=area.homes();
        for (int first=0;first<homes.size();first++) for (int second=0;second<first;second++) {
            var a=homes.get(first);
            var b=homes.get(second);
            require(Math.hypot(a.x()-b.x(),a.y()-b.y())>=3-1e-8,"spawn positions were closer than three metres");
        }
    }
}
