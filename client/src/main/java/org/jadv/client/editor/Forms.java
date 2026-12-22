package org.jadv.client.editor;

import de.jadventure.world.WorldCatalog.Offer;
import de.jadventure.world.WorldCatalog.Placement;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;
import org.jadv.protocol.Game;
import org.jadv.protocol.Point;

import java.util.Collection;
import java.util.List;

import static org.jadv.client.editor.WorldDraft.*;

/** Small modal forms keep incomplete numeric input separate from the world. */
final class Forms {
    /** Editor owner. */
    private final Window owner;
    /** Source currently being edited. */
    private final WorldDraft draft;

    /** Binds the dialogs to one editor.
     * @param owner parent window
     * @param draft editable source
     */
    Forms(Window owner, WorldDraft draft) {
        this.owner=owner;
        this.draft=draft;
    }

    /** Builds a labelled text field.
     * @param id control key
     * @param value initial text
     * @return input
     */
    static TextField field(String id,String value) {
        var input=new TextField(value);
        input.setId(id);
        return input;
    }

    /** Builds a selection field.
     * @param values possible values
     * @param chosen initial value
     * @param id control key
     * @return selector
     */
    static ComboBox<String> choose(Collection<String> values,String chosen,String id) {
        var box=new ComboBox<String>();
        box.setId(id);
        box.getItems().addAll(values);
        box.setValue(chosen);
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    /** Displays a form and retains invalid input on errors.
     * @param title form title
     * @param commit validated edit
     * @param pairs alternating field labels and controls
     * @return true when committed
     */
    boolean form(String title,Runnable commit,Object... pairs) {
        var dialog=new Dialog<ButtonType>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        var pane=dialog.getDialogPane();
        pane.getStylesheets().add(Forms.class.getResource("/editor.css").toExternalForm());
        var grid=new GridPane(15,10);
        for (int i=0;i<pairs.length;i+=2)
            grid.addRow(i/2,new Label((String)pairs[i]),(Node)pairs[i+1]);
        var error=new Label();
        error.getStyleClass().add("warning");
        error.setWrapText(true);
        error.setPrefWidth(390);
        error.setMinHeight(42);
        grid.add(error,0,pairs.length/2,2,1);
        pane.setContent(grid);
        var apply=new ButtonType("Übernehmen",ButtonBar.ButtonData.OK_DONE);
        var cancel=new ButtonType("Abbrechen",ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().addAll(cancel,apply);
        Node button=pane.lookupButton(apply);
        button.setId("apply");
        button.getStyleClass().add("primary");
        button.addEventFilter(ActionEvent.ACTION,e -> {
            try {
                commit.run();
            } catch (IllegalArgumentException ex) {
                error.setText(ex instanceof NumberFormatException ? "Zahl prüfen." : ex.getMessage());
                e.consume();
            }
        });
        return dialog.showAndWait().orElse(cancel)==apply;
    }

    /** Creates a level and optionally a matching rectangular map.
     * @param newMap true to create and fill a map
     * @return whether the document changed
     */
    boolean create(boolean newMap) {
        var maps=draft.data.maps();
        var id=field("level-id",free(draft.data.levels(),"level-"));
        var title=field("title","Neues Level");
        if (!newMap) {
            var map=choose(maps.keySet(),draft.level().map(),"map-id");
            return form("Level anlegen",() -> draft.create(id.getText().strip(),title.getText().strip(),
                    map.getValue(),null,0,0),"Karte",map,"Level-ID",id,"Titel",title);
        }
        var name=field("map-id",free(maps,"karte-"));
        var parts=draft.data.parts();
        var fill=choose(parts.keySet(),parts.containsKey("wiese")?"wiese":parts.keySet().iterator().next(),"fill");
        var width=field("columns","6");
        var height=field("rows","4");
        return form("Karte mit erstem Level anlegen",() -> draft.create(id.getText().strip(),
                title.getText().strip(),name.getText().strip(),fill.getValue(),
                Integer.parseInt(width.getText().strip()),Integer.parseInt(height.getText().strip())),
                "Karten-ID",name,"Bauteil",fill,"Spalten in Teilen",width,"Zeilen in Teilen",height,
                "Level-ID",id,"Titel",title);
    }

    /** Changes the public display title.
     * @return true on acceptance
     */
    boolean rename() {
        var title=field("title",draft.level().title());
        return form("Leveltitel ändern",() -> draft.rename(title.getText().strip()),"Titel",title);
    }

    /** Parses a world coordinate.
     * @param field decimal field
     * @param limit exclusive world limit
     * @return value inside the map
     */
    static double coordinate(TextField field,int limit) {
        double n=Double.parseDouble(field.getText().strip().replace(',','.'));
        if (!(n>=0 && n<limit)) throw new IllegalArgumentException("Koordinate außerhalb der Karte");
        return n;
    }

    /** Displays German names while keeping the item type key as the value.
     * @param value initial item type
     * @return item selector
     */
    static ComboBox<String> itemType(String value) {
        var types=Game.ITEM_TYPES;
        var type=choose(types.keySet(),value,"type");
        type.setConverter(new javafx.util.StringConverter<>() {
            /** {@inheritDoc} */
            @Override public String toString(String value) { return value==null?"":types.get(value).name(); }
            /** {@inheritDoc} */
            @Override public String fromString(String value) { throw new UnsupportedOperationException(); }
        });
        return type;
    }

    /** Edits a placement, including exact fractional coordinates.
     * @param kind entry type
     * @param existing existing pin or null for a new one
     * @param point initial position
     * @return whether changes were accepted
     */
    boolean edit(Kind kind,Pin existing,Point point) {
        var level=draft.level();
        boolean site=kind==Kind.SITE;
        var entries=site ? level.spawns() : level.objects();
        var name=field("entry-id",existing==null ? free(entries,site?"fund-":"objekt-") : existing.id());
        name.setEditable(existing==null);
        var x=field("x",Double.toString(point.x()));
        var y=field("y",Double.toString(point.y()));
        var location=new javafx.scene.layout.HBox(8,x,y);
        x.setPrefColumnCount(6);
        y.setPrefColumnCount(6);
        java.util.function.Supplier<Point> position=() -> new Point(
                coordinate(x,draft.width()*draft.map().layout().getFirst().size()),
                coordinate(y,draft.height()*draft.map().layout().size()));
        java.util.function.Supplier<Pin> key=() -> {
            if (existing!=null) return existing;
            String id=name.getText().strip();
            if (id.isEmpty() || entries.containsKey(id)) throw new IllegalArgumentException("Freie ID angeben.");
            return new Pin(kind,id);
        };
        if (kind==Kind.START) return form("Startpunkt ändern",() -> draft.move(existing,position.get()),
                "Figur",name,"Position X / Y",location);
        if (site) {
            Offer old=existing==null ? new Offer("shield",null,null) : level.spawns().get(existing.id());
            var type=itemType(old.typeId());
            var seconds=field("seconds",old.respawnSeconds()==null?"":old.respawnSeconds().toString());
            seconds.setPromptText("Leer für einmaligen Fund");
            return form("Fundstelle",() -> {
                String text=seconds.getText().strip();
                Long delay=text.isEmpty()?null:Long.valueOf(text);
                if (delay!=null && (delay<1 || delay>Integer.MAX_VALUE))
                    throw new IllegalArgumentException("Positive ganze Sekunden eingeben oder Feld leeren.");
                draft.set(key.get(),position.get(),new Offer(type.getValue(),null,delay),null);
            },"ID",name,"Gegenstand",type,"Nachschub in s",seconds,"Position X / Y",location);
        }
        Placement old=existing==null ? new Placement(null,"rock",.65,true,true) : level.objects().get(existing.id());
        var model=choose(List.of("rock","marker","pine","stump","pond"),old.kind()==null?"marker":old.kind(),"model");
        var radius=field("radius",Double.toString(old.radius()));
        var visible=new CheckBox("Im Spiel sichtbar");
        visible.setId("visible");
        visible.setSelected(old.visible());
        var solid=new CheckBox("Blockiert den Weg");
        solid.setId("solid");
        solid.setSelected(old.blocksMovement());
        return form("Fester Gegenstand",() -> {
            double r=Double.parseDouble(radius.getText().strip().replace(',','.'));
            if (!(r>0 && r<=64)) throw new IllegalArgumentException("Radius über 0 bis maximal 64 angeben.");
            draft.set(key.get(),position.get(),null,new Placement(null,model.getValue(),r,
                    visible.isSelected(),solid.isSelected()));
        },"ID",name,"Modell",model,"Radius",radius,"Position X / Y",location,"",visible,"",solid);
    }
}
