package org.jadv.client.authoring.level;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.authoring.LevelDocuments;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.terrain.ChunkMap;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Offline map projection stays bounded and keeps independent terrain classifications visible. */
final class LevelTerrainRasterTest {
    /** Created by JUnit. */
    LevelTerrainRasterTest() {}

    /** The largest coordinate space leaves both native camera and terrain requests bounded. */
    @Test @Tag("JADV-183") @Tag("JADV-200")
    void fullMapAndFarEdge() {
        int side=32_768;
        var cells=new AtomicInteger();
        var terrain=new ChunkMap(side,side,8,(x,y)->{
            cells.incrementAndGet();
            return x>=side-Terrain.EDGE?'=':'g';
        });
        var view=new LevelViewport();
        view.frame(new Tools.Box(0,0,693,422),side,side);
        var raster=new LevelTerrainRaster();
        raster.use(terrain);
        var overview=draw(raster,view,693,422,true,false,false,false);
        assertTrue(cells.get()>0);
        assertTrue(cells.get()<=64*Terrain.EDGE*Terrain.EDGE);
        assertTrue(terrain.resident()<=8);
        assertNotEquals(0,overview.getRGB(346,211));

        var position=new Point(side-.5,side-.5);
        view.zoom(346,211,20);
        view.zoom(346,211,20);
        view.centre(position);
        var pixel=view.screen(position);
        var roundTrip=view.world(pixel.x,pixel.y);
        assertEquals(position.x(),roundTrip.x(),1/view.units());
        assertEquals(position.y(),roundTrip.y(),1/view.units());
        int before=cells.get();
        var detail=draw(raster,view,693,422,true,false,false,false);
        assertEquals(TerrainTile.builtInColour('='),detail.getRGB(pixel.x,pixel.y)&0xffffff);
        assertTrue(cells.get()-before<=16*Terrain.EDGE*Terrain.EDGE);
    }

    /** Test separate draw flags on a partial east/north page, including a walkable path symbol. */
    @Test @Tag("JADV-183") @Tag("JADV-200")
    void independentLayersAtPartialPage() {
        var terrain=new ChunkMap(35,33,4,(x,y)->y==32&&x==34?'#':y==32&&x==33?'=':'g');
        var view=new LevelViewport();
        view.frame(new Tools.Box(0,0,300,300),terrain.width(),terrain.height());
        var raster=new LevelTerrainRaster();
        raster.use(terrain);
        var obstacle=view.screen(new Point(34.5,32.5));
        var path=view.screen(new Point(33.5,32.5));
        var ground=draw(raster,view,300,300,true,false,false,false);
        assertEquals(TerrainTile.builtInColour('#'),ground.getRGB(obstacle.x,obstacle.y)&0xffffff);
        assertEquals(TerrainTile.builtInColour('='),ground.getRGB(path.x,path.y)&0xffffff);
        var collision=draw(raster,view,300,300,false,true,false,false);
        assertNotEquals(0,collision.getRGB(obstacle.x,obstacle.y));
        assertEquals(0,collision.getRGB(path.x,path.y));
        var navigation=draw(raster,view,300,300,false,false,true,false);
        assertEquals(0,navigation.getRGB(obstacle.x,obstacle.y));
        assertNotEquals(0,navigation.getRGB(path.x,path.y));
        var roads=draw(raster,view,300,300,false,false,false,true);
        assertEquals(0,roads.getRGB(obstacle.x,obstacle.y));
        assertNotEquals(0,roads.getRGB(path.x,path.y));
    }

    /** A real 4,097-metre authored strip keeps its one-cell corner editable and other chunk bytes identical.
     * @param temporary independent project and source files @throws IOException if a document cannot be created */
    @Test @Tag("JADV-183") @Tag("JADV-200")
    void authoredStripAndItsFinalMetre(@TempDir Path temporary) throws IOException {
        int width=4_097,height=33;
        Path project=temporary.resolve("strip");
        WorldDocuments.create(project,"Langer Teststreifen","de");
        write(project,"Terrain/Meadow.json",definition(2).put("walkable",true).put("speedFactor",1)
                .put("blocksVision",false).put("surface","GRASS"));
        write(project,"Terrain/Path.json",definition(3).put("walkable",true).put("speedFactor",1)
                .put("blocksVision",false).put("surface","FIRM"));
        var map=definition(4).put("cellMeters",1).put("chunkSize",Terrain.EDGE);
        map.putArray("size").add(width).add(height);
        var refs=map.putArray("chunks");
        int id=10;
        for (int y=0;y<height;y+=Terrain.EDGE) for (int x=0;x<width;x+=Terrain.EDGE) {
            int across=Math.min(Terrain.EDGE,width-x),down=Math.min(Terrain.EDGE,height-y);
            String name=x+"-"+y;
            var chunk=definition(id++);
            chunk.putArray("origin").add(x).add(y);
            chunk.putArray("size").add(across).add(down);
            var cells=chunk.putArray("terrain");
            for (int i=0;i<across*down;i++) cells.add("terrain:Meadow");
            write(project,"Chunks/Strip/"+name+".json",chunk);
            refs.add("chunk:Strip/"+name);
        }
        write(project,"Maps/Strip.json",map);
        var level=definition(5).put("map","map:Strip").put("visibility","PUBLIC");
        level.putObject("name").put("de","Langer Teststreifen");
        write(project,"Levels/Strip.json",level);
        UUID levelId=new UUID(39,5);
        var documents=WorldDocuments.open(project);
        var levels=new LevelDocuments(documents);
        var original=levels.view(levelId).terrain();
        assertEquals(width,original.width());
        assertEquals(height,original.height());
        Path neighbour=project.resolve("Chunks/Strip/4064-32.json");
        byte[] intact=Files.readAllBytes(neighbour);
        assertTrue(levels.paint(levelId,width-1,height-1,"terrain:Path"));
        documents.save();
        assertArrayEquals(intact,Files.readAllBytes(neighbour));
        var checked=new LevelDocuments(WorldDocuments.open(project)).view(levelId);
        var reopened=checked.terrain();
        var view=new LevelViewport();
        view.frame(new Tools.Box(0,0,660,420),reopened.width(),reopened.height());
        view.zoom(330,210,20);
        view.zoom(330,210,20);
        var point=new Point(width-.5,height-.5);
        view.centre(point);
        var pixel=view.screen(point);
        var raster=new LevelTerrainRaster();
        raster.use(reopened,checked::pathAt);
        var image=draw(raster,view,660,420,true,false,false,false);
        var symbol=reopened.cell(point.x(),point.y());
        var info=reopened.type(symbol);
        int expected=info==null?TerrainTile.builtInColour(symbol):Integer.parseInt(info.colour(),1,7,16);
        assertEquals(expected,image.getRGB(pixel.x,pixel.y)&0xffffff);
        var routes=draw(raster,view,660,420,false,false,false,true);
        assertNotEquals(0,routes.getRGB(pixel.x,pixel.y));
        var adjacent=view.screen(new Point(width-1.5,height-.5));
        assertEquals(0,routes.getRGB(adjacent.x,adjacent.y));
        assertEquals("terrain:Path",Game.JSON.readTree(project.resolve("Chunks/Strip/4096-32.json").toFile())
                .path("terrain").get(0).asText());
    }

    private static ObjectNode definition(int id) {
        return Game.JSON.createObjectNode().put("format",1).put("id",new UUID(39,id).toString()).put("revision",1);
    }

    private static void write(Path root,String path,ObjectNode value) throws IOException {
        var file=root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file,Game.JSON.writeValueAsBytes(value));
    }

    private static BufferedImage draw(LevelTerrainRaster raster,LevelViewport viewport,int width,int height,
                                      boolean terrain,boolean collision,boolean navigation,boolean paths) {
        var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        var graphics=image.createGraphics();
        try { raster.draw(graphics,viewport,terrain,collision,navigation,paths); }
        finally { graphics.dispose(); }
        return image;
    }
}
