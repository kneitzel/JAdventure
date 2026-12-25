package de.jadventure.world;

import com.google.protobuf.ByteString;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;
import org.jadv.protocol.Terrain;

/** One character's last observed fixed surfaces in one instance. Never contains actors or loose pieces. */
public final class Knowledge {
    /** Number of columns in the storage addressing scheme, independent of world size. */
    private static final int COLUMNS=32768/Terrain.EDGE;
    /** Fixed cells indexed by page. */
    private final Map<Integer,char[]> pages=new HashMap<>();
    /** Pages changed since the last successful transaction. */
    private final Set<Integer> dirty=new HashSet<>();
    /** Increment only when the planner may need to reconsider a segment. */
    private long barriers;
    /** Current rather than remembered cells, relative to the observation bounds. */
    private final BitSet visible=new BitSet();
    /** Width of the current observation rectangle. */
    private int stride;
    /** First column, first row and exclusive last row of the observation rectangle. */
    private int left,top,bottom;
    /** Last observed position. */
    private Point eye;
    /** Last observed sight range, including changes while stationary. */
    private double radius=-1;
    /** Revision of the map at the last observation. */
    private long revision=-1;
    /** Fixed visual overlay for observed terrain. Never stored in the exploration pages. */
    private java.util.List<org.jadv.protocol.Obstacle> fixtures=java.util.List.of();
    /** Last sent region, invalidated on movement or geometry change. */
    private Patch cached;

    /** @param saved stored fixed cells by page number */
    public Knowledge(Map<Integer,String> saved) {
        saved.forEach((key,value)->{
            if (key<0 || key>=COLUMNS*COLUMNS || value.length()!=Terrain.EDGE*Terrain.EDGE
                    || !value.matches("[a-zA-Z~=.#?\ue000-\uf8ff]+")) throw new IllegalArgumentException("Invalid exploration");
            pages.put(key,value.toCharArray());
        });
    }

    /**
     * @param terrain authoritative map
     * @return whether a critical change requires an immediate observation
     */
    boolean outdated(Terrain terrain) { return revision!=terrain.generation(); }

    /** @return change count for newly observed obstructions */
    long barriers() { return barriers; }

    /**
     * @param terrain authoritative dimensions and immutable meadow fixtures
     * @return planner input with optimistic unknown surfaces and no unseen blockers
     */
    Terrain routeMap(Terrain terrain) {
        // The small meadow has fixed circular shapes. Use only those already discovered.
        var scenery=terrain.obstacles().stream().filter(this::discovered).toList();
        return new Terrain() {
            @Override public java.util.List<org.jadv.protocol.Surface> palette() { return terrain.palette(); }
            @Override public org.jadv.protocol.Surface type(char symbol) { return terrain.type(symbol); }
            @Override public int width() { return terrain.width(); }
            @Override public int height() { return terrain.height(); }
            @Override public java.util.List<org.jadv.protocol.Obstacle> obstacles() { return scenery; }
            @Override public char cell(double x,double y) {
                char cell=known((int)x,(int)y);
                return cell=='?'?'g':cell;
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
                if (Sight.covers(obstacle,x,y) && known(x,y)!='?') return true;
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

    /** Called under the session lock after commit. */
    public void saved() { dirty.clear(); }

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
        for (var obstacle:fixtures) {
            if (Sight.covers(obstacle,x,y)) {
                return switch (obstacle.kind()) {
                    case "pond" -> '~';
                    case "pine" -> 'f';
                    case "stump" -> 's';
                    case "marker" -> 'm';
                    default -> '#';
                };
            }
        }
        return 0;
    }

    /**
     * @param map authoritative geometry
     * @param from character position, independent of camera
     * @param sight observer attributes
     */
    public void observe(Terrain map,Point from,Sight sight) {
        if (from.equals(eye) && revision==map.generation() && radius==sight.metres()) return;
        radius=sight.metres();
        eye=from;
        revision=map.generation();
        fixtures=map.obstacles();
        cached=null;
        visible.clear();
        left=Math.max(0,(int)(from.x()-sight.metres()));
        top=Math.max(0,(int)(from.y()-sight.metres()));
        int right=Math.min(map.width(),1+(int)(from.x()+sight.metres()));
        bottom=Math.min(map.height(),1+(int)(from.y()+sight.metres()));
        stride=right-left;
        for (int y=top;y<bottom;y++) for (int x=left;x<right;x++) {
            if (!sight.sees(map,from,x,y)) continue;
            visible.set((y-top)*stride+x-left);
            int k=key(x,y),i=offset(x,y);
            var cells=pages.computeIfAbsent(k,ignored->{
                var empty=new char[Terrain.EDGE*Terrain.EDGE];
                Arrays.fill(empty,'?');
                return empty;
            });
            char symbol=map.cell(x,y);
            if (cells[i]!=symbol) {
                if (routing(symbol) || routing(cells[i]) || cells[i]=='?' && fixture(x,y)!=0) barriers++;
                cells[i]=symbol;
                dirty.add(k);
            }
        }
    }

    /**
     * @param x column
     * @param y row
     * @return last observed value or a content-free placeholder
     */
    public char known(int x,int y) {
        if (x<0 || y<0 || x>=32768 || y>=32768) return '?';
        var cells=pages.get(key(x,y));
        return cells==null?'?':cells[offset(x,y)];
    }

    /**
     * @param x column
     * @param y row
     * @return current visibility at this position
     */
    public boolean current(int x,int y) {
        return x>=left && x<left+stride && y>=top && y<bottom && visible.get((y-top)*stride+x-left);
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
            if (current(x,y) || !other.current(x,y)) continue;
            char cell=other.known(x,y);
            result[i]=other.display(cell,x,y);
            memory.clear(i);
            if (learn && known(x,y)!=cell) {
                var page=pages.computeIfAbsent(key(x,y),ignored->{
                    char[] empty=new char[Terrain.EDGE*Terrain.EDGE];
                    Arrays.fill(empty,'?');
                    return empty;
                });
                page[offset(x,y)]=cell;
                dirty.add(key(x,y));
                cached=null;
                barriers++;
            }
        }
        return new Patch(own.left(),own.top(),new String(result),ByteString.copyFrom(memory.toByteArray()));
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
        cached=new Patch(x,y,cells.toString(),ByteString.copyFrom(memory.toByteArray()));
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
