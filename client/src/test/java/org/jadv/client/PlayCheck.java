package org.jadv.client;

import de.neitzel.fx.docking.*;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/** Interactive display check run with a second, packaged client by scripts/check-play. */
public final class PlayCheck {
    /** Entry point only. */
    private PlayCheck() {}

    /** Opens the production application and drives only its public controls.
     * @param args output directory and test server address
     */
    public static void main(String[] args) {
        var outcome=new FxFailure();
        Thread.ofPlatform().daemon().start(()->{
            try {
                for (int i=0;i<100;i++) {
                    Thread.sleep(100);
                    try {
                        if (fx(()->!Window.getWindows().isEmpty())) break;
                    } catch (IllegalStateException starting) { continue; }
                }
                check(Path.of(args[0]),args[1]);
                // Request both exits while both event loops are still running.
                if (!"1".equals(System.getenv("JADV_TEST_NO_SIGNAL"))) {
                    java.nio.file.Files.createFile(Path.of(args[0],"finish"));
                    System.out.println("finish signal ns "+System.nanoTime());
                }
                leave();
                await(() -> root().lookup("#join") != null, "signed out");
                // Let the new scene finish its layout and native focus callbacks before the last window closes.
                Thread.sleep(600);
                fx(()->{ Window.getWindows().getFirst().hide(); outcome.passed(); return null; });
            } catch (Throwable failure) {
                try { capture(Path.of(args[0]),"failure"); } catch (Exception ignored) { }
                outcome.stop(failure);
            }
        });
        Application.launch(Adventure.class);
        outcome.finish();
    }

    /** Runs one operation on the JavaFX thread.
     * @param task interface operation
     * @return its result
     * @param <T> result type
     * @throws Exception on UI failure
     */
    private static <T> T fx(Callable<T> task) throws Exception {
        var result=new FutureTask<>(task);
        Platform.runLater(result);
        return result.get(15,TimeUnit.SECONDS);
    }

    /** Gets the displayed screen.
     * @return current scene root
     */
    private static Parent root() { return Window.getWindows().getFirst().getScene().getRoot(); }

    /** Waits for an observable result.
     * @param test application-thread predicate
     * @param label diagnostic
     * @throws Exception if the UI does not respond
     */
    private static void await(Callable<Boolean> test,String label) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime()<end) {
            if (fx(test)) return;
            Thread.sleep(70);
        }
        throw new AssertionError(label);
    }

    /** Clicks an existing action.
     * @param id control ID
     * @throws Exception if unavailable
     */
    private static void press(String id) throws Exception {
        await(()->root().lookup("#"+id) instanceof Button b && !b.isDisabled(),id);
        fx(()->{ ((Button)root().lookup("#"+id)).fire(); return null; });
    }

    /** Saves full-window visual evidence.
     * @param out evidence directory
     * @param name screenshot stem
     * @throws Exception on rendering or output failure
     */
    private static void capture(Path out,String name) throws Exception {
        var image=fx(()->SwingFXUtils.fromFXImage(root().snapshot(null,null),null));
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }

    /** Sends a primary click at the projected location.
     * @param point local map pixels
     * @param field actual rendered world
     */
    private static void click(Point2D point,Field field) {
        var p=field.localToScene(point);
        field.fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED,p.getX(),p.getY(),p.getX(),p.getY(),
                MouseButton.PRIMARY,1,false,false,false,false,false,false,false,false,false,true,null));
    }

    /** Uses two distinct buttons for two copies of a shield from the same site.
     * @param out screenshot directory
     * @throws Exception on UI failure
     */
    private static void respawn(Path out) throws Exception {
        // verifies: JADV-25 JADV-27
        var ids = new java.util.ArrayList<String>();
        for (int i=0; i<2; ++i) {
            await(() -> root().lookupAll(".loot-shield").size()==2,"both offers");
            String id = fx(() -> {
                var field = (Field)root().lookup("#field");
                Node west = root().lookupAll(".loot-shield").stream()
                        .min(java.util.Comparator.comparingDouble(n -> n.getBoundsInParent().getCenterX()))
                        .orElseThrow();
                var bounds = west.getBoundsInParent();
                click(new Point2D(bounds.getCenterX(),bounds.getCenterY()),field);
                return west.getId().substring("take-".length());
            });
            if (ids.contains(id)) throw new AssertionError("Reused offer ID");
            ids.add(id);
            await(() -> root().lookup("#equip-"+id)!=null && root().lookup("#take-"+id)==null,"shield pickup");
        }
        capture(out,"two-shields");
        press("equip-"+ids.getFirst());
        await(() -> root().lookup("#equip-"+ids.getFirst())==null,"first shield");
        press("equip-"+ids.getLast());
        await(() -> root().lookup("#equip-"+ids.getFirst())!=null
                && root().lookup("#equip-"+ids.getLast())==null,"second shield");
        System.out.println("OK: respawn, two inventory entries, independent equipment swap");
    }

    /** P9. Walk to the bridge and collect the shield on the opposite bank.
     * @param out screenshots
     * @throws Exception on UI failure
     */
    private static void mill(Path out) throws Exception {
        // verifies: JADV-28 JADV-30
        for (int i=0;i<3;i++) press("minus");
        fx(()->{
            Field field=(Field)root().lookup("#field");
            click(field.project(12.5,12.5,0),field);
            return null;
        });
        if ("gesperrt".equals(System.getenv("JADV_TEST_LEVEL"))) {
            await(()->((Label)root().lookup(".feedback")).getText().contains("nicht erreichbar"),"barrier");
            capture(out,"barrier");
        } else {
            await(()->onRoad(12.5),"open road");
        }
        fx(()->{
            Field field=(Field)root().lookup("#field");
            click(field.project(15,12.5,0),field);
            return null;
        });
        await(()->onRoad(15),"west bank");
        capture(out,"bridge");
        String id=fx(()->{
            Field field=(Field)root().lookup("#field");
            Node label=root().lookup(".loot-shield");
            var bounds=label.getBoundsInParent();
            click(new Point2D(bounds.getCenterX(),bounds.getCenterY()),field);
            return label.getId().substring("take-".length());
        });
        await(()->root().lookup("#equip-"+id)!=null,"east bank");
        System.out.println("OK: mill road, bridge and shield");
    }

    /** Tests the position tracked by the camera.
     * @param x expected position on the road
     * @return true on arrival
     */
    private static boolean onRoad(double x) {
        Field field=(Field)root().lookup("#field");
        var center=field.unproject(field.getWidth()/2,field.getHeight()/2);
        return Math.hypot(center.x()-x,center.y()-12.5)<.1;
    }

    /** @throws Exception when the game cannot leave through the main menu */
    private static void leave() throws Exception {
        fx(() -> {
            ((MenuBar)root().lookup("#gameMenu")).getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
    }

    /** Checks JADV-44 against the manager attached to the live game. */
    private static void checkWorkspace() {
        var manager = (DockingManager)root().lookup("#gameDocks").getUserData();
        var game = new DockableId("game");
        var tool = new DockableId("inventory");
        if (root().lookup("#gameMenu")==null || !(manager.checkMove(game,DockTarget.floating()) instanceof MoveCheck.Rejected)
                || !(manager.checkMove(tool,DockTarget.area("centre")) instanceof MoveCheck.Rejected)
                || !(manager.checkMove(tool,DockTarget.area("top")) instanceof MoveCheck.Rejected)) {
            throw new AssertionError("game must remain fixed");
        }
        for (String edge : List.of("left","bottom","right")) {
            if (!(manager.checkMove(game,DockTarget.area(edge)) instanceof MoveCheck.Rejected))
                throw new AssertionError("map moved to "+edge);
            if (!(manager.checkMove(tool,DockTarget.area(edge)) instanceof MoveCheck.Rejected)) continue;
            throw new AssertionError(edge);
        }
    }

    /**
     * Exercises JADV-44 and JADV-45 with the actual menu and tab contents.
     * @throws Exception on a lost window, duplicate control or rejected placement
     */
    private static void tools() throws Exception {
        var manager = fx(() -> (DockingManager)root().lookup("#gameDocks").getUserData());
        var bag = new DockableId("inventory");
        var gear = new DockableId("equipment");
        fx(() -> {
            view("surroundings");
            if (!(root().lookup("#surroundings") instanceof javafx.scene.control.ListView<?> visible)
                    || !visible.getItems().contains("Mira")) throw new AssertionError("surroundings");
            view("events");
            if (root().lookup("#events")==null) throw new AssertionError("events");
            view("events");
            return null;
        });
        await(() -> manager.findDockable(new DockableId("events")).isEmpty(),"hide events");
        fx(() -> {
            manager.requestTabClose(new DockableId("surroundings"));
            return null;
        });
        await(() -> manager.findDockable(new DockableId("surroundings")).isEmpty(),"hide surroundings");
        fx(() -> {
            moved(manager.move(bag,DockTarget.floating()));
            if (manager.layout().windows().size()!=2) throw new AssertionError("floating");
            moved(manager.move(bag,DockTarget.group(new DockGroupId("gear"))));
            moved(manager.move(gear,DockTarget.split(new DockGroupId("gear"),javafx.geometry.Side.BOTTOM)));
            return null;
        });
        fx(() -> { manager.requestTabClose(bag); return null; });
        await(() -> manager.findDockable(bag).isEmpty(),"close inventory");
        fx(() -> { view("inventory"); return null; });
        await(() -> manager.findDockable(bag).isPresent(),"reopen inventory");
        fx(() -> {
            if (manager.resetLayout() instanceof ActionResult.Rejected rejection) throw new AssertionError(rejection);
            return null;
        });
        await(() -> manager.layout().windows().size()==1 && root().lookup("#inventory")!=null,"reset");
    }

    /** @param result placement expected to change the workspace */
    private static void moved(ActionResult result) {
        if (!(result instanceof ActionResult.Applied)) throw new AssertionError(result);
    }

    /** @param key menu action for one tool */
    private static void view(String key) {
        ((MenuBar)root().lookup("#gameMenu")).getMenus().getLast().getItems().stream()
                .filter(item -> ("view-"+key).equals(item.getId())).findFirst().orElseThrow().fire();
    }

    /** Tests P1, P2, P5 and P6 using the production controls.
     * @param out screenshot directory
     * @param server independent save and port
     * @throws Exception if a check fails
     */
    private static void check(Path out,String server) throws Exception {
        // verifies: JADV-06 JADV-07 JADV-08 JADV-09 JADV-10 JADV-13 JADV-14 JADV-15 JADV-16
        capture(out,"login");
        fx(()->{ ((TextField)root().lookup("#server")).setText(server); return null; });
        press("profile-Robin");
        press("join");
        await(()->root().lookupAll(".actor").stream().anyMatch(n->n instanceof Label l && l.getText().equals("Mira")),"Mira");
        Thread.sleep(400);
        capture(out,"meadow");
        fx(() -> {
            checkWorkspace();
            return null;
        });
        tools();
        if (System.getenv("JADV_TEST_LEVEL")!=null) {
            mill(out);
            return;
        }
        if ("1".equals(System.getenv("JADV_TEST_RESPAWN"))) {
            respawn(out);
            return;
        }
        fx(()->{
            Field f=(Field)root().lookup("#field");
            Point2D water=f.project(22.7,10.3,0);
            var p=f.unproject(water.getX(),water.getY());
            if (Math.hypot(p.x()-22.7,p.y()-10.3)>.0001) throw new AssertionError("projection");
            click(water,f);
            return null;
        });
        await(()->((Label)root().lookup(".feedback")).getText().contains("nicht erreichbar"),"pond");
        fx(() -> {
            view("events");
            var log = (javafx.scene.control.ListView<?>)root().lookup("#events");
            if (!log.getItems().getFirst().toString().contains("nicht erreichbar")) {
                throw new AssertionError("event history");
            }
            view("events");
            return null;
        });
        await(() -> root().lookup("#events")==null,"hide history");
        Thread.sleep(250);
        fx(()->{
            Field f=(Field)root().lookup("#field");
            click(f.project(17.5,18,0),f);
            return null;
        });
        press("run");
        await(()->{
            Field f=(Field)root().lookup("#field");
            var center=f.unproject(f.getWidth()/2,f.getHeight()/2);
            return Math.hypot(center.x()-17.5,center.y()-18)<.1;
        },"ground destination");
        press("minus");
        press("minus");
        press("minus");
        var ids = new java.util.HashMap<String,String>();
        for (String type:List.of("chest","legs","sword","shield","greatsword")) {
            String id = fx(()->{
                var field=(Field)root().lookup("#field");
                Node label=root().lookup(".loot-"+type);
                var b=label.getBoundsInParent();
                click(new Point2D(b.getCenterX(),b.getCenterY()),field);
                return label.getId().substring("take-".length());
            });
            ids.put(type, id);
            await(()->root().lookup("#equip-"+id)!=null,"pickup "+id);
            if (!type.equals("greatsword")) {
                press("equip-"+id);
                await(()->root().lookup("#equip-"+id)==null,"wear "+id);
            }
        }
        press("block");
        Thread.sleep(420);
        capture(out,"sword");
        press("equip-"+ids.get("greatsword"));
        await(()->root().lookup("#equip-"+ids.get("sword"))!=null && root().lookup("#equip-"+ids.get("shield"))!=null,"displacement");
        press("attack");
        Thread.sleep(500);
        capture(out,"greatsword");
        press("slot-off");
        await(()->root().lookup("#equip-"+ids.get("greatsword"))!=null,"free both hands");
        leave();
        Thread.sleep(400);
        press("join");
        await(()->root().lookup("#equip-"+ids.get("greatsword"))!=null && root().lookup("#slot-legs")!=null,"reconnect");
        capture(out,"restored");
        System.out.println("OK: two JavaFX clients, ground click, projected water, five pickups, gear, gestures, reconnect");
    }
}
