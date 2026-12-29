package org.jadv.client;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.math.ColorRGBA;
import com.jme3.system.AppSettings;
import com.jme3.system.lwjgl.LwjglWindow;
import java.awt.Rectangle;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jadv.client.authoring.EditorAnimalPreview;
import org.jadv.client.authoring.LocalPlayPreview;
import org.jadv.client.authoring.ProjectEditorWorkspace;
import org.jadv.client.authoring.RecentWorldProjects;
import org.jadv.client.menu.Overlay;
import org.jadv.client.window.GameWindow;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_EventFilter;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLVideo.SDL_SetWindowMinimumSize;
import static org.lwjgl.system.JNI.invokePPZ;

/** Standalone JAdventure authoring desktop. The SDL thread owns its window and draft view. */
public final class ProjectEditor extends SimpleApplication {
    private final GameWindow window;
    private final ProjectEditorWorkspace workspace;
    private Overlay overlay;
    private CloseRequests closeRequests;
    private int windowId;
    private int width,height,pixelsX,pixelsY;
    private double scale=1;

    /** @param profileDirectory local editor-only preferences directory @param initialWorld optional project path */
    ProjectEditor(Path profileDirectory,Path initialWorld) {
        super(new AppState[0]);
        window=new GameWindow(false,0,profileDirectory.resolve("window-v1.txt"));
        workspace=new ProjectEditorWorkspace(new RecentWorldProjects(profileDirectory.resolve("recent-projects.json")),
                initialWorld,this::stop,Launcher.class);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config=new AppSettings(true);
        config.setTitle("JAdventure · Welteditor");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        window.configure(config);
        config.setDisplayScaleMode(AppSettings.DISPLAY_SCALE_DPI_AWARE);
        config.setAudioRenderer(null);
        config.setUseInput(false);
        config.setGammaCorrection(false);
        config.setFrameRate(60);
        setSettings(config);
    }

    /** @param args no argument or a World.json file or directory to open */
    public static void main(String[] args) {
        if (args.length==1 && "--help".equals(args[0])) {
            System.out.println("Usage: scripts/world-editor [World.json|PROJECT_DIRECTORY]");
            return;
        }
        if (args.length>1) {
            System.err.println("Ein World.json oder einen Projektordner angeben.");
            System.exit(2);
            return;
        }
        try {
            var profile=Path.of(System.getProperty("user.home"),".jadventure","editor");
            var initial=args.length==0?null:Path.of(args[0]).toAbsolutePath().normalize();
            new ProjectEditor(profile,initial).start();
        } catch (InvalidPathException invalid) {
            System.err.println("Projektpfad prüfen.");
            System.exit(2);
        }
    }

    /** @return no bundled engine font, since the overlay uses system text rendering */
    @Override protected BitmapFont loadGuiFont() { return null; }

    @Override public void simpleInitApp() {
        var desktop=(LwjglWindow)context;
        windowId=desktop.getWindowId();
        closeRequests=new CloseRequests(windowId);
        SDL_SetWindowMinimumSize(desktop.getWindowHandle(),640,420);
        window.opened(desktop.getWindowHandle());
        workspace.previewRenderer(new EditorAnimalPreview(assetManager,renderManager));
        workspace.opened(desktop.getWindowHandle());
        viewPort.setBackgroundColor(ColorRGBA.fromRGBA255(12,27,34,255));
        overlay=new Overlay(assetManager);
        guiNode.attachChild(overlay.getPanel());
        desktop.registerSdlEventListener(this::receive);
    }

    @Override public void simpleUpdate(float tpf) {
        if (closeRequests.requested.getAndSet(false)) workspace.requestClose();
        window.update();
        workspace.tick(System.nanoTime());
        var current=context.getSettings();
        int w=current.getWindowWidth(),h=current.getWindowHeight();
        var gui=guiViewPort.getCamera();
        if (w<=0 || h<=0 || gui.getWidth()<=0 || gui.getHeight()<=0) return;
        double nextScale=window.scale()/100.0;
        if (w!=width || h!=height || gui.getWidth()!=pixelsX || gui.getHeight()!=pixelsY || nextScale!=scale) {
            width=w;
            height=h;
            pixelsX=gui.getWidth();
            pixelsY=gui.getHeight();
            scale=nextScale;
            workspace.layout(Math.max(1,(int)Math.ceil(w/scale)),Math.max(1,(int)Math.ceil(h/scale)));
            overlay.getPanel().setLocalScale(pixelsX,pixelsY,1);
        }
        if (workspace.repaint()) overlay.draw(workspace.width(),workspace.height(),workspace::draw);
        workspace.previewFrame(pixelsX,pixelsY,tpf);
    }

    /** @param event borrowed SDL input for this window */
    private void receive(SDL_Event event) {
        if (event.window().windowID()!=windowId || width<=0 || height<=0) return;
        switch (event.type()) {
            case SDL_EVENT_MOUSE_BUTTON_DOWN -> {
                if (event.button().button()==SDL_BUTTON_LEFT)
                    workspace.press(logical(event.button().x()),logical(event.button().y()));
            }
            case SDL_EVENT_MOUSE_BUTTON_UP -> {
                if (event.button().button()==SDL_BUTTON_LEFT)
                    workspace.release(logical(event.button().x()),logical(event.button().y()));
            }
            case SDL_EVENT_MOUSE_MOTION -> workspace.motion(logical(event.motion().x()),logical(event.motion().y()));
            case SDL_EVENT_MOUSE_WHEEL -> workspace.wheel(logical(event.wheel().mouse_x()),
                    logical(event.wheel().mouse_y()),Math.round(event.wheel().y()));
            case SDL_EVENT_TEXT_INPUT -> workspace.text(event.text().textString(),true);
            case SDL_EVENT_TEXT_EDITING -> workspace.text(event.edit().textString(),false);
            case SDL_EVENT_KEY_DOWN -> workspace.key(event.key().key(),event.key().mod(),event.key().repeat());
            case SDL_EVENT_WINDOW_FOCUS_LOST -> workspace.blur();
            case SDL_EVENT_WINDOW_FOCUS_GAINED -> workspace.checkFiles();
            default -> { }
        }
    }

    private int logical(float value) { return (int)Math.floor(value/scale); }

    /** @return SDL window identifier used by the desktop driver */
    int windowId() { return windowId; }

    /** @param id visible action key @return the action's actual SDL hit bounds, or null when absent */
    Rectangle control(String id) {
        var box=workspace.control(id);
        return box==null?null:new Rectangle((int)Math.round(box.x()*scale),(int)Math.round(box.y()*scale),
                (int)Math.round(box.width()*scale),(int)Math.round(box.height()*scale));
    }

    /** @param point map coordinate @return actual SDL hit location for the rendered level */
    java.awt.Point levelPoint(org.jadv.protocol.terrain.Point point) {
        var painted=workspace.levelPoint(point);
        return painted==null?null:new java.awt.Point((int)Math.round(painted.x*scale),(int)Math.round(painted.y*scale));
    }

    /** @return the rendered level status */
    String levelStatus() { return workspace.levelStatus(); }

    /** @return current balancing status drawn in the native window */
    String balanceStatus() { return workspace.balanceStatus(); }
    LocalPlayPreview.Status previewStatus() { return workspace.previewStatus(); }

    @Override public void requestClose(boolean esc) { workspace.requestClose(); }

    @Override public void destroy() {
        if (closeRequests!=null) closeRequests.close();
        workspace.blur();
        workspace.closePreview();
        window.close();
        super.destroy();
    }

    /** Keep jME rendering long enough to show the editor's decision for an SDL close request. */
    private static final class CloseRequests implements AutoCloseable {
        private final AtomicBoolean requested=new AtomicBoolean();
        private final SDL_EventFilter filter;
        private final long previous,previousData;

        /** @param windowId the only native window this editor may close */
        CloseRequests(int windowId) {
            try (var stack=MemoryStack.stackPush()) {
                var previousFilter=stack.mallocPointer(1);
                var previousUserData=stack.mallocPointer(1);
                boolean hadFilter=SDL_GetEventFilter(previousFilter,previousUserData);
                previous=hadFilter?previousFilter.get(0):0;
                previousData=hadFilter?previousUserData.get(0):0;
            }
            filter=SDL_EventFilter.create((unused,event)->{
                if (previous!=0 && !invokePPZ(previousData,event,previous)) return false;
                int type=SDL_Event.ntype(event);
                if (type==SDL_EVENT_QUIT || type==SDL_EVENT_WINDOW_CLOSE_REQUESTED
                        && SDL_Event.nwindow(event).windowID()==windowId) {
                    requested.set(true);
                    return false;
                }
                return true;
            });
            SDL_SetEventFilter(filter,0);
        }

        /** Restore the previous native callback before freeing the editor's callback. */
        @Override public void close() {
            try (var stack=MemoryStack.stackPush()) {
                var current=stack.mallocPointer(1);
                if (SDL_GetEventFilter(current,null) && current.get(0)==filter.address())
                    nSDL_SetEventFilter(previous,previousData);
            } finally {
                filter.free();
            }
        }
    }
}
