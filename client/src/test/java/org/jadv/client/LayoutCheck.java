package org.jadv.client;

import de.neitzel.fx.docking.*;
import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.layout.StackPane;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** JADV-44. Runs each layout scenario in a fresh JavaFX process with a shared disposable home. */
public final class LayoutCheck extends Application {
    /** Checked after the toolkit has stopped, including delayed close failures. */
    private static final FxFailure outcome=new FxFailure();
    /** Created by the JavaFX launcher. */
    public LayoutCheck() {}

    /** @param args one of save, restore, reset or corrupt */
    public static void main(String[] args) {
        if (args.length!=1 || !List.of("save","restore","reset","corrupt").contains(args[0]))
            throw new IllegalArgumentException("Unknown layout check");
        launch(args);
        outcome.finish();
    }

    /**
     * @param stage disposable game window
     * @throws Exception if a snapshot or window is incorrect
     */
    @Override public void start(Stage stage) throws Exception {
        var mode = getParameters().getRaw().getFirst();
        if (!List.of("save","restore","reset","corrupt").contains(mode)) throw new IllegalArgumentException("Unknown layout check");
        stage.setScene(new Scene(new StackPane(),1200,750));
        stage.show();
        var messages = new ArrayList<String>();
        var workspace = new GameWorkspace(stage,new Label("Map"),stage::close,messages::add);
        workspace.tool("character","Character",new Label("Character"),"gear",true);
        workspace.tool("equipment","Equipment",new Label("Equipment"),"gear",true);
        workspace.tool("inventory","Inventory",new Label("Inventory"),"bag",true);
        workspace.tool("events","Events",new Label("Events"),"bottom",false);
        workspace.start();
        var manager = (DockingManager)stage.getScene().lookup("#gameDocks").getUserData();
        var bag = new DockableId("inventory");
        var gear = new DockableId("equipment");
        var character = new DockableId("character");
        var events = new DockableId("events");
        var view = ((MenuBar)stage.getScene().lookup("#gameMenu")).getMenus().getLast();
        if (mode.equals("corrupt") == messages.isEmpty()) throw new AssertionError(messages);
        if (mode.equals("save") || mode.equals("reset")) {
            view.getItems().stream().filter(i -> "view-events".equals(i.getId())).findFirst().orElseThrow().fire();
            manager.requestTabClose(character);
            if (!(manager.move(events,DockTarget.group(new DockGroupId("gear"))) instanceof ActionResult.Applied)
                    || !(manager.move(bag,DockTarget.floating()) instanceof ActionResult.Applied)) {
                throw new AssertionError("arrangement");
            }
            if (mode.equals("reset")) {
                if (manager.findDockable(character).isPresent() || manager.layout().windows().size()!=2
                        || manager.findDockable(events).isEmpty()) throw new AssertionError("reset precondition");
                view.getItems().stream().filter(i->"view-reset".equals(i.getId())).findFirst().orElseThrow().fire();
            }
        } else if (mode.equals("restore")) {
            if (manager.findDockable(character).isPresent() || manager.layout().windows().size()!=2
                    || manager.layout().windows().stream().filter(DockLayoutView.Window::main)
                    .flatMap(w -> w.areas().stream()).flatMap(a -> a.groups().stream())
                    .noneMatch(g -> g.dockableIds().containsAll(List.of(gear,events)))) {
                throw new AssertionError("lost tab state");
            }
            var window = manager.findDockable(bag).orElseThrow().getContent().getScene().getWindow();
            if (window==stage || !window.isShowing()
                    || Screen.getScreensForRectangle(window.getX(),window.getY(),40,30).isEmpty()) {
                throw new AssertionError("unreachable inventory");
            }
            var bounds=Screen.getPrimary().getVisualBounds();
            if (GameWorkspace.usable(bounds,bounds.getMaxX()-1,bounds.getMinY(),440)
                    || GameWorkspace.usable(bounds,bounds.getMinX(),bounds.getMinY()-23,440)
                    || !GameWorkspace.usable(bounds,bounds.getMaxX()-96,bounds.getMinY(),440))
                throw new AssertionError("title bar threshold");
            window.setX(90000);
            window.setY(90000);
            workspace.recoverWindows(List.of(Screen.getPrimary().getVisualBounds()));
            if (Screen.getScreensForRectangle(window.getX(),window.getY(),40,30).isEmpty()) {
                throw new AssertionError("live recovery");
            }
            view.getItems().getLast().fire();
        }
        if (!mode.equals("save") && (manager.layout().windows().size()!=1 || manager.findDockable(bag).isEmpty()
                || manager.findDockable(character).isEmpty() || manager.findDockable(events).isPresent())) {
            throw new AssertionError("default visibility");
        }
        var expected=manager.snapshot();
        workspace.close();
        var saved = ToolLayout.GAME.read();
        if (saved==null || Files.exists(ToolLayout.WIZARD.file())) throw new AssertionError("layout storage");
        if (mode.equals("reset") && !saved.equals(expected))
            throw new AssertionError("default layout not persisted");
        if (mode.equals("save")) {
            var windows = saved.windows().stream().map(window -> window.main() ? window :
                    new LayoutSnapshot.Window(window.id(),false,new Rectangle2D(90000,90000,440,280),window.roots())).toList();
            ToolLayout.GAME.save(new LayoutSnapshot(saved.version(),windows,saved.activeDockableId(),
                    saved.returnPositions(),saved.initialIntents()));
        }
        if (mode.equals("corrupt")) {
            var unbound=new LayoutSnapshot(saved.version(),List.of(),saved.activeDockableId(),
                    saved.returnPositions(),saved.initialIntents());
            ToolLayout.GAME.save(unbound);
            try {
                ToolLayout.GAME.read();
                throw new AssertionError("missing main window accepted");
            } catch (java.io.IOException expectedFailure) {
                ToolLayout.GAME.save(saved);
            }
        }
        int displays=Screen.getScreens().size();
        var settle=new javafx.animation.PauseTransition(javafx.util.Duration.millis(600));
        settle.setOnFinished(event -> {
            try {
                stage.close();
                if (stage.isShowing()) throw new AssertionError("layout window still open");
                outcome.passed();
                System.out.println("OK: "+mode+" on "+displays+" display(s)");
            } catch (Throwable failure) {
                outcome.stop(failure);
            }
        });
        settle.play();
    }
}
