package org.jadv.client;

import de.neitzel.fx.docking.*;
import javafx.scene.Node;
import javafx.geometry.Rectangle2D;
import javafx.collections.ListChangeListener;
import javafx.stage.Screen;
import javafx.stage.Window;
import java.util.List;
import javafx.scene.control.TabPane;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Owns the docking lifecycle of one live game. */
final class GameWorkspace implements AutoCloseable {
    /** Recheck this workspace when the system removes a screen. */
    private final ListChangeListener<Screen> screens = change -> recoverWindows(
            Screen.getScreens().stream().map(Screen::getVisualBounds).toList());
    /** The only content allowed in the centre. */
    private static final DockableId GAME = new DockableId("game");
    /** Window and group state for this login. */
    private final DockingManager manager;
    /** All known tools, including hidden ones. */
    private final Map<DockableId,Tool> tools = new LinkedHashMap<>();
    /** Declarative default used after a reset.
     * @param tab contents retained for this session
     * @param area original area
     * @param visible whether open by default
     */
    private record Tool(Dockable tab,String area,boolean visible) {}
    /** Actions available even after a tool has been closed. */
    private final Menu view = new Menu("Ansicht");
    /** Reports an unavailable placement to the player. */
    private final Consumer<String> feedback;

    /**
     * @param stage main game window
     * @param map fixed game scene
     * @param exit return to profile selection
     * @param feedback status display
     */
    GameWorkspace(Stage stage, Node map, Runnable exit, Consumer<String> feedback) {
        this(stage,map,exit,feedback,ToolLayout.GAME);
    }

    /** Separate storage for each window role. */
    private final ToolLayout chosen;
    /** Entry point for the additional window, restricted to live account games. */
    final MenuItem wizard=new MenuItem("Magiermodus");
    /** Exit action, unavailable during a level transition. */
    final MenuItem leave=new MenuItem();

    /** Background reads that must not compete with an accepted journey. */
    private final java.util.List<javafx.animation.Timeline> polls=new java.util.ArrayList<>();
    /** Tool roots enabled before the journey, including floating tools. */
    private final java.util.List<Node> paused=new java.util.ArrayList<>();

    /** @param timer account poller owned by a tool in this workspace */
    void register(javafx.animation.Timeline timer) { polls.add(timer); }

    /** @param active whether a journey blocks further input */
    void travelling(boolean active) {
        if (active==leave.isDisable()) return;
        if (active) {
            for (var tool:tools.values()) {
                var node=tool.tab().getContent();
                if (!node.isDisable() && !node.disableProperty().isBound()) {
                    paused.add(node);
                    node.setDisable(true);
                }
            }
            polls.forEach(javafx.animation.Timeline::pause);
        } else {
            paused.forEach(node->node.setDisable(false));
            paused.clear();
            for (var timer:polls) if (timer.getStatus()==javafx.animation.Animation.Status.PAUSED) timer.play();
        }
        leave.setDisable(active);
        wizard.setDisable(active);
        leave.setText(active?"Reise läuft – Verlassen danach möglich":"Spiel verlassen");
    }

    /**
     * @param stage owner of the docking manager
     * @param map permanent central content
     * @param exit close this workspace
     * @param feedback display a layout problem
     * @param chosen independent layout file
     */
    GameWorkspace(Stage stage, Node map, Runnable exit, Consumer<String> feedback,ToolLayout chosen) {
        this(stage,map,exit,feedback,chosen,null);
    }

    /** Character whose local layout is restored. */
    private final java.util.UUID hero;

    /** @param stage parent
     * @param map fixed centre
     * @param exit close session
     * @param feedback show layout errors
     * @param chosen workspace
     * @param hero character or null for shared local views */
    GameWorkspace(Stage stage, Node map, Runnable exit, Consumer<String> feedback,ToolLayout chosen,java.util.UUID hero) {
        this.hero=hero;
        this.chosen=chosen;
        this.feedback = feedback;
        var pane = new DockPane();
        var layout = pane.getInitialLayout();
        var centre = new DockGroupDefinition("centre");
        centre.setSplitDirections(SplitDirections.NONE);
        layout.setCenter(centre);
        var right = new DockSplitDefinition();
        right.setDestinationId("right");
        right.setOrientation(javafx.geometry.Orientation.VERTICAL);
        right.setPosition(.46);
        right.setFirst(edge("gear"));
        right.setSecond(edge("bag"));
        layout.setRight(right);
        layout.setLeft(edge("left"));
        layout.setBottom(edge("bottom"));
        leave.setText(chosen==ToolLayout.GAME?"Spiel verlassen":"Magiermodus beenden");
        leave.setId("leave");
        leave.setOnAction(event -> exit.run());
        var menu = new MenuBar(new Menu("Spiel",null,leave),view);
        menu.setId("gameMenu");
        wizard.setVisible(false);
        wizard.setId("wizard");
        if (chosen==ToolLayout.GAME) menu.getMenus().getFirst().getItems().add(wizard);
        var root = new BorderPane(pane,menu,null,null,null);
        stage.getScene().setRoot(root);
        var options = new DockingOptions();
        options.setPlacementRule(GameWorkspace::placement);
        options.setFallbackTarget(DockTarget.area("right"));
        options.setFloatingWindowCustomizer(config -> {
            config.setTitle("JAdventure");
            config.getStylesheets().addAll(stage.getScene().getStylesheets());
        });
        options.setBeforeShutdown(request -> {
            Screen.getScreens().removeListener(screens);
            try {
                chosen.save(request.snapshot(),hero);
            } catch (IOException | RuntimeException failure) {
                System.err.println("Fensteranordnung konnte nicht gespeichert werden.");
            }
            return CompletableFuture.completedFuture(ShutdownDecision.PROCEED);
        });
        manager = DockingManager.attach(stage,pane,options);
        pane.setId("gameDocks");
        pane.setUserData(manager);
        var game = new Dockable(GAME,map);
        game.setTitle(chosen==ToolLayout.GAME?"Spielwelt":"Magierkarte");
        game.setMainWindowOnly(true);
        game.setCloseCheck(request -> CompletableFuture.completedFuture(
                request.scope().kind()==CloseScope.Kind.TAB ? CloseConsent.VETO : CloseConsent.ALLOW));
        tools.put(GAME,new Tool(game,"centre",true));
        var reset = new MenuItem("Standardlayout");
        reset.setId("view-reset");
        reset.setOnAction(event -> defaults());
        view.getItems().add(reset);
    }

    /** Restores tab groups after all content factories have been registered. */
    void start() {
        boolean restored = false;
        try {
            var snapshot = chosen.read(hero);
            if (snapshot!=null) {
                var result = manager.restore(snapshot,id -> {
                    var tool = tools.get(id);
                    return tool==null ? new DockableResolution.Missing() : new DockableResolution.Available(tool.tab());
                });
                restored = result instanceof RestoreResult.Applied;
                if (!restored) feedback.accept("Standardlayout geladen.");
            }
        } catch (IOException | RuntimeException failure) {
            feedback.accept("Gespeicherte Fensteranordnung ungültig. Standardlayout geladen.");
        }
        if (!restored) defaults();
        else fixCentre();
        Screen.getScreens().addListener(screens);
    }

    /**
     * Keeps the title bar reachable during a live monitor change.
     * @param available remaining visual desktop bounds in screen coordinates
     */
    void recoverWindows(List<Rectangle2D> available) {
        if (available.isEmpty()) return;
        var seen = new java.util.HashSet<Window>();
        for (var tool : tools.values()) {
            var scene = tool.tab().getContent().getScene();
            if (scene==null) continue;
            var window = scene.getWindow();
            if (window==null || !window.isShowing() || !seen.add(window)) continue;
            if (available.stream().anyMatch(screen -> usable(screen,window.getX(),window.getY(),window.getWidth()))) continue;
            var screen = available.getFirst();
            window.setX(screen.getMinX()+16);
            window.setY(screen.getMinY()+16);
            window.setWidth(Math.min(window.getWidth(),screen.getWidth()-32));
            window.setHeight(Math.min(window.getHeight(),screen.getHeight()-32));
        }
    }

    /** Restores geometry, visibility and the original selected tools. */
    private void defaults() {
        for (var entry : tools.entrySet()) {
            if (entry.getValue().visible()) show(entry.getKey());
            else if (manager.findDockable(entry.getKey()).isPresent()) manager.requestTabClose(entry.getKey());
        }
        check(manager.resetLayout());
        fixCentre();
    }

    /** Suppresses the close button for the single permanent game view. */
    private void fixCentre() {
        var map = tools.get(GAME).tab().getContent();
        var pane = map.getScene()==null ? null : map.getScene().lookup("#gameDocks");
        if (pane==null) return;
        // A fixed centre should offer no close button, even before a close request is vetoed.
        pane.lookupAll(".tab-pane").stream().filter(TabPane.class::isInstance).map(TabPane.class::cast)
                .flatMap(group -> group.getTabs().stream()).filter(tab -> tab.getContent()==map)
                .forEach(tab -> tab.setClosable(false));
    }

    /** @param id known tool to activate or reopen */
    void show(DockableId id) {
        var tool = tools.get(id);
        if (manager.findDockable(id).isPresent()) check(manager.activate(id));
        else check(manager.open(tool.tab(),DockTarget.area(tool.area())));
    }

    /**
     * @param id stable area key
     * @return edge that yields space when no tool is open
     */
    private static DockGroupDefinition edge(String id) {
        var group = new DockGroupDefinition(id);
        group.setPreferredWidth(300);
        group.setPreferredHeight(155);
        group.setVisibleWhenEmpty(false);
        group.setReleaseSpaceWhenEmpty(true);
        return group;
    }

    /**
     * @param item moving tab
     * @param target resolved placement
     * @return refusal for any operation displacing or covering the map
     */
    private static Optional<DockFailure> placement(Dockable item, ResolvedDockTarget target) {
        boolean centre = target instanceof ResolvedDockTarget.Insertion slot && slot.groupId().value().equals("centre");
        if (GAME.equals(item.getId()) != centre ||
                target instanceof ResolvedDockTarget.Split split && split.groupId().value().equals("centre")) {
            return Optional.of(new DockFailure(DockFailure.Code.PLACEMENT_REJECTED,item.getId(),
                    "Die Spielwelt bleibt in der Mitte.",null));
        }
        return Optional.empty();
    }

    /**
     * @param key stable tool key
     * @param title menu and tab caption
     * @param content live game control
     * @param area preferred edge
     * @param visible whether the tool starts open
     */
    void tool(String key,String title,Node content,String area,boolean visible) {
        var id = new DockableId(key);
        var item = new MenuItem(title);
        var tab = new Dockable(id,content);
        tab.setTitle(title);
        tools.put(id,new Tool(tab,area,visible));
        item.setId("view-"+key);
        item.setOnAction(event -> {
            if (manager.activeDockable()!=null && manager.activeDockable().getId().equals(id)) {
                manager.requestTabClose(id);
            } else show(id);
        });
        view.getItems().add(view.getItems().size()-1,item);
    }

    /** @param result action that may have been rejected */
    private void check(ActionResult result) {
        if (result instanceof ActionResult.Rejected rejected) feedback.accept(manager.describeFailure(rejected.failure()));
    }

    @Override public void close() {
        manager.requestManagerClose();
    }

    /** Require a reachable drag area on one display.
     * @param screen usable display area
     * @param x left edge
     * @param y title bar top
     * @param width window width
     * @return true if at least 96 by 24 pixels of the title strip fit, or its entire narrower width */
    static boolean usable(Rectangle2D screen,double x,double y,double width) {
        return width>0 && y>=screen.getMinY() && y+24<=screen.getMaxY()
                && Math.min(x+width,screen.getMaxX())-Math.max(x,screen.getMinX())>=Math.min(width,96);
    }
}
