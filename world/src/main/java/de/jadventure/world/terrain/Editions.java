package de.jadventure.world.terrain;

import java.util.*;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Terrain;

import static de.jadventure.world.terrain.GroundDraft.*;

/** Append-only editing history. The instance never implicitly follows its templates. */
public final class Editions implements Terrain {
    /**
     * @param x local column
     * @param y local row
     * @param before previous visible symbol
     * @param after proposed visible symbol
     * @param inherited previous value came from the parent layer
     * @param clear remove this override
     */
    public record Delta(int x,int y,char before,char after,boolean inherited,boolean clear) {}

    /**
     * @param version global increasing version
     * @param target coordinates of the edits
     * @param author acting account
     * @param time server UTC milliseconds
     * @param description user explanation
     * @param changes exact comparison for this step
     */
    public record Revision(int version,Target target,UUID author,long time,String description,List<Delta> changes) {
        /** Freeze the comparison. */
        public Revision { changes=List.copyOf(changes); }
    }

    /** Durable ordering of versions, stable even when other families are added. */
    private final java.util.List<Surface> types=new ArrayList<>();

    @Override public Surface type(char symbol) {
        if (!Surface.dynamic(symbol)) return null;
        int i=symbol-Surface.FIRST;
        if (i>=types.size()) throw new IllegalArgumentException("Unbekannte Geländeversion.");
        return types.get(i);
    }

    /** @return ordered palette for privileged inspection */
    @Override public List<Surface> palette() { return List.copyOf(types); }

    /**
     * @param request metadata from the editor
     * @param save durable append operation
     * @return new version without changing any existing use
     */
    public Surface define(com.google.protobuf.Struct request,java.util.function.Consumer<Surface> save) {
        String id=org.jadv.protocol.extension.Wizard.text(request,"id");
        int next=1+(int)types.stream().filter(t->t.id().equals(id)).count();
        var value=Surface.read(request,Surface.FIRST+types.size(),next);
        save.accept(value);
        register(value);
        return value;
    }

    /** @param type entry read in immutable creation order */
    public void register(Surface type) {
        if (type.symbol()<Surface.FIRST+types.size() && type.equals(type(type.symbol()))) return;
        if (type.symbol()!=Surface.FIRST+types.size()) throw new IllegalStateException("Fehlende Geländeversion.");
        types.add(type);
    }

    /** Unmodified server world. */
    private final Terrain original;
    /** Shared and non-player door geometry for the lifetime of this activation. */
    private final DoorTerrain doors;
    /** Spatial ownership ends with the instance. */
    @lombok.Getter
    private final Regions regions;
    /** Fixed scenery, including footprints reaching across cell boundaries. */
    private final SpatialIndex<Obstacle> scenery;
    /** Attempt-owned scenery, excluded from authored snapshots and version history. */
    private List<Obstacle> encounterScenery=List.of();
    /** Combined authoritative collision and observation snapshot for this activation. */
    private List<Obstacle> liveScenery;
    /** One sparse layer per target. */
    private final Map<Target,Map<Integer,Character>> layers=new EnumMap<>(Target.class);
    /** Persisted operations in order. */
    private final List<Revision> history=new ArrayList<>();
    /** Only live edits trigger personal visibility work. */
    private long generation;

    /** Allow free-area proofs only for the lifetime of this instance. */
    private final boolean shortcuts;

    /** @param original unmodified reference map */
    public Editions(Terrain original) {
        this(original,true);
    }

    /** Select the exact reference or a mask-assisted observation.
     * @param original unmodified reference map
     * @param shortcuts enable area proofs */
    public Editions(Terrain original,boolean shortcuts) {
        this(original,original.palette(),shortcuts);
    }

    /** @param original underlying geometry
     * @param definitions complete registry for the view
     * @param shortcuts enable area proofs */
    private Editions(Terrain original,List<Surface> definitions,boolean shortcuts) {
        this.shortcuts=shortcuts;
        this.original=original;
        this.doors=new DoorTerrain(original);
        regions=new Regions(width(),height());
        scenery=new SpatialIndex<>(width(),height(),32);
        liveScenery=original.obstacles();
        for (var o:original.obstacles()) scenery.put(o,new org.jadv.protocol.terrain.Point(o.x(),o.y()),o.radius());
        for (var definition:definitions) register(definition);
        for (var target:Target.values()) layers.put(target,new HashMap<>());
    }

    @Override public int width() { return original.width(); }
    @Override public int height() { return original.height(); }
    @Override public List<Obstacle> obstacles() { return liveScenery; }

    /** @param next exact generated obstacles still owned by active attempts */
    public void encounterScenery(List<Obstacle> next) {
        if (next.equals(encounterScenery)) return;
        var removed=new HashSet<>(encounterScenery);
        removed.removeAll(next);
        var added=new HashSet<>(next);
        added.removeAll(encounterScenery);
        for (var obstacle:removed) {
            if (!original.obstacles().contains(obstacle)) scenery.remove(obstacle);
            changedEncounterScenery(obstacle);
        }
        for (var obstacle:added) {
            scenery.put(obstacle,new org.jadv.protocol.terrain.Point(obstacle.x(),obstacle.y()),obstacle.radius());
            changedEncounterScenery(obstacle);
        }
        encounterScenery=List.copyOf(next);
        var all=new ArrayList<>(original.obstacles());
        all.addAll(next);
        liveScenery=List.copyOf(all);
        generation++;
    }

    /** @param obstacle added or removed footprint, including optical changes on neighboring pages */
    private void changedEncounterScenery(Obstacle obstacle) {
        double radius=obstacle.radius();
        int left=Math.max(0,(int)Math.floor(obstacle.x()-radius));
        int top=Math.max(0,(int)Math.floor(obstacle.y()-radius));
        int right=Math.min(width()-1,(int)Math.floor(obstacle.x()+radius));
        int bottom=Math.min(height()-1,(int)Math.floor(obstacle.y()+radius));
        for (int y=top;y<=bottom;y++) for (int x=left;x<=right;x++) {
            masks[slot(x,y)]=null;
            regions.edit(x,y,obstacle.solid(),obstacle.opaque(),true);
        }
    }
    @Override public long generation() { return generation+doors.generation(); }
    @Override public char cell(double x,double y) {
        if (!(x>=0 && y>=0 && x<width() && y<height())) throw new IndexOutOfBoundsException("Geländefeld");
        var live=layers.get(Target.INSTANCE);
        if (!live.isEmpty()) {
            var value=live.get((int)y*width()+(int)x);
            if (value!=null) return value;
        }
        return original.cell(x,y);
    }

    /** Check whether the endpoint needs an explicit availability check.
     * @return whether the base version can defer a read */
    public boolean deferred() { return original instanceof ChunkMap chunks && chunks.deferred(); }

    /** Bind base reads for one attempted step. Live overrides are checked on every retry.
     * @param motion bounded pending reads for this actor
     * @return reader scope, or null for immediate data */
    public ChunkMap.Motion begin(ChunkMap.Motion motion) {
        return original instanceof ChunkMap chunks?chunks.begin(motion):null;
    }

    /** Read the underlying content stamp.
     * @return generation of the original layout without live overrides */
    public long baseVersion() { return original.generation(); }

    /** Identify the reference layout.
     * @return whether the reference map has the two bridge placements */
    private boolean bridges() { return width()==4096 && height()==4096; }

    /** @return latest global revision number */
    public int version() { return history.size(); }

    /**
     * @param number one-based revision
     * @return comparison and metadata
     */
    public Revision revision(int number) {
        if (number<1 || number>version()) throw new IllegalArgumentException("Unbekannte Version.");
        return history.get(number-1);
    }

    /**
     * @param target selected editing scope
     * @return local coordinates and concrete uses
     */
    public Scope scope(Target target) {
        boolean bridge=bridges();
        return switch (target) {
            case PART -> bridge ? new Scope(target,4,3,"Brücke · Karte bei 62/14 und 62/94")
                    : new Scope(target,width(),height(),"Wiese · Karte bei 0/0");
            case MAP -> new Scope(target,width(),height(),"Karte → Level "+(bridge?"Grenzland":"Drachenwiese"));
            case LEVEL -> new Scope(target,width(),height(),"Level → neue Instanzen");
            case INSTANCE -> new Scope(target,width(),height(),"Nur laufende Instanz");
        };
    }

    /**
     * @param target scope to inspect
     * @param x column
     * @param y row
     * @return resulting value including local overrides
     */
    public char read(Target target,int x,int y) {
        int columns=width(),rows=height();
        if (target==Target.PART && bridges()) {
            var bounds=scope(target);
            columns=bounds.width();
            rows=bounds.height();
        }
        if (x<0 || y<0 || x>=columns || y>=rows) throw new IndexOutOfBoundsException("Geländefeld");
        if (target==Target.INSTANCE) return cell(x,y);
        var value=layers.get(target).get(y*width()+x);
        return value!=null?value:inherited(target,x,y);
    }

    /**
     * @param target layer whose own override is ignored
     * @param x column
     * @param y row
     * @return value inherited from the underlying template
     */
    private char inherited(Target target,int x,int y) {
        if (target==Target.LEVEL) return read(Target.MAP,x,y);
        if (target==Target.MAP) {
            if (!bridges()) return read(Target.PART,x,y);
            if (x>=62 && x<=65 && (y>=14 && y<=16 || y>=94 && y<=96))
                return read(Target.PART,x-62,y>=94?y-94:y-14);
        }
        if (target==Target.PART && bridges()) return '=';
        return original.cell(x,y);
    }

    /**
     * @param target scope receiving the new edit
     * @param c local cell
     * @param earlier intervening operation
     * @return whether that operation affected this field
     */
    private boolean overlaps(Target target,Cell c,Revision earlier) {
        Target source=earlier.target;
        if (target!=source && (target==Target.INSTANCE || source==Target.INSTANCE
                || source.ordinal()>target.ordinal())) return false;
        int x=c.x(),y=c.y();
        if (source==Target.PART && target!=source && bridges()) {
            x-=62;
            y-=y>=94?94:14;
        }
        for (var d:earlier.changes) if (d.x==x && d.y==y) return true;
        return false;
    }

    /**
     * Prepare without writing. Restoring reverses the selected revision, keeping unrelated edits.
     * @param target chosen layer
     * @param base original revision observed by the author
     * @param cells requested replacements
     * @param restore revision to reverse, zero for ordinary changes
     * @param author current account
     * @param time server time
     * @param description publication note
     * @return complete effective change set
     */
    public Revision prepare(Target target,int base,List<Cell> cells,int restore,UUID author,long time,String description) {
        if (base<0 || base>version() || description.isBlank() || description.length()>160)
            throw new IllegalArgumentException("Basis und Beschreibung (1–160 Zeichen) prüfen.");
        var clear=new HashSet<Long>();
        if (restore!=0) {
            var old=revision(restore);
            if (old.target!=target || restore>base) throw new IllegalArgumentException("Falsches Ziel.");
            base=restore;
            cells=new ArrayList<>();
            for (var d:old.changes) {
                var cell=new Cell(d.x,d.y,d.inherited?inherited(target,d.x,d.y):d.before);
                if (d.inherited) clear.add(cell.key());
                cells.add(cell);
            }
        }
        validate(scope(target),cells,c->BuildKit.terrainSymbol(c) || restore!=0 || type((char)c)!=null);
        var result=new ArrayList<Delta>();
        for (var c:cells) {
            for (int i=base;i<version();i++) if (overlaps(target,c,history.get(i)))
                throw new IllegalArgumentException("Konflikt bei "+c.x()+"/"+c.y()+" seit Version "+base);
            char before=read(target,c.x(),c.y());
            boolean inherited=!layers.get(target).containsKey(c.y()*width()+c.x());
            boolean remove=clear.contains(c.key());
            if (before!=c.value() || restore!=0 && inherited!=remove)
                result.add(new Delta(c.x(),c.y(),before,c.value(),inherited,remove));
        }
        if (result.isEmpty()) throw new IllegalArgumentException("Keine Änderung.");
        return new Revision(version()+1,target,author,time,description.strip(),result);
    }

    /**
     * @param revision committed step from the database, in version order
     */
    public void publish(Revision revision) {
        if (revision.version!=version()+1) throw new IllegalStateException("Fehlende Kartenversion.");
        var layer=layers.get(revision.target);
        for (var d:revision.changes) {
            int key=d.y*width()+d.x;
            if (revision.target==Target.INSTANCE) {
                regions.edit(d.x,d.y,solid(d.before)!=solid(d.after),opaque(d.before)!=opaque(d.after),
                        barrier(d.before)!=barrier(d.after));
                masks[slot(d.x,d.y)]=null;
            }
            if (d.clear) layer.remove(key);
            else layer.put(key,d.after);
        }
        history.add(revision);
        if (revision.target==Target.INSTANCE) generation++;
    }

    /**
     * @param revision prepared change
     * @return detached view of the proposed live geometry or future level
     */
    public Terrain preview(Revision revision) {
        var copy=new Editions(original,types,shortcuts);
        for (var target:Target.values()) copy.layers.get(target).putAll(layers.get(target));
        copy.publish(new Revision(1,revision.target,revision.author,revision.time,revision.description,revision.changes));
        if (revision.target==Target.INSTANCE) return copy;
        return copy.levelView();
    }

    /** @return an independent snapshot of the current level definition for a later run */
    public Terrain newInstance() {
        var copy=new Editions(original,types,shortcuts);
        for (var target:List.of(Target.PART,Target.MAP,Target.LEVEL)) copy.layers.get(target).putAll(layers.get(target));
        return copy.levelView();
    }

    /** @return composed level on a detached set of layers */
    private Terrain levelView() {
        var copy=this;
        return new Terrain() {
            @Override public List<Surface> palette() { return copy.palette(); }
            @Override public Surface type(char symbol) { return copy.type(symbol); }
            @Override public int width() { return copy.width(); }
            @Override public int height() { return copy.height(); }
            @Override public List<Obstacle> obstacles() { return copy.obstacles(); }
            @Override public List<FieldEdge> edges() { return copy.edges(); }
            @Override public char cell(double x,double y) {
                if (!(x>=0 && y>=0 && x<width() && y<height())) throw new IndexOutOfBoundsException("Geländefeld");
                return copy.read(Target.LEVEL,(int)x,(int)y);
            }
        };
    }

    /** @return edges of the active map definition */
    @Override public List<FieldEdge> edges() { return doors.edges(); }

    /** @param key confirmed shared opening */
    public void openDoor(String key) {
        var edge=edges().stream().filter(row->row.id().equals(key) && DoorTerrain.door(row)).findFirst().orElseThrow();
        if (!edge.blocksMovement() && !edge.blocksSight()) return;
        doors.openDoor(key);
        for (var segment:edge.segments()) {
            int x=segment.x(),y=segment.y();
            markDoorSide(x,y);
            markDoorSide(x-(segment.vertical()?1:0),y-(segment.vertical()?0:1));
        }
    }

    /** @param x neighboring column
     * @param y neighboring row */
    private void markDoorSide(int x,int y) {
        if (x>=0 && y>=0 && x<width() && y<height()) regions.edit(x,y,true,true,true);
    }

    /** Prepare at most one page after a confirmed step.
     * @param from previous centre
     * @param to current centre
     * @param spare spare simulation capacity */
    public void ahead(org.jadv.protocol.terrain.Point from,org.jadv.protocol.terrain.Point to,boolean spare) {
        if (original instanceof ChunkMap chunks) chunks.ahead(from,to,spare);
    }

    /** Summarize this activation.
     * @return page and observation counts */
    public String report() {
        return regions.report()+" "+(original instanceof ChunkMap chunks?chunks.report():"Seiten 1");
    }

    /** @return resident base pages or one continuous map */
    public int resident() { return original instanceof ChunkMap chunks ? chunks.resident() : 1; }

    /** One direct-mapped set for independent movement, light and shot tests. */
    private final Masks[] masks=new Masks[128];

    /** Blocking flags include circular overhang. Exact grid opacity excludes it.
     * @param left first column
     * @param top first row
     * @param version complete base layout
     * @param movement possible collision
     * @param sight possible cover
     * @param shots possible projectile barrier
     * @param walls opaque terrain symbols only
     * @param sections nonempty eight-metre optical subregions */
    private record Masks(int left,int top,long version,BitSet movement,BitSet sight,BitSet shots,BitSet walls,int sections) {}

    /** Combine cover and solid obstructions.
     * @param symbol effective cell
     * @return projectile blocker including transparent solid terrain */
    private boolean barrier(char symbol) { return opaque(symbol) || solid(symbol) && symbol!='~'; }

    /** Assign a direct cache slot.
     * @param x field column
     * @param y field row
     * @return direct cache slot */
    private static int slot(int x,int y) { return ((x>>>5)+31*(y>>>5))&127; }

    /** Locate a field within a page.
     * @param x field column
     * @param y field row
     * @return row-major bit index */
    private static int bit(int x,int y) { return (y&31)*32+(x&31); }

    /** Locate an eight-metre section.
     * @param x field column
     * @param y field row
     * @return the corresponding bit in the coarse optical mask */
    private static int section(int x,int y) { return 1<<(((y&31)>>>3)*4+((x&31)>>>3)); }

    /** Build all flags from the same effective surface. Unused edge bits never represent free space.
     * @param x field column
     * @param y field row
     * @return bounded page of possible barriers
     * @throws IndexOutOfBoundsException outside the supported plane */
    private Masks masks(int x,int y) {
        if (x<0 || y<0 || x>=width() || y>=height()) throw new IndexOutOfBoundsException("Geländefeld");
        int left=x&~31,top=y&~31,index=slot(x,y);
        var page=masks[index];
        long version=original instanceof ChunkMap chunks?chunks.content():baseVersion();
        if (page!=null && page.left==left && page.top==top && page.version==version) return page;
        var motion=new BitSet(1024);
        var sight=new BitSet(1024);
        var shots=new BitSet(1024);
        var walls=new BitSet(1024);
        for (int j=top;j<top+32 && j<height();j++) for (int i=left;i<left+32 && i<width();i++) {
            char value=cell(i,j);
            int k=bit(i,j);
            if (solid(value)) motion.set(k);
            if (opaque(value)) { sight.set(k); walls.set(k); }
            if (barrier(value)) shots.set(k);
        }
        for (var obstacle:scenery.within(new org.jadv.protocol.terrain.Point(left+16,top+16),23)) {
            boolean solid=obstacle.solid();
            boolean opaque=obstacle.opaque();
            if (!solid && !opaque) continue;
            double r=obstacle.radius();
            int xmin=Math.max(left,(int)Math.ceil(obstacle.x()-r)-1);
            int ymin=Math.max(top,(int)Math.ceil(obstacle.y()-r)-1);
            for (int j=ymin;j<top+32 && j<=obstacle.y()+r;j++)
                for (int i=xmin;i<left+32 && i<=obstacle.x()+r;i++) {
                    int k=bit(i,j);
                    if (solid) motion.set(k);
                    shots.set(k);
                    if (opaque) sight.set(k);
                }
        }
        int sections=0;
        for (int k=sight.nextSetBit(0);k>=0;k=sight.nextSetBit(k+1)) sections|=section(k%32,k/32);
        return masks[index]=new Masks(left,top,version,motion,sight,shots,walls,sections);
    }

    /** Check for possible collision.
     * @param x field column
     * @param y field row
     * @return whether a movement test must examine this field */
    boolean collision(int x,int y) { return masks(x,y).movement.get(bit(x,y)); }

    /** Check for possible projectile cover.
     * @param x field column
     * @param y field row
     * @return whether a shot requires exact testing here */
    boolean projectile(int x,int y) { return masks(x,y).shots.get(bit(x,y)); }

    /** Prove a corridor free using current pages, trimming partial rows of occupied pages.
     * Deferred readers use the precise path to avoid displacing required pages.
     * @param left first column
     * @param top first row
     * @param right last column
     * @param bottom last row
     * @return true only with a complete current proof */
    @Override public boolean open(int left,int top,int right,int bottom) {
        if (!shortcuts || left<0 || top<0 || right>=width() || bottom>=height() || left>right || top>bottom
                || deferred() || !(original instanceof ChunkMap || original instanceof org.jadv.protocol.terrain.MapData))
            return false;
        for (int y=top;y<=bottom;y=(y|31)+1) {
            for (int x=left;x<=right;x=(x|31)+1) {
                var page=masks(x,y);
                if (page.sections==0 || x/8==right/8 && y/8==bottom/8 && (page.sections&section(x,y))==0)
                    continue;
                int last=Math.min(bottom,y|31),end=Math.min(right,x|31);
                for (int row=y;row<=last;row++) {
                    int first=page.sight.nextSetBit(bit(x,row));
                    if (first<0) break;
                    if (first<=bit(end,row)) return false;
                }
            }
        }
        return true;
    }

    /** Check the coarse optical mask.
     * @param x field column
     * @param y field row
     * @return whether the containing eight-metre square might obstruct sight */
    boolean cover(int x,int y) { return (masks(x,y).sections&section(x,y))!=0; }

    /** Check the detailed optical mask.
     * @param x field column
     * @param y field row
     * @return whether a sight ray requires exact testing in the field */
    boolean optical(int x,int y) { return masks(x,y).sight.get(bit(x,y)); }

    @Override public boolean solid(int x,int y) {
        // Chunk maps have no circular fixtures. Completed movement masks are exact even
        // after eviction, so a landing across four pages can progress one load at a time.
        if (deferred()) return masks(x,y).movement.get(bit(x,y));
        return Terrain.super.solid(x,y);
    }

    @Override public boolean opaque(int x,int y) {
        if (!(original instanceof ChunkMap)) return Terrain.super.opaque(x,y);
        return masks(x,y).walls.get(bit(x,y));
    }
}
