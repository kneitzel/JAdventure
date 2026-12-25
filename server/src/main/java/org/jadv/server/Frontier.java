package org.jadv.server;

import de.jadventure.world.ChunkMap;
import java.util.List;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;

/** Server-only reference landscape. Parts can straddle any number of cache pages. */
final class Frontier {
    /** Width and depth in metres. */
    static final int SIZE=Patch.SIZE;
    /** Stable key independent of the meadow. */
    static final String ID="grenzland";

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
    static Patch window(de.jadventure.world.Knowledge knowledge,Point centre) {
        return knowledge.window(origin(centre.x()),origin(centre.y()));
    }

    /**
     * @param coordinate finite camera coordinate
     * @return clamped origin
     */
    private static int origin(double coordinate) {
        return Math.clamp((int)Math.clamp(coordinate,0,SIZE)/16*16-40,0,SIZE-Patch.SIDE);
    }

    /** No state shared across simulations. */
    private Frontier() {}

    /** @return an initially empty cache backed by the reference landscape */
    static ChunkMap create() { return new ChunkMap(SIZE,128,Frontier::terrain); }

    /**
     * @param x column
     * @param y row
     * @return deterministic content even after eviction
     */
    static char terrain(int x,int y) {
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
