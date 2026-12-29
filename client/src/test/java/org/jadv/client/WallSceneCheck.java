package org.jadv.client;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.render.scene.WallSceneTest;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.lwjgl.sdl.SDLVideo;

/** Native framebuffer exercise for the published wall kit and the ordinary world camera. */
public final class WallSceneCheck extends SimpleApplication {
    /** Test-only confirmed character. */
    private final Hero hero = new Hero(UUID.randomUUID(),"Asta","human");
    /** Regular projection and pointer mapping. */
    private final CameraRig rig = new CameraRig();
    /** Visible kit on an artificial local courtyard, independent of user saves. */
    private final Patch patch = WallSceneTest.courtyard(List.of(
            new FieldEdge("front",5,4,0,"straight-wall",true,true),
            new FieldEdge("west",5,4,1,"straight-wall",true,true),
            new FieldEdge("east",6,4,1,"straight-wall",true,true),
            new FieldEdge("opening",6,5,1,"passage",false,false),
            new FieldEdge("corner",6,6,0,"wall-corner",true,true),
            new FieldEdge("banner",5,4,0,"banner",false,false),
            new FieldEdge("torch",6,6,1,"torch-holder",false,false),
            new FieldEdge("gate",7,7,0,"door",false,false)));
    /** Real renderer of ordinary releases. */
    private PersonalScene scene;
    /** Number of submitted frames, including native resize settling time. */
    private int frame;
    /** Initial framebuffer width for the resize assertion. */
    private int originalWidth;
    /** Current own actor position for the two recorded viewpoints. */
    private Point position;

    /** Use the reviewed OpenGL display settings and a resizable local window. */
    private WallSceneCheck() {
        super(new AppState[0]);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Hofprobe");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setWindowSize(900,600);
        config.setResizable(true);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /**
     * @param args unused
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalStateException("Isoliertes Prüfprofil fehlt");
        }
        new WallSceneCheck().start();
    }

    /** @return no bundled default font */
    @Override protected BitmapFont loadGuiFont() { return null; }

    /** Prepare the renderer without any account or network. */
    @Override public void simpleInitApp() {
        scene = new PersonalScene(assetManager,renderManager);
    }

    /**
     * @param elapsed native time since the previous frame
     */
    @Override public void simpleUpdate(float elapsed) {
        if (frame==8) SDLVideo.SDL_SetWindowSize(((LwjglWindow)context).getWindowHandle(),720,540);
        int width = context.getFramebufferWidth(), height = context.getFramebufferHeight();
        var box = frame<8 ? new Tools.Box(0,0,width,height) : new Tools.Box(width/8,18,width-width/8,height-18);
        rig.layout(width,height,box);
        position = frame<16 ? new Point(5.5,4.65) : new Point(7.5,5.55);
        var self = new Actor("Asta",position.x(),position.y(),0,"idle",0,Set.of(),null);
        rig.accept(self,patch);
        if (frame==16) rig.pan(.8,.3);
        var data = new Frame(frame+1,List.of(self),Map.of(),Map.of(),Set.of(),"walk","","");
        var play = new Play(null,data,frame+1,0,List.of(),true,true,frame+1,null,patch,
                null,null,null,null,null,List.of());
        Point goal = frame<16 ? new Point(5.5,5.17) : new Point(8.5,5.55);
        scene.show(width,height,hero,play,rig,patch,Map.of(),data.actors(),goal,"");
        scene.update();
    }

    /**
     * @param manager native renderer
     */
    @Override public void simpleRender(RenderManager manager) {
        if (++frame%8!=0) return;
        int width = context.getFramebufferWidth(), height = context.getFramebufferHeight();
        if (frame==8) originalWidth=width;
        else if (width>=originalWidth) throw new IllegalStateException("Fenstergröße nicht geändert");
        var stage = (Node)manager.getMainView("Aufenthalt").getScenes().getFirst();
        var front = (Node)stage.getChild("wall:front");
        if (front.getChild(frame<24 ? "Gekürzt" : "Voll")==null
                || ((Node)stage.getChild("wall:gate")).getChild("Scharnier")==null) {
            throw new IllegalStateException("Wand- oder Türdarstellung fehlt");
        }
        var pixel = rig.screen(position.x(),position.y(),0);
        var click = rig.ground(pixel.x(),pixel.y());
        if (Math.hypot(click.x()-position.x(),click.y()-position.y())>1e-8)
            throw new IllegalStateException("Klickposition hat sich verschoben");

        var rgba = ByteBuffer.allocateDirect(width*height*4);
        renderer.readFrameBuffer(null,rgba);
        var image = new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        int marker = 0;
        for (int y=height-1; y>=0; y--) for (int x=0; x<width; x++) {
            int value = rgba.getInt() >>> 8;
            if (value==0xffd883) marker++;
            image.setRGB(x,y,value);
        }
        if (marker<20) throw new IllegalStateException("Eigene Figur verdeckt");
        try {
            var output = Path.of(System.getProperty("user.home"),"walls-"+frame+".png");
            ImageIO.write(image,"png",output.toFile());
            System.out.printf("%s pixels=%dx%d player-marker=%d%n",output,width,height,marker);
        } catch (IOException error) { throw new UncheckedIOException(error); }
        if (frame==24) {
            scene.close();
            System.out.println("WALL_SCENE_OK");
            stop();
        }
    }

    /**
     * @param message engine diagnostic
     * @param cause original failure
     */
    @Override public void handleError(String message,Throwable cause) {
        System.err.println(message);
        if (cause!=null) cause.printStackTrace();
        System.exit(4);
    }
}
