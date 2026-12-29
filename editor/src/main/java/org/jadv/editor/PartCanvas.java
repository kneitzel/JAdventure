package org.jadv.editor;

import javafx.geometry.Point2D;
import javafx.scene.canvas.Canvas;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import org.jadv.editor.model.PartDraft;
import org.jadv.protocol.terrain.Point;

/** Cell grid using the same painter and orientation as map slots and thumbnails. */
final class PartCanvas extends Canvas {
    /** Part shown in the grid. */
    private final PartDraft draft;
    /** Pixels per cell. */
    private double unit=1;
    /** Left grid margin. */
    private double left;
    /** Upper grid margin. */
    private double top;
    /** Highlighted cell centre. */
    Point hover;

    /** Binds a grid to the current session.
     * @param draft local edits
     */
    PartCanvas(PartDraft draft) {
        this.draft=draft;
        setId("part-grid");
    }

    /** Fits cells with a minimum size for picking on large parts.
     * @param width visible width
     * @param height visible height
     */
    void fit(double width,double height) {
        if (width<=0 || height<=0) return;
        unit=Math.max(26,Math.floor(Math.min((width-60)/draft.width(),(height-60)/draft.height())));
        setWidth(Math.max(width-1,unit*draft.width()+60));
        setHeight(Math.max(height-1,unit*draft.height()+60));
        left=(getWidth()-draft.width()*unit)/2;
        top=(getHeight()-draft.height()*unit)/2;
        draw();
    }

    /** Converts local coordinates into pixels.
     * @param point local world point
     * @return drawing position
     */
    Point2D pixel(Point point) {
        return new Point2D(left+unit*point.x(),top+unit*(draft.height()-point.y()));
    }

    /** Maps pixels to cell centres with row zero at the bottom.
     * @param x local pixel X
     * @param y local pixel Y
     * @return centre or null outside the grid
     */
    Point cell(double x,double y) {
        double i=Math.floor((x-left)/unit), j=Math.floor((y-top)/unit);
        if (i<0 || j<0 || i>=draft.width() || j>=draft.height()) return null;
        return new Point(i+.5,draft.height()-j-.5);
    }

    /** Renders terrain, coordinates, grid lines and the active brush position. */
    void draw() {
        var g=getGraphicsContext2D();
        g.clearRect(0,0,getWidth(),getHeight());
        double right=left+unit*draft.width(), bottom=top+unit*draft.height();
        g.save();
        g.beginPath();
        g.rect(left,top,right-left,bottom-top);
        g.clip();
        Atlas.tile(g,draft.part(),left,top,unit);
        g.restore();
        g.setFont(Font.font("Menlo",12));
        g.setTextAlign(TextAlignment.CENTER);
        g.setStroke(Color.web("#264b4266"));
        g.setFill(Color.web("#b2ccc0"));
        g.setLineWidth(1);
        for (int x=0;x<=draft.width();x++) {
            double u=left+x*unit;
            g.strokeLine(u,top,u,bottom);
            if (x<draft.width()) g.fillText(""+x,u+unit/2,bottom+20);
        }
        for (int y=0;y<=draft.height();y++) {
            double v=bottom-y*unit;
            g.strokeLine(left,v,right,v);
            if (y<draft.height()) g.fillText(""+y,left-16,v-unit/2+5);
        }
        if (hover!=null) {
            var p=pixel(hover);
            g.setStroke(Color.web("#fff3ac"));
            g.setLineWidth(3);
            g.strokeRect(p.getX()-unit/2,p.getY()-unit/2,unit,unit);
        }
    }
}
