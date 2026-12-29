package org.jadv.editor;

import de.jadventure.world.adapter.file.WorldCatalog.Part;
import javafx.geometry.Point2D;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import org.jadv.editor.model.WorldDraft;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

import static java.lang.Math.*;
import static org.jadv.editor.model.WorldDraft.*;
import static org.jadv.terrainfx.TerrainPaint.disc;
import static org.jadv.terrainfx.TerrainPaint.ground;

/** Top-down map preview. World Y increases upward, just as in the game camera. */
final class Atlas extends Canvas {
    /** Label and ruler margin. */
    private static final double PAD=32;
    /** Current source. */
    private final WorldDraft draft;
    /** Pixels per world unit. */
    private double unit;
    /** Left map edge. */
    private double left;
    /** Bottom map edge. */
    private double bottom;
    /** Map width in cells. */
    private int columns;
    /** Map height in cells. */
    private int rows;
    /** Cursor location. */
    Point hover;
    /** Active part for rollover feedback. */
    String brush;
    /** Active point for placement feedback. */
    Pin selected;
    /** Active wall tool, or null when placing parts or other objects. */
    BuildKit.Piece edgeBrush;
    /** Current orientation of the active edge brush. */
    int turns;
    /** Whether a click removes an existing placement. */
    boolean erasingEdge;
    /** Current candidate or exact eraser target. */
    FieldEdge edgeHover;
    /** Slot grid switch. */
    boolean grid=true;

    /** Binds one drawing surface to a document.
     * @param draft editable world
     */
    Atlas(WorldDraft draft) {
        this.draft=draft;
        setId("atlas");
    }

    /** Fits the document into the viewport or enlarges it with scrolling.
     * @param width available pixels
     * @param height available pixels
     * @param zoom requested magnification
     */
    void fit(double width,double height,double zoom) {
        rows=draft.map().layout().size()*draft.height();
        columns=draft.map().layout().getFirst().size()*draft.width();
        unit=max(4,min((width-2*PAD)/columns,(height-2*PAD)/rows)*zoom);
        setWidth(ceil(max(width-1,columns*unit+2*PAD)));
        setHeight(ceil(max(height-1,rows*unit+2*PAD)));
        left=(getWidth()-columns*unit)/2;
        bottom=(getHeight()+rows*unit)/2;
        draw();
    }

    /** Converts map coordinates to pixels.
     * @param p world point
     * @return location on the canvas
     */
    Point2D pixel(Point p) { return new Point2D(left+p.x()*unit,bottom-p.y()*unit); }

    /** Snaps positions to cell centres for click placement.
     * @param x local horizontal pixel
     * @param y local vertical pixel
     * @return cell centre or null outside the map
     */
    Point cell(double x,double y) {
        double u=floor((x-left)/unit), v=floor((bottom-y)/unit);
        return u>=0 && u<columns && v>=0 && v<rows ? new Point(u+.5,v+.5) : null;
    }

    /**
     * @param x local horizontal pixel
     * @param y local vertical pixel
     * @return edge preview at the nearest matching grid edge, or null outside the map
     */
    FieldEdge candidate(double x, double y) {
        double u = (x-left)/unit, v = (bottom-y)/unit;
        if (u<-.25 || u>columns+.25 || v<-.25 || v>rows+.25) return null;
        int col = (int)round(u), row = (int)round(v);
        if (edgeBrush != BuildKit.Piece.WALL_CORNER) {
            if (turns%2==0) col = clamp((int)floor(u), 0, columns-1) + (turns==2 ? 1 : 0);
            else row = clamp((int)floor(v), 0, rows-1) + (turns==3 ? 1 : 0);
        }
        boolean closed = FieldEdge.structural(edgeBrush);
        var edge = new FieldEdge("preview", col, row, turns, edgeBrush.id(), closed, closed);
        for (var segment : edge.segments()) {
            if (segment.x()<0 || segment.y()<0 || segment.right()>columns || segment.top()>rows) return null;
        }
        return edge;
    }

    /**
     * @param x local horizontal pixel
     * @param y local vertical pixel
     * @return nearest placed edge, favouring the topmost when models overlap
     */
    FieldEdge hitEdge(double x, double y) {
        return hitEdge(x,y,false);
    }

    /** Finds the door behind a decorative frame in the secondary edit action.
     * @param x local horizontal pixel
     * @param y local vertical pixel
     * @return nearest placed door, if any
     */
    FieldEdge hitDoor(double x, double y) {
        return hitEdge(x,y,true);
    }

    /** @param x local horizontal pixel @param y local vertical pixel @param doorsOnly exclude all other pieces
     * @return nearest eligible edge, favouring the topmost when models overlap */
    private FieldEdge hitEdge(double x, double y, boolean doorsOnly) {
        double u = (x-left)/unit, v = (bottom-y)/unit;
        double best = min(.35, 12/unit);
        FieldEdge hit = null;
        for (var edge : draft.map().edges()) {
            if (doorsOnly && !edge.piece().equals(BuildKit.Piece.DOOR.id())) continue;
            for (var segment : edge.segments()) {
                double distance = hypot(u-clamp(u,segment.x(),segment.right()), v-clamp(v,segment.y(),segment.top()));
                if (distance <= best) { best = distance; hit = edge; }
            }
        }
        return hit;
    }

    /** Finds the nearest pin under the pointer.
     * @param x canvas X
     * @param y canvas Y
     * @return closest marker or null
     */
    Pin hit(double x,double y) {
        Pin nearest=null;
        double distance=15;
        for (Pin pin : draft.pins()) {
            Point p=draft.point(pin);
            if (p==null) continue;
            double d=pixel(p).distance(x,y);
            if (d<distance) { nearest=pin; distance=d; }
        }
        return nearest;
    }

    /** Builds a brush thumbnail from the actual template.
     * @param part library definition
     * @return scaled drawing
     */
    static Canvas preview(Part part) {
        var canvas=new Canvas(82,53);
        var g=canvas.getGraphicsContext2D();
        double w=part.rows().getFirst().length(), h=part.rows().size();
        double size=min(82/w,53/h);
        tile(g,part,(82-w*size)/2,(53-h*size)/2,size);
        return canvas;
    }

    /** Renders terrain cells and the local scenery in their true positions.
     * @param g drawing context
     * @param part template
     * @param x left edge
     * @param y upper edge
     * @param size cell size
     */
    static void tile(GraphicsContext g,Part part,double x,double y,double size) {
        ground(g,part,x,y,size);
        scenery(g,part,x,y,size);
    }

    /** Adds local circles and collectible markers above the terrain.
     * @param g drawing context
     * @param part authored placements
     * @param x left edge
     * @param y upper edge
     * @param size cell size
     */
    private static void scenery(GraphicsContext g,Part part,double x,double y,double size) {
        int h=part.rows().size();
        for (var o:part.obstacles()) {
            double a=x+size*o.x(), b=y+size*(h-o.y()), r=size*o.radius();
            disc(g,"#2d533a55",a+r*.16,b+r*.2,r);
            switch (o.kind()) {
                case "pine" -> {
                    disc(g,"#22583e",a,b,r);
                    disc(g,"#31734b",a-r*.04,b-r*.18,.82*r);
                    disc(g,"#448e51",a-r*.12,b-r*.32,.57*r);
                    disc(g,"#68aa5a",a-r*.18,b-r*.45,.31*r);
                }
                case "marker" -> {
                    disc(g,"#6b5543",a,b,r);
                    disc(g,"#f2bd66",a,b,r*.78);
                    g.setFill(Color.web("#914c2b"));
                    g.fillPolygon(new double[]{a-r*.35,a+r*.43,a-r*.35},
                            new double[]{b-r*.5,b,b+r*.5},3);
                }
                case "pond" -> {
                    disc(g,"#91e5cb",a,b,r);
                    disc(g,"#328ead",a,b,.87*r);
                }
                case "stump" -> {
                    disc(g,"#804d39",a,b,r);
                    disc(g,"#ebad6c",a,b-r*.17,r*.8);
                    disc(g,"#bf7344",a,b-r*.17,r*.42);
                }
                default -> {
                    disc(g,"#586b65",a,b,r);
                    disc(g,"#94a29a",a-r*.1,b-r*.17,r*.83);
                    disc(g,"#bec8ad",a-r*.18,b-r*.4,r*.48);
                }
            }
        }
        for (var item:part.items().values()) {
            double a=x+size*item.position().x(), b=y+size*(h-item.position().y());
            double r=min(18,size*.39);
            loot(g,item.typeId(),a,b,r);
            g.setTextAlign(TextAlignment.CENTER);
            if (size>50) {
                g.setFont(Font.font("Avenir Next",FontWeight.BOLD,12));
                g.setFill(Color.web("#192d2e"));
                g.fillText(Game.ITEM_TYPES.get(item.typeId()).name(),a,b+r+14,size-3);
            }
        }
    }

    /** Draws a compact, type-specific inventory symbol on the map or tool button.
     * @param g drawing context
     * @param type item catalog key
     * @param x centre X
     * @param y centre Y
     * @param r badge radius
     */
    static void loot(GraphicsContext g,String type,double x,double y,double r) {
        disc(g,"#ffd071",x,y,r);
        disc(g,"#18363e",x,y,r*.86);
        if (r<6) return;
        g.save();
        g.translate(x,y);
        g.scale(r/16,r/16);
        g.setFill(Color.web("#ffcd68"));
        switch(type) {
            case "shield" -> {
                g.fillPolygon(new double[]{-9,0,9,7,0,-7},new double[]{-7,-10,-7,4,11,4},6);
                g.setFill(Color.web("#5197b2"));
                g.fillPolygon(new double[]{-6,0,6,5,0,-5},new double[]{-5,-7,-5,3,7,3},6);
                g.setFill(Color.web("#ffdc7f"));
                g.fillRect(-1,-6,2,12);
            }
            case "sword","greatsword" -> {
                g.rotate(42);
                g.fillRect(-1.6,4,3.2,7);
                g.fillRect(-6,3,12,2.5);
                double w=type.equals("greatsword")?3.5:2;
                g.setFill(Color.web("#eef6ed"));
                g.fillPolygon(new double[]{-w,0,w,w,-w},new double[]{-7,-11,-7,3,3},5);
            }
            case "legs" -> {
                g.fillRect(-7,-8,14,5);
                g.setFill(Color.web("#9ed6cd"));
                g.fillRect(-7,-3,6,12);
                g.fillRect(1,-3,6,12);
            }
            default -> {
                g.fillPolygon(new double[]{-10,-5,0,5,10,7,6,-6,-7},
                        new double[]{-5,-9,-5,-9,-5,0,8,8,0},9);
                g.setFill(Color.web("#66aeaa"));
                g.fillRect(-4,-2,8,7);
            }
        }
        g.restore();
    }

    /** Paints the terrain, slot grid, fixed objects, starts and pickup pins. */
    void draw() {
        var g=getGraphicsContext2D();
        g.clearRect(0,0,getWidth(),getHeight());
        if (unit==0) return;
        double w=unit*draft.width(), h=unit*draft.height();
        var layout=draft.map().layout();
        for (int j=0;j<layout.size();j++) {
            var strip=layout.get(j);
            for (int i=0;i<strip.size();i++) {
                ground(g,draft.data().parts().get(strip.get(i)),left+i*w,bottom-(j+1)*h,unit);
            }
        }
        for (int j=0;j<layout.size();j++) {
            var strip=layout.get(j);
            for (int i=0;i<strip.size();i++) {
                scenery(g,draft.data().parts().get(strip.get(i)),left+i*w,bottom-(j+1)*h,unit);
            }
        }
        g.setFont(Font.font("Menlo",11));
        g.setTextAlign(TextAlignment.CENTER);
        g.setFill(Color.web("#a1bcb5"));
        g.setStroke(Color.web("#20423680"));
        g.setLineWidth(1);
        for (int i=0;i<=columns;i+=draft.width()) {
            double x=left+i*unit;
            if (grid) g.strokeLine(x,bottom,x,bottom-rows*unit);
            if (w>=22 || i==0) g.fillText(""+i,x,bottom+19);
        }
        for (int i=0;i<=rows;i+=draft.height()) {
            double y=bottom-i*unit;
            if (grid) g.strokeLine(left,y,left+columns*unit,y);
            if (h>=16 || i==0) g.fillText(""+i,left-17,y+4);
        }
        for (var edge : draft.map().edges()) drawEdge(g, edge, false);
        if (edgeHover != null) drawEdge(g, edgeHover, true);
        if (hover!=null && edgeBrush==null && !erasingEdge) {
            double x=left+floor(hover.x()/draft.width())*w;
            double y=bottom-(1+floor(hover.y()/draft.height()))*h;
            if (brush!=null) {
                g.setGlobalAlpha(.72);
                tile(g,draft.data().parts().get(brush),x,y,unit);
                g.setGlobalAlpha(1);
                g.setStroke(Color.web("#ffe09a"));
                g.setLineWidth(3);
                g.strokeRect(x,y,w,h);
            } else {
                var p=pixel(hover);
                g.setFill(Color.web("#ffffff33"));
                g.fillRect(p.getX()-unit/2,p.getY()-unit/2,unit,unit);
            }
        }
        for (Pin pin:draft.pins()) if (draft.point(pin)!=null) marker(g,pin);
    }

    /**
     * @param g drawing context
     * @param edge placed edge or pointer preview
     * @param highlighted whether it is the current placement or removal target
     */
    private void drawEdge(GraphicsContext g, FieldEdge edge, boolean highlighted) {
        g.save();
        double stroke = clamp(unit*.18, 2, 9);
        g.setLineWidth(stroke);
        if (!edge.blocksMovement()) g.setLineDashes(stroke*2, stroke);
        g.setStroke(Color.web(highlighted ? (erasingEdge ? "#f47b68" : "#ffd071")
                : (edge.blocksMovement() ? "#403029" : "#85622f")));
        for (var segment : edge.segments()) {
            var a = pixel(new Point(segment.x(),segment.y()));
            var b = pixel(new Point(segment.right(),segment.top()));
            g.strokeLine(a.getX(),a.getY(),b.getX(),b.getY());
        }
        g.restore();
    }

    /** Draws a labelled pin with explicit hidden or solid footprints.
     * @param g drawing context
     * @param pin entry to display
     */
    private void marker(GraphicsContext g,Pin pin) {
        var p=pixel(draft.point(pin));
        double x=p.getX(), y=p.getY();
        String name=pin.id();
        String symbol=name.substring(0,1).toUpperCase();
        String color="#88e3ef";
        if (pin.kind()==Kind.OBJECT) {
            var o=draft.level().objects().get(name);
            double radius=o.radius()*unit;
            color=o.blocksMovement()?"#ff947f":"#d8b7ff";
            g.setFill(Color.web(color+"45"));
            g.fillOval(x-radius,y-radius,2*radius,2*radius);
            g.setLineWidth(2);
            if (!o.visible()) g.setLineDashes(5,3);
            g.setStroke(Color.web("#712f32"));
            g.strokeOval(x-radius,y-radius,2*radius,2*radius);
            g.setLineDashes();
            symbol=o.visible()?"◆":"⊘";
        } else if (pin.kind()==Kind.SITE) {
            String type=draft.level().spawns().get(name).typeId();
            name=org.jadv.protocol.model.QuestFlower.TYPE.equals(type)?org.jadv.protocol.model.QuestFlower.DISPLAY.name()
                    :Game.ITEM_TYPES.get(type).name();
            symbol="✦";
            color="#ffcc65";
        }
        disc(g,"#152b30",x,y+1,13);
        disc(g,pin.equals(selected)?"#ffffff":color,x,y,11);
        g.setFont(Font.font("Avenir Next",FontWeight.BOLD,14));
        g.setFill(Color.web("#142a2a"));
        g.fillText(symbol,x,y+5);
        if (unit<12 && !pin.equals(selected)) return;
        double width=min(115,16+name.length()*6.8);
        double cx=clamp(x,width/2,getWidth()-width/2);
        g.setFill(Color.web("#142d30ed"));
        g.fillRoundRect(cx-width/2,y-35,width,19,7,7);
        g.setFont(Font.font("Avenir Next",FontWeight.SEMI_BOLD,12));
        g.setFill(Color.web("#fff7de"));
        g.fillText(name,cx,y-21,width-8);
    }
}
