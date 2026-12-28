package org.jadv.editor;

import de.jadventure.world.WorldCatalog;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import org.jadv.protocol.BuildKit;
import org.jadv.protocol.Point;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Display check for P10 with an isolated JSON copy and the real JavaFX controls. */
public final class EditorCheck {
    /** Entry point only. */
    private EditorCheck() {}

    /** Executes on the application thread.
     * @param action UI interaction
     * @param <T> result type
     * @return value from the UI
     * @throws Exception on failure
     */
    private static <T> T fx(Callable<T> action) throws Exception {
        var task=new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10,TimeUnit.SECONDS);
    }

    /** Looks up a control in the document or a modal dialog.
     * @param id control ID
     * @return matching control
     */
    private static Node find(String id) {
        for (Window w:Window.getWindows()) {
            Node n=w.getScene().getRoot().lookup("#"+id);
            if (n!=null) return n;
        }
        throw new AssertionError(id);
    }

    /** Waits for a control after application start or a modal transition.
     * @param id required ID
     * @throws Exception on timeout
     */
    private static void await(String id) throws Exception {
        for (int i=0;i<120;i++) {
            Thread.sleep(80);
            try {
                if (fx(() -> Window.getWindows().stream().anyMatch(w ->
                        w.getScene().getRoot().lookup("#"+id)!=null))) return;
            } catch (IllegalStateException starting) { continue; }
        }
        throw new AssertionError("Missing "+id);
    }

    /** Activates a visible command.
     * @param id button ID
     * @throws Exception on failure
     */
    private static void press(String id) throws Exception {
        fx(() -> { ((ButtonBase)find(id)).fire(); return null; });
    }

    /** Clicks the cell to place a pin or part, optionally opening a modal form.
     * @param point desired world position
     * @param modal wait for placement dialog
     * @throws Exception on UI failure
     */
    private static void click(Point point,boolean modal) throws Exception {
        var task=new FutureTask<Void>(() -> {
            var atlas=(Atlas)find("atlas");
            var p=atlas.localToScene(atlas.pixel(point));
            atlas.fireEvent(new MouseEvent(MouseEvent.MOUSE_RELEASED,p.getX(),p.getY(),p.getX(),p.getY(),
                    MouseButton.PRIMARY,1,false,false,false,false,false,false,false,false,false,true,null));
            return null;
        });
        Platform.runLater(task);
        if (modal) await("apply");
        else task.get(10,TimeUnit.SECONDS);
    }

    /** Clicks a part cell using the grid's real screen transform.
     * @param x zero-based column
     * @param y zero-based row from the bottom
     * @throws Exception on UI failure
     */
    private static void cell(int x,int y) throws Exception {
        fx(() -> {
            var grid=(PartCanvas)find("part-grid");
            var p=grid.localToScene(grid.pixel(new Point(x+.5,y+.5)));
            for (var event : java.util.List.of(MouseEvent.MOUSE_PRESSED,MouseEvent.MOUSE_RELEASED))
                grid.fireEvent(new MouseEvent(event,p.getX(),p.getY(),p.getX(),p.getY(),
                        MouseButton.PRIMARY,1,false,false,false,false,event==MouseEvent.MOUSE_PRESSED,
                        false,false,false,false,true,null));
            return null;
        });
    }

    /** Paints and stamps a new part twice using real controls and a disposable world.
     * @param file open copy
     * @param out evidence directory
     * @throws Exception on UI or file failure
     */
    private static void parts(Path file,Path out) throws Exception {
        // verifies: JADV-34 JADV-35 JADV-36
        Platform.runLater(() -> ((ButtonBase)find("new-part")).fire());
        await("part-grid");
        fx(() -> { ((TextField)find("part-id")).setText("waldsteg"); return null; });
        press("brush-water");
        for (int j=0;j<5;j++) cell(2,j);
        press("brush-w");
        for (int i=0;i<5;i++) cell(i,2);
        press("brush-bridge");
        cell(2,2);
        press("brush-pine");
        cell(0,4);
        cell(1,3);
        cell(4,0);
        press("brush-rock");
        cell(4,3);
        press("brush-stump");
        cell(0,0);
        press("part-undo");
        press("part-redo");
        press("brush-item-shield");
        cell(3,2);
        Platform.runLater(() -> ((ButtonBase)find("edit-item-fund-1")).fire());
        await("local-seconds");
        fx(() -> { ((TextField)find("local-seconds")).setText("12"); return null; });
        press("apply");
        press("brush-item-sword");
        cell(1,1);
        press("move-item-fund-2");
        cell(1,2);
        var image=fx(() -> SwingFXUtils.fromFXImage(find("part-grid").getScene().getRoot().snapshot(null,null),null));
        ImageIO.write(image,"png",out.resolve("part.png").toFile());
        press("apply-part");
        await("part-waldsteg");
        click(new Point(1.5,1.5),false);
        click(new Point(6.5,1.5),false);
        press("save");
        var level=WorldCatalog.load(file).level("frei");
        if (level.map().cell(2,0)!='~' || level.map().cell(7,2)!='='
                || !level.spawns().get("part/1/0/fund-2").position().equals(new Point(6.5,2.5))
                || level.spawns().get("part/0/0/fund-1").respawnSeconds()!=12
                || level.map().obstacles().stream().noneMatch(o -> o.kind().equals("pine") && o.x()==5.5 && o.y()==4.5))
            throw new AssertionError(level);
        Platform.runLater(() -> ((javafx.scene.control.MenuButton)find("edit-part")).getItems().stream()
                .filter(item -> item.getText().startsWith("waldsteg")).findFirst().orElseThrow().fire());
        await("part-grid");
        press("delete-solid-0");
        press("cancel-part");
        press("save");
        if (!level.equals(WorldCatalog.load(file).level("frei"))) throw new AssertionError("Cancel changed part");
        System.out.println("OK: terrain, objects, local items, repeated slots, cancel and reload");
    }

    /**
     * Paints the bundled surfaces with the real controls and checks them in the saved document.
     * @param file open copy
     * @param out evidence directory
     * @throws Exception on UI or file failure
     */
    private static void courtyard(Path file, Path out) throws Exception {
        // verifies: JADV-163
        Platform.runLater(() -> ((ButtonBase)find("new-part")).fire());
        await("part-grid");
        fx(() -> { ((TextField)find("part-id")).setText("hofprobe"); return null; });
        var grounds = BuildKit.Ground.values();
        for (int i = 1; i < grounds.length; i++) {
            press("brush-kit-" + grounds[i].id());
            cell(i % 5, i / 5);
        }
        var image = fx(() -> SwingFXUtils.fromFXImage(find("part-grid").snapshot(null, null), null));
        ImageIO.write(image, "png", out.resolve("courtyard-ground.png").toFile());
        press("apply-part");
        await("part-hofprobe");
        press("save");
        var floor = WorldCatalog.read(file).parts().get("hofprobe");
        for (int i = 0; i < grounds.length; i++) {
            if (floor.rows().get(i / 5).charAt(i % 5) != grounds[i].symbol()) throw new AssertionError(grounds[i]);
        }
        System.out.println("OK: courtyard ground brushes, painted canvas and persisted part");
    }

    /**
     * Place and remove rotated walls using real grid-edge clicks, then save the resolved layout.
     * @param file open copy
     * @param out evidence directory
     * @throws Exception on UI or file failure
     */
    private static void walls(Path file, Path out) throws Exception {
        // verifies: JADV-164
        fx(() -> { ((javafx.scene.control.TitledPane)find("wall-catalog")).setExpanded(true); return null; });
        await("edge-straight-wall");
        press("edge-straight-wall");
        await("edge-rotate");
        press("edge-rotate");
        click(new Point(10,8.5),false);
        click(new Point(11,8.5),false);
        await("edge-wall-corner");
        press("edge-wall-corner");
        for (int i=0;i<3;i++) {
            await("edge-rotate");
            press("edge-rotate");
        }
        click(new Point(11,9),false);
        await("edge-passage");
        press("edge-passage");
        click(new Point(10.5,8),false);
        await("edge-erase");
        press("edge-erase");
        click(new Point(10,8.5),false);
        press("undo");
        press("save");
        var loaded=WorldCatalog.load(file).level("frei").map().edges();
        if (loaded.size()!=4 || loaded.getFirst().turns()!=1 || !loaded.get(2).corner()
                || loaded.getLast().blocksMovement()) throw new AssertionError(loaded);
        var image=fx(() -> SwingFXUtils.fromFXImage(find("atlas").snapshot(null,null),null));
        ImageIO.write(image,"png",out.resolve("courtyard-edges.png").toFile());
        System.out.println("OK: rotated grid edges, corner, passage, undo and reopened map");
    }

    /**
     * Open the separate courtyard fixture and save a normal editor revision.
     * @param file disposable saved world
     * @param out evidence directory
     * @throws Exception on a lost map, site or door rule
     */
    private static void courtyardFixture(Path file,Path out) throws Exception {
        await("part-garten");
        var levels = WorldCatalog.load(file);
        fx(() -> {
            ((ComboBox<?>)find("level")).getSelectionModel().select(1);
            return null;
        });
        await("wall-catalog");
        fx(() -> { ((javafx.scene.control.TitledPane)find("wall-catalog")).setExpanded(true); return null; });
        var image = fx(() -> SwingFXUtils.fromFXImage(find("atlas").getScene().getRoot().snapshot(null,null),null));
        ImageIO.write(image,"png",out.resolve("courtyard-fixture.png").toFile());
        press("save");
        var saved=WorldCatalog.load(file);
        if (!levels.equals(saved) || saved.level("verlies").doors().size()!=1
                || saved.level("verlies").personalSites().size()!=2) throw new AssertionError(saved);
        System.out.println("OK: courtyard fixture and dungeon retained two private sites and its door rule");
    }

    /** Runs the graphical workflow and checks the resulting level with the production loader.
     * @param args output directory and optional template or reopen check
     * @throws Exception on fixture failure
     */
    public static void main(String[] args) throws Exception {
        // verifies: JADV-31 JADV-32 JADV-33
        Path out=Path.of(args[0]);
        Path template=Path.of(System.getProperty("jadventure.template"));
        Path file=out.resolve("world.json");
        boolean example=args.length==2 && args[1].equals("template");
        boolean reopen=args.length==2 && args[1].equals("reopen");
        boolean fixture=args.length==3 && args[1].equals("courtyard");
        if (fixture) template=Path.of(args[2]);
        if (!example && !reopen) Files.copy(template,file);
        var driver=new FutureTask<Void>(() -> {
            try {
                if (fixture) {
                    courtyardFixture(file,out);
                    return null;
                }
                await("part-wald");
                if (example || reopen) {
                    if (reopen) await("part-waldsteg");
                    String title=fx(() -> ((javafx.stage.Stage)find("atlas").getScene().getWindow()).getTitle());
                    if (!title.startsWith(example ? "Vorlage" : "world.json")) throw new AssertionError(title);
                    System.out.println("OK: "+title);
                    return null;
                }
                var image=fx(() -> SwingFXUtils.fromFXImage(find("atlas").getScene().getRoot().snapshot(null,null),null));
                ImageIO.write(image,"png",out.resolve("editor.png").toFile());
                press("part-wiese");
                click(new Point(1.5,1.5),false);
                press("undo");
                press("redo");
                press("move-START-Robin");
                click(new Point(10.5,12.5),false);
                press("site");
                click(new Point(4.5,12.5),true);
                fx(() -> {
                    ((TextField)find("seconds")).setText("45");
                    ((ComboBox<?>)find("type")).getSelectionModel().selectFirst();
                    return null;
                });
                press("apply");
                Platform.runLater(() -> ((ButtonBase)find("edit-SITE-fund-1")).fire());
                await("seconds");
                fx(() -> { ((TextField)find("seconds")).setText("0"); return null; });
                press("apply");
                fx(() -> {
                    ((TextField)find("seconds")).setText("45");
                    ((TextField)find("x")).setText("4,25");
                    return null;
                });
                press("apply");
                press("object");
                click(new Point(24.5,9.5),true);
                press("visible");
                press("apply");
                press("save");
                var data=WorldCatalog.read(file);
                var level=data.resolve().level("gesperrt");
                if (!data.maps().get("ufer").layout().getFirst().getFirst().equals("wiese")
                        || !level.starts().get("Robin").equals(new Point(10.5,12.5))
                        || level.spawns().get("fund-1").respawnSeconds()!=45
                        || !level.spawns().get("fund-1").position().equals(new Point(4.25,12.5))
                        || level.objects().get("objekt-1").visible()) throw new AssertionError(level);
                Platform.runLater(() -> ((ButtonBase)find("create-map")).fire());
                await("apply");
                press("apply");
                await("move-START-Robin");
                click(new Point(2.5,2.5),false);
                click(new Point(7.5,2.5),false);
                click(new Point(12.5,2.5),false);
                press("save");
                var created=WorldCatalog.load(file).level("level-1");
                if (!created.mapId().equals("karte-1") || !created.starts().get("Mira").equals(new Point(7.5,2.5)))
                    throw new AssertionError(created);
                fx(() -> {
                    ((ComboBox<?>)find("level")).getSelectionModel().select(1);
                    return null;
                });
                await("edit-OBJECT-pfahl");
                Platform.runLater(() -> ((ButtonBase)find("create-level")).fire());
                await("apply");
                press("apply");
                click(new Point(2.5,12.5),false);
                click(new Point(7.5,12.5),false);
                click(new Point(12.5,12.5),false);
                press("save");
                var extra=WorldCatalog.load(file).level("level-2");
                if (!extra.mapId().equals("ufer") || !extra.objects().isEmpty()) throw new AssertionError(extra);
                System.out.println("OK: part, history, starts, site validation, hidden object, new map, sibling and server load");
                parts(file,out);
                courtyard(file,out);
                walls(file,out);
                return null;
            } finally {
                Platform.runLater(() -> {
                    for (Window window : java.util.List.copyOf(Window.getWindows())) window.hide();
                    Platform.exit();
                });
            }
        });
        Thread.ofPlatform().daemon().start(driver);
        EditorLauncher.main(example ? new String[0] : new String[]{file.toString()});
        driver.get(15,TimeUnit.SECONDS);
    }
}
