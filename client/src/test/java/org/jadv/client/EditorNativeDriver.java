package org.jadv.client;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.jadv.protocol.message.Game;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** Input and observations shared by the independent native authoring probes. */
abstract class EditorNativeDriver {
    final Path evidence;
    final ProjectEditor app;

    EditorNativeDriver(Path evidence,Path project) {
        this.evidence=evidence;
        app=new ProjectEditor(evidence.resolve("preferences"),project);
    }

    /** Keeps Cocoa and the editor on their ordinary first-thread path. */
    final void launch() throws Exception { launch(100); }

    /** @param seconds acceptance limit including optional independently launched processes */
    final void launch(long seconds) throws Exception {
        var proof=new FutureTask<Void>(()->{
            try {
                scenario();
                return null;
            } finally {
                app.stop();
            }
        });
        Thread.ofPlatform().daemon().start(proof);
        app.start();
        proof.get(seconds,TimeUnit.SECONDS);
    }

    abstract void scenario() throws Exception;

    /** Checks that test instances have their own launch profile. */
    static void requirePrivateProfile() {
        require(System.getProperty("user.home").equals(System.getProperty("jadventure.check.home")),
                "an isolated native authoring profile is required");
    }

    static void copyWorld(Path source,Path destination) throws IOException {
        try (var files=Files.walk(source)) {
            for (var file:files.filter(Files::isRegularFile).toList()) {
                var target=destination.resolve(source.relativize(file));
                Files.createDirectories(target.getParent());
                Files.copy(file,target);
            }
        }
    }

    static ObjectNode json(Path path) throws IOException { return (ObjectNode)Game.JSON.readTree(path.toFile()); }

    static void write(Path path,ObjectNode data) throws IOException { Files.writeString(path,Game.JSON.writeValueAsString(data)); }

    final Rectangle control(String id) throws Exception { return rendered(()->app.control(id)); }

    final Rectangle required(String id) throws Exception {
        await("native control "+id,()->control(id)!=null);
        return control(id);
    }

    final void click(String id) throws Exception {
        var rect=required(id);
        click((int)rect.getCenterX(),(int)rect.getCenterY());
    }

    final void click(int x,int y) throws Exception {
        rendered(()->{
            press(SDL_EVENT_MOUSE_BUTTON_DOWN,x,y);
            press(SDL_EVENT_MOUSE_BUTTON_UP,x,y);
            return null;
        });
    }

    final void drag(int x,int y,int toX,int toY) throws Exception {
        rendered(()->{
            press(SDL_EVENT_MOUSE_BUTTON_DOWN,x,y);
            try (var event=SDL_Event.calloc()) {
                event.type(SDL_EVENT_MOUSE_MOTION).motion().windowID(app.windowId()).x(toX).y(toY).xrel(toX-x).yrel(toY-y);
                push(event);
            }
            press(SDL_EVENT_MOUSE_BUTTON_UP,toX,toY);
            return null;
        });
    }

    final void key(int key) throws Exception {
        rendered(()->{ nativeKey(key,0); return null; });
    }

    final void replace(String id,String text) throws Exception {
        click(id);
        var bytes=memUTF8(text);
        try {
            rendered(()->{
                nativeKey(SDLK_A,SDL_KMOD_CTRL);
                if (text.isEmpty()) nativeKey(SDLK_DELETE,0);
                else try (var event=SDL_Event.calloc()) {
                    event.type(SDL_EVENT_TEXT_INPUT).text().windowID(app.windowId()).text(bytes);
                    push(event);
                }
                return null;
            });
            for (int frame=0;frame<3;frame++) rendered(()->null);
        } finally {
            memFree(bytes);
        }
    }

    final void capture(String label) throws Exception {
        rendered(()->{
            int width=app.getContext().getFramebufferWidth(), height=app.getContext().getFramebufferHeight();
            var bytes=ByteBuffer.allocateDirect(width*height*4);
            app.getRenderer().readFrameBuffer(null,bytes);
            var pixels=new int[width*height];
            for (int y=height-1;y>=0;y--) for (int x=0;x<width;x++) pixels[y*width+x]=bytes.getInt()>>>8;
            require(Arrays.stream(pixels).distinct().limit(20).count()==20,"native editor framebuffer rendered");
            var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            image.setRGB(0,0,width,height,pixels,0,width);
            require(ImageIO.write(image,"png",evidence.resolve(label+".png").toFile()),"native PNG written");
            return null;
        });
    }

    final <T> T rendered(Callable<T> read) throws Exception { return app.enqueue(read).get(10,TimeUnit.SECONDS); }

    static void await(String label,Callable<Boolean> ready) throws Exception {
        for (int attempt=0;attempt<120;attempt++) {
            if (ready.call()) return;
            Thread.sleep(60);
        }
        throw new AssertionError(label);
    }

    static void require(boolean condition,String message) { if (!condition) throw new AssertionError(message); }

    private void nativeKey(int key,int modifiers) {
        try (var event=SDL_Event.calloc()) {
            event.type(SDL_EVENT_KEY_DOWN).key().windowID(app.windowId()).key(key).mod((short)modifiers).down(true);
            push(event);
        }
    }

    private void press(int type,int x,int y) {
        try (var event=SDL_Event.calloc()) {
            event.type(type).button().windowID(app.windowId()).button((byte)SDL_BUTTON_LEFT)
                    .down(type==SDL_EVENT_MOUSE_BUTTON_DOWN).x(x).y(y);
            push(event);
        }
    }

    private static void push(SDL_Event event) { require(SDL_PushEvent(event),"SDL authoring input dispatch"); }
}
