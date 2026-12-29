package org.jadv.client.authoring.level;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.LevelDocuments.Area;
import de.jadventure.world.content.authoring.LevelDocuments.Layer;
import de.jadventure.world.content.authoring.LevelDocuments.Marker;
import de.jadventure.world.content.authoring.LevelDocuments.Shape;
import de.jadventure.world.content.authoring.LevelDocuments;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.awt.Color;
import java.awt.Graphics2D;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.ToolPaint;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.workspace.tools.Tools.Box;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Standalone graphical editing of one checked authored level inside the project workspace. */
public final class LevelEditorPanel {
    private static final Color BG=new Color(0x10232b);
    private static final Color PANEL=new Color(0x152e37);
    private static final Color ACTIVE=new Color(0x24525a);
    private static final Color LINE=new Color(0x527276);
    private static final Color ERROR=new Color(0xffa995);
    private static final int ROW=23;
    private static final String CANVAS="level-canvas";
    private static final String CORRECTION_FILE="level-correction-file";

    private enum Tool {
        SELECT("Wählen"), PAN("Schieben"), MOVE("Versetzen"), CIRCLE("Kreis"), RECT("Rechteck"),
        POLYGON("Polygon"), PAINT("Pinsel");
        final String label;
        Tool(String label) { this.label=label; }
    }

    private enum Inspector {
        LAYERS("Ebenen"), AREAS("Flächen"), STARTS("Starts"), CORRECTIONS("Korrekturen"), BRUSH("Gelände"), PROBLEMS("Befunde");
        final String label;
        Inspector(String label) { this.label=label; }
    }

    /** Project tab and exact position selected in the all-starts projection. */
    public record Jump(UUID level,Point point) {}

    private final WorldDocuments documents;
    private final LevelDocuments model;
    private final LevelViewport camera=new LevelViewport();
    private final LevelTerrainRaster raster=new LevelTerrainRaster();
    private final LevelMapMarks marks=new LevelMapMarks();
    private final EnumSet<Layer> visible=EnumSet.complementOf(EnumSet.of(Layer.COLLISION,Layer.NAVIGATION,
            Layer.AGGRESSION,Layer.PURSUIT,Layer.CORRECTIONS));
    private final EnumSet<Layer> locked=EnumSet.noneOf(Layer.class);
    private final List<Point> polygon=new ArrayList<>();
    private final EntryField correctionSource=new EntryField(false,4_096);
    private UUID level;
    private LevelDocuments.View view;
    private List<LevelDocuments.Start> starts=List.of();
    private List<String> authoredAreas=List.of();
    private List<String> brushes=List.of();
    private String brush;
    private Marker marker;
    private Point markerTarget;
    private Point paint;
    private String areaKey;
    private ObjectNode areaSettings;
    private Area staged;
    private ObjectNode proposal;
    private Point anchor,pointer,pendingCentre,playPoint;
    private boolean canvasHeld,fieldFocused,shown,stale;
    private long window;
    private int mouseX,mouseY,scroll;
    private long hour=-1;
    private String status="";
    private Tool tool=Tool.SELECT;
    private Inspector inspector=Inspector.LAYERS;
    private Box canvas,sidebar,fileBox;
    private Jump jump;

    /** @param documents same editable project used by the source tabs and undo history */
    public LevelEditorPanel(WorldDocuments documents) {
        this.documents=documents;
        model=new LevelDocuments(documents);
    }

    /** @param id level chosen in the document tree */
    public void open(UUID id) {
        shown=true;
        if (!id.equals(level)) {
            level=id;
            playPoint=null;
            areaKey=null;
            clearSketch();
            inspector=Inspector.LAYERS;
            scroll=0;
            view=null;
        }
        refresh();
    }

    /** @param id focused project document @return whether its map tab is active */
    public boolean shown(UUID id) { return shown && level!=null && level.equals(id); }

    /** Hide the map while keeping its camera for a later return. */
    public void source() {
        blur();
        shown=false;
    }

    /** Reload the checked projection after a shared project history or disk change. */
    void refresh() {
        stale=false;
        try {
            var next=model.view(level);
            boolean first=view==null;
            view=next;
            starts=view.starts();
            authoredAreas=model.areaKeys(level);
            raster.use(view.terrain(),view::pathAt);
            if (first) camera.fit();
            brushes=documents.definitions().stream().filter(d->d.kind()==WorldProject.Kind.TERRAIN)
                    .map(d->"terrain:"+d.path().substring("Terrain/".length(),d.path().length()-5)).sorted().toList();
            if (brush==null || !brushes.contains(brush)) brush=brushes.isEmpty()?null:brushes.getFirst();
            if (areaKey==null || !authoredAreas.contains(areaKey)) areaKey=authoredAreas.isEmpty()?null:authoredAreas.getFirst();
            loadAreaSettings();
            if (view.correctionHours().stream().noneMatch(entry->entry.hour()==hour))
                hour=view.correctionHours().isEmpty()?-1:view.correctionHours().getLast().hour();
            if (!view.problems().isEmpty()) status=view.problems().getFirst();
        } catch (IOException | IllegalArgumentException failure) {
            view=null;
            starts=List.of();
            authoredAreas=List.of();
            failure(failure);
        }
    }

    /** A project edit can affect this map through another definition. */
    public void invalidate() { stale=true; }

    /** Rebuild a previously hidden map only after the project has changed. */
    public void refreshIfNeeded() { if (stale) refresh(); }

    /** @return an explicit start navigation request once, or null */
    public Jump takeJump() {
        Jump result=jump;
        jump=null;
        return result;
    }

    /** @param position focus a known start when the next map frame is painted */
    public void centre(Point position) { pendingCentre=position;playPoint=position; }

    public Point playPoint() {
        if (playPoint!=null) return playPoint;
        return starts.stream().filter(start->start.level().equals(level)).map(LevelDocuments.Start::point).findFirst().orElse(null);
    }

    /** @param position authoring point @return logical screen position when its level can be drawn */
    public java.awt.Point screen(Point position) { return view==null || canvas==null?null:camera.screen(position); }

    /** @return current notice for diagnostics and the project footer */
    public String status() { return status; }

    /** @param id action from the painted controls @param x screen column @param y screen row @param handle SDL text window */
    public void press(String id,int x,int y,long handle) {
        window=handle;
        if (CORRECTION_FILE.equals(id) && fileBox!=null) {
            if (!fieldFocused) correctionSource.focus(window,true);
            fieldFocused=true;
            correctionSource.press(x-fileBox.x());
            return;
        }
        blur();
        if (!CANVAS.equals(id) || view==null) return;
        canvasHeld=true;
        mouseX=x;
        mouseY=y;
        pointer=camera.world(x,y);
        switch (tool) {
            case CIRCLE,RECT -> {
                if (mayShape()) anchor=pointer;
            }
            case MOVE -> {
                marker=nearest(x,y);
                markerTarget=null;
                if (marker!=null && locked.contains(marker.layer())) {
                    status=label(marker.layer())+" ist gesperrt.";
                    marker=null;
                }
            }
            default -> { }
        }
    }

    /** @param x screen column @param y screen row */
    public void motion(int x,int y) {
        if (view==null || canvas==null) return;
        if (canvasHeld && tool==Tool.PAN) camera.pan(x-mouseX,y-mouseY);
        pointer=canvas.contains(x,y)?camera.world(x,y):null;
        if (canvasHeld && tool==Tool.MOVE && marker!=null && pointer!=null) markerTarget=pointer;
        mouseX=x;
        mouseY=y;
    }

    /** @param id pressed action @param over test against the same painted action @param x screen column @param y screen row
     * @return whether the underlying document changed and needs refreshing in text tabs */
    public boolean release(String id,boolean over,int x,int y) {
        if (!CANVAS.equals(id)) return over && activate(id);
        canvasHeld=false;
        if (view==null || !over) {
            anchor=null;
            return false;
        }
        var location=camera.world(x,y);
        switch (tool) {
            case CIRCLE,RECT -> {
                if (anchor!=null && distance(anchor,location)>.1)
                    preview(tool==Tool.CIRCLE?Shape.CIRCLE:Shape.RECTANGLE,List.of(anchor,location));
                anchor=null;
            }
            case POLYGON -> {
                if (mayShape() && (polygon.isEmpty() || distance(polygon.getLast(),location)>.1)) {
                    polygon.add(location);
                    status="Polygon · "+polygon.size()+" Punkte";
                }
            }
            case PAINT -> {
                if (!editable(Layer.TERRAIN)) status="Gelände muss sichtbar und entsperrt sein.";
                else if (brush==null) status="Ein Gelände für den Pinsel wählen.";
                else if (inTerrain(location)) {
                    clearSketch();
                    paint=new Point(Math.floor(location.x()),Math.floor(location.y()));
                    status="Geländefeld vorgemerkt · "+coordinates(paint);
                }
            }
            case MOVE -> {
                if (marker!=null && distance(marker.point(),location)>.1) {
                    markerTarget=location;
                    status=marker.label()+" · neue Position vorgemerkt.";
                } else markerTarget=null;
            }
            case SELECT -> select(x,y,location);
            default -> { }
        }
        return false;
    }

    /** @param x wheel column @param y wheel row @param delta native wheel amount */
    public void wheel(int x,int y,int delta) {
        if (canvas!=null && canvas.contains(x,y)) camera.zoom(x,y,delta);
        else if (sidebar!=null && sidebar.contains(x,y)) scroll=Math.max(0,scroll-delta*3);
    }

    /** @return whether input is intended for the panel's path field */
    public boolean editing() { return fieldFocused; }

    /** @param text SDL input @param commit true after the input method commits */
    public void text(String text,boolean commit) {
        if (!fieldFocused) return;
        if (commit) correctionSource.text(text);
        else correctionSource.editing(text);
    }

    /** @param key SDL key code @param modifiers keyboard modifiers @param repeat keyboard repeat */
    public void key(int key,int modifiers,boolean repeat) {
        if (fieldFocused) {
            if (!repeat && (key==SDLK_RETURN || key==SDLK_KP_ENTER) && !correctionSource.composing()) loadCorrections();
            else correctionSource.key(key,modifiers);
        } else if (!repeat && (key==SDLK_RETURN || key==SDLK_KP_ENTER) && tool==Tool.POLYGON) finishPolygon();
        else if (key==SDLK_ESCAPE) cancel();
    }

    /** Clear native text focus on cancellation and window focus loss. */
    public void blur() {
        if (fieldFocused) correctionSource.focus(window,false);
        fieldFocused=false;
        canvasHeld=false;
        anchor=null;
    }

    private boolean activate(String id) {
        if (id.startsWith("level-tool:")) {
            tool=Tool.valueOf(id.substring(11).toUpperCase(Locale.ROOT));
            clearSketch();
            if (tool==Tool.PAINT) inspect(Inspector.BRUSH);
            if (tool==Tool.CIRCLE || tool==Tool.RECT || tool==Tool.POLYGON) inspect(Inspector.AREAS);
            status=tool.label;
        } else if (id.startsWith("level-inspector:")) inspect(Inspector.valueOf(id.substring(16).toUpperCase(Locale.ROOT)));
        else if (id.startsWith("level-show:")) changeLayer(visible,layer(id.substring(11)));
        else if (id.startsWith("level-lock:")) changeLayer(locked,layer(id.substring(11)));
        else if (id.startsWith("level-area:")) selectArea(id.substring(11));
        else if (id.startsWith("level-start:")) selectStart(id.substring(12));
        else if (id.startsWith("level-material:")) brush=id.substring(15);
        else if (id.startsWith("level-hour:")) hour=Long.parseLong(id.substring(11));
        else if (id.startsWith("level-problem:")) status=view.problems().get(Integer.parseInt(id.substring(14)));
        else switch (id) {
            case "level-finish" -> finishPolygon();
            case "level-cancel" -> cancel();
            case "level-apply" -> { return apply(); }
            case "level-fit" -> camera.fit();
            case "level-load-corrections" -> loadCorrections();
            case "level-brush" -> inspect(Inspector.BRUSH);
            case "level-count-less" -> tune(config->config.put("count",Math.max(1,config.path("count").asInt()-1)));
            case "level-count-more" -> tune(config->config.put("count",config.path("count").asInt()+1));
            case "level-spacing-less" -> tune(config->config.put("spacing",Math.max(0,config.path("spacing").asDouble()-.5)));
            case "level-spacing-more" -> tune(config->config.put("spacing",config.path("spacing").asDouble()+.5));
            case "level-confined" -> tune(config->config.put("confined",!config.path("confined").asBoolean()));
            default -> { }
        }
        return false;
    }

    private void inspect(Inspector choice) { inspector=choice;scroll=0; }

    private void changeLayer(Set<Layer> set,Layer layer) {
        if (!set.add(layer)) set.remove(layer);
        if (!editable(layer) && (layer==Layer.TERRAIN && paint!=null || marker!=null && marker.layer()==layer
                    || staged!=null && staged.layer()==layer || layer==Layer.MOVEMENT && !polygon.isEmpty())) {
            clearSketch();
            status=label(layer)+(visible.contains(layer)?" ist gesperrt.":" ist ausgeblendet.");
        }
    }

    private void selectArea(String key) {
        areaKey=key;
        clearSketch();
        status="Fläche gewählt · "+key;
        loadAreaSettings();
    }

    private void loadAreaSettings() {
        try { areaSettings=areaKey==null?null:model.area(level,areaKey); }
        catch (IOException | IllegalArgumentException invalid) {
            areaSettings=null;
            failure(invalid);
        }
    }

    private void selectStart(String key) {
        starts.stream().filter(start->startKey(start).equals(key)).findFirst().ifPresent(start->{
            if (level.equals(start.level())) centre(start.point());
            else jump=new Jump(start.level(),start.point());
            status=start.race()+" / "+start.vocation()+" · "+coordinates(start.point());
        });
    }

    private void select(int x,int y,Point location) {
        playPoint=location;
        var found=nearest(x,y);
        if (found!=null) status=found.label()+" · "+coordinates(found.point());
        else status=coordinates(location);
    }

    private Marker nearest(int x,int y) {
        Marker selected=null;
        double best=13;
        for (var entry:view.markers()) if (visible.contains(entry.layer())) {
            var position=camera.screen(entry.point());
            double distance=Math.hypot(position.x-x,position.y-y);
            if (distance<best) {
                best=distance;
                selected=entry;
            }
        }
        return selected;
    }

    private boolean mayShape() {
        if (areaKey==null) status="Eine authored Gegnerfläche wählen.";
        else if (areaSettings==null) status="Flächendaten fehlen.";
        else if (!editable(areaLayer())) status=label(areaLayer())+" muss sichtbar und entsperrt sein.";
        else return true;
        return false;
    }

    private Layer areaLayer() {
        if (view!=null && areaKey!=null) for (var entry:view.areas())
            if (entry.key().equals(areaKey) && (entry.layer()==Layer.MOVEMENT || entry.layer()==Layer.NPCS)) return entry.layer();
        return Layer.MOVEMENT;
    }

    private void finishPolygon() {
        if (tool!=Tool.POLYGON || polygon.size()<3) {
            status="Ein Polygon benötigt mindestens drei Punkte.";
            return;
        }
        preview(Shape.POLYGON,List.copyOf(polygon));
        polygon.clear();
    }

    private void preview(Shape shape,List<Point> points) {
        if (!mayShape()) return;
        var next=proposal==null?areaSettings.deepCopy():proposal.deepCopy();
        next.remove(List.of("center","radius","rect","polygon"));
        var first=points.getFirst();
        var second=points.get(1);
        switch (shape) {
            case CIRCLE -> {
                next.putArray("center").add(first.x()).add(first.y());
                next.put("radius",distance(first,second));
            }
            case RECTANGLE -> next.putArray("rect").add(Math.min(first.x(),second.x())).add(Math.min(first.y(),second.y()))
                    .add(Math.max(first.x(),second.x())).add(Math.max(first.y(),second.y()));
            case POLYGON -> {
                var vertices=next.putArray("polygon");
                for (var point:points) vertices.addArray().add(point.x()).add(point.y());
            }
        }
        stage(next,shape,points);
    }

    private void tune(java.util.function.Consumer<ObjectNode> change) {
        if (!mayShape()) return;
        var source=staged==null?view.areas().stream().filter(a->a.layer()==areaLayer() && a.key().equals(areaKey)).findFirst().orElse(null):staged;
        if (source==null) return;
        var next=proposal==null?areaSettings.deepCopy():proposal.deepCopy();
        change.accept(next);
        stage(next,source.shape(),source.points());
    }

    private void stage(ObjectNode next,Shape shape,List<Point> points) {
        proposal=null;
        try {
            var checked=model.preview(level,next);
            staged=checked;
            if (problem(checked).isBlank()) {
                proposal=next;
                status=checked.homes().size()+" Plätze · Mindestabstand "+next.path("spacing").asDouble()+" m";
            } else status=problem(checked);
        } catch (IOException | IllegalArgumentException failure) {
            var error=Objects.toString(failure.getMessage(),"Fläche prüfen.");
            staged=new Area(areaKey,areaLayer(),shape,points,List.of(),error);
            status=error;
        }
    }

    private boolean apply() {
        if (view==null) return false;
        try {
            boolean changed=false;
            if (proposal!=null && staged!=null && editable(staged.layer())) changed=model.setArea(level,proposal);
            else if (paint!=null && brush!=null && editable(Layer.TERRAIN)) changed=model.paint(level,(int)paint.x(),(int)paint.y(),brush);
            else if (marker!=null && markerTarget!=null && editable(marker.layer())) changed=model.moveMarker(level,marker,markerTarget);
            else {
                if (staged==null || problem(staged).isBlank()) status="Eine gültige Änderung vormerken.";
                return false;
            }
            clearSketch();
            status=changed?"Levelentwurf geändert.":"Position oder Material unverändert oder an dieser Stelle unzulässig.";
            return changed;
        } catch (IOException | IllegalArgumentException failure) {
            failure(failure);
            return false;
        }
    }

    private void loadCorrections() {
        try {
            String file=correctionSource.value();
            if (file.isBlank()) throw new IOException("Eine lokale Korrekturdatei auswählen.");
            model.loadCorrections(Path.of(file));
            visible.add(Layer.CORRECTIONS);
            refresh();
            status="Korrekturstunden geladen.";
        } catch (IOException | IllegalArgumentException failure) {
            failure(failure);
        }
    }

    private void cancel() {
        clearSketch();
        status="Vorschau verworfen.";
    }

    private void clearSketch() {
        polygon.clear();
        anchor=null;
        canvasHeld=false;
        staged=null;
        proposal=null;
        paint=null;
        marker=null;
        markerTarget=null;
    }

    private void failure(Exception error) { status=Objects.toString(error.getMessage(),"Levelentwurf prüfen."); }
    private boolean editable(Layer layer) { return visible.contains(layer) && !locked.contains(layer); }
    private boolean inTerrain(Point point) {
        return point.x()>=0 && point.x()<view.terrain().width() && point.y()>=0 && point.y()<view.terrain().height();
    }

    /** @param g drawing context @param box available document area @param controls the exact editor hit map */
    public void draw(Graphics2D g,Box box,Map<String,Box> controls) {
        fill(g,box,BG);
        int columns=Math.clamp(box.width()/76,3,Tool.values().length);
        int cell=Math.max(1,box.width()/columns);
        for (int i=0;i<Tool.values().length;i++) {
            var choice=Tool.values()[i];
            button(g,controls,"level-tool:"+choice.name().toLowerCase(Locale.ROOT),choice.label,
                    new Box(box.x()+i%columns*cell,box.y()+i/columns*27,cell-2,25),choice==tool);
        }
        int toolHeight=Math.ceilDiv(Tool.values().length,columns)*27;
        int actionsY=box.y()+toolHeight;
        int actionWidth=Math.max(1,box.width()/5);
        button(g,controls,"level-fit","Gesamtansicht",new Box(box.x(),actionsY,actionWidth-2,26),false);
        button(g,controls,"level-finish","Polygon schließen",new Box(box.x()+actionWidth,actionsY,actionWidth-2,26),false);
        button(g,controls,"level-cancel","Verwerfen",new Box(box.x()+2*actionWidth,actionsY,actionWidth-2,26),false);
        button(g,controls,"level-apply","Übernehmen",new Box(box.x()+3*actionWidth,actionsY,actionWidth-2,26),
                proposal!=null || paint!=null || markerTarget!=null);
        button(g,controls,"level-play","Hier spielen",new Box(box.x()+4*actionWidth,actionsY,actionWidth-2,26),false);
        int y=actionsY+30,height=Math.max(1,box.y()+box.height()-y-27);
        int side=Math.clamp(box.width()/3,74,225);
        canvas=new Box(box.x(),y,Math.max(1,box.width()-side-5),height);
        sidebar=new Box(canvas.x()+canvas.width()+5,y,side,height);
        controls.put(CANVAS,canvas);
        board(g);
        sidebar(g,controls);
        String notice=status;
        if (pointer!=null) notice+=(notice.isBlank()?"":" · ")+coordinates(pointer);
        clipped(g,notice,new Box(box.x()+3,y+height+2,box.width()-6,25),staged!=null && !problem(staged).isBlank()?ERROR:ToolPaint.LIGHT,12);
    }

    private void board(Graphics2D destination) {
        fill(destination,canvas,new Color(TerrainTile.DARK));
        if (view==null) return;
        camera.frame(canvas,view.terrain().width(),view.terrain().height());
        if (pendingCentre!=null) {
            camera.centre(pendingCentre);
            pendingCentre=null;
        }
        var g=(Graphics2D)destination.create();
        try {
            g.clipRect(canvas.x(),canvas.y(),canvas.width(),canvas.height());
            raster.draw(g,camera,visible.contains(Layer.TERRAIN),visible.contains(Layer.COLLISION),
                    visible.contains(Layer.NAVIGATION),visible.contains(Layer.PATHS));
            marks.areas(g,camera,view.areas(),visible,areaKey,staged);
            if (visible.contains(Layer.CORRECTIONS)) marks.heat(g,camera,view.corrections(),hour);
            marks.markers(g,camera,view.markers(),visible,marker,markerTarget);
            if (visible.contains(Layer.STARTS)) marks.starts(g,camera,level,starts);
            if (anchor!=null && pointer!=null) marks.outline(g,camera,tool==Tool.CIRCLE?Shape.CIRCLE:Shape.RECTANGLE,List.of(anchor,pointer));
            if (!polygon.isEmpty()) {
                var trace=new ArrayList<>(polygon);
                if (pointer!=null) trace.add(pointer);
                marks.outline(g,camera,Shape.POLYGON,trace);
            }
            if (paint!=null) marks.cell(g,camera,paint,paint);
        } finally {
            g.dispose();
        }
    }

    private void sidebar(Graphics2D g,Map<String,Box> controls) {
        fill(g,sidebar,PANEL);
        int half=Math.max(1,sidebar.width()/2);
        int y=sidebar.y();
        for (int i=0;i<Inspector.values().length;i++) {
            var choice=Inspector.values()[i];
            button(g,controls,"level-inspector:"+choice.name().toLowerCase(Locale.ROOT),choice.label,
                    new Box(sidebar.x()+i%2*half,y+i/2*22,half-2,20),choice==inspector);
        }
        y+=70;
        if (view==null) return;
        switch (inspector) {
            case LAYERS -> layers(g,controls,y);
            case AREAS -> areaList(g,controls,y);
            case STARTS -> starts(g,controls,y);
            case CORRECTIONS -> corrections(g,controls,y);
            case BRUSH -> brushes(g,controls,y);
            case PROBLEMS -> problems(g,controls,y);
        }
    }

    private void layers(Graphics2D g,Map<String,Box> controls,int y) {
        caption(g,"Ebenen · Sicht / Sperre",y);
        y+=20;
        int height=sidebar.y()+sidebar.height()-y;
        int line=Math.max(17,Math.min(ROW,height/Layer.values().length));
        int count=Math.max(0,height/line);
        int start=Math.min(scroll,Math.max(0,Layer.values().length-count));
        int left=Math.max(1,sidebar.width()-46);
        for (int i=start;i<Math.min(Layer.values().length,start+count);i++) {
            var layer=Layer.values()[i];
            int top=y+(i-start)*line;
            clipped(g,label(layer),new Box(sidebar.x(),top,left,line),ToolPaint.CREAM,12);
            button(g,controls,"level-show:"+key(layer),visible.contains(layer)?"●":"○",
                    new Box(sidebar.x()+left,top,21,line-2),visible.contains(layer));
            button(g,controls,"level-lock:"+key(layer),locked.contains(layer)?"S":"–",
                    new Box(sidebar.x()+left+23,top,21,line-2),locked.contains(layer));
        }
    }

    private void areaList(Graphics2D g,Map<String,Box> controls,int y) {
        if (areaKey==null) {
            caption(g,"Keine Gegnerfläche",y);
            return;
        }
        var keys=authoredAreas;
        int count=Math.max(0,(sidebar.y()+sidebar.height()-y-117)/ROW);
        int start=Math.min(scroll,Math.max(0,keys.size()-count));
        for (int i=start;i<Math.min(keys.size(),start+count);i++) {
            var name=keys.get(i);
            button(g,controls,"level-area:"+name,name,new Box(sidebar.x()+3,y,sidebar.width()-6,ROW-2),name.equals(areaKey));
            y+=ROW;
        }
        var definition=proposal!=null?proposal:areaSettings;
        if (definition!=null) {
            caption(g,definition.path("npc").asText(),y);
            areaStepper(g,controls,"count",definition.path("count").asInt()+" Tiere",y+19);
            areaStepper(g,controls,"spacing","Abstand "+definition.path("spacing").asDouble()+" m",y+42);
            button(g,controls,"level-confined",definition.path("confined").asBoolean()?"An Bereich gebunden":"Freier Auslauf",
                    new Box(sidebar.x()+3,y+65,sidebar.width()-6,21),definition.path("confined").asBoolean());
            String levels=definition.path("levels").toString();
            if (!levels.isBlank()) caption(g,"Stufen "+levels,y+87);
            var respawn=definition.path("respawn");
            if (respawn.has("seconds")) caption(g,"Wiederkehr "+respawn.path("seconds").asText()+" / "+respawn.path("minSeconds").asText("–")+" s",y+104);
        } else caption(g,"Flächendaten fehlen.",y);
    }

    private void areaStepper(Graphics2D g,Map<String,Box> controls,String id,String name,int y) {
        int right=sidebar.x()+sidebar.width();
        clipped(g,name,new Box(sidebar.x()+2,y,sidebar.width()-48,21),ToolPaint.CREAM,12);
        button(g,controls,"level-"+id+"-less","−",new Box(right-46,y,21,21),false);
        button(g,controls,"level-"+id+"-more","+",new Box(right-23,y,21,21),false);
    }

    private void starts(Graphics2D g,Map<String,Box> controls,int y) {
        caption(g,starts.size()+" aufgelöste Projektstarts",y);
        y+=20;
        int count=Math.max(0,(sidebar.y()+sidebar.height()-y)/ROW);
        int start=Math.min(scroll,Math.max(0,starts.size()-count));
        for (int i=start;i<Math.min(starts.size(),start+count);i++) {
            var entry=starts.get(i);
            button(g,controls,"level-start:"+startKey(entry),entry.race()+" · "+entry.vocation(),
                    new Box(sidebar.x()+3,y,sidebar.width()-6,ROW-2),level.equals(entry.level()));
            y+=ROW;
        }
    }

    private void corrections(Graphics2D g,Map<String,Box> controls,int y) {
        caption(g,"Lokaler Korrekturbericht",y);
        fileBox=new Box(sidebar.x()+3,y+20,sidebar.width()-6,30);
        controls.put(CORRECTION_FILE,fileBox);
        correctionSource.draw(g,fileBox.x(),fileBox.y(),fileBox.width(),fileBox.height());
        button(g,controls,"level-load-corrections","Bericht laden",new Box(sidebar.x()+3,y+55,sidebar.width()-6,24),false);
        caption(g,"Stunde · Korrekturen / NPCs",y+90);
        y+=110;
        int count=Math.max(0,(sidebar.y()+sidebar.height()-y)/ROW);
        var hours=view.correctionHours();
        int start=Math.min(scroll,Math.max(0,hours.size()-count));
        for (int i=start;i<Math.min(hours.size(),start+count);i++) {
            var entry=hours.get(i);
            button(g,controls,"level-hour:"+entry.hour(),"Std. "+entry.hour()+" · "+entry.count()+" / "+entry.actors()+" NPC",
                    new Box(sidebar.x()+3,y,sidebar.width()-6,ROW-2),hour==entry.hour());
            y+=ROW;
        }
    }

    private void brushes(Graphics2D g,Map<String,Box> controls,int y) {
        button(g,controls,"level-brush","Gelände · Pinsel",new Box(sidebar.x()+3,y,sidebar.width()-6,24),tool==Tool.PAINT);
        y+=28;
        int count=Math.max(0,(sidebar.y()+sidebar.height()-y)/ROW);
        int start=Math.min(scroll,Math.max(0,brushes.size()-count));
        for (int i=start;i<Math.min(brushes.size(),start+count);i++) {
            var reference=brushes.get(i);
            button(g,controls,"level-material:"+reference,reference.substring("terrain:".length()),
                    new Box(sidebar.x()+3,y,sidebar.width()-6,ROW-2),reference.equals(brush));
            y+=ROW;
        }
    }

    private void problems(Graphics2D g,Map<String,Box> controls,int y) {
        var problems=view.problems();
        caption(g,problems.isEmpty()?"Keine Befunde":problems.size()+" Befunde",y);
        y+=20;
        int count=Math.max(0,(sidebar.y()+sidebar.height()-y)/ROW);
        int start=Math.min(scroll,Math.max(0,problems.size()-count));
        for (int i=start;i<Math.min(problems.size(),start+count);i++) {
            button(g,controls,"level-problem:"+i,problems.get(i),new Box(sidebar.x()+3,y,sidebar.width()-6,ROW-2),false);
            y+=ROW;
        }
    }

    private void caption(Graphics2D g,String text,int y) {
        clipped(g,text,new Box(sidebar.x()+2,y,sidebar.width()-4,17),ToolPaint.LIGHT,12);
    }

    private static String startKey(LevelDocuments.Start start) { return start.race()+":"+start.vocation(); }
    private static String problem(Area area) { return Objects.toString(area.problem(),""); }
    private static double distance(Point from,Point to) { return Math.hypot(to.x()-from.x(),to.y()-from.y()); }
    private static String coordinates(Point point) {
        return String.format(Locale.ROOT,"%.1f / %.1f m",point.x(),point.y());
    }

    private static String key(Layer layer) {
        return switch (layer) {
            case PURSUIT -> "chase";
            case REVIVAL -> "revive";
            case PASSAGES -> "exits";
            default -> layer.name().toLowerCase(Locale.ROOT);
        };
    }

    private static Layer layer(String key) {
        return Arrays.stream(Layer.values()).filter(layer->key(layer).equals(key)).findFirst().orElseThrow();
    }

    private static String label(Layer layer) {
        return switch (layer) {
            case TERRAIN -> "Gelände";
            case BUILDINGS -> "Gebäude";
            case DECORATION -> "Dekoration";
            case COLLISION -> "Kollision";
            case NAVIGATION -> "Navigation";
            case NPCS -> "NPCs und Dienste";
            case MOVEMENT -> "Bewegungsbereiche";
            case AGGRESSION -> "Aggression";
            case PURSUIT -> "Verfolgung";
            case MERCHANTS -> "Händler";
            case QUESTS -> "Quests";
            case STARTS -> "Starts";
            case REVIVAL -> "Wiederbelebung";
            case PASSAGES -> "Übergänge";
            case TRIGGERS -> "Trigger";
            case PATHS -> "Wege";
            case PROTECTION -> "Schutz";
            case CORRECTIONS -> "Korrekturen";
        };
    }

    private static void button(Graphics2D g,Map<String,Box> controls,String id,String value,Box box,boolean selected) {
        if (box.width()<=0 || box.height()<=0) return;
        controls.put(id,box);
        fill(g,box,selected?ACTIVE:PANEL);
        g.setColor(selected?ToolPaint.GOLD:LINE);
        g.drawRect(box.x(),box.y(),box.width()-1,box.height()-1);
        clipped(g,value,box,selected?ToolPaint.GOLD:ToolPaint.CREAM,12);
    }

    private static void clipped(Graphics2D g,String value,Box box,Color colour,int size) {
        if (box.width()<=0 || box.height()<=0) return;
        var old=g.getClip();
        g.clipRect(box.x(),box.y(),box.width(),box.height());
        ToolPaint.label(g,value,box.x()+5,box.y()+(box.height()+size)/2-2,size,colour);
        g.setClip(old);
    }

    private static void fill(Graphics2D g,Box box,Color colour) {
        g.setColor(colour);
        g.fillRect(box.x(),box.y(),box.width(),box.height());
    }
}
