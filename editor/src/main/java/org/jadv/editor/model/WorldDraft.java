package org.jadv.editor.model;

import de.jadventure.world.adapter.file.WorldCatalog.*;
import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.level.model.DoorRule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

/** Editable source with bounded history. A resolved catalog alone would lose the part references. */
public final class WorldDraft {
    /** Required actors, also shown for incomplete levels. */
    public static final List<String> ACTORS = List.of("Robin","Mira","Drache");
    /** Kind of level entry. */
    public enum Kind {
        /** Actor start. */ START,
        /** Collectible item site. */ SITE,
        /** Fixed scenery or barrier. */ OBJECT
    }
    /** A key is scoped to one collection in the active level.
     * @param kind entry collection
     * @param id local key
     */
    public record Pin(Kind kind, String id) {}

    /** Snapshot of one revision.
     * @param data entire world
     * @param level selected level
     */
    private record Revision(Source data, String level) {}
    /** Undo stack. */
    private final Deque<Revision> undo = new ArrayDeque<>();
    /** Redo stack. */
    private final Deque<Revision> redo = new ArrayDeque<>();
    /** Current source, replaced before each edit. */
    Source data;

    /** @return current source, replaced before each edit */
    public Source data() { return data; }
    /** Selection is local UI state. */
    String active;

    /** @return selection is local UI state */
    public String active() { return active; }

    /** @param value selection is local UI state */
    public void selectLevel(String value) { active=value; }
    /** Last successfully written or opened revision. */
    private Source saved;
    /** Destination, absent for a template. */
    Path file;

    /** @return destination, absent for a template */
    public Path file() { return file; }

    /** Opens a validated document.
     * @param path trusted local JSON
     * @param template require Save As for the first write
     */
    public WorldDraft(Path path, boolean template) {
        data = WorldCatalog.read(path);
        data.resolve();
        saved = data;
        active = data.levels().keySet().iterator().next();
        file = template ? null : path;
    }

    /** Active scenario.
     * @return the selected authoring record
     */
    public Level level() { return data.levels().get(active); }

    /** Map shared by every scenario using the selected terrain.
     * @return unexpanded plan
     */
    public Plan map() { return data.maps().get(level().map()); }

    /** First tile defines the cell counts of every slot on this map.
     * @return representative part
     */
    Part sample() { return data.parts().get(map().layout().getFirst().getFirst()); }

    /** Slot width.
     * @return cells per part along X
     */
    public int width() { return sample().rows().getFirst().length(); }

    /** Slot height.
     * @return cells per part along Y
     */
    public int height() { return sample().rows().size(); }

    /** Current document state.
     * @return true when the source differs from the last successful save
     */
    public boolean dirty() { return !data.equals(saved); }

    /** Copy all mutable source collections together, including maps shared by multiple levels. */
    private void begin() {
        var next = Game.JSON.convertValue(data, Source.class);
        undo.push(new Revision(data,active));
        if (undo.size()>60) undo.removeLast();
        redo.clear();
        data = next;
    }

    /** Navigates history with the level selection valid at that revision.
     * @param forward true for redo
     */
    public void history(boolean forward) {
        var from = forward ? redo : undo;
        if (from.isEmpty()) return;
        (forward ? undo : redo).push(new Revision(data,active));
        var entry = from.pop();
        data = entry.data();
        active = entry.level();
    }

    /** Checks whether a template has the right dimensions.
     * @param part library entry
     * @return true for a compatible brush
     */
    public boolean fits(Part part) {
        return part.rows().size()==height() && part.rows().getFirst().length()==width();
    }

    /** Commits a single library edit. A different key creates an independent copy.
     * @param original source key or null for a new template
     * @param id destination key
     * @param part completed draft
     */
    public void applyPart(String original, String id, Part part) {
        if (!id.equals(original) && (!id.matches("[a-z0-9-]{1,48}") || data.parts().containsKey(id)))
            throw new IllegalArgumentException("Freie Bauteil-ID aus a–z, 0–9 und - wählen.");
        part.validateSites();
        var old=data.parts().get(id);
        if (part.equals(old)) return;
        if (old!=null && (part.rows().size()!=old.rows().size()
                || part.rows().getFirst().length()!=old.rows().getFirst().length()))
            throw new IllegalArgumentException("Für eine andere Größe eine neue Bauteil-ID wählen.");
        begin();
        data.parts().put(id,part);
    }

    /** Paints one slot at a world position.
     * @param point position inside the map
     * @param part template key
     */
    public void paint(Point point, String part) {
        if (!fits(data.parts().get(part))) throw new IllegalArgumentException("Unpassende Bauteilgröße");
        int x=(int)point.x()/width(), y=(int)point.y()/height();
        if (map().layout().get(y).get(x).equals(part)) return;
        begin();
        map().layout().get(y).set(x,part);
    }

    /**
     * @param placement candidate on the shared map
     */
    public void placeEdge(FieldEdge placement) {
        placeEdge(placement,null);
    }

    /** @param placement candidate on the shared map
     * @param rule exact rule for a newly placed door, null for other pieces */
    public void placeEdge(FieldEdge placement,DoorRule rule) {
        var edges = new ArrayList<>(map().edges());
        if (edges.stream().anyMatch(edge -> edge.piece().equals(placement.piece())
                && edge.segments().equals(placement.segments()) && edge.turns()==placement.turns())) return;
        String id=java.util.UUID.randomUUID().toString();
        edges.add(new FieldEdge(id,placement.x(),placement.y(),placement.turns(),placement.piece(),
                placement.blocksMovement(),placement.blocksSight()));
        var doors=new LinkedHashMap<>(map().doors());
        if (rule!=null) doors.put(id,rule);
        changeEdges(edges,doors);
    }

    /**
     * @param id stable key of the edge placement to remove
     */
    public void removeEdge(String id) {
        var edges = new ArrayList<>(map().edges());
        if (edges.removeIf(edge -> edge.id().equals(id))) {
            var doors=new LinkedHashMap<>(map().doors());
            doors.remove(id);
            changeEdges(edges,doors);
        }
    }

    /** @param id an existing door selected in the editor
     * @param rule updated explicit settings */
    public void updateDoor(String id,DoorRule rule) {
        var doors=new LinkedHashMap<>(map().doors());
        doors.put(id,rule);
        changeEdges(map().edges(),doors);
    }

    /**
     * @param edges complete updated set of map placements
     * @param doors rules associated with remaining door placements
     */
    private void changeEdges(List<FieldEdge> edges,Map<String,DoorRule> doors) {
        var plan = map();
        FieldEdge.checked(edges, width()*plan.layout().getFirst().size(), height()*plan.layout().size());
        begin();
        plan = map();
        data.maps().put(level().map(), new Plan(plan.layout(),plan.anchors(),edges,doors));
    }

    /** Creates a blank level on an existing map or fills a new map with one part.
     * @param id new level key
     * @param title public label
     * @param mapId existing or new map key
     * @param fill template for a new map, null to reuse a map
     * @param cols horizontal slots
     * @param rows vertical slots
     */
    public void create(String id, String title, String mapId, String fill, int cols, int rows) {
        if (!id.matches("[a-z0-9-]{1,48}") || data.levels().containsKey(id))
            throw new IllegalArgumentException("Neue Level-ID aus a–z, 0–9 und - wählen.");
        if (title.isBlank() || title.length()>48) throw new IllegalArgumentException("Titel mit 1–48 Zeichen angeben.");
        if (!mapId.matches("[a-z0-9-]{1,48}") || data.maps().containsKey(mapId)!=(fill==null))
            throw new IllegalArgumentException("Karten-ID prüfen. Für eine neue Karte eine freie ID wählen.");
        if (fill!=null) {
            var part=data.parts().get(fill);
            if (cols<1 || rows<1 || cols>64/part.rows().getFirst().length() || rows>64/part.rows().size())
                throw new IllegalArgumentException("Die Karte muss zwischen 1 × 1 und 64 × 64 Felder groß sein.");
        }
        begin();
        if (fill!=null) {
            var layout = new ArrayList<List<String>>();
            for (int i=0;i<rows;i++) layout.add(new ArrayList<>(Collections.nCopies(cols,fill)));
            data.maps().put(mapId,new Plan(layout,new LinkedHashMap<>()));
        }
        data.levels().put(id,new Level(title,mapId,new LinkedHashMap<>(),new LinkedHashMap<>(),new LinkedHashMap<>()));
        active=id;
    }

    /** Updates the label while retaining the level key and every placement.
     * @param title public label
     */
    public void rename(String title) {
        if (title.isBlank() || title.length()>48) throw new IllegalArgumentException("Titel mit 1–48 Zeichen angeben.");
        if (title.equals(level().title())) return;
        begin();
        var current=level();
        data.levels().put(active,new Level(title,current.map(),current.starts(),current.spawns(),current.objects(),current.milestones(),current.aliases()));
    }

    /** @param goals updated stage definitions
     * @param aliases explicit previous keys */
    public void milestones(Map<String,de.jadventure.world.level.model.Milestone> goals,Map<String,String> aliases) {
        var current=level();
        var next=new Level(current.title(),current.map(),current.starts(),current.spawns(),current.objects(),goals,aliases);
        if (current.equals(next)) return;
        begin();
        data.levels().put(active,next);
    }

    /** Lists all starts, including pending starts, and placed entries.
     * @return level keys in drawing order
     */
    public List<Pin> pins() {
        var result=new ArrayList<Pin>();
        ACTORS.forEach(name -> result.add(new Pin(Kind.START,name)));
        level().spawns().keySet().forEach(id -> result.add(new Pin(Kind.SITE,id)));
        level().objects().keySet().forEach(id -> result.add(new Pin(Kind.OBJECT,id)));
        return result;
    }

    /** Locates a reference without resolving the entire draft.
     * @param level owning scenario
     * @param pin existing entry
     * @return anchor key or null for a pending start
     */
    private static String anchor(Level level, Pin pin) {
        return switch (pin.kind()) {
            case START -> level.starts().get(pin.id());
            case SITE -> level.spawns().get(pin.id()).at();
            case OBJECT -> level.objects().get(pin.id()).at();
        };
    }

    /** Gets an entry's world position.
     * @param pin selected entry
     * @return position or null for a pending start
     */
    public Point point(Pin pin) { return map().anchors().get(anchor(level(),pin)); }

    /** Determines which anchors may safely move or be removed.
     * @param key existing anchor
     * @return number of references on this map across all levels
     */
    private long uses(String key) {
        return data.levels().values().stream().filter(l -> l.map().equals(level().map()))
                .mapToLong(l -> Collections.frequency(l.starts().values(),key)
                        + l.spawns().values().stream().filter(s -> s.at().equals(key)).count()
                        + l.objects().values().stream().filter(o -> o.at().equals(key)).count()).sum();
    }

    /** Creates a free name in a collection.
     * @param entries existing keys
     * @param prefix base name
     * @return unique local key
     */
    public static String free(Map<String,?> entries, String prefix) {
        int n=1;
        while (entries.containsKey(prefix+n)) n++;
        return prefix+n;
    }

    /** Places, moves or updates an entry without relocating shared named points.
     * @param pin placement key
     * @param point new coordinates
     * @param site item settings, only for sites
     * @param object collision settings, only for objects
     */
    public void set(Pin pin, Point point, Offer site, Placement object) {
        String key = pins().contains(pin) ? anchor(level(),pin) : null;
        if (key==null || (!point.equals(map().anchors().get(key)) && (uses(key)>1 || !key.startsWith("_editor_"))))
            key=free(map().anchors(),"_editor_");
        begin();
        map().anchors().put(key,point);
        switch (pin.kind()) {
            case START -> level().starts().put(pin.id(),key);
            case SITE -> level().spawns().put(pin.id(),new Offer(site.typeId(),key,site.respawnSeconds(),site.personal()));
            case OBJECT -> level().objects().put(pin.id(),new Placement(key,object.kind(),object.radius(),
                    object.visible(),object.blocksMovement()));
        }
    }

    /** Moves an entry while preserving its properties.
     * @param pin existing entry or new actor start
     * @param point world coordinates
     */
    public void move(Pin pin, Point point) {
        set(pin,point,level().spawns().get(pin.id()),level().objects().get(pin.id()));
    }

    /** Deletes an optional entry and any newly orphaned editor anchor.
     * @param pin item site or fixed object
     */
    public void remove(Pin pin) {
        if (pin.kind()==Kind.START) throw new IllegalArgumentException("Startpunkt verschieben");
        String key=anchor(level(),pin);
        begin();
        if (pin.kind()==Kind.SITE) level().spawns().remove(pin.id());
        else level().objects().remove(pin.id());
        if (key.startsWith("_editor_") && uses(key)==0) map().anchors().remove(key);
    }

    /** Resolves all levels including siblings affected by a shared map edit.
     * @return first issue or an empty string
     */
    public String problem() {
        for (var entry : data.levels().entrySet()) {
            for (String actor : ACTORS) if (!entry.getValue().starts().containsKey(actor))
                return "Level " + entry.getKey() + " · Start für " + actor + " fehlt";
        }
        try {
            data.resolve();
            return "";
        } catch (IllegalArgumentException ex) {
            return ex.getMessage();
        }
    }

    /** Validates and stages the complete source before replacing any existing world.
     * @param destination user-chosen JSON path
     * @throws IOException if the file cannot be published
     */
    public void save(Path destination) throws IOException {
        String error=problem();
        if (!error.isEmpty()) throw new IllegalArgumentException(error);
        Path output=destination.toAbsolutePath();
        Path temp=Files.createTempFile(output.getParent(),".jadventure-",".tmp");
        try {
            Game.JSON.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(),data);
            Files.move(temp,output,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            file=output;
            saved=data;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** @return whether a previous revision is available */
    public boolean canUndo() { return !undo.isEmpty(); }

    /** @return whether a later revision is available */
    public boolean canRedo() { return !redo.isEmpty(); }
}
