package de.jadventure.world;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Terrain;

/** Bounded, access-ordered cache owned by one simulation. Layouts stay on the server. */
public final class ChunkMap implements Terrain {
    /** Materialises a cell at an absolute position. */
    @FunctionalInterface
    public interface Source {
        /**
         * @param x column
         * @param y row
         * @return content at the current revision
         */
        char read(int x,int y);
    }

    /** Map side length in metres. */
    private final int size;
    /** Maximum resident chunks. */
    private final int limit;
    /** Source of truth, independent of eviction. */
    private final Source source;
    /** Chunk row and column packed into an integer. */
    private final LinkedHashMap<Integer,char[]> pages=new LinkedHashMap<>(16,.75f,true);
    /** Load counter including reloads. */
    private long loads;

    /**
     * @param size side length in whole chunks, expressed in metres
     * @param limit positive maximum number of chunks
     * @param source authoritative terrain provider
     */
    public ChunkMap(int size,int limit,Source source) {
        if (size<EDGE || size%EDGE!=0 || size>32768 || limit<1) throw new IllegalArgumentException("Invalid grid");
        this.size=size;
        this.limit=limit;
        this.source=Objects.requireNonNull(source);
    }

    @Override public int width() { return size; }
    @Override public int height() { return size; }
    @Override public List<Obstacle> obstacles() { return List.of(); }

    /** @return number of resident chunks */
    public int resident() { return pages.size(); }

    /** @return number of chunks constructed */
    public long loads() { return loads; }

    /** Invalidate dependent projections in the same step. */
    private long revision;

    @Override public long generation() { return revision; }

    /** Clear derived pages when the underlying layout changes. */
    public void invalidate() { pages.clear(); revision++; }

    @Override public char cell(double x,double y) {
        if (!(x>=0 && x<size && y>=0 && y<size)) throw new IndexOutOfBoundsException("Outside map");
        int col=(int)x,row=(int)y,left=col/EDGE*EDGE,top=row/EDGE*EDGE;
        int key=top/EDGE*(size/EDGE)+left/EDGE;
        var page=pages.get(key);
        if (page==null) {
            page=new char[EDGE*EDGE];
            for (int i=0;i<page.length;i++) page[i]=source.read(left+i%EDGE,top+i/EDGE);
            if (pages.size()==limit) pages.pollFirstEntry();
            pages.put(key,page);
            loads++;
        }
        return page[(row-top)*EDGE+col-left];
    }
}
