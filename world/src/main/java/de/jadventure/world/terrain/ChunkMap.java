package de.jadventure.world.terrain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Terrain;

/** One simulation's bounded view of a shared, immutable terrain version. */
public final class ChunkMap implements Terrain {
    /** Materialises a valid cell at an absolute position. */
    @FunctionalInterface
    public interface Source {
        /**
         * @param x column
         * @param y row
         * @return content at the current revision
         */
        char read(int x,int y);
    }

    /** Coordinates of a technical page, independent of the width of a particular map.
     * @param plane walking plane, currently zero
     * @param column zero-based page column
     * @param row zero-based page row */
    public record Address(int plane,int column,int row) {
        /** Validate the supported plane and coordinate space.
         * @throws IllegalArgumentException on unsupported coordinates */
        public Address {
            if (plane!=0 || column<0 || row<0 || column>=1024 || row>=1024)
                throw new IllegalArgumentException("Invalid chunk");
        }

        /** Resolve a valid position.
         * @param x valid field column
         * @param y valid field row
         * @return address of the containing page */
        static Address at(int x,int y) { return new Address(0,x>>>5,y>>>5); }
    }

    /** A pending page cannot establish walkability, a visible surface or permission to enter. */
    public static final class Unavailable extends Terrain.Pending {
        /** Serialization version. */
        private static final long serialVersionUID=1L;
        /** Give the caller a retryable failure without disclosing any terrain. */
        private Unavailable() { super("Gelände noch nicht verfügbar."); }
    }

    /** The process cache invalidates a local handle without invalidating an existing reader's string. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Page {
        /** Eviction invalidates this handle, leaving only outstanding readers with the actual data. */
        volatile Block block=new Block();
        /** Only unfinished loads are exempt from eviction. */
        boolean loading=true;
    }

    /** A reader can finish with the same immutable bytes after eviction. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Block {
        /** Published after filling every valid field. */
        volatile String cells;
        /** Failed preparations can never supply data to a retry. */
        volatile boolean failed;
    }

    /** At most four pages touching one movement segment, retained only across deferred steps. */
    @lombok.NoArgsConstructor
    public static final class Motion implements AutoCloseable {
        /** Outstanding reads owned by this actor. */
        private final LinkedHashMap<Address,Block> reads=new LinkedHashMap<>();
        /** Local writer currently performing the check. */
        private ChunkMap map;
        /** An immutable source replacement discards partial results. */
        private Atlas version;
        /** True if a pending load interrupted this attempt. */
        private boolean waiting;

        /** Abandon the previous segment on cancellation, arrival or version change. */
        public void reset() {
            reads.clear();
            version=null;
        }

        /** Keep the just observed local footprint until the same tick tests movement. */
        public void resume() { waiting=true; }

        /** Finish the check while retaining only incomplete work. */
        @Override public void close() {
            map.active=null;
            map=null;
            if (!waiting) reset();
        }
    }

    /** Current movement check of this instance's single writer, only for deferred sources. */
    private Motion active;
    /** Identify sources that cannot reconstruct evicted geometry synchronously.
     * @return whether a load can span multiple attempts */
    boolean deferred() { return atlas.loader!=null; }

    /** Base content identity, independent of load completions. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private long content;

    /** Keep deferred reads separate from unrelated sight requests.
     * @param motion current actor's pending step
     * @return bounded reader scope, or null for a synchronous generator */
    Motion begin(Motion motion) {
        if (atlas.loader==null) return null;
        if (motion.version!=atlas) motion.reset();
        motion.map=this;
        motion.waiting=false;
        motion.version=atlas;
        active=motion;
        return motion;
    }

    /** A deployment owns one shared cache per immutable source version. */
    public static final class Atlas {
        /** Number of columns in metres. */
        private final int width;
        /** Number of rows in metres. */
        private final int height;
        /** Maximum number of pending and completed pages together. */
        private final int budget;
        /** Version-bound provider. */
        private final Source source;
        /** Terrain types in their version's symbol order. */
        private final List<Surface> palette;
        /** Fixed scenery bound to the same immutable geometry. */
        private final List<Obstacle> obstacles;
        /** Only pure in-memory generators may execute inline. */
        private final Executor loader;
        /** Published handles including requests already in progress. */
        private final LinkedHashMap<Address,Page> pages=new LinkedHashMap<>(16,.75f,true);
        /** Physical loads shared across simulations. */
        private long loads;
        /** Progress of deferred loads changes the availability of geometry. */
        private volatile long availability;

        /** Bind a cache to one source version.
         * @param width columns in metres
         * @param height rows in metres
         * @param budget maximum shared pages
         * @param source immutable source for this version
         * @param loader asynchronous executor for external data, null for a pure memory function
         * @throws IllegalArgumentException on invalid dimensions or budget
         */
        public Atlas(int width,int height,int budget,Source source,Executor loader) {
            this(width,height,budget,source,loader,List.of());
        }

        /** Bind the cache and its terrain definitions to the same source version.
         * @param width columns in metres
         * @param height rows in metres
         * @param budget maximum shared pages
         * @param source immutable source for this version
         * @param loader asynchronous executor for external data, null for a pure memory function
         * @param palette dynamic terrain definitions in contiguous symbol order
         * @throws IllegalArgumentException on invalid dimensions, budget or palette
         */
        public Atlas(int width,int height,int budget,Source source,Executor loader,List<Surface> palette) {
            this(width,height,budget,source,loader,palette,List.of());
        }

        /** Bind the cache, terrain definitions and fixed scenery to one version.
         * @param width columns in metres
         * @param height rows in metres
         * @param budget maximum shared pages
         * @param source immutable source for this version
         * @param loader asynchronous executor for external data, null for a pure memory function
         * @param palette dynamic terrain definitions in contiguous symbol order
         * @param obstacles fixed scenery already checked against the map bounds
         * @throws IllegalArgumentException on invalid dimensions, budget or palette
         */
        public Atlas(int width,int height,int budget,Source source,Executor loader,List<Surface> palette,List<Obstacle> obstacles) {
            if (width<1 || height<1 || width>32768 || height>32768 || budget<1)
                throw new IllegalArgumentException("Invalid grid");
            this.width=width;
            this.height=height;
            this.budget=budget;
            this.source=Objects.requireNonNull(source);
            this.loader=loader;
            this.palette=List.copyOf(palette);
            this.obstacles=List.copyOf(obstacles);
            for (int i=0;i<this.palette.size();i++) {
                if (this.palette.get(i).symbol()!=Surface.FIRST+i)
                    throw new IllegalArgumentException("Invalid terrain palette");
            }
        }

        /** Inspect shared work.
         * @return number of page preparations started */
        public synchronized long loads() { return loads; }

        /** Inspect shared occupancy.
         * @return number of in-flight and retained pages */
        public synchronized int resident() { return pages.size(); }

        /** Reserve a single load, evicting only complete pages.
         * @param address valid page address
         * @return shared page or pending handle
         * @throws Unavailable when all slots are busy */
        private synchronized Page acquire(Address address) {
            var old=pages.get(address);
            if (old!=null) return old;
            if (pages.size()==budget) {
                var unused=pages.values().iterator();
                while (unused.hasNext()) {
                    var victim=unused.next();
                    if (!victim.loading) {
                        victim.block=null;
                        unused.remove();
                        break;
                    }
                }
                if (pages.size()==budget) throw new Unavailable();
            }
            var next=new Page();
            pages.put(address,next);
            loads++;
            try {
                if (loader==null) load(address,next);
                else loader.execute(()->load(address,next));
            } catch (java.util.concurrent.RejectedExecutionException full) {
                pages.remove(address,next);
                throw new Unavailable();
            }
            return next;
        }

        /** Only memory generation is inline. External reads run on the supplied executor. Failed work may be retried.
         * @param address version-local key
         * @param next exclusive load reservation */
        private void load(Address address,Page next) {
            String result=null;
            try {
                int left=address.column*EDGE,top=address.row*EDGE;
                var cells=new char[EDGE*EDGE];
                for (int y=0;y<EDGE && top+y<height;y++)
                    for (int x=0;x<EDGE && left+x<width;x++) cells[y*EDGE+x]=source.read(left+x,top+y);
                result=new String(cells);
            } finally {
                synchronized (this) {
                    if (result==null) {
                        next.block.failed=true;
                        pages.remove(address,next);
                    }
                    else {
                        next.block.cells=result;
                        next.loading=false;
                    }
                    if (loader!=null) availability++;
                }
            }
        }
    }

    /** Immutable version pinned by this activation. */
    private Atlas atlas;
    /** Maximum local handles. */
    private final int limit;
    /** Local working set, including pending requests. */
    private final LinkedHashMap<Address,Page> pages=new LinkedHashMap<>(16,.75f,true);
    /** Local cache fills, including shared hits. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private long loads;
    /** Base generation plus deferred retries for rejected requests. */
    private long revision;

    /** Create a square layout.
     * @param size side length in metres
     * @param limit positive maximum number of chunks
     * @param source pure in-memory generator */
    public ChunkMap(int size,int limit,Source source) { this(size,size,limit,source); }

    /** Create an independent rectangle.
     * @param width columns in metres
     * @param height rows in metres
     * @param limit positive maximum number of chunks
     * @param source pure in-memory generator */
    public ChunkMap(int width,int height,int limit,Source source) {
        this(new Atlas(width,height,limit,source,null),limit);
    }

    /** Attach to one immutable terrain version.
     * @param atlas immutable source version
     * @param limit positive maximum local working set
     * @throws IllegalArgumentException on invalid size */
    public ChunkMap(Atlas atlas,int limit) {
        if (limit<1) throw new IllegalArgumentException("Invalid budget");
        this.atlas=Objects.requireNonNull(atlas);
        this.limit=limit;
    }

    @Override public int width() { return atlas.width; }
    @Override public int height() { return atlas.height; }
    @Override public List<Obstacle> obstacles() { return atlas.obstacles; }
    @Override public List<Surface> palette() { return atlas.palette; }
    @Override public Surface type(char symbol) {
        int index=symbol-Surface.FIRST;
        return index>=0 && index<atlas.palette.size()?atlas.palette.get(index):null;
    }
    @Override public long generation() { return revision+atlas.availability; }

    /** Count local pages that are still usable.
     * @return currently retained local pages */
    public int resident() { return (int)pages.values().stream().map(p->p.block).filter(b->b!=null && b.cells!=null).count(); }

    /** Include the last partial column.
     * @return number of page columns including the partial edge */
    public int columns() { return Math.ceilDiv(width(),EDGE); }

    /** Include the last partial row.
     * @return number of page rows including the partial edge */
    public int rows() { return Math.ceilDiv(height(),EDGE); }

    /** Change the local source revision without disturbing other simulations or late completions. */
    public void invalidate() {
        pages.clear();
        content++;
        revision=generation()+1;
        atlas=new Atlas(width(),height(),atlas.budget,atlas.source,atlas.loader,atlas.palette,atlas.obstacles);
    }

    /** Read or request a page without waiting for external work.
     * @param x field column
     * @param y field row
     * @return immutable page pinned by the caller's reference
     * @throws Unavailable until the source has supplied the complete page */
    private String page(int x,int y) {
        var address=Address.at(x,y);
        var block=active==null?null:active.reads.get(address);
        if (block==null || block.failed) {
            try { block=acquire(address); }
            catch (Unavailable busy) {
                if (active!=null) active.waiting=true;
                revision++;
                throw busy;
            }
            if (active!=null) {
                if (active.reads.size()==4) active.reads.pollFirstEntry();
                active.reads.put(address,block);
            }
        }
        var cells=block.cells;
        if (cells==null) {
            if (active!=null) active.waiting=true;
            throw new Unavailable();
        }
        return cells;
    }

    /** Pin a shared load under the eviction lock on a miss.
     * @param address valid page address
     * @return complete or pending block
     * @throws Unavailable if the executor or all slots are busy */
    private Block acquire(Address address) {
        var page=pages.get(address);
        var block=page==null?null:page.block;
        if (block!=null && !block.failed) return block;
        Page next;
        synchronized (atlas) {
            next=atlas.acquire(address);
            block=next.block;
        }
        if (page==null && pages.size()==limit) pages.pollFirstEntry();
        pages.put(address,next);
        loads++;
        return block;
    }

    /** Prepare at most one adjacent page in the current direction, without suppressing required reads.
     * @param from previous position
     * @param to confirmed position
     * @param spare whether the scheduler has room for optional work */
    void ahead(org.jadv.protocol.terrain.Point from,org.jadv.protocol.terrain.Point to,boolean spare) {
        if (!spare || from.equals(to)) return;
        int x=(int)to.x(),y=(int)to.y();
        double dx=to.x()-from.x(),dy=to.y()-from.y();
        double horizontal=dx==0?Double.POSITIVE_INFINITY:(((x/32+(dx>0?1:0))*32)-to.x())/dx;
        double vertical=dy==0?Double.POSITIVE_INFINITY:(((y/32+(dy>0?1:0))*32)-to.y())/dy;
        if (horizontal<=vertical) x+=dx>0?32:-32;
        if (vertical<=horizontal) y+=dy>0?32:-32;
        x&=~31;
        y&=~31;
        if (x<0 || y<0 || x>=width() || y>=height() || limit<2) return;
        try { page(x,y); }
        catch (Unavailable pending) { /* Required access will check availability again. */ }
    }

    /** Summarize cache occupancy.
     * @return aggregate counts without location details */
    String report() {
        return "Seiten "+resident()+" Zugriffe "+loads+" Verdrängt "+(loads-pages.size())
                +" Gemeinsam "+atlas.resident()+" Erzeugt "+atlas.loads();
    }

    /** {@inheritDoc}
     * @throws IndexOutOfBoundsException outside the half-open level
     * @throws Unavailable when the page cannot be served yet. Retry on a subsequent step. */
    @Override public char cell(double x,double y) {
        if (!(x>=0 && x<width() && y>=0 && y<height())) throw new IndexOutOfBoundsException("Outside map");
        return page((int)x,(int)y).charAt(((int)y&31)*EDGE+((int)x&31));
    }
}
