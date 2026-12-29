package org.jadv.editor;

import java.nio.file.Path;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.jadv.editor.model.WorldDraft;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.Point;

import static org.jadv.editor.model.WorldDraft.*;

/** Offline workspace for a single world file. The editor never opens a game save or a socket. */
public final class WorldEditor extends Application {
    /** Current owner. */
    private Stage window;
    /** Open world. */
    private WorldDraft draft;
    /** Terrain and overlay preview. */
    private Atlas atlas;
    /** Dialogs bound to the current source. */
    private Forms forms;
    /** Root of the editing workspace. */
    private final BorderPane root=new BorderPane();
    /** Viewport of the zoomable terrain. */
    private final ScrollPane viewport=new ScrollPane();
    /** Status of the complete catalog. */
    private final Label status=label("","status");
    /** Contextual instruction. */
    private final Label hint=label("","hint");
    /** Current cursor cell. */
    private final Label coordinates=label("","muted");
    /** Current map name and dimensions. */
    private final Label dimensions=label("","heading");
    /** Central zoom display. */
    private final Button scale=button("fit","100 %",() -> zoom(1));
    /** Brush selection or movement tool. */
    private final VBox tools=new VBox(6);
    /** Level and pin selectors. */
    private final VBox entries=new VBox(10);
    /** Undo action. */
    private final Button back=button("undo","↶",() -> history(false));
    /** Redo action. */
    private final Button forward=button("redo","↷",() -> history(true));
    /** Slot grid visibility. */
    private final CheckBox grid=new CheckBox("Raster");
    /** Current placement type or null. */
    private Kind add;
    /** Whether the wall catalogue stays open across preview and history updates. */
    private boolean edgePanelExpanded;
    /** Current draggable marker. */
    private Pin drag;
    /** Current zoom relative to fit. */
    private double magnification=1;
    /** Protect both the editable project's example and the original bundled with the app. */
    private java.util.List<Path> templates;

    /** JavaFX entry point. */
    public WorldEditor() {}

    /** Creates a styled label.
     * @param caption display text
     * @param style style class
     * @return label
     */
    static Label label(String caption,String style) {
        var label=new Label(caption);
        label.getStyleClass().add(style);
        return label;
    }

    /** Makes a named command.
     * @param id UI identifier
     * @param caption button text
     * @param action on activation
     * @return command
     */
    static Button button(String id,String caption,Runnable action) {
        var button=new Button(caption);
        button.setId(id);
        button.setOnAction(e -> action.run());
        return button;
    }

    /** Fills remaining horizontal space.
     * @return elastic gap
     */
    static Region gap() {
        var gap=new Region();
        HBox.setHgrow(gap,Priority.ALWAYS);
        return gap;
    }

    /** Aligns toolbar controls.
     * @param children row content
     * @return row
     */
    static HBox row(Node... children) {
        var row=new HBox(8,children);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    /** Scrolls one tool panel independently.
     * @param content panel body
     * @param width preferred width
     * @return scrolling panel
     */
    static ScrollPane panel(VBox content,int width) {
        var pane=new ScrollPane(content);
        pane.setFitToWidth(true);
        pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        pane.setPrefWidth(width);
        pane.setMinWidth(width);
        content.setPadding(new Insets(18,15,18,15));
        pane.getStyleClass().add("panel");
        return pane;
    }

    /** {@inheritDoc} */
    @Override public void start(Stage stage) {
        window=stage;
        var scene=new Scene(root,1260,790);
        scene.getStylesheets().add(getClass().getResource("/editor.css").toExternalForm());
        window.setScene(scene);
        window.setMinWidth(1000);
        window.setMinHeight(650);
        window.setOnCloseRequest(e -> { if (!discard()) e.consume(); });
        var save=button("save","Speichern",() -> write(false));
        save.getStyleClass().add("primary");
        back.setTooltip(new Tooltip("Rückgängig"));
        forward.setTooltip(new Tooltip("Wiederholen"));
        var top=row(label("JAdventure","brand"),label("WELTEDITOR","tag"),gap(),
                back,forward,new Separator(javafx.geometry.Orientation.VERTICAL),
                button("open","Öffnen …",this::open),button("save-as","Speichern unter …",() -> write(true)),save);
        top.getStyleClass().add("top");
        root.setTop(top);
        root.setLeft(panel(tools,232));
        root.setRight(panel(entries,274));
        grid.setSelected(true);
        grid.setOnAction(e -> { atlas.grid=grid.isSelected(); atlas.draw(); });
        var mapBar=row(dimensions,gap(),grid,button("minus","−",() -> zoom(magnification/1.3)),
                scale,button("plus","+",() -> zoom(magnification*1.3)));
        mapBar.getStyleClass().add("map-bar");
        var footer=row(hint,gap(),coordinates);
        footer.getStyleClass().add("map-bar");
        hint.setWrapText(true);
        viewport.setId("viewport");
        viewport.setPannable(false);
        viewport.viewportBoundsProperty().addListener((o,old,bounds) -> fit());
        VBox.setVgrow(viewport,Priority.ALWAYS);
        root.setCenter(new VBox(mapBar,viewport,footer));
        var bottom=row(status);
        bottom.getStyleClass().add("footer");
        root.setBottom(bottom);
        scene.setOnKeyPressed(e -> {
            if (e.getCode()==KeyCode.ESCAPE) select(null,null,null);
            if (e.getCode()==KeyCode.R && !e.isShortcutDown() && atlas.edgeBrush!=null) rotateEdge();
            if (e.isShortcutDown()) switch(e.getCode()) {
                case Z -> history(e.isShiftDown());
                case S -> write(e.isShiftDown());
                case O -> open();
                default -> { return; }
            }
        });
        templates=java.util.stream.Stream.of(getParameters().getNamed().get("template"),
                        System.getProperty("jadventure.template"))
                .filter(java.util.Objects::nonNull).map(path -> Path.of(path).toAbsolutePath().normalize()).toList();
        var args=getParameters().getUnnamed();
        Path source=args.isEmpty()?templates.stream().findFirst().orElse(null):Path.of(args.getFirst());
        if (source==null) {
            var file=chooser().showOpenDialog(stage);
            if (file==null) { javafx.application.Platform.exit(); return; }
            source=file.toPath();
        }
        try {
            load(source);
            stage.show();
        } catch (RuntimeException ex) {
            error(ex);
            javafx.application.Platform.exit();
        }
    }

    /** Replaces a world only after it has loaded and validated successfully.
     * @param file world source
     */
    void load(Path file) {
        var next=new WorldDraft(file,isTemplate(file));
        draft=next;
        forms=new Forms(window,draft);
        atlas=new Atlas(draft);
        atlas.grid=grid.isSelected();
        viewport.setContent(atlas);
        atlas.setOnMouseMoved(e -> hover(e.getX(),e.getY()));
        atlas.setOnMouseExited(e -> hover(-1,-1));
        atlas.setOnMousePressed(e -> {
            if (e.getButton()!=MouseButton.PRIMARY) { select(null,null,null); return; }
            drag=atlas.brush==null && add==null && atlas.selected==null && atlas.edgeBrush==null && !atlas.erasingEdge
                    ? atlas.hit(e.getX(),e.getY()) : null;
        });
        atlas.setOnMouseDragged(e -> hover(e.getX(),e.getY()));
        atlas.setOnMouseReleased(e -> {
            if (e.getButton()==MouseButton.SECONDARY) {
                var door=atlas.hitDoor(e.getX(),e.getY());
                if (door!=null) {
                    var old=draft.map().doors().getOrDefault(door.id(),de.jadventure.world.level.model.DoorRule.DEFAULT);
                    if (forms.door(old,rule->draft.updateDoor(door.id(),rule))) refresh();
                }
                return;
            }
            if (e.getButton()!=MouseButton.PRIMARY) return;
            if (atlas.edgeBrush!=null || atlas.erasingEdge) {
                editEdge(e.getX(), e.getY());
                return;
            }
            Point point=atlas.cell(e.getX(),e.getY());
            if (point!=null) click(point,e.isStillSincePress());
            drag=null;
        });
        magnification=1;
        select(null,null,null);
    }

    /** Protects the original example even if it is opened explicitly.
     * @param path candidate source or destination
     * @return true for the launcher template
     */
    private boolean isTemplate(Path path) {
        try {
            for (Path template : templates) {
                if (template.equals(path.toAbsolutePath().normalize())) return true;
                if (java.nio.file.Files.exists(path) && java.nio.file.Files.exists(template)
                        && java.nio.file.Files.isSameFile(template,path)) return true;
            }
            return false;
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    /** Updates cursor feedback.
     * @param x local X
     * @param y local Y
     */
    private void hover(double x,double y) {
        Point p=atlas.cell(x,y);
        var edge = atlas.erasingEdge ? atlas.hitEdge(x,y) : atlas.edgeBrush==null ? null : atlas.candidate(x,y);
        if (java.util.Objects.equals(p,atlas.hover) && java.util.Objects.equals(edge,atlas.edgeHover)) return;
        atlas.edgeHover=edge;
        atlas.hover=p;
        coordinates.setText(p==null?"":"X "+p.x()+"   Y "+p.y());
        atlas.draw();
    }

    /**
     * @param x horizontal pointer coordinate
     * @param y vertical pointer coordinate
     */
    private void editEdge(double x, double y) {
        try {
            if (atlas.erasingEdge) {
                var hit = atlas.hitEdge(x,y);
                if (hit != null) draft.removeEdge(hit.id());
            } else {
                var candidate = atlas.candidate(x,y);
                if (candidate == null) return;
                if (candidate.piece().equals(BuildKit.Piece.DOOR.id()))
                    forms.door(de.jadventure.world.level.model.DoorRule.DEFAULT,rule->draft.placeEdge(candidate,rule));
                else draft.placeEdge(candidate);
            }
            hover(x,y);
            refresh();
        } catch (IllegalArgumentException ex) { error(ex); }
    }

    /** Applies the active tool to one map cell.
     * @param point snapped world position
     * @param click true for an ordinary click without dragging
     */
    private void click(Point point,boolean click) {
        if (atlas.brush!=null) {
            draft.paint(point,atlas.brush);
            refresh();
            return;
        }
        if (atlas.selected!=null) {
            draft.move(atlas.selected,point);
            if (atlas.selected.kind()==Kind.START) {
                for (String actor:ACTORS) {
                    if (!draft.level().starts().containsKey(actor)) {
                        select(null,null,new Pin(Kind.START,actor));
                        return;
                    }
                }
            }
        } else if (add!=null) {
            if (!forms.edit(add,null,point)) return;
        } else if (drag!=null) {
            if (click) forms.edit(drag.kind(),drag,draft.point(drag));
            else draft.move(drag,point);
        }
        select(null,null,null);
    }

    /** Changes a tool or returns to marker selection.
     * @param brush part key or null
     * @param kind entry to add or null
     * @param moving marker to reposition or null
     */
    private void select(String brush,Kind kind,Pin moving) {
        atlas.edgeBrush=null;
        atlas.edgeHover=null;
        atlas.erasingEdge=false;
        atlas.brush=brush;
        atlas.selected=moving;
        add=kind;
        drag=null;
        String text="Markierung anklicken oder verschieben";
        if (brush!=null) text=brush+" auf die Karte setzen";
        if (kind!=null) text=(kind==Kind.SITE?"Fundstelle":"Gegenstand")+" platzieren";
        if (moving!=null) text=moving.id()+" neu platzieren";
        if (brush!=null || kind!=null || moving!=null) text+="   ·   Esc beendet";
        hint.setText(text);
        refresh();
    }

    /**
     * @param piece model to place, or null for erasing existing placements
     */
    private void selectEdge(BuildKit.Piece piece) {
        atlas.brush=null;
        atlas.selected=null;
        atlas.edgeHover=null;
        atlas.edgeBrush=piece;
        atlas.erasingEdge=piece==null;
        add=null;
        drag=null;
        edgePanelExpanded=true;
        hint.setText(piece==null ? "Wandbauteil an seiner Kante anklicken   ·   Esc beendet"
                : piece.label()+" an eine Kante setzen   ·   R dreht   ·   Esc beendet");
        refresh();
    }

    /** Turn the current model one quarter turn and discard the old preview. */
    private void rotateEdge() {
        atlas.turns = (atlas.turns+1)%4;
        atlas.edgeHover = null;
        refresh();
    }

    /** Updates all dependent controls after a document or tool change. */
    private void refresh() {
        window.setTitle((draft.dirty()?"●  ":"")+(draft.file()==null?"Vorlage":draft.file().getFileName())
                +"   ·   JAdventure Welteditor");
        back.setDisable(!draft.canUndo());
        forward.setDisable(!draft.canRedo());
        int cols=draft.map().layout().getFirst().size(), rows=draft.map().layout().size();
        dimensions.setText(draft.level().map()+"   ·   "+cols*draft.width()+" × "+rows*draft.height());
        String issue=draft.problem();
        status.setText(issue.isEmpty()?"✓  Welt gültig    ·    "+draft.data().maps().size()
                +(draft.data().maps().size()==1?" Karte":" Karten")+"    ·    "
                +draft.data().levels().size()+" Level":"!  "+issue);
        status.setStyle(issue.isEmpty()?"":"-fx-text-fill: #ffad87");
        palette();
        inspector();
        fit();
    }

    /** Creates a panel action with optional selection highlighting.
     * @param id control name
     * @param caption display title
     * @param selected active tool
     * @param action on activation
     * @return full width button
     */
    private Button tool(String id,String caption,boolean selected,Runnable action) {
        var button=button(id,caption,action);
        button.setMaxWidth(Double.MAX_VALUE);
        if (selected) button.getStyleClass().add("selected");
        return button;
    }

    /** Opens the part workbench, selecting the resulting brush when it fits.
     * @param key existing library entry or null for a new one
     */
    private void editPart(String key) {
        String result=new PartEditor(window,draft,key).open();
        if (result==null) return;
        if (draft.fits(draft.data().parts().get(result))) select(result,null,null);
        else {
            select(null,null,null);
            hint.setText("Andere Größe · „Neue Karte“ mit "+result+" als Bauteil wählen");
        }
    }

    /** Builds the template library and placement tools. */
    private void palette() {
        var tiles=new GridPane(8,8);
        int i=0;
        for (var entry:draft.data().parts().entrySet()) {
            String id=entry.getKey();
            var part=entry.getValue();
            if (!draft.fits(part)) continue;
            boolean chosen=id.equals(atlas.brush);
            var button=tool("part-"+id,id,chosen,() -> select(chosen?null:id,null,null));
            button.setGraphic(Atlas.preview(part));
            button.setContentDisplay(ContentDisplay.TOP);
            button.setPrefWidth(94);
            button.setTooltip(new Tooltip(id+" · Rechtsklick zum Bearbeiten"));
            button.setOnContextMenuRequested(e -> editPart(id));
            button.getStyleClass().add("tile");
            tiles.add(button,i%2,i/2);
            i++;
        }
        var detail=label(draft.width()+" × "+draft.height()+" Felder pro Teil","muted");
        var help=label("Kartenänderungen gelten für alle Level dieser Karte.","muted");
        help.setWrapText(true);
        var edit=new MenuButton("Bearbeiten …");
        edit.setId("edit-part");
        edit.setMaxWidth(Double.MAX_VALUE);
        draft.data().parts().forEach((id,part) -> {
            var item=new MenuItem(id+"   ·   "+part.rows().getFirst().length()+" × "+part.rows().size());
            item.setOnAction(e -> editPart(id));
            edit.getItems().add(item);
        });
        tools.getChildren().setAll(row(label("Bauteile","heading"),gap(),button("new-part","＋ Neu",() -> editPart(null))),
                detail,edit,tiles,help,wallCatalog(),
                tool("create-map","＋  Neue Karte",false,() -> create(true)),new Separator(),
                label("Im Level setzen","heading"),
                tool("site","＋  Fundstelle",add==Kind.SITE,() -> select(null,Kind.SITE,null)),
                tool("object","＋  Gegenstand",add==Kind.OBJECT,() -> select(null,Kind.OBJECT,null)),
                tool("select","Auswählen",atlas.brush==null && add==null && atlas.selected==null,
                        () -> select(null,null,null)));
    }

    /**
     * @return wall catalogue, rotation and edge removal controls
     */
    private TitledPane wallCatalog() {
        var entries = new VBox(4);
        for (var piece : BuildKit.Piece.values()) {
            var command = tool("edge-"+piece.id(), piece.label(), atlas.edgeBrush==piece, () -> selectEdge(piece));
            command.setTooltip(new Tooltip(piece.id()));
            entries.getChildren().add(command);
        }
        var rotate = button("edge-rotate", "Drehen · "+atlas.turns*90+"°", this::rotateEdge);
        rotate.setDisable(atlas.edgeBrush==null);
        entries.getChildren().addAll(rotate, tool("edge-erase", "Wandbauteil entfernen", atlas.erasingEdge,
                () -> selectEdge(null)));
        var catalog = new TitledPane("Wandbauteile", entries);
        catalog.setId("wall-catalog");
        catalog.setExpanded(edgePanelExpanded);
        catalog.expandedProperty().addListener((o,old,open) -> edgePanelExpanded=open);
        return catalog;
    }

    /** Shows active-level references, including missing starts. */
    private void inspector() {
        var levels=new ComboBox<String>();
        levels.setId("level");
        levels.getItems().addAll(draft.data().levels().keySet());
        levels.setValue(draft.active());
        levels.setMaxWidth(Double.MAX_VALUE);
        levels.valueProperty().addListener((o,old,key) -> {
            if (key==null || key.equals(draft.active())) return;
            draft.selectLevel(key);
            magnification=1;
            select(null,null,null);
        });
        var title=label(draft.level().title(),"title");
        title.setWrapText(true);
        HBox.setHgrow(title,Priority.ALWAYS);
        var rename=button("rename","✎",() -> { if (forms.rename()) refresh(); });
        rename.setTooltip(new Tooltip("Leveltitel ändern"));
        entries.getChildren().setAll(row(label("Level","heading"),gap(),
                button("create-level","＋ Neu",() -> create(false))),levels,row(title,gap(),rename));
        for (var kind:Kind.values()) {
            var header=label(switch(kind) {
                case START -> "STARTPUNKTE";
                case SITE -> "FUNDSTELLEN";
                case OBJECT -> "GEGENSTÄNDE";
            },"tag");
            entries.getChildren().add(header);
            var pins=draft.pins().stream().filter(p -> p.kind()==kind).toList();
            if (pins.isEmpty()) entries.getChildren().add(label("Noch keine Einträge","muted"));
            for (var pin:pins) entries.getChildren().add(entry(pin));
        }
        stageEntries();
    }

    /** Show authored stage controls alongside the level's other placements. */
    private void stageEntries() {
        entries.getChildren().add(label("ETAPPEN", "tag"));
        entries.getChildren().add(tool("stage-add","＋ Etappenziel",false,()->{ if (forms.milestone(null)) refresh(); }));
        for (var stage:draft.level().milestones().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).toList()) {
            String id=stage.getKey();
            var edit=tool("stage-edit-"+id,stage.getValue().title(),false,()->{ if (forms.milestone(id)) refresh(); });
            var remove=tool("stage-remove-"+id,"×",false,()->{
                var stages=new java.util.LinkedHashMap<>(draft.level().milestones());
                var aliases=new java.util.LinkedHashMap<>(draft.level().aliases());
                stages.remove(id);
                aliases.values().removeIf(id::equals);
                draft.milestones(stages,aliases);
                refresh();
            });
            remove.setTooltip(new Tooltip("Etappe entfernen"));
            entries.getChildren().add(row(edit,remove));
        }
    }

    /** Provides precise and map-based editing even for overlapping pins.
     * @param pin level entry
     * @return row with available actions
     */
    private Node entry(Pin pin) {
        String id=pin.id();
        Point point=draft.point(pin);
        String note=point==null?"Auf Karte setzen":point.x()+"  /  "+point.y();
        if (pin.kind()==Kind.SITE) {
            var site=draft.level().spawns().get(id);
            note=site.personal()!=null ? "Persönlich · "+site.personal().quest()+" / "+site.personal().phase()
                    : Game.ITEM_TYPES.get(site.typeId()).name()+" · "+
                    (site.respawnSeconds()==null?"einmalig":site.respawnSeconds()+" s");
        }
        if (pin.kind()==Kind.OBJECT) {
            var object=draft.level().objects().get(id);
            note=(object.visible() ? object.kind() : "unsichtbar")+(object.blocksMovement()?" · fest":" · frei");
        }
        String key=pin.kind()+"-"+id;
        var move=tool("move-"+key,"",pin.equals(atlas.selected),() -> select(null,null,pin));
        move.setTooltip(new Tooltip("Auf der Karte platzieren"));
        move.setGraphic(new VBox(2,label(id,"name"),label(note,"detail")));
        move.setAlignment(Pos.CENTER_LEFT);
        move.setMinWidth(0);
        move.setPrefWidth(165);
        HBox.setHgrow(move,Priority.ALWAYS);
        HBox box=row(move);
        if (point!=null) {
            var edit=button("edit-"+key,"✎",() -> {
                if (forms.edit(pin.kind(),pin,point)) select(null,null,null);
            });
            edit.setTooltip(new Tooltip("Eigenschaften bearbeiten"));
            box.getChildren().add(edit);
        }
        if (pin.kind()!=Kind.START) {
            var remove=button("delete-"+key,"×",() -> {
                draft.remove(pin);
                select(null,null,null);
            });
            remove.setTooltip(new Tooltip("Eintrag entfernen"));
            box.getChildren().add(remove);
        }
        return box;
    }

    /** Applies one history action.
     * @param redo true for redo
     */
    private void history(boolean redo) {
        draft.history(redo);
        select(null,null,null);
    }

    /** Changes magnification within sensible limits.
     * @param value factor relative to fit
     */
    private void zoom(double value) {
        magnification=Math.clamp(value,1,4);
        fit();
    }

    /** Redraws after a size change. */
    private void fit() {
        scale.setText(Math.round(magnification*100)+" %");
        var bounds=viewport.getViewportBounds();
        if (atlas!=null && bounds.getWidth()>0 && bounds.getHeight()>0)
            atlas.fit(bounds.getWidth(),bounds.getHeight(),magnification);
    }

    /** Creates an empty level with optional new terrain.
     * @param map whether to create a map
     */
    private void create(boolean map) {
        if (forms.create(map)) {
            magnification=1;
            select(null,null,new Pin(Kind.START,"Robin"));
        }
    }

    /** Offers a JSON file in the user's last document folder.
     * @return chooser with world extension filter
     */
    private FileChooser chooser() {
        var chooser=new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JAdventure-Welt","*.json"));
        if (draft!=null && draft.file()!=null) chooser.setInitialDirectory(draft.file().toAbsolutePath().getParent().toFile());
        return chooser;
    }

    /** Handles unsaved changes explicitly.
     * @return true if opening another document or closing is safe
     */
    private boolean discard() {
        if (draft==null || !draft.dirty()) return true;
        var discard=new ButtonType("Verwerfen");
        var save=new ButtonType("Speichern");
        var dialog=new Alert(Alert.AlertType.CONFIRMATION,"Änderungen an der Welt speichern?",
                save,discard,ButtonType.CANCEL);
        dialog.initOwner(window);
        var choice=dialog.showAndWait().orElse(ButtonType.CANCEL);
        return choice==discard || (choice==save && write(false));
    }

    /** Opens an existing document, preserving the current draft on a read error. */
    private void open() {
        var path=chooser().showOpenDialog(window);
        if (path==null || !discard()) return;
        try {
            load(path.toPath());
        } catch (RuntimeException ex) { error(ex); }
    }

    /** Saves the draft to its destination or a chosen new file.
     * @param copy force a new destination prompt
     * @return true on successful save
     */
    private boolean write(boolean copy) {
        try {
            if (!draft.problem().isEmpty()) throw new IllegalArgumentException(draft.problem());
            Path path=draft.file();
            if (copy || path==null) {
                var chooser=chooser();
                chooser.setInitialFileName("welt.json");
                var selected=chooser.showSaveDialog(window);
                if (selected==null) return false;
                path=selected.toPath();
            }
            if (isTemplate(path)) throw new IllegalArgumentException("Für die Vorlage einen neuen Dateinamen wählen.");
            draft.save(path);
            refresh();
            status.setText("✓  Gespeichert   ·   "+draft.file());
            return true;
        } catch (RuntimeException | java.io.IOException ex) {
            error(ex);
            return false;
        }
    }

    /** Shows a useful diagnostic without discarding the active world.
     * @param error loading or saving failure
     */
    private void error(Exception error) {
        var dialog=new Alert(Alert.AlertType.ERROR);
        dialog.initOwner(window);
        dialog.setHeaderText("Welt konnte nicht verarbeitet werden");
        dialog.setContentText(java.util.Objects.toString(error.getMessage(),"Weltdatei prüfen."));
        dialog.showAndWait();
    }
}
