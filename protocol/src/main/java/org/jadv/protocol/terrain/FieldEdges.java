package org.jadv.protocol.terrain;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.RandomAccess;

/** Immutable placements with flattened segments for swept movement and visibility checks. */
final class FieldEdges extends AbstractList<FieldEdge> implements RandomAccess {
    /** Ordered placements for serialization and the editor. */
    private final List<FieldEdge> placements;
    /** Exact movement edges, independent of terrain cells. */
    private final List<FieldEdge.Segment> movement;
    /** Exact optical edges, independent of terrain cells. */
    private final List<FieldEdge.Segment> sight;

    /**
     * @param source validated identifiers and model kinds
     * @param width map width
     * @param height map height
     */
    FieldEdges(List<FieldEdge> source, int width, int height) {
        placements = List.copyOf(source);
        if (placements.size() > FieldEdge.LIMIT) throw new IllegalArgumentException("Zu viele Wandbauteile");
        var ids = new HashSet<String>();
        var structural = new HashSet<FieldEdge.Segment>();
        var moves = new ArrayList<FieldEdge.Segment>();
        var rays = new ArrayList<FieldEdge.Segment>();
        for (var edge : placements) {
            if (!ids.add(edge.id())) throw new IllegalArgumentException("Doppeltes Wandbauteil: " + edge.id());
            var model = BuildKit.Piece.find(edge.piece());
            for (var segment : edge.segments()) {
                if (segment.x() < 0 || segment.y() < 0 || segment.right() > width || segment.top() > height) {
                    throw new IllegalArgumentException("Wandbauteil außerhalb der Karte: " + edge.id());
                }
                if ((FieldEdge.structural(model) || model == BuildKit.Piece.PASSAGE) && !structural.add(segment))
                    throw new IllegalArgumentException("Überlagerte Wände oder Durchgänge: " + edge.id());
                if (edge.blocksMovement()) moves.add(segment);
                if (edge.blocksSight()) rays.add(segment);
            }
        }
        movement = List.copyOf(moves);
        sight = List.copyOf(rays);
    }

    /**
     * @param terrain owner of the edge placements
     * @return normalized geometry, or null when the terrain has no edges
     */
    static FieldEdges of(Terrain terrain) {
        var edges = terrain.edges();
        if (edges.isEmpty()) return null;
        return edges instanceof FieldEdges indexed ? indexed : new FieldEdges(edges, terrain.width(), terrain.height());
    }

    /**
     * @param index placement in source order
     * @return immutable placement
     */
    @Override public FieldEdge get(int index) { return placements.get(index); }

    /** @return number of placements */
    @Override public int size() { return placements.size(); }

    /**
     * @param left first cell column
     * @param bottom first cell row
     * @param right last cell column
     * @param top last cell row
     * @return whether an optical edge could touch this rectangle of cells
     */
    boolean covers(int left, int bottom, int right, int top) {
        for (var segment : sight) {
            if (segment.x() <= right + 1 && segment.right() >= left
                    && segment.y() <= top + 1 && segment.top() >= bottom) return true;
        }
        return false;
    }

    /**
     * @param from first centre
     * @param to final centre
     * @param radius moving disc radius or zero for a ray
     * @param optical true for sight or false for movement
     * @return whether an applicable edge touches the sweep, including at a corner
     */
    boolean blocks(Point from, Point to, double radius, boolean optical) {
        for (var edge : optical ? sight : movement) {
            if (touches(edge, from, to, radius)) return true;
        }
        return false;
    }

    /**
     * @param segment unit edge
     * @param from first centre
     * @param to final centre
     * @param radius clearance around the moving point
     * @return whether the sweep intersects the capsule of the exact segment
     */
    private static boolean touches(FieldEdge.Segment segment, Point from, Point to, double radius) {
        double left = segment.x(), right = segment.right(), bottom = segment.y(), top = segment.top();
        double minX = Math.min(from.x(), to.x()), maxX = Math.max(from.x(), to.x());
        double minY = Math.min(from.y(), to.y()), maxY = Math.max(from.y(), to.y());
        if (maxX < left-radius || minX > right+radius || maxY < bottom-radius || minY > top+radius) return false;
        if (segment.vertical()) { left -= radius; right += radius; }
        else { bottom -= radius; top += radius; }
        if (maxX>=left && minX<=right && maxY>=bottom && minY<=top) {
            double dx = to.x() - from.x(), dy = to.y() - from.y();
            if (Math.abs(dx * (bottom + top - 2 * from.y()) - dy * (left + right - 2 * from.x()))
                    <= Math.abs(dx) * (top - bottom) + Math.abs(dy) * (right - left)) return true;
        }
        return radius > 0 && (near(from, to, segment.x(), segment.y(), radius)
                || near(from, to, segment.right(), segment.top(), radius));
    }

    /**
     * @param from first centre
     * @param to final centre
     * @param x end cap centre column
     * @param y end cap centre row
     * @param radius end cap radius
     * @return whether the sweep touches the end cap
     */
    private static boolean near(Point from, Point to, int x, int y, double radius) {
        double dx = to.x() - from.x(), dy = to.y() - from.y();
        double squared = dx * dx + dy * dy;
        double t = squared == 0 ? 0 : Math.clamp(((x - from.x()) * dx + (y - from.y()) * dy) / squared, 0, 1);
        double cx = from.x() - x + dx * t, cy = from.y() - y + dy * t;
        return cx * cx + cy * cy <= radius * radius;
    }
}
