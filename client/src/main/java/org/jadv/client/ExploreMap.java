package org.jadv.client;

import org.jadv.protocol.FieldEdge;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;
import org.jadv.protocol.Surface;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Locale;
import java.util.Map;

/** North-up exploration tool. No retained images, private history, objects or selection keys. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
final class ExploreMap {
    /** Keep the player's colour independent of the selected terrain. */
    private static final Color GOLD = new Color(0xffd883);

    /** Return the size of one projected field.
     * @param rect available map body
     * @return design units per metre
     */
    private static int scale(Tools.Box rect) {
        return Math.max(2, Math.min(rect.width(), rect.height()) / 64);
    }

    /** Invert the exact raster placement including rounding. Unknown terrain remains selectable.
     * @param rect visible tool body
     * @param centre camera centre
     * @param x design column
     * @param y design row in the same coordinates as the body
     * @return selected cell centre or null outside the tool
     */
    static Point destination(Tools.Box rect, Point centre, int x, int y) {
        if (!rect.contains(x, y) || centre == null) return null;
        int scale = scale(rect);
        long left = rect.x() + Math.round(rect.width() * .5 - centre.x() * scale);
        long south = rect.y() + Math.round(rect.height() * .5 + centre.y() * scale);
        return new Point(Math.floorDiv(x - left, scale) + .5, Math.floorDiv(south - 1 - y, scale) + .5);
    }

    /**
     * Paint the same window as the personal scene, with no interpolation into unknown fields.
     * @param g overlay graphics in design units
     * @param rect available tool body, excluding the title bar
     * @param display current authorised window, or null after withdrawal
     * @param player confirmed position, or null without an active visit
     * @param centre camera centre
     * @param surfaces immutable terrain versions for this visit
     * @param destination latest local intention or confirmed goal, null when stopped
     */
    static void draw(Graphics2D g, Tools.Box rect, Patch display, Point player, Point centre,
                     Map<Character, Surface> surfaces, Point destination) {
        int width = rect.width(), height = rect.height();
        if (width <= 0 || height <= 0) return;
        var map = (Graphics2D) g.create(rect.x(), rect.y(), width, height);
        try {
            map.setColor(new Color(TerrainTile.DARK));
            if (display == null || player == null || centre == null) {
                map.fillRect(0, 0, width, height);
                return;
            }
            int scale = scale(rect);
            int left = (int) Math.round(width * .5 + (display.left() - centre.x()) * scale);
            int top = (int) Math.round(height * .5 - (display.top() + Patch.SIDE - centre.y()) * scale);
            // Paint each terrain pixel once so a translucent map preserves the selected opacity.
            var margin = new java.awt.geom.Area(new java.awt.Rectangle(width, height));
            margin.subtract(new java.awt.geom.Area(new java.awt.Rectangle(left, top, Patch.SIDE * scale, Patch.SIDE * scale)));
            map.fill(margin);
            var image = new BufferedImage(Patch.SIDE, Patch.SIDE, BufferedImage.TYPE_INT_RGB);
            for (int i = 0; i < display.cells().length(); i++) {
                var tile = TerrainTile.read(display, i, surfaces);
                image.setRGB(i % Patch.SIDE, Patch.SIDE - 1 - i / Patch.SIDE,
                        tile == null ? TerrainTile.DARK : tile.colour());
            }
            map.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            map.drawImage(image, left, top, Patch.SIDE * scale, Patch.SIDE * scale, null);
            map.setColor(new Color(0xb9c0c3));
            for (var mark : display.rememberedDoors()) drawEdge(map,display,mark,left,top,scale);
            for (var edge : display.edges()) {
                map.setColor(new Color(edge.blocksMovement() || edge.blocksSight() ? 0x362920 : 0x937244));
                for (var segment : edge.segments()) drawEdge(map,display,segment,left,top,scale);
            }
            if (destination != null) {
                int dx = (int) Math.round(width * .5 + (destination.x() - centre.x()) * scale);
                int dy = (int) Math.round(height * .5 - (destination.y() - centre.y()) * scale);
                map.setColor(Color.BLACK);
                map.drawOval(dx - 8, dy - 8, 16, 16);
                map.setColor(GOLD);
                map.drawOval(dx - 7, dy - 7, 14, 14);
                map.drawOval(dx - 6, dy - 6, 12, 12);
            }
            int x = (int) Math.round(width * .5 + (player.x() - centre.x()) * scale);
            int y = (int) Math.round(height * .5 - (player.y() - centre.y()) * scale);
            if (x >= 0 && x < width && y >= 0 && y < height) {
                map.setColor(Color.BLACK);
                map.fillOval(x - 5, y - 5, 11, 11);
                map.setColor(GOLD);
                map.fillOval(x - 3, y - 3, 7, 7);
            } else {
                String label = String.format(Locale.GERMANY, "Du  %.1f / %.1f", player.x(), player.y());
                map.setFont(map.getFont().deriveFont(Font.BOLD, 13f));
                map.setColor(new Color(TerrainTile.DARK));
                map.fillRoundRect(3, 3, map.getFontMetrics().stringWidth(label) + 12, 21, 6, 6);
                map.setColor(GOLD);
                map.drawString(label, 9, 18);
            }
        } finally {
            map.dispose();
        }
    }

    /**
     * @param map exploration overlay
     * @param display current release coordinates
     * @param segment original world edge
     * @param left map window minimum screen column
     * @param top map window minimum screen row
     * @param scale pixels per cell
     */
    private static void drawEdge(Graphics2D map,Patch display,FieldEdge.Segment segment,int left,int top,int scale) {
        int x1=left+(segment.x()-display.left())*scale;
        int y1=top+(display.top()+Patch.SIDE-segment.y())*scale;
        int x2=left+(segment.right()-display.left())*scale;
        int y2=top+(display.top()+Patch.SIDE-segment.top())*scale;
        map.drawLine(x1,y1,x2,y2);
    }

}
