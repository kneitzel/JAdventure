package org.jadv.client.authoring.level;

import java.awt.Rectangle;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.terrain.Point;

/** North-up projection between one authored level and a clipped editor surface. */
final class LevelViewport {
    /** Half-open terrain coordinates intersecting the visible surface. */
    record Bounds(int left,int bottom,int right,int top) {}

    private Tools.Box box=new Tools.Box(0,0,1,1);
    private int width=1,height=1;
    private Point centre=new Point(.5,.5);
    private double units=1;
    private boolean ready;

    /** @param box current screen bounds @param width terrain width @param height terrain height */
    void frame(Tools.Box box,int width,int height) {
        this.box=box;
        if (!ready || this.width!=width || this.height!=height) {
            this.width=width;
            this.height=height;
            ready=true;
            fit();
        }
    }

    /** Show the whole authored extent. Tile work remains subject to a separate rendering budget. */
    void fit() {
        centre=new Point(width/2.0,height/2.0);
        units=minimum();
    }

    /** @param point new camera centre in authored coordinates */
    void centre(Point point) { centre=bounded(point); }

    /** @param x screen column @param y screen row @return exact world position under the pointer */
    Point world(int x,int y) {
        return new Point(centre.x()+(x-middleX())/units,centre.y()-(y-middleY())/units);
    }

    /** @param point exact world position @return its screen position in logical units */
    java.awt.Point screen(Point point) { return new java.awt.Point(x(point.x()),y(point.y())); }

    /** @param x horizontal world coordinate @return logical screen column */
    int x(double x) { return (int)Math.round(middleX()+(x-centre.x())*units); }

    /** @param y world depth coordinate @return logical screen row, increasing southward */
    int y(double y) { return (int)Math.round(middleY()-(y-centre.y())*units); }

    /** @param left first world column @param bottom first world row @param right exclusive column @param top exclusive row
     * @return screen rectangle; uses independently rounded edges so adjoining tiles meet */
    Rectangle rectangle(double left,double bottom,double right,double top) {
        int x=x(left),y=y(top);
        return new Rectangle(x,y,Math.max(1,x(right)-x),Math.max(1,y(bottom)-y));
    }

    /** @param x pointer column @param y pointer row @param steps signed wheel amount */
    void zoom(int x,int y,int steps) {
        var anchor=world(x,y);
        double next=units*Math.pow(1.3,Math.clamp(steps,-20,20));
        units=Math.clamp(next,minimum(),Math.max(38,minimum()));
        var shifted=world(x,y);
        centre=bounded(new Point(centre.x()+anchor.x()-shifted.x(),centre.y()+anchor.y()-shifted.y()));
    }

    /** @param dx horizontal pointer movement @param dy vertical pointer movement */
    void pan(int dx,int dy) {
        centre=bounded(new Point(centre.x()-dx/units,centre.y()+dy/units));
    }

    /** @return only the requested visible tiles, capped separately by the raster */
    Bounds visible() {
        var upper=world(box.x(),box.y());
        var lower=world(box.x()+box.width(),box.y()+box.height());
        return new Bounds(Math.clamp((int)Math.floor(upper.x()),0,width),Math.clamp((int)Math.floor(lower.y()),0,height),
                Math.clamp((int)Math.ceil(lower.x()),0,width),Math.clamp((int)Math.ceil(upper.y()),0,height));
    }

    /** @return logical pixels per metre */
    double units() { return units; }

    private Point bounded(Point point) {
        return new Point(Math.clamp(point.x(),0,width),Math.clamp(point.y(),0,height));
    }

    private double minimum() {
        return Math.max(.0001,Math.min((box.width()-Math.min(16,box.width()-1))/(double)width,
                (box.height()-Math.min(16,box.height()-1))/(double)height));
    }

    private double middleX() { return box.x()+box.width()/2.0; }
    private double middleY() { return box.y()+box.height()/2.0; }
}
