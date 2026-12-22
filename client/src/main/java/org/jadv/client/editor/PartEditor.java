package org.jadv.client.editor;

import de.jadventure.world.ItemSpawn;
import de.jadventure.world.WorldCatalog.Part;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.jadv.protocol.Game;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.jadv.client.editor.Forms.*;
import static org.jadv.client.editor.WorldEditor.*;

/** Modal part workbench. Only an explicit apply changes the caller's library. */
final class PartEditor {
    /** Available solid scenery and editor labels. */
    private static final Map<String,String> SCENERY=Map.of("pine","Tanne","rock","Fels",
            "stump","Stumpf","pond","Teich","marker","Wegweiser");
    /** Window owned by the world editor. */
    private final Stage stage=new Stage();
    /** Destination world. */
    private final WorldDraft world;
    /** ID before editing, null for a new template. */
    private final String original;
    /** Independent edit session. */
    private final PartDraft draft;
    /** Graphical cell grid. */
    private final PartCanvas canvas;
    /** Local coordinate and property forms. */
    private final Forms forms;
    /** Library key to publish. */
    private final TextField name;
    /** Current tool, either one terrain character, a scenery key or an item type key prefixed by +. */
    private final ToggleGroup brushes=new ToggleGroup();
    /** Scrollable map area. */
    private final ScrollPane viewport=new ScrollPane();
    /** Placement list. */
    private final VBox entries=new VBox(9);
    /** Placement or editing hints. */
    private final Label hint=label("","hint");
    /** Scope of the pending edit. */
    private final Label scope=label("","muted");
    /** Current local validation issue. */
    private final Label status=label("","status");
    /** Current dimensions. */
    private final Label dimensions=label("","heading");
    /** Previous local revision. */
    private final Button undo=button("part-undo","↶",() -> history(false));
    /** Next local revision. */
    private final Button redo=button("part-redo","↷",() -> history(true));
    /** Pending single-click relocation, if any. */
    private Consumer<Point> move;
    /** Key returned to the calling editor. */
    private String applied;

    /** Prepares an isolated draft.
     * @param owner calling window
     * @param world enclosing document
     * @param original existing key or null for a blank template
     */
    PartEditor(Window owner,WorldDraft world,String original) {
        this.world=world;
        this.original=original;
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        stage.setTitle("Bauteileditor · JAdventure");
        draft=new PartDraft(original==null?PartDraft.blank(world.width(),world.height()):world.data.parts().get(original));
        name=field("part-id",original==null ? WorldDraft.free(world.data.parts(),"teil-") : original);
        forms=new Forms(stage,world);
        canvas=new PartCanvas(draft);
    }

    /** Opens the workbench with its palette, raster and placement inspector.
     * @return applied key or null after cancellation
     */
    String open() {
        var root=new BorderPane();
        var scene=new Scene(root,1080,801);
        scene.getStylesheets().add(getClass().getResource("/editor.css").toExternalForm());
        stage.setScene(scene);
        stage.setMinWidth(930);
        stage.setMinHeight(620);
        var apply=button("apply-part","Übernehmen",this::apply);
        apply.getStyleClass().add("primary");
        var top=row(label("Bauteileditor","brand"),gap(),label("ID","tag"),name,gap(),undo,redo,
                button("cancel-part","Abbrechen",stage::close),apply);
        top.getStyleClass().add("top");
        root.setTop(top);
        root.setLeft(panel(palette(),228));
        root.setRight(panel(entries,260));
        var heading=row(dimensions,gap(),button("part-size","Größe ändern …",this::resize));
        heading.getStyleClass().add("map-bar");
        viewport.setContent(canvas);
        viewport.setId("viewport");
        viewport.viewportBoundsProperty().addListener((o,old,b) -> canvas.fit(b.getWidth(),b.getHeight()));
        VBox.setVgrow(viewport,Priority.ALWAYS);
        var help=row(hint);
        help.getStyleClass().add("map-bar");
        root.setCenter(new VBox(heading,viewport,help));
        var footer=row(status,gap(),scope);
        footer.getStyleClass().add("footer");
        root.setBottom(footer);
        name.textProperty().addListener((o,old,value) -> updateScope());
        brushes.selectedToggleProperty().addListener((o,old,value) -> {
            move=null;
            hint.setText(value==null?"Werkzeug wählen oder Eintrag rechts bearbeiten":
                    ((ToggleButton)value).getText()+(tool().length()==1?" · Klicken oder ziehen":" · Feld anklicken"));
        });
        brushes.selectToggle(brushes.getToggles().getFirst());
        canvas.setOnMouseMoved(e -> {
            canvas.hover=canvas.cell(e.getX(),e.getY());
            canvas.draw();
        });
        canvas.setOnMouseExited(e -> { canvas.hover=null; canvas.draw(); });
        canvas.setOnMousePressed(e -> {
            if (e.getButton()==MouseButton.PRIMARY) use(canvas.cell(e.getX(),e.getY()));
        });
        canvas.setOnMouseDragged(e -> {
            if (e.isPrimaryButtonDown() && tool().length()==1) use(canvas.cell(e.getX(),e.getY()));
        });
        canvas.setOnMouseReleased(e -> draft.endStroke());
        scene.setOnKeyPressed(e -> {
            if (e.getCode()==KeyCode.ESCAPE) clearTool();
            if (e.isShortcutDown() && e.getCode()==KeyCode.Z && !name.isFocused()) history(e.isShiftDown());
        });
        refresh();
        stage.showAndWait();
        return applied;
    }

    /** Returns the current brush code.
     * @return empty for selection
     */
    private String tool() {
        return brushes.getSelectedToggle()==null?"":(String)brushes.getSelectedToggle().getUserData();
    }

    /** Cancels brush or movement mode. */
    private void clearTool() {
        move=null;
        brushes.selectToggle(null);
        hint.setText("Werkzeug wählen oder Eintrag rechts bearbeiten");
    }

    /** Creates a visual tool, painting real terrain in the swatch.
     * @param key brush code
     * @param title German label
     * @param sample optional preview
     * @return grouped toggle
     */
    private ToggleButton brush(String key,String title,Part sample) {
        var button=new ToggleButton(title);
        button.setId("brush-"+switch(key) {
            case "~" -> "water";
            case "=" -> "bridge";
            default -> key.replace("+","item-");
        });
        button.setUserData(key);
        button.setToggleGroup(brushes);
        button.setMaxWidth(Double.MAX_VALUE);
        if (sample!=null) {
            var image=new Canvas(68,34);
            Atlas.tile(image.getGraphicsContext2D(),sample,0,0,34);
            button.setGraphic(image);
            button.setContentDisplay(ContentDisplay.TOP);
            button.setPrefWidth(91);
        } else {
            button.setAlignment(Pos.CENTER_LEFT);
            button.getStyleClass().add("item-brush");
            var icon=new Canvas(22,22);
            Atlas.loot(icon.getGraphicsContext2D(),key.substring(1),11,11,10);
            button.setGraphic(icon);
            button.setGraphicTextGap(10);
        }
        return button;
    }

    /** Constructs brushes for all supported ground types, scenery and collectibles.
     * @return left toolbox
     */
    private VBox palette() {
        var ground=new GridPane(8,7);
        String[] names={"Gras","Weg","Wasser","Brücke"};
        for (int i=0;i<names.length;i++) {
            String symbol="gw~=".substring(i,i+1);
            ground.add(brush(symbol,names[i],new Part(List.of(symbol.repeat(2)),List.of())),i%2,i/2);
        }
        var solids=new GridPane(8,7);
        int i=0;
        for (String kind:List.of("pine","rock","stump","pond","marker")) {
            var sample=new Part(List.of("gg"),List.of(new Obstacle(kind,1,.5,.4)));
            solids.add(brush(kind,SCENERY.get(kind),sample),i%2,i/2);
            i++;
        }
        var box=new VBox(5,label("Boden","heading"),ground,label("Hindernisse","heading"),solids,
                label("Fundstücke","heading"));
        Game.ITEM_TYPES.forEach((key,type) -> box.getChildren().add(brush("+"+key,type.name(),null)));
        return box;
    }

    /** Applies a click or continued terrain stroke.
     * @param p local field centre or null outside the grid
     */
    private void use(Point p) {
        if (p==null) return;
        canvas.hover=p;
        String key=tool();
        try {
            if (move!=null) {
                move.accept(p);
                clearTool();
            } else if (key.isEmpty()) return;
            else if (key.length()==1) draft.paint(p,key.charAt(0));
            else if (key.startsWith("+")) {
                draft.item(WorldDraft.free(draft.part.items(),"fund-"),new ItemSpawn(key.substring(1),p,null));
            } else draft.obstacle(-1,new Obstacle(key,p.x(),p.y(),.45));
            refresh();
        } catch (IllegalArgumentException ex) { warn(ex); }
    }

    /** Explains whether applying will update existing layout entries. */
    private void updateScope() {
        if (!name.getText().strip().equals(original)) {
            scope.setText("Neues Bauteil · in der Welt speichern");
            return;
        }
        long count=world.data.maps().values().stream().flatMap(m -> m.layout().stream())
                .flatMap(List::stream).filter(original::equals).count();
        scope.setText(count+" Kartenplätze · neue ID für Kopie");
    }

    /** Applies a completed template as one world revision. */
    private void apply() {
        String id=name.getText().strip();
        try {
            world.applyPart(original,id,draft.part);
            applied=id;
            stage.close();
        } catch (IllegalArgumentException ex) { warn(ex); }
    }

    /** Reports errors next to the current work.
     * @param error validation issue
     */
    private void warn(IllegalArgumentException error) {
        status.setText(error.getMessage());
        status.setStyle("-fx-text-fill: #ffad87");
    }

    /** Navigates local revisions only.
     * @param forward true for redo
     */
    private void history(boolean forward) {
        clearTool();
        draft.history(forward);
        refresh();
    }

    /** Resizes the template, retaining cells near the origin. */
    private void resize() {
        var width=field("part-width",""+draft.width());
        var height=field("part-height",""+draft.height());
        if (forms.form("Größe ab links unten ändern",() -> draft.resize(
                Integer.parseInt(width.getText().strip()),Integer.parseInt(height.getText().strip())),
                "Breite in Feldern",width,"Höhe in Feldern",height)) {
            clearTool();
            refresh();
        }
    }

    /** Refreshes inspector and canvas from the active snapshot. */
    private void refresh() {
        var bounds=viewport.getViewportBounds();
        canvas.fit(bounds.getWidth(),bounds.getHeight());
        dimensions.setText(draft.width()+" × "+draft.height()+" Felder");
        undo.setDisable(draft.undo.isEmpty());
        redo.setDisable(draft.redo.isEmpty());
        updateScope();
        try {
            draft.part.validateSites();
            status.setStyle("");
            status.setText("✓  Bauteil gültig");
        } catch (IllegalArgumentException ex) { warn(ex); }
        var items=draft.part.items();
        var solids=draft.part.obstacles();
        entries.getChildren().setAll(label("Platzierungen","heading"),label("FUNDSTÜCKE   "+items.size(),"tag"));
        items.forEach((id,item) -> entries.getChildren().add(line("item-"+id,
                Game.ITEM_TYPES.get(item.typeId()).name(),item.position(),
                item.respawnSeconds()==null?"einmalig":item.respawnSeconds()+" s",
                p -> draft.item(id,new ItemSpawn(item.typeId(),p,item.respawnSeconds())),
                () -> editItem(id,item),() -> draft.item(id,null))));
        entries.getChildren().add(label("HINDERNISSE   "+solids.size(),"tag"));
        for (int i=0;i<solids.size();i++) {
            int index=i;
            var o=solids.get(i);
            entries.getChildren().add(line("solid-"+i,SCENERY.getOrDefault(o.kind(),o.kind()),
                    new Point(o.x(),o.y()),"r "+o.radius(),
                    p -> draft.obstacle(index,new Obstacle(o.kind(),p.x(),p.y(),o.radius())),
                    () -> editObstacle(index,o),() -> draft.obstacle(index,null)));
        }
        var note=label("Zum Versetzen einen Eintrag und dann ein Feld anklicken. Der Stift öffnet die Eigenschaften.","muted");
        note.setWrapText(true);
        entries.getChildren().addAll(new Separator(),note);
    }

    /** Offers stable access to overlapping entries, including sub-cell positions.
     * @param key entry control key
     * @param title display title
     * @param p position
     * @param detail radius or refill policy
     * @param relocate movement action
     * @param edit property action
     * @param delete removal action
     * @return inspector row
     */
    private Node line(String key,String title,Point p,String detail,Consumer<Point> relocate,Runnable edit,Runnable delete) {
        var action=button("move-"+key,"",() -> {
            clearTool();
            move=relocate;
            hint.setText(title+" versetzen · Zielfeld anklicken");
        });
        action.setAlignment(Pos.CENTER_LEFT);
        action.setGraphic(new VBox(label(title,"name"),label(p.x()+" / "+p.y()+" · "+detail,"detail")));
        action.setMaxWidth(Double.MAX_VALUE);
        action.setMinWidth(0);
        HBox.setHgrow(action,Priority.ALWAYS);
        var change=button("edit-"+key,"✎",() -> { clearTool(); edit.run(); refresh(); });
        var remove=button("delete-"+key,"×",() -> { clearTool(); delete.run(); refresh(); });
        change.setTooltip(new Tooltip("Eigenschaften"));
        remove.setTooltip(new Tooltip("Entfernen"));
        return row(action,change,remove);
    }

    /** Adjusts type, position and optional seconds of a local offer.
     * @param id local key
     * @param item current settings
     */
    private void editItem(String id,ItemSpawn item) {
        var x=field("local-x",""+item.position().x());
        var y=field("local-y",""+item.position().y());
        var type=itemType(item.typeId());
        var delay=field("local-seconds",item.respawnSeconds()==null?"":item.respawnSeconds().toString());
        delay.setPromptText("Leer für einmaligen Fund");
        forms.form("Fundstück · "+id,() -> {
            String text=delay.getText().strip();
            var point=new Point(coordinate(x,draft.width()),coordinate(y,draft.height()));
            draft.item(id,new ItemSpawn(type.getValue(),point,text.isEmpty()?null:Long.valueOf(text)));
        },"Gegenstand",type,"Nachschub in s",delay,"X",x,"Y",y);
    }

    /** Adjusts model, position and circle radius.
     * @param index obstacle index
     * @param o current shape
     */
    private void editObstacle(int index,Obstacle o) {
        var x=field("local-x",""+o.x());
        var y=field("local-y",""+o.y());
        var model=choose(SCENERY.keySet(),o.kind(),"local-model");
        var radius=field("local-radius",""+o.radius());
        forms.form("Hindernis",() -> {
            double r=Double.parseDouble(radius.getText().strip().replace(',','.'));
            if (!(r>0 && r<=64)) throw new IllegalArgumentException("Radius über 0 bis maximal 64 angeben.");
            draft.obstacle(index,new Obstacle(model.getValue(),coordinate(x,draft.width()),coordinate(y,draft.height()),r));
        },"Modell",model,"Radius",radius,"X",x,"Y",y);
    }
}
