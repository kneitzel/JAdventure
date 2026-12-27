package de.jadventure.world;

import com.google.protobuf.ByteString;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.BuildKit;
import org.jadv.protocol.DoorPositions;
import org.jadv.protocol.FieldEdge;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Visibility;

/** One character's last observed fixed surfaces in one instance. Never contains actors or loose pieces. */
public final class Knowledge {
    /** Temporary backing-store failure while resolving a known page. */
    private static final class PageUnavailable extends IllegalStateException {
        /**
         * Preserves the original diagnostic for the next failed read.
         * @param cause unavailable committed page
         */
        private PageUnavailable(IllegalStateException cause) {
            super(cause.getMessage(),cause.getCause()==null?cause:cause.getCause());
        }
    }

    /** Number of columns in the storage addressing scheme, independent of world size. */
    private static final int COLUMNS=32768/Terrain.EDGE;
    /** Fixed cells indexed by page. */
    private final java.util.LinkedHashMap<Integer,char[]> pages=new java.util.LinkedHashMap<>(16,.75f,true);
    /** Persisted page identifiers survive eviction of their contents. */
    private final BitSet persisted=new BitSet();
    /** Clean page budget. Pending changes are pinned until the checkpoint succeeds. */
    private final int limit;
    /** Reloads just one committed page for the current character and level. */
    private final java.util.function.IntFunction<String> read;
    /** Pages changed since the last successful transaction. */
    private final Set<Integer> dirty=new HashSet<>();
    /** Only actual personal replacements can invalidate an already remembered value. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private final org.jadv.protocol.MemoryChanges replacements=new org.jadv.protocol.MemoryChanges();
    /** Increment only when the planner may need to reconsider a segment. */
    private long barriers;
    /** Start of the currently checked travel segment. */
    private Point origin;
    /** Destination of the checked segment, absent while stationary. */
    private Point end;
    /** Radius of this visit's body. */
    private double footprint;
    /** Personal terrain observation for this visit only. */
    private Visibility visible;
    /** Current personal edge placements. Never drawn from remembered or borrowed ground. */
    private List<FieldEdge> edges=List.of();
    /** Personal fixed door positions, independent of status at the time of observation. */
    private final Set<FieldEdge.Segment> knownDoors=new HashSet<>();
    /** Whether the durable snapshot needs a fresh complete list. */
    private boolean doorsChanged;
    /** Source identity is part of the proof even if two maps have equal generations. */
    private Terrain observedMap;
    /** Last observed position. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private Point eye;
    /** Confirmed percentage used for the last observation. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private int strength;
    /** Last observed sight range, including changes while stationary. */
    private double radius=-1;
    /** Revision of the map at the last observation. */
    private long revision=-1;
    /** Personal terrain only. Object sight has a separate subscription. */
    final Regions.Watch terrainWatch=new Regions.Watch(true);
    /** Bounds of the current level. Unattached memory uses the persistent addressing limit. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private int width=32768,height=32768;

    /** Remove personal dependencies before disposing a visit. */
    void release() {
        terrainWatch.release();
        watch(null,null,0);
        revision=-1;
        cached=null;
        observedMap=null;
        visible=null;
        edges=List.of();
    }
    /** Fixed visual overlay for observed terrain. Never stored in the exploration pages. */
    private java.util.List<org.jadv.protocol.Obstacle> fixtures=java.util.List.of();
    /** Last sent region, invalidated on movement or geometry change. */
    private Patch cached;

    /**
     * Opens a complete in-memory snapshot with no external backing.
     * @param saved stored fixed cells by page number
     * @throws IllegalArgumentException on invalid exploration
     */
    public Knowledge(Map<Integer,String> saved) {
        this(Integer.MAX_VALUE,key->{ throw new IllegalStateException("Fehlende Erkundungsseite"); });
        saved.forEach(this::restore);
    }

    /**
     * Opens a bounded personal projection backed by a durable page reader.
     * @param limit maximum clean pages per stay
     * @param read read one previously validated page
     * @throws IllegalArgumentException on invalid capacity
     */
    public Knowledge(int limit,java.util.function.IntFunction<String> read) {
        if (limit<1) throw new IllegalArgumentException("Seitengrenze");
        this.limit=limit;
        this.read=java.util.Objects.requireNonNull(read);
    }

    /**
     * Validates every initial page, including ones that will be evicted immediately.
     * @param key stored page index
     * @param value committed cells
     * @throws IllegalArgumentException on invalid exploration or overwrite of a pending change
     */
    public void restore(int key,String value) {
        if (key<0 || key>=COLUMNS*COLUMNS || value.length()!=Terrain.EDGE*Terrain.EDGE
                || !value.matches("[a-zA-Z~=.#?\ue000-\uf8ff]+") || dirty.contains(key))
            throw new IllegalArgumentException("Invalid exploration");
        persisted.set(key);
        pages.put(key,value.toCharArray());
        evict();
    }

    /** Discards only clean pages in order of last use. */
    private void evict() {
        if (pages.size()-dirty.size()<=limit) return;
        var keys=pages.keySet().iterator();
        while (pages.size()-dirty.size()>limit) {
            if (!dirty.contains(keys.next())) keys.remove();
        }
    }

    /**
     * Resolves a previously explored page before reading or writing cells.
     * @param key personal page index
     * @return stored cells or null for a never observed page
     */
    private char[] page(int key) {
        var cells=pages.get(key);
        if (cells==null && persisted.get(key)) {
            try {
                restore(key,read.apply(key));
            } catch (IllegalStateException unavailable) {
                throw new PageUnavailable(unavailable);
            }
            cells=pages.get(key);
        }
        return cells;
    }

    /**
     * Allocates new memory only for an observed location.
     * @param key personal page index
     * @return private mutable cells
     */
    private char[] writable(int key) {
        var cells=page(key);
        if (cells!=null) return cells;
        var empty=new char[Terrain.EDGE*Terrain.EDGE];
        Arrays.fill(empty,'?');
        pages.put(key,empty);
        dirty.add(key);
        return empty;
    }

    /**
     * Reports both clean and unconfirmed pages.
     * @return current resident pages
     */
    public int resident() { return pages.size(); }

    /**
     * Observes every committed arrival, even when two relocations occur in one tick.
     * A failed page read leaves the view invalid until the next ordinary observation.
     * @param map authoritative terrain
     * @param position confirmed destination
     * @param sight current observer
     */
    void arrive(Terrain map,Point position,Sight sight) {
        try {
            observe(map,position,sight);
        } catch (PageUnavailable unavailable) {
            revision=-1;
            cached=null;
            visible=null;
            edges=List.of();
        }
    }

    /**
     * @param terrain authoritative map
     * @return whether a critical change requires an immediate observation
     */
    boolean outdated(Terrain terrain) {
        return observedMap!=terrain || revision<0 || revision!=terrainWatch.stamp(terrain);
    }

    /** Track only the active sweep. Every later edge needs an independent check.
     * @param from remaining start or null on cancellation
     * @param to next waypoint or null on cancellation
     * @param body radius in metres */
    void watch(Point from,Point to,double body) {
        origin=from;
        end=to;
        footprint=body;
    }

    /** A newly discovered fixture can extend beyond the observed square.
     * @param x column
     * @param y row
     * @param first this symbol was previously unknown */
    private void changed(int x,int y,boolean first) {
        if (end==null || Navigation.touches(origin,end,footprint,x,y)) {
            barriers++;
            return;
        }
        if (first) for (var o:fixtures) {
            if (Visibility.covers(o,x,y) && !Navigation.separated(origin.x()-o.x(),origin.y()-o.y(),
                    end.x()-o.x(),end.y()-o.y(),footprint+o.radius())) {
                barriers++;
                return;
            }
        }
    }

    /** Count newly observed obstructions relevant to the checked segment.
     * @return version for the next edge check */
    long barriers() { return barriers; }

    /** Personal geometry. An unknown cell has no inferred surface. */
    interface Chart extends Terrain {}

    /**
     * @param terrain authoritative dimensions and immutable meadow fixtures
     * @return planner input with explicit unknown cells and no unseen blockers
     */
    Terrain routeMap(Terrain terrain) {
        // The small meadow has fixed circular shapes. Use only those already discovered.
        var scenery=terrain.obstacles().stream().filter(this::discovered).toList();
        var knownEdges=edges;
        return new Chart() {
            @Override public java.util.List<org.jadv.protocol.Surface> palette() { return terrain.palette(); }
            @Override public org.jadv.protocol.Surface type(char symbol) { return terrain.type(symbol); }
            @Override public int width() { return terrain.width(); }
            @Override public int height() { return terrain.height(); }
            @Override public java.util.List<org.jadv.protocol.Obstacle> obstacles() { return scenery; }
            @Override public List<FieldEdge> edges() { return knownEdges; }
            @Override public char cell(double x,double y) {
                return known((int)x,(int)y);
            }
        };
    }

    /**
     * @param obstacle immutable meadow fixture
     * @return whether an observed footprint cell identifies this fixture
     */
    private boolean discovered(org.jadv.protocol.Obstacle obstacle) {
        if (known((int)obstacle.x(),(int)obstacle.y())!='?') return true;
        for (int y=(int)(obstacle.y()-obstacle.radius());y<=obstacle.y()+obstacle.radius();y++) {
            for (int x=(int)(obstacle.x()-obstacle.radius());x<=obstacle.x()+obstacle.radius();x++) {
                if (Visibility.covers(obstacle,x,y) && known(x,y)!='?') return true;
            }
        }
        return false;
    }

    /** @return detached pages for the next checkpoint */
    public Map<Integer,String> changes() {
        var changed=new HashMap<Integer,String>();
        dirty.forEach(k->changed.put(k,new String(pages.get(k))));
        return changed;
    }

    /**
     * Acknowledge only pages whose complete contents still match a committed snapshot.
     * @param committed captured dirty pages from this exact visit
     */
    public void saved(Map<Integer,String> committed) {
        committed.forEach((key,value)->{
            if (dirty.contains(key) && value.equals(new String(pages.get(key)))) {
                persisted.set(key);
                dirty.remove(key);
            }
        });
        evict();
    }

    /** Called under the session lock after commit. */
    public void saved() {
        dirty.forEach(persisted::set);
        dirty.clear();
        evict();
    }

    /**
     * @param marks previously committed positions in this exact figure and instance namespace
     */
    public void restoreDoors(List<FieldEdge.Segment> marks) {
        knownDoors.clear();
        knownDoors.addAll(DoorPositions.checked(marks));
        doorsChanged=false;
        cached=null;
    }

    /** @return only a changed complete door-memory list, null when no write is needed */
    public List<FieldEdge.Segment> doorChanges() {
        return doorsChanged ? DoorPositions.checked(knownDoors) : null;
    }

    /**
     * @param captured actual committed position list, null when unchanged
     */
    public void savedDoors(List<FieldEdge.Segment> captured) {
        if (captured!=null && captured.size()==knownDoors.size() && knownDoors.containsAll(captured)) doorsChanged=false;
    }

    /** Remember only currently released doors and replace obsolete positions on direct observation. */
    private void rememberDoors() {
        var seen = new HashSet<FieldEdge.Segment>();
        for (var edge : edges) if (edge.piece().equals(BuildKit.Piece.DOOR.id())) seen.addAll(edge.segments());
        doorsChanged |= knownDoors.removeIf(edge -> edge.beside(this::current) && !seen.contains(edge));
        doorsChanged |= knownDoors.addAll(seen);
    }

    /**
     * @param x absolute column
     * @param y absolute row
     * @return storage index
     */
    private static int key(int x,int y) { return y/Terrain.EDGE*COLUMNS+x/Terrain.EDGE; }

    /**
     * @param x absolute column
     * @param y absolute row
     * @return index within a page
     */
    private static int offset(int x,int y) { return y%Terrain.EDGE*Terrain.EDGE+x%Terrain.EDGE; }

    /**
     * @param x column in sight
     * @param y row in sight
     * @return fixed fixture symbol, or zero for an ordinary terrain cell
     */
    private char fixture(int x,int y) {
        return Visibility.fixture(fixtures, x, y);
    }

    /**
     * @param map authoritative geometry
     * @param from character position, independent of camera
     * @param sight observer attributes
     */
    public void observe(Terrain map,Point from,Sight sight) {
        if (from.equals(eye) && !outdated(map) && radius==sight.metres()) return;
        width=map.width();
        height=map.height();
        if (map instanceof Editions layout) {
            terrainWatch.begin(layout.regions);
            terrainWatch.cover(from,from,sight.metres());
        } else terrainWatch.release();
        long observed=terrainWatch.stamp(map);
        radius=sight.metres();
        strength=sight.strength();
        eye=from;
        revision=-1;
        fixtures=map.obstacles();
        cached=null;
        visible=null;
        visible=sight.observe(map,from,this::remember);
        var next=map.edges().stream().filter(edge -> edge.beside(this::current)).toList();
        if (!next.equals(edges)) {
            edges=FieldEdge.checked(next,width,height);
            barriers++;
        }
        if (!edges.isEmpty() || !knownDoors.isEmpty()) rememberDoors();
        observedMap=map;
        revision=observed;
    }

    /** Retain only confirmed symbols and mark changed pages.
     * @param x absolute column
     * @param y absolute row
     * @param symbol newly observed terrain */
    private void remember(int x,int y,char symbol) {
        int k=key(x,y),i=offset(x,y);
        var cells=writable(k);
        if (cells[i]!=symbol) {
            if (routing(symbol) || routing(cells[i]) || cells[i]=='?' && fixture(x,y)!=0)
                changed(x,y,cells[i]=='?');
            if (cells[i]!='?') replacements.replaced(x,y);
            cells[i]=symbol;
            dirty.add(k);
        }
    }

    /**
     * @param x column
     * @param y row
     * @return last observed value or a content-free placeholder
     */
    public char known(int x,int y) {
        if (x<0 || y<0 || x>=width || y>=height) return '?';
        var cells=page(key(x,y));
        return cells==null?'?':cells[offset(x,y)];
    }

    /**
     * @param x column
     * @param y row
     * @return current visibility at this position
     */
    public boolean current(int x,int y) {
        return visible!=null && visible.current(x,y);
    }

    /** @param other donor with explicitly released current observation
     * @param own current outgoing patch
     * @param learn allow permanent exploration
     * @return augmented patch without importing any historical donor knowledge */
    public Patch share(Knowledge other,Patch own,boolean learn) {
        char[] result=own.cells().toCharArray();
        var memory=java.util.BitSet.valueOf(own.memory().toByteArray());
        for (int i=0;i<result.length;i++) {
            int x=own.left()+i%Patch.SIDE,y=own.top()+i/Patch.SIDE;
            if (x>=width || y>=height || current(x,y) || !other.current(x,y)) continue;
            char cell=other.known(x,y);
            result[i]=other.display(cell,x,y);
            memory.clear(i);
            if (learn && known(x,y)!=cell) {
                var page=writable(key(x,y));
                if (page[offset(x,y)]!='?') replacements.replaced(x,y);
                changed(x,y,page[offset(x,y)]=='?');
                page[offset(x,y)]=cell;
                dirty.add(key(x,y));
                cached=null;
            }
        }
        return new Patch(own.left(),own.top(),new String(result),ByteString.copyFrom(memory.toByteArray()),own.width(),own.height(),own.edges(),own.rememberedDoors());
    }

    /**
     * @param x lower column of bounded viewport
     * @param y lower row of bounded viewport
     * @return permitted view even if the camera is far from the player
     */
    public Patch window(int x,int y) {
        if (cached!=null && x==cached.left() && y==cached.top()) return cached;
        var cells=new StringBuilder(Patch.SIDE*Patch.SIDE);
        var memory=new BitSet();
        for (int row=y;row<y+Patch.SIDE;row++) for (int col=x;col<x+Patch.SIDE;col++) {
            char cell=known(col,row);
            if (cell!='?' && !current(col,row)) memory.set(cells.length());
            cells.append(display(cell,col,row));
        }
        var released = edges.stream().filter(edge -> edge.beside((col,row) -> current(col,row)
                && col>=x && row>=y && col<x+Patch.SIDE && row<y+Patch.SIDE)).toList();
        var marks = knownDoors.stream().filter(edge -> !edge.beside(this::current)
                && DoorPositions.inside(edge,x,y,width,height)).toList();
        cached=new Patch(x,y,cells.toString(),ByteString.copyFrom(memory.toByteArray()),width,height,released,marks);
        return cached;
    }

    /** @param symbol current or previous surface
     * @return whether the planner needs to reconsider this surface */
    private static boolean routing(char symbol) {
        return org.jadv.protocol.Surface.dynamic(symbol) || "~#fms".indexOf(symbol)>=0;
    }

    /** @param ground last observed terrain or unknown
     * @param x column
     * @param y row
     * @return the map symbol without disclosing unseen fixtures */
    private char display(char ground,int x,int y) {
        if (ground=='?' || fixtures.isEmpty()) return ground;
        char symbol=fixture(x,y);
        return symbol==0?ground:symbol;
    }
}
