package de.jadventure.world;

import java.util.List;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Fully remembered synthetic ground for comparisons with the original planner.
 * @param name test case
 * @param width columns
 * @param height rows
 * @param radius moving footprint
 * @param from initial centre
 * @param goal requested centre */
record Course(String name,int width,int height,double radius,Point from,Point goal) implements Terrain {
    /** Fixtures are loaded once, before any measurement. */
    private static final List<Obstacle> MEADOW=Game.meadow().obstacles();

    /** Common route in metres across five chunks.
     * @param name case label
     * @param radius footprint radius */
    private Course(String name,double radius) {
        this(name,160,65,radius,new Point(5.5,15.5),new Point(150.5,15.5));
    }

    /** Build the comparison matrix.
     * @return same ordered inputs for all variants */
    static List<Course> examples() {
        return List.of(new Course("meadow",Game.meadow().width(),Game.meadow().height(),.43,
                        new Point(18,10),new Point(27,10)),
                new Course("open",4096,4096,.43,new Point(3.5,15.5),new Point(260.5,15.5)),
                new Course("village",.43),new Course("small",.3),new Course("large",.65),
                new Course("bridge",.43),new Course("lake",.43),new Course("wall",.43));
    }

    /** Keep the reference obstacles identical across runs.
     * @return original circular fixtures only in the meadow case */
    @Override public List<Obstacle> obstacles() {
        return name.equals("meadow")?MEADOW:List.of();
    }

    /** Look up a synthetic surface.
     * @param x horizontal coordinate
     * @param y depth
     * @return fixed, known symbol */
    @Override public char cell(double x,double y) {
        int col=(int)x,row=(int)y;
        return switch (name) {
            case "village" -> col>16 && col%16>=8 && col%16<14 && row%12<8?'#':'g';
            case "small","large" -> col==64 && row!=15 && row<22?'~':'g';
            case "bridge" -> col>=28 && col<120?(row>=14 && row<=16?'=':'~'):'g';
            case "lake" -> col>=44 && col<112 && row<47?'~':'g';
            case "wall" -> col==63?'#':'g';
            default -> 'g';
        };
    }
}
