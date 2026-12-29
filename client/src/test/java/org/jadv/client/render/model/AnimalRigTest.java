package org.jadv.client.render.model;

import com.jme3.asset.AssetKey;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.render.scene.PersonalSceneTest.release;
import static org.junit.jupiter.api.Assertions.*;

/** Tests jME's real scene loader without a native graphics window. */
@Tag("JADV-174")
final class AnimalRigTest {
    /** Created by JUnit. */
    AnimalRigTest() {}

    /** Every packaged clip is independently sampled and the bite key matches server contact.
     * @throws IOException on unavailable reviewed art
     */
    @Test void packagedPoses() throws IOException {
        var models=new Models(new DesktopAssetManager(true));
        for (var animal:AnimalAppearance.values()) {
            var rig=AnimalRig.load(models,animal);
            var freshlySeen=AnimalRig.load(models,animal);
            assertNotSame(rig.clock(),freshlySeen.clock());
            assertNotSame(rig.skin(),freshlySeen.skin());
            for (String action:List.of("idle","walk","run","attack","hit","death","dead")) {
                var pose=pose(animal,action,AnimalAppearance.CONTACT_SECONDS);
                rig.seek(pose);
                rig.model().updateLogicalState(0);
                assertSame(rig.clock().action(action),rig.clock().getCurrentAction());
                assertTrue(rig.clock().getTime()>0,animal+": "+action);
                if (action.equals("attack")) assertEquals(AnimalRig.CONTACT*rig.clock().action(action).getLength(),
                        rig.clock().getTime(),1e-8);
            }
            var forward=AnimalRig.facing(pose(animal,"idle",0)).mult(Vector3f.UNIT_Z.negate());
            assertEquals(1,forward.z,1e-6);
        }
    }

    /** Invalid local data preserves the reviewed package.
     * @param folder explicitly selected local folder
     * @throws IOException on unavailable reviewed art
     */
    @Test void damagedLocal(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("hare.glb"),"Beschädigte Datei");
        var models=Models.open(new DesktopAssetManager(true),folder);
        assertFalse(models.local(Artwork.HARE));
        assertTrue(models.notices().stream().anyMatch(line->line.startsWith("hare · Paket")));
        var rig=AnimalRig.load(models,AnimalAppearance.HARE);
        rig.seek(pose(AnimalAppearance.HARE,"hit",.15));
        assertSame(rig.clock().action("hit"),rig.clock().getCurrentAction());
    }

    /** A package model the renderer cannot use produces one ground marker and an update hint. */
    @Test void neutralFallback() {
        var assets=new DesktopAssetManager(true) {
            @Override public <T> T loadAssetFromStream(AssetKey<T> key,InputStream data) {
                if (key.getName().equals(Artwork.HARE.path())) throw new IllegalStateException("Test inkompatibles Modell");
                return super.loadAssetFromStream(key,data);
            }
        };
        var manager=new RenderManager(new NullRenderer());
        var hero=new Hero(UUID.randomUUID(),"Mira","human");
        var self=new Actor(hero.name(),15,15,0,"idle",0,Set.of(),null);
        var hare=pose(AnimalAppearance.HARE,"idle",.4);
        var camera=new CameraRig();
        camera.layout(900,600,new Tools.Box(0,0,900,600));
        camera.accept(self,null);
        try (var scene=new PersonalScene(assets,manager)) {
            var stage=(Node)manager.getMainView("Aufenthalt").getScenes().getFirst();
            scene.show(900,600,hero,release(1,null,Map.of(),self,hare),camera,null,Map.of());
            assertInstanceOf(Geometry.class,stage.getChild(hare.key()));
            assertTrue(scene.animalNotice().contains("Spielpaket"));
            scene.show(900,600,hero,release(2,null,Map.of(),self),camera,null,Map.of());
            assertNull(stage.getChild(hare.key()));
            assertEquals("",scene.animalNotice());
        }
    }

    /** @param family approved animal @param action confirmed action @param elapsed phase age @return released pose */
    private static Actor pose(AnimalAppearance family,String action,double elapsed) {
        return new Actor("Tier · 9",15,16,0,action,elapsed,Set.of(),null,9,0,9,null,"",Map.of(),Map.of(),family);
    }
}
