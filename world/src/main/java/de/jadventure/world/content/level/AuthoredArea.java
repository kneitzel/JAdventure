package de.jadventure.world.content.level;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Closed level-local geometry used for protection, roaming and portal placement. */
public sealed interface AuthoredArea permits AuthoredArea.Circle,AuthoredArea.Polygon {
    /** Rounding tolerance in metres at an authored boundary. */
    double EPSILON=1e-8;

    /** @param point local position @return distance to the closed area in metres */
    double distance(Point point);

    /** @param from segment start @param to segment end @return distance to the closed area in metres */
    double distance(Point from,Point to);

    /** @param ground level dimensions @return whether the full area fits its map */
    boolean on(Terrain ground);

    /** @return enclosing level-local rectangle */
    Bounds bounds();

    /**
     * @param from current centre
     * @param to next centre
     * @param radius moving footprint in metres
     * @return whether the complete movement fits inside the area
     */
    boolean permits(Point from,Point to,double radius);

    /** @param minX left @param minY near edge @param maxX right @param maxY far edge */
    record Bounds(double minX,double minY,double maxX,double maxY) {
        /** @return centre of the enclosing rectangle */
        public Point centre() { return new Point((minX+maxX)/2,(minY+maxY)/2); }
    }

    /** @param point local position @return whether the point is within or on the area's boundary */
    default boolean contains(Point point) { return distance(point)<=EPSILON; }

    /**
     * @param from segment start
     * @param to segment end
     * @param radius radius of the moving footprint
     * @return whether the swept footprint touches the closed area
     */
    default boolean crosses(Point from,Point to,double radius) { return distance(from,to)<=radius+EPSILON; }

    /** @param other another area in the same level @return nearest distance between the two areas in metres */
    default double distance(AuthoredArea other) {
        return switch (this) {
            case Circle circle -> Math.max(0,other.distance(circle.centre())-circle.radius());
            case Polygon polygon -> {
                double nearest=Double.POSITIVE_INFINITY;
                var vertices=polygon.vertices();
                for (int i=0;i<vertices.size();i++) {
                    nearest=Math.min(nearest,other.distance(vertices.get(i),vertices.get((i+1)%vertices.size())));
                    if (nearest<=EPSILON) break;
                }
                // Edges cannot detect a second area that fits entirely inside the polygon.
                if (nearest>EPSILON && switch (other) {
                    case Circle circle -> contains(circle.centre());
                    case Polygon enclosed -> contains(enclosed.vertices().getFirst());
                }) nearest=0;
                yield nearest;
            }
        };
    }

    /**
     * @param fields circle, rectangle or polygon fields, possibly part of an NPC placement
     * @return the selected shape in level metres
     * @throws IllegalArgumentException on missing, competing or invalid geometry
     */
    static AuthoredArea read(JsonNode fields) {
        boolean circle=fields.has("center") || fields.has("radius");
        boolean rectangle=fields.has("rect");
        boolean polygon=fields.has("polygon");
        if ((circle?1:0)+(rectangle?1:0)+(polygon?1:0)!=1) {
            throw new IllegalArgumentException("Genau eine Flächenform erforderlich.");
        }
        if (circle) return new Circle(coordinate(fields.path("center")),number(fields.path("radius")));
        if (rectangle) return rectangle(fields.path("rect"));
        var vertices=new ArrayList<Point>();
        for (var point:fields.path("polygon")) vertices.add(coordinate(point));
        return new Polygon(vertices);
    }

    /**
     * @param bounds minimum x and z, then maximum x and z
     * @return closed rectangle as a polygon
     * @throws IllegalArgumentException for reversed or empty bounds
     */
    static AuthoredArea rectangle(JsonNode bounds) {
        if (!bounds.isArray() || bounds.size()!=4) throw new IllegalArgumentException("Ungültiges Rechteck.");
        double left=number(bounds.get(0)), top=number(bounds.get(1));
        double right=number(bounds.get(2)), bottom=number(bounds.get(3));
        if (left>=right || top>=bottom) throw new IllegalArgumentException("Leeres oder umgekehrtes Rechteck.");
        return new Polygon(List.of(new Point(left,top),new Point(right,top),new Point(right,bottom),new Point(left,bottom)));
    }

    /**
     * @param value exact authored x/z pair, or a point optionally bearing a heading
     * @return finite level-local position
     * @throws IllegalArgumentException on an invalid point
     */
    static Point coordinate(JsonNode value) {
        if (value.isObject()) value=value.path("position");
        if (!value.isArray() || value.size()!=2) throw new IllegalArgumentException("Ungültige Koordinate.");
        return new Point(number(value.get(0)),number(value.get(1)));
    }

    /** @param value authored number @return finite double in runtime metres */
    static double number(JsonNode value) {
        double number=value.doubleValue();
        if (!value.isNumber() || !Double.isFinite(number)) throw new IllegalArgumentException("Endliche Zahl erforderlich.");
        return number;
    }

    /** A disk, or a stationary placement when its radius is zero.
     * @param centre local origin @param radius extent in metres */
    record Circle(Point centre,double radius) implements AuthoredArea {
        /** @param centre local origin @param radius non-negative extent */
        public Circle {
            if (!(radius>=0) || !Double.isFinite(radius)) throw new IllegalArgumentException("Ungültiger Radius.");
        }

        @Override public double distance(Point point) { return Math.max(0,Math.hypot(point.x()-centre.x(),point.y()-centre.y())-radius); }
        @Override public double distance(Point from,Point to) { return Math.max(0,pointSegment(centre,from,to)-radius); }
        @Override public boolean on(Terrain ground) {
            return centre.x()-radius>=0 && centre.y()-radius>=0
                    && centre.x()+radius<=ground.width() && centre.y()+radius<=ground.height();
        }

        @Override public Bounds bounds() {
            return new Bounds(centre.x()-radius,centre.y()-radius,centre.x()+radius,centre.y()+radius);
        }

        @Override public boolean permits(Point from,Point to,double footprint) {
            if (radius==0) return contains(from) && contains(to);
            return Math.max(Math.hypot(from.x()-centre.x(),from.y()-centre.y()),
                    Math.hypot(to.x()-centre.x(),to.y()-centre.y()))+footprint<=radius+EPSILON;
        }
    }

    /** Closed polygon with an even-odd interior.
     * @param vertices ordered corners, with an implicit closing edge */
    record Polygon(List<Point> vertices) implements AuthoredArea {
        /** @param vertices polygon corners */
        public Polygon {
            vertices=List.copyOf(vertices);
            if (vertices.size()<3) throw new IllegalArgumentException("Polygon benötigt mindestens drei Ecken.");
            double area=0;
            var origin=vertices.getFirst();
            for (int i=1;i<vertices.size()-1;i++) area+=orientation(origin,vertices.get(i),vertices.get(i+1));
            if (Math.abs(area)<=EPSILON) throw new IllegalArgumentException("Polygon ohne Fläche.");
            for (int i=0;i<vertices.size();i++) {
                if (vertices.get(i).equals(vertices.get((i+1)%vertices.size()))) {
                    throw new IllegalArgumentException("Polygon mit doppelter benachbarter Ecke.");
                }
            }
        }

        @Override public double distance(Point point) {
            double nearest=Double.POSITIVE_INFINITY;
            boolean inside=false;
            for (int i=0;i<vertices.size();i++) {
                var a=vertices.get(i);
                var b=vertices.get((i+1)%vertices.size());
                nearest=Math.min(nearest,pointSegment(point,a,b));
                if ((a.y()>point.y())!=(b.y()>point.y())
                        && point.x()<a.x()+(point.y()-a.y())*(b.x()-a.x())/(b.y()-a.y())) inside=!inside;
            }
            return inside ? 0 : nearest;
        }

        @Override public double distance(Point from,Point to) {
            if (contains(from) || contains(to)) return 0;
            double nearest=Double.POSITIVE_INFINITY;
            for (int i=0;i<vertices.size();i++) {
                var a=vertices.get(i);
                var b=vertices.get((i+1)%vertices.size());
                nearest=Math.min(nearest,segments(a,b,from,to));
                if (nearest<=EPSILON) return 0;
            }
            return nearest;
        }

        @Override public boolean on(Terrain ground) {
            var bounds=bounds();
            return bounds.minX>=0 && bounds.minY>=0 && bounds.maxX<=ground.width() && bounds.maxY<=ground.height();
        }

        @Override public Bounds bounds() {
            double minX=Double.POSITIVE_INFINITY,minY=minX,maxX=Double.NEGATIVE_INFINITY,maxY=maxX;
            for (var point:vertices) {
                minX=Math.min(minX,point.x());
                minY=Math.min(minY,point.y());
                maxX=Math.max(maxX,point.x());
                maxY=Math.max(maxY,point.y());
            }
            return new Bounds(minX,minY,maxX,maxY);
        }

        @Override public boolean permits(Point from,Point to,double radius) {
            if (!contains(from) || !contains(to)) return false;
            for (int i=0;i<vertices.size();i++) {
                double distance=segments(vertices.get(i),vertices.get((i+1)%vertices.size()),from,to);
                if (distance<Math.max(EPSILON,radius-EPSILON)) return false;
            }
            return true;
        }
    }

    /**
     * @param a first start
     * @param b first end
     * @param c second start
     * @param d second end
     * @return minimum distance between the closed segments
     */
    private static double segments(Point a,Point b,Point c,Point d) {
        if (opposite(orientation(a,b,c),orientation(a,b,d)) && opposite(orientation(c,d,a),orientation(c,d,b))) return 0;
        return Math.min(Math.min(pointSegment(a,c,d),pointSegment(b,c,d)),Math.min(pointSegment(c,a,b),pointSegment(d,a,b)));
    }

    /** @param a segment start @param b segment end @param point test point @return signed twice-triangle area */
    private static double orientation(Point a,Point b,Point point) {
        return (b.x()-a.x())*(point.y()-a.y())-(b.y()-a.y())*(point.x()-a.x());
    }

    /** @param a first orientation @param b second orientation @return whether their signs are strictly opposed */
    private static boolean opposite(double a,double b) { return a<0 && b>0 || a>0 && b<0; }

    /** @param point local point @param a segment start @param b segment end @return shortest distance in metres */
    private static double pointSegment(Point point,Point a,Point b) {
        double x=b.x()-a.x(), y=b.y()-a.y();
        double square=x*x+y*y;
        double t=square==0 ? 0 : Math.clamp(((point.x()-a.x())*x+(point.y()-a.y())*y)/square,0,1);
        return Math.hypot(point.x()-a.x()-x*t,point.y()-a.y()-y*t);
    }
}
