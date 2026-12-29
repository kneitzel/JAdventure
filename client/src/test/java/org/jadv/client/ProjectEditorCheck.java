package org.jadv.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.jadv.protocol.message.Game;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** Native offline workspace acceptance for JADV-179, JADV-180 and JADV-200. */
public final class ProjectEditorCheck {
    private final ProjectEditor app;
    private final Path output;
    private final Path sourceTerrain;

    private ProjectEditorCheck(Path output,Path sourceTerrain) {
        this.output=output;
        this.sourceTerrain=sourceTerrain;
        app=new ProjectEditor(output.resolve("preferences"),null);
    }

    /** @param args isolated output, existing Terrain definition fixture and initial or resume */
    public static void main(String[] args) throws Exception {
        if (args.length!=3 || !Set.of("initial","resume").contains(args[2])
                || !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalArgumentException("Expected isolated native project test profile");
        }
        var check=new ProjectEditorCheck(Files.createDirectories(Path.of(args[0])),Path.of(args[1]));
        var proof=new FutureTask<Void>(()->{
            try {
                if (args[2].equals("initial")) check.initial();
                else check.resume();
                return null;
            } finally {
                check.app.stop();
            }
        });
        Thread.ofPlatform().daemon().start(proof);
        check.app.start();
        proof.get(70,TimeUnit.SECONDS);
    }

    /** Exercises the same project choices an author makes in the offline start screen. */
    private void initial() throws Exception {
        Path created=output.resolve("created"),copy=output.resolve("copied"),imported=output.resolve("imported");
        click("start-new");
        replace("destination",created.toString());
        replace("name","Werkstattprobe");
        click("start-apply");
        var world=created.resolve("World.json");
        await("new local World.json",()->Files.exists(world) && control("projects")!=null);
        var worldId=read(world).path("id").asText();
        require("Werkstattprobe".equals(read(world).path("name").path("de").asText()),"new world name");

        click("projects");
        Path terrain=created.resolve("Terrain/Path.json");
        Files.createDirectories(terrain.getParent());
        Files.copy(sourceTerrain,terrain);
        click("start-open");
        replace("source",world.toString());
        click("start-apply");
        var terrainId=read(terrain).path("id").asText();
        tree(worldId,terrainId);
        click("node:"+worldId);
        replace("document",name(world,"Bearbeitete Welt"));
        cancelClose(SDL_EVENT_WINDOW_CLOSE_REQUESTED);
        cancelClose(SDL_EVENT_QUIT);
        click("node:"+terrainId);
        var changedTerrain=(ObjectNode)read(terrain);
        changedTerrain.put("speedFactor",0.8);
        replace("document",Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(changedTerrain));
        click("tab:"+worldId);
        click("tab:"+terrainId);
        click("undo");
        click("save");
        await("saved first edited definition",()->"Bearbeitete Welt".equals(read(world).path("name").path("de").asText()));
        require(read(terrain).path("speedFactor").asDouble()==1.0,"undo before first save");
        click("redo");
        click("save");
        await("redo saved the second definition",()->read(terrain).path("speedFactor").asDouble()==0.8);
        layout();

        click("tab:"+worldId);
        replace("document",name(world,"Ungespeicherte Änderung"));
        var external=(ObjectNode)read(terrain);
        external.put("speedFactor",0.65);
        Files.writeString(terrain,Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(external));
        await("external conflict",()->control("conflict-reload")!=null);
        capture("project-conflict");
        click("conflict-keep");
        click("save");
        await("kept draft still blocked from replacing external source",()->control("conflict-reload")!=null);
        require(read(terrain).path("speedFactor").asDouble()==0.65,"conflicting save replaced external file");
        click("conflict-reload");
        await("reloaded project",()->control("conflict-reload")==null && control("projects")!=null);
        require("Bearbeitete Welt".equals(read(world).path("name").path("de").asText()),"unsaved edit reached disk");
        require(read(terrain).path("speedFactor").asDouble()==0.65,"external change was overwritten");

        click("projects");
        click("start-copy");
        replace("source",world.toString());
        replace("destination",copy.toString());
        click("start-apply");
        await("copied complete project",()->Files.exists(copy.resolve("Terrain/Path.json")) && control("projects")!=null);
        require(read(copy.resolve("Terrain/Path.json")).path("speedFactor").asDouble()==0.65,"copy missed external revision");
        var definitions=WorldProject.read(created).definitions();
        require(WorldProject.read(copy).definitions().equals(definitions),"copy changed authored definitions");

        Path exported=output.resolve("exported");
        ContentPackage.export(copy,exported,null,Set.of(),Map.of());
        click("projects");
        click("start-import");
        replace("source",exported.toString());
        replace("destination",imported.toString());
        click("start-apply");
        await("materialized export",()->Files.exists(imported.resolve("World.json")) && control("projects")!=null);
        require(WorldProject.read(imported).definitions().equals(definitions),"import changed authored definitions");
        require(read(imported.resolve("Terrain/Path.json")).path("speedFactor").asDouble()==0.65,"import changed reviewed definition");
        capture("project-imported");
        System.out.println("PROJECT_NATIVE create open tree edit-tabs cancel-close undo redo save dock split resize external-conflict copy import");
    }

    /** A native close request must leave the edited draft available when the author cancels. */
    private void cancelClose(int type) throws Exception {
        rendered(()->{
            try (var event=SDL_Event.calloc()) {
                event.type(type);
                if (type==SDL_EVENT_WINDOW_CLOSE_REQUESTED) event.window().windowID(app.windowId());
                // The editor may consume close before the event reaches the engine's queue.
                SDL_PushEvent(event);
            }
            return null;
        });
        required("confirm-exit");
        click("cancel-prompt");
        await("cancelled close keeps draft editor",()->control("confirm-exit")==null && control("document")!=null);
    }

    /** Resumes by the visible history row after a fresh process start with the same isolated preferences. */
    private void resume() throws Exception {
        var imported=output.resolve("imported/World.json");
        var id=read(imported).path("id").asText();
        click("recent:0");
        await("recent reopen",()->control("node:"+id)!=null);
        click("node:"+id);
        await("recent document",()->control("tab:"+id)!=null);
        replace("document",name(imported,"Fortgesetzter Import"));
        click("save");
        await("recent import saved in the selected folder",()->"Fortgesetzter Import".equals(read(imported).path("name").path("de").asText()));
        require("Bearbeitete Welt".equals(read(output.resolve("created/World.json")).path("name").path("de").asText())
                && "Bearbeitete Welt".equals(read(output.resolve("copied/World.json")).path("name").path("de").asText()),
                "recent action edited a different project");
        capture("project-recent");
        System.out.println("PROJECT_NATIVE recent-reopen fresh-process offline");
    }

    /** Expanding and filtering the visible folders changes the same hit map used to open definitions. */
    private void tree(String world,String terrain) throws Exception {
        required("node:"+terrain);
        click("folder:Terrain");
        await("collapsed terrain folder",()->control("node:"+terrain)==null && control("folder:Terrain")!=null);
        replace("filter","Path.json");
        await("filtered project path",()->control("node:"+terrain)!=null && control("node:"+world)==null);
        replace("filter","");
        await("cleared path filter",()->control("node:"+world)!=null);
        if (control("node:"+terrain)==null) click("folder:Terrain");
        required("node:"+terrain);
    }

    /** Checks real window geometry and splits using the current layout's active hit regions. */
    private void layout() throws Exception {
        Rectangle before=required("document");
        var splitter=required("resize-left");
        drag(splitter,(int)splitter.getCenterX()+60,(int)splitter.getCenterY());
        await("left dock splitter",()->!before.equals(control("document")));
        int[] previous=rendered(this::windowSize);
        var properties=required("dock-properties");
        drag(properties,previous[0]/2,previous[1]-65);
        await("properties moved from right to bottom dock",()->{
            var moved=control("dock-properties");
            return moved!=null && moved.y>properties.y+100 && control("resize-right")==null;
        });
        click("dock-messages");
        click("dock-problems");
        rendered(()->{
            long handle=SDL_GetWindowFromID(app.windowId());
            require(SDL_SetWindowSize(handle,previous[0]-90,previous[1]-55),"native window resize request");
            return null;
        });
        await("native resize event",()->rendered(()->{
            var size=windowSize();
            return size[0]!=previous[0] && size[1]!=previous[1];
        }));
        capture("project-edited-docks");
    }

    private void drag(Rectangle handle,int toX,int toY) throws Exception {
        rendered(()->{
            int x=(int)handle.getCenterX(), y=(int)handle.getCenterY();
            button(SDL_EVENT_MOUSE_BUTTON_DOWN,x,y);
            try (var event=SDL_Event.calloc()) {
                event.type(SDL_EVENT_MOUSE_MOTION).motion().windowID(app.windowId()).x(toX).y(toY).xrel(toX-x).yrel(toY-y);
                push(event);
            }
            button(SDL_EVENT_MOUSE_BUTTON_UP,toX,toY);
            return null;
        });
    }

    private int[] windowSize() {
        long handle=SDL_GetWindowFromID(app.windowId());
        try (var stack=MemoryStack.stackPush()) {
            var width=stack.mallocInt(1);
            var height=stack.mallocInt(1);
            require(SDL_GetWindowSize(handle,width,height),"SDL window dimensions");
            return new int[]{width.get(0),height.get(0)};
        }
    }

    private static JsonNode read(Path file) throws Exception {
        return Game.JSON.readTree(Files.readString(file));
    }

    private static String name(Path world,String name) throws Exception {
        var value=read(world);
        ((ObjectNode)value.path("name")).put("de",name);
        return Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value);
    }

    private void click(String id) throws Exception {
        var area=required(id);
        rendered(()->{
            int x=(int)area.getCenterX(), y=(int)area.getCenterY();
            button(SDL_EVENT_MOUSE_BUTTON_DOWN,x,y);
            button(SDL_EVENT_MOUSE_BUTTON_UP,x,y);
            return null;
        });
    }

    /** Sends the same select-all keystroke and text event as editing through the OS. */
    private void replace(String id,String text) throws Exception {
        click(id);
        var bytes=memUTF8(text);
        try {
            rendered(()->{
                try (var event=SDL_Event.calloc()) {
                    event.type(SDL_EVENT_KEY_DOWN).key().windowID(app.windowId()).key(SDLK_A).mod((short)SDL_KMOD_CTRL).down(true);
                    push(event);
                    if (text.isEmpty()) event.key().key(SDLK_DELETE).mod((short)0);
                    else event.type(SDL_EVENT_TEXT_INPUT).text().windowID(app.windowId()).text(bytes);
                    push(event);
                }
                return null;
            });
            for (int frame=0;frame<3;frame++) rendered(()->null);
        } finally {
            memFree(bytes);
        }
    }

    private void button(int type,int x,int y) {
        try (var event=SDL_Event.calloc()) {
            event.type(type).button().windowID(app.windowId()).button((byte)SDL_BUTTON_LEFT)
                    .down(type==SDL_EVENT_MOUSE_BUTTON_DOWN).x(x).y(y);
            push(event);
        }
    }

    private static void push(SDL_Event event) { require(SDL_PushEvent(event),"SDL input dispatch"); }

    private void capture(String label) throws Exception {
        rendered(()->{
            int width=app.getContext().getFramebufferWidth(), height=app.getContext().getFramebufferHeight();
            var bytes=ByteBuffer.allocateDirect(width*height*4);
            app.getRenderer().readFrameBuffer(null,bytes);
            var pixels=new int[width*height];
            for (int y=height-1;y>=0;y--) for (int x=0;x<width;x++) pixels[y*width+x]=bytes.getInt()>>>8;
            require(Arrays.stream(pixels).distinct().limit(20).count()==20,"native editor framebuffer rendered");
            var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            image.setRGB(0,0,width,height,pixels,0,width);
            require(ImageIO.write(image,"png",output.resolve(label+".png").toFile()),"native PNG written");
            return null;
        });
    }

    private Rectangle control(String id) throws Exception { return rendered(()->app.control(id)); }

    private Rectangle required(String id) throws Exception {
        await("native control "+id,()->control(id)!=null);
        return control(id);
    }

    private <T> T rendered(Callable<T> read) throws Exception { return app.enqueue(read).get(10,TimeUnit.SECONDS); }

    private static void await(String label,Callable<Boolean> ready) throws Exception {
        for (int attempt=0;attempt<120;attempt++) {
            if (ready.call()) return;
            Thread.sleep(60);
        }
        throw new AssertionError(label);
    }

    private static void require(boolean condition,String message) { if (!condition) throw new AssertionError(message); }
}
