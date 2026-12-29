package org.jadv.client.exploration;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.QuestGuide;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;

/** North-up exploration tool. No retained images, private history, objects or selection keys. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class ExploreMap {
    /** Keep the player's colour independent of the selected terrain. */
    private static final Color GOLD = new Color(0xffd883);
    private static final Color QUEST = new Color(0xffd12e);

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
    public static Point destination(Tools.Box rect, Point centre, int x, int y) {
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
    public static void draw(Graphics2D g, Tools.Box rect, Patch display, Point player, Point centre,
                     Map<Character, Surface> surfaces, Point destination) {
        draw(g,rect,display,player,centre,surfaces,destination,List.of());
    }

    /** Draw current personal quest guides on the same permitted display. */
    public static void draw(Graphics2D g, Tools.Box rect, Patch display, Point player, Point centre,
                     Map<Character, Surface> surfaces, Point destination,List<QuestGuide> questGuides) {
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
            questMarkers(map,width,height,centre,scale,questGuides);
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
            questDirections(map,height,questGuides);
        } finally {
            map.dispose();
        }
    }

    /** A map mark denotes an already explored search area. It is independent of every actor and movement target. */
    private static void questMarkers(Graphics2D map,int width,int height,Point centre,int scale,List<QuestGuide> guides) {
        for (var guide:guides) {
            var known=guide.explored();
            if (known==null) continue;
            int x=(int)Math.round(width*.5+(known.x()-centre.x())*scale);
            int y=(int)Math.round(height*.5-(known.y()-centre.y())*scale);
            map.setColor(Color.BLACK);
            map.fillPolygon(new int[]{x-7,x,x+7,x},new int[]{y,y-7,y,y+7},4);
            map.setColor(QUEST);
            map.fillPolygon(new int[]{x-5,x,x+5,x},new int[]{y,y-5,y,y+5},4);
        }
    }

    /** Only text occupies the map margin when an area has not been personally explored. */
    private static void questDirections(Graphics2D map,int height,List<QuestGuide> guides) {
        var directions=guides.stream().map(QuestGuide::direction).filter(java.util.Objects::nonNull).distinct().toList();
        if (directions.isEmpty()) return;
        map.setFont(map.getFont().deriveFont(Font.BOLD,13f));
        int y=height-9;
        for (var direction:directions.reversed()) {
            if (y<32) break;
            String label="Questgebiet · "+switch (direction) {
                case NORTH -> "nach Norden";
                case NORTH_EAST -> "nach Nordosten";
                case EAST -> "nach Osten";
                case SOUTH_EAST -> "nach Südosten";
                case SOUTH -> "nach Süden";
                case SOUTH_WEST -> "nach Südwesten";
                case WEST -> "nach Westen";
                case NORTH_WEST -> "nach Nordwesten";
                case NEARBY -> "in der Umgebung";
                case ONWARD -> "ins nächste Gebiet";
            };
            map.setColor(new Color(TerrainTile.DARK));
            map.fillRoundRect(3,y-15,map.getFontMetrics().stringWidth(label)+12,21,6,6);
            map.setColor(QUEST);
            map.drawString(label,9,y);
            y-=22;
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
