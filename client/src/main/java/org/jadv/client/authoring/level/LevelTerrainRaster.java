package org.jadv.client.authoring.level;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.protocol.terrain.Terrain;

/** Bounded terrain images for the level canvas, with independent collision and navigation overlays. */
final class LevelTerrainRaster {
    private static final int SIDE=Terrain.EDGE;
    private static final int PAGES=64;
    private static final int BLOCKED=0x9be87062;
    private static final int WALKABLE=0x386ddfd2;
    private static final int PATH=0x8beabe6c;

    private record Address(int x,int y) {}
    private record Tile(BufferedImage ground,BufferedImage collision,BufferedImage navigation,BufferedImage paths) {}
    private record Cell(int colour,boolean blocked,boolean path) {}

    /** Authored route membership, independent of the visible material's colour family. */
    @FunctionalInterface interface Paths { boolean contains(int x,int y); }

    private final LinkedHashMap<Address,Tile> tiles=new LinkedHashMap<>(16,.75f,true);
    private Terrain terrain;
    private Paths authoredPaths;
    private long revision;

    /** @param next immutable terrain from the active draft snapshot */
    void use(Terrain next) { use(next,null); }

    /** @param next immutable terrain reader @param paths authored path mask, or null for a generic raster */
    void use(Terrain next,Paths paths) {
        if (terrain!=next || revision!=next.generation() || authoredPaths!=paths) {
            terrain=next;
            authoredPaths=paths;
            revision=next.generation();
            tiles.clear();
        }
    }

    /** @param g clipped graphics @param viewport current projection @param ground show actual terrain colours
     * @param collision show obstructed cells @param navigation display traversable terrain @param paths highlight trail material */
    void draw(Graphics2D g,LevelViewport viewport,boolean ground,boolean collision,boolean navigation,boolean paths) {
        if (!ground && !collision && !navigation && !paths) return;
        var bounds=viewport.visible();
        int left=bounds.left()/SIDE,bottom=bounds.bottom()/SIDE;
        int right=Math.ceilDiv(bounds.right(),SIDE),top=Math.ceilDiv(bounds.top(),SIDE);
        long count=(long)(right-left)*(top-bottom);
        if (count>PAGES || viewport.units()<.75) {
            overview(g,viewport,bounds,left,bottom,right,top,ground,collision,navigation,paths);
            return;
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        for (int y=bottom;y<top;y++) for (int x=left;x<right;x++) {
            var tile=tile(new Address(x*SIDE,y*SIDE));
            var destination=viewport.rectangle(x*SIDE,y*SIDE,x*SIDE+tile.ground().getWidth(),y*SIDE+tile.ground().getHeight());
            if (ground) g.drawImage(tile.ground(),destination.x,destination.y,destination.width,destination.height,null);
            if (collision) g.drawImage(tile.collision(),destination.x,destination.y,destination.width,destination.height,null);
            if (navigation) g.drawImage(tile.navigation(),destination.x,destination.y,destination.width,destination.height,null);
            if (paths) g.drawImage(tile.paths(),destination.x,destination.y,destination.width,destination.height,null);
        }
    }

    /** Overview samples at most one terrain cell in each block of pages; local detail remains exact. */
    private void overview(Graphics2D g,LevelViewport view,LevelViewport.Bounds bounds,int left,int bottom,int right,int top,
                          boolean ground,boolean collision,boolean navigation,boolean paths) {
        int across=Math.max(1,Math.min(8,right-left));
        int down=Math.max(1,Math.min(8,top-bottom));
        int strideX=Math.max(1,Math.ceilDiv(right-left,across));
        int strideY=Math.max(1,Math.ceilDiv(top-bottom,down));
        for (int y=bottom;y<top;y+=strideY) for (int x=left;x<right;x+=strideX) {
            int x1=Math.max(x*SIDE,bounds.left()),y1=Math.max(y*SIDE,bounds.bottom());
            int x2=Math.min((x+strideX)*SIDE,bounds.right()),y2=Math.min((y+strideY)*SIDE,bounds.top());
            if (x2<=x1 || y2<=y1) continue;
            var sample=cell((x1+x2)/2,(y1+y2)/2);
            var destination=view.rectangle(x1,y1,x2,y2);
            if (ground) fill(g,destination,sample.colour(),false);
            if (collision && sample.blocked()) fill(g,destination,BLOCKED,true);
            if (navigation && !sample.blocked()) fill(g,destination,WALKABLE,true);
            if (paths && sample.path()) fill(g,destination,PATH,true);
        }
    }

    private Tile tile(Address address) {
        var cached=tiles.get(address);
        if (cached!=null) return cached;
        int width=Math.min(SIDE,terrain.width()-address.x()),height=Math.min(SIDE,terrain.height()-address.y());
        var ground=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        var solid=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        var navigation=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        var paths=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<height;y++) for (int x=0;x<width;x++) {
            var value=cell(address.x()+x,address.y()+y);
            int row=height-1-y;
            ground.setRGB(x,row,value.colour());
            if (value.blocked()) solid.setRGB(x,row,BLOCKED);
            else navigation.setRGB(x,row,WALKABLE);
            if (value.path()) paths.setRGB(x,row,PATH);
        }
        var result=new Tile(ground,solid,navigation,paths);
        tiles.put(address,result);
        if (tiles.size()>PAGES) tiles.pollFirstEntry();
        return result;
    }

    private Cell cell(int x,int y) {
        char symbol=terrain.cell(x,y);
        var definition=terrain.type(symbol);
        int rgb=symbol=='?'?TerrainTile.DARK:definition==null?TerrainTile.builtInColour(symbol):Integer.parseInt(definition.colour(),1,7,16);
        boolean blocked=symbol=='?' || definition==null && org.jadv.protocol.terrain.Surface.dynamic(symbol) || terrain.solid(symbol);
        boolean path=authoredPaths!=null?authoredPaths.contains(x,y):symbol=='=' || definition!=null && "path".equals(definition.id());
        return new Cell(rgb,blocked,path);
    }

    private static void fill(Graphics2D g,java.awt.Rectangle box,int colour,boolean alpha) {
        g.setColor(new Color(colour,alpha));
        g.fillRect(box.x,box.y,box.width,box.height);
    }
}
