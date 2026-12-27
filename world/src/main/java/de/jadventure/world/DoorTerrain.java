package de.jadventure.world;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jadv.protocol.BuildKit;
import org.jadv.protocol.FieldEdge;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;
import org.jadv.protocol.Game;
import org.jadv.protocol.Surface;
import org.jadv.protocol.Terrain;

/** A terrain view with an independent, append-only set of confirmed open doors. */
final class DoorTerrain implements Terrain {
    /** Original cells, surfaces, circles and the shared door view. */
    private final Terrain base;
    /** Only doors already confirmed for this view. */
    private final Set<String> opened=new HashSet<>();
    /** Monotonic independent revision, used by terrain caches. */
    private long revision;
    /** Cached revision of the shared geometry observed by this view. */
    private long cached=-1;
    /** Geometry indexed in the existing whole-edge lookup. */
    private List<FieldEdge> edges;

    /** @param base authoritative underlying geometry */
    DoorTerrain(Terrain base) { this.base=base; }

    /** @param key stable opened door placement */
    void openDoor(String key) { if (opened.add(key)) revision++; }

    /** @param edge original placement
     * @return true for a physical door leaf */
    static boolean door(FieldEdge edge) { return BuildKit.Piece.DOOR.id().equals(edge.piece()); }

    /** @param terrain exact door view
     * @param from viewer position
     * @param edge authored door
     * @return true for an unobstructed approach to the handle */
    static boolean reachable(Terrain terrain,Point from,FieldEdge edge) {
        var point=edge.centre();
        if (Navigation.distance(from,point)>Game.REACH) return false;
        // Stop short of the target leaf so it does not block its own handle.
        var toward=new Point(point.x()+(from.x()-point.x())*.01,point.y()+(from.y()-point.y())*.01);
        return toward.x()>=0 && toward.y()>=0 && toward.x()<terrain.width() && toward.y()<terrain.height()
                && new Navigation(terrain,0,List.of()).reached(from,toward,Game.REACH);
    }

    /** @param edge authored placement
     * @return opened physical leaf at the same coordinate */
    private static FieldEdge open(FieldEdge edge) {
        return new FieldEdge(edge.id(),edge.x(),edge.y(),edge.turns(),edge.piece(),false,false);
    }

    @Override public long generation() { return base.generation()+revision; }
    @Override public int width() { return base.width(); }
    @Override public int height() { return base.height(); }
    @Override public char cell(double x,double y) { return base.cell(x,y); }
    @Override public List<Obstacle> obstacles() { return base.obstacles(); }
    @Override public Surface type(char symbol) { return base.type(symbol); }
    @Override public List<Surface> palette() { return base.palette(); }

    @Override public List<FieldEdge> edges() {
        if (opened.isEmpty()) return base.edges();
        long generation=generation();
        if (edges==null || cached!=generation) {
            var projection=base.edges().stream().map(edge->door(edge) && opened.contains(edge.id())?open(edge):edge).toList();
            edges=FieldEdge.checked(projection,width(),height());
            cached=generation;
        }
        return edges;
    }

    @Override public boolean open(int left,int bottom,int right,int top) {
        return base.open(left,bottom,right,top) && !edgeCover(left,bottom,right,top);
    }
}
