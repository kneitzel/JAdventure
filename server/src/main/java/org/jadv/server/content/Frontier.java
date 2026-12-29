package org.jadv.server.content;

import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.config.ServerSettings;

/** Server-only reference landscape. Parts can straddle any number of cache pages. */
public final class Frontier {
    /** Common road linking the two initial maps. */
    public static final Point ROAD=new Point(17.5,15);
    /** Width and depth in metres. */
    public static final int SIZE=Patch.SIZE;
    /** Stable key independent of the meadow. */
    public static final String ID=ServerSettings.FRONTIER;

    /**
     * @param left first column
     * @param top first row
     * @param rows south-to-north rows of a reusable part
     */
    private record Part(int left,int top,List<String> rows) {
        /**
         * @param x column
         * @param y row
         * @return placed cell or zero outside the rectangle
         */
        char at(int x,int y) {
            int row=y-top,col=x-left;
            if (row<0 || row>=rows.size() || col<0 || col>=rows.get(row).length()) return 0;
            return rows.get(row).charAt(col);
        }
    }

    /** Reused floor plan with a southern entrance. */
    private static final List<String> HOUSE=List.of("##h##","#hhh#","#hhh#","#####");
    /** Independent of chunk boundaries. */
    private static final List<Part> PARTS=List.of(
            new Part(12,19,HOUSE),new Part(21,21,HOUSE),new Part(30,18,HOUSE),
            new Part(24,9,List.of("#")), // Screen the west entrance from the arrival road.
            new Part(25,7,List.of("#######","tttttt#","#ttttt#","#ttttt#","###t###")),
            new Part(79,18,List.of("##c##","#ccc#","#ccc#","#####")),
            new Part(94,12,List.of("##rrr","rrr#r","rrrrr","rrr##")));

    /**
     * @param knowledge personal observations only
     * @param centre camera centre
     * @return current or remembered data for the viewport
     */
    public static Patch window(de.jadventure.world.perception.Knowledge knowledge,Point centre) {
        return knowledge.window(Patch.origin(centre.x(),knowledge.width()),Patch.origin(centre.y(),knowledge.height()));
    }

    /** The immutable reference layout is shared, with a separate working set per activation. */
    private static final ChunkMap.Atlas BASE=new ChunkMap.Atlas(SIZE,SIZE,512,Frontier::terrain,null);

    /** No mutable simulation state. */
    private Frontier() {}

    /** @return an initially empty cache backed by the reference landscape */
    public static ChunkMap create() { return new ChunkMap(BASE,128); }

    /**
     * @param x column
     * @param y row
     * @return deterministic content even after eviction
     */
    public static char terrain(int x,int y) {
        if (x>=62 && x<=65) return y>=14 && y<=16 || y>=94 && y<=96 ? '=' : '~';
        for (var part : PARTS) {
            char cell=part.at(x,y);
            if (cell!=0) return cell;
        }
        if (y==15 || y==95 || x==28 || x==81) return 'w';
        if (x>=40 && x<=55 && y>=4 && y<32) {
            if (y==23 || x==47) return 'p';
            if ((x*7+y*13)%5<3) return 'f';
        }
        if (x>=112 && x<=148 && y>=5 && y<=35) return 'd';
        return 'g';
    }
}
