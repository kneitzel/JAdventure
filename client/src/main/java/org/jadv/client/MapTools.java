package org.jadv.client;

import com.google.protobuf.Struct;
import de.jadventure.world.GroundDraft;
import javafx.geometry.Insets;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import org.jadv.client.editor.GroundBrushes;
import java.time.Instant;
import static de.jadventure.world.GroundDraft.*;
import static org.jadv.protocol.Wizard.*;

/** User-controlled editing steps. Nothing is published by a brush stroke or a comparison. */
final class MapTools extends ScrollPane {
    /** Wizard surface and transport. */
    private final WizardWindow window;
    /** Current scope picker. */
    private final ComboBox<Target> target=new ComboBox<>();
    /** Shared palette selection. */
    private final ToggleGroup brushes=new ToggleGroup();
    /** Horizontal and vertical extent. */
    private final TextField width=new TextField("1"),height=new TextField("1");
    /** Required note for the history. */
    private final TextField note=new TextField();
    /** Version to inspect. */
    private final TextField version=new TextField("0");
    /** Scope and consumers before editing. */
    private final Label uses=new Label();
    /** Version and number of fields. */
    private final Label summary=new Label();
    /** Attribution and field-by-field comparison. */
    private final TextArea comparison=new TextArea();
    /** Explicit reversal of the currently displayed revision. */
    private final CheckBox reverse=new CheckBox("Diesen Schritt zurücknehmen");
    /** Active overlay. */
    private GroundDraft draft;
    /** Latest version announced in periodic updates. */
    private int latest;
    /** Currently inspected revision for possible reversal. */
    private int selected;
    /** Discard replies for older tools or abandoned drafts. */
    private int serial;
    /** Prevent overlapping local actions during publication. */
    private boolean publishing;

    /** @param window separate wizard view */
    MapTools(WizardWindow window) {
        this.window=window;
        target.getItems().setAll(Target.values());
        target.setValue(Target.INSTANCE);
        target.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(Target t) {
                return switch(t) {
                    case PART -> "Bauteil";
                    case MAP -> "Karte";
                    case LEVEL -> "Level für neue Instanzen";
                    case INSTANCE -> "Laufende Instanz";
                    case null -> "";
                };
            }
            @Override public Target fromString(String value) { throw new UnsupportedOperationException(); }
        });
        target.setId("editTarget");
        target.setOnAction(e->reload());
        width.setId("editWidth");
        height.setId("editHeight");
        width.setPrefColumnCount(4);
        height.setPrefColumnCount(4);
        version.setPrefColumnCount(5);
        version.setId("editVersion");
        version.textProperty().addListener((o,old,value)->{
            if (draft!=null && !publishing) stepChanged();
        });
        note.setPromptText("Beschreibung der Änderung");
        note.setId("editNote");
        note.setTextFormatter(new TextFormatter<>(c->c.getControlNewText().length()<=160?c:null));
        uses.setWrapText(true);
        summary.setWrapText(true);
        summary.setId("editSummary");
        reverse.setDisable(true);
        reverse.setId("editReverse");
        reverse.setOnAction(e->refresh());
        comparison.setEditable(false);
        comparison.setWrapText(true);
        comparison.setPrefRowCount(6);
        comparison.setId("editDiff");
        var palette=GroundBrushes.palette(brushes);
        brushes.selectToggle(brushes.getToggles().getFirst());
        window.shelf.selection.setOnAction(e->{
            if (window.shelf.selection.getValue()!=null) brushes.selectToggle(null);
        });
        brushes.selectedToggleProperty().addListener((o,old,next)->{
            if (next!=null) window.shelf.selection.getSelectionModel().clearSelection();
        });
        var box=new VBox(7,target,uses,summary,palette,window.shelf.selection,new Label("Ab Ziel X/Y · Breite × Höhe"),
                new HBox(6,width,height,button("Malen","paint",this::paint)),
                new HBox(6,button("Zurück","undo",()->step(false)),button("Wiederholen","redo",()->step(true))),
                button("Verwerfen und neu laden","discard",this::reload),
                new Separator(),new Label("Verlauf · Versionsnummer"),
                new HBox(6,version,button("Vergleichen","compare",this::compare)),
                comparison,reverse,note,
                new HBox(6,button("Prüfen","check",()->submit(false)),button("Übernehmen","apply",()->submit(true))));
        box.setPadding(new Insets(9));
        setFitToWidth(true);
        setPrefWidth(270);
        setContent(box);
    }

    /**
     * @param text visible caption
     * @param key stable test key
     * @param action local or remote task
     * @return guarded control
     */
    private Button button(String text,String key,Runnable action) {
        var b=new Button(text);
        b.setId("edit-"+key);
        b.setOnAction(e->{
            if (publishing || draft==null && !key.equals("discard")) return;
            try { action.run(); }
            catch (NumberFormatException ex) { window.message("Ganze Zahl eingeben."); }
            catch (IllegalArgumentException ex) { window.message(ex.getMessage()); }
        });
        return b;
    }

    /** @return current data source for the wizard viewport */
    Target layer() { return target.getValue(); }

    /** Acquire a fresh immutable edit base after a deliberate target switch. */
    void reload() {
        int now=++serial;
        draft=null;
        uses.setText("");
        summary.setText("");
        version.clear();
        target.setDisable(publishing);
        selected=0;
        comparison.clear();
        reverse.setSelected(false);
        reverse.setDisable(true);
        window.send(data("action","editScope","target",layer().name()),reply->{
            if (now!=serial) return;
            var scope=new Scope(layer(),index(reply,"width"),index(reply,"height"),text(reply,"uses"));
            latest=index(reply,"version");
            draft=new GroundDraft(scope,latest);
            version.setText(Integer.toString(latest));
            uses.setText(scope.uses());
            window.scope(scope);
            refresh();
        });
    }

    /** @param current latest global version from the authority */
    void observed(int current) {
        if (current<=latest || draft==null || publishing) return;
        latest=current;
        if (draft.cells().isEmpty() && !reverse.isSelected()) reload();
        else {
            window.scope(draft.scope);
            refresh();
        }
    }

    /** Recompute target lock and local status. */
    private void refresh() {
        int size=draft.cells().size();
        target.setDisable(size!=0 || reverse.isSelected() || publishing);
        summary.setText("Basis "+draft.base+" · Stand "+latest+" · "+size+" Felder");
        window.draw();
    }

    /** Paint the selected rectangle in the overlay only. */
    private void paint() {
        var selectedType=window.shelf.selection.getValue();
        if (selectedType==null && brushes.getSelectedToggle()==null) throw new IllegalArgumentException("Pinsel auswählen.");
        char value=selectedType!=null?selectedType.symbol():brushes.getSelectedToggle().getUserData().toString().charAt(0);
        draft.paint(rectangle(draft.scope,window.column(),window.row(),Integer.parseInt(width.getText()),
                Integer.parseInt(height.getText()),value));
        stepChanged();
    }

    /** @param forward true for redo */
    private void step(boolean forward) {
        draft.history(forward);
        stepChanged();
    }

    /** An edited draft invalidates any previous preflight. */
    private void stepChanged() {
        serial++;
        reverse.setSelected(false);
        reverse.setDisable(true);
        comparison.clear();
        refresh();
    }

    /** Fetch the exact before and after values of one publication. */
    private void compare() {
        int n=Integer.parseInt(version.getText().strip());
        int now=++serial;
        reverse.setSelected(false);
        reverse.setDisable(true);
        comparison.clear();
        refresh();
        window.send(data("action","editHistory","version",n),reply->{
            if (serial!=now) return;
            selected=n;
            show(reply);
            reverse.setDisable(!draft.cells().isEmpty() || !text(reply,"target").equals(layer().name()));
        });
    }

    /** @param reply one version, preflight or published change */
    private void show(Struct reply) {
        var lines=new StringBuilder("V"+index(reply,"version")+" · "+text(reply,"target")+"\n")
                .append(text(reply,"description")).append('\n').append(text(reply,"author")).append('\n')
                .append(Instant.ofEpochMilli((long)number(reply,"time"))).append('\n');
        for (var cell:rows(reply,"cells")) lines.append(index(cell,"x")).append('/').append(index(cell,"y"))
                .append(" · ").append(text(cell,"before")).append(" → ").append(text(cell,"value")).append('\n');
        comparison.setText(lines.toString());
    }

    /** @param apply commit only for the explicit apply action */
    private void submit(boolean apply) {
        if (note.getText().isBlank()) throw new IllegalArgumentException("Beschreibung eingeben.");
        if (!reverse.isSelected() && draft.cells().isEmpty()) throw new IllegalArgumentException("Zuerst malen.");
        int now=++serial;
        publishing=true;
        setDisable(true);
        window.send(data("action",apply?"editApply":"editCheck","target",layer().name(),"base",draft.base,
                "description",note.getText(),"restore",reverse.isSelected()?selected:0,"packed",draft.packed()),reply->{
            ready();
            if (serial!=now) return;
            if (apply) {
                window.message("Übernommen · Version "+index(reply,"version"));
                note.clear();
                reload();
            } else {
                show(reply);
                window.message("Prüfung erfolgreich · noch nicht übernommen");
            }
        });
    }

    /** Release the controls after success or rejection, retaining the draft on error. */
    void ready() {
        publishing=false;
        setDisable(false);
    }

    /**
     * @param g independent canvas
     * @param cx camera column
     * @param cy camera row
     * @param scale pixels per field
     */
    void overlay(GraphicsContext g,double cx,double cy,int scale) {
        if (draft==null) return;
        for (var cell:draft.cells()) {
            double u=240+(cell.x()-cx)*scale,v=240+(cy-cell.y()-1)*scale;
            g.setFill(window.colour(cell.value()));
            g.fillRect(u,v,scale,scale);
            var image=window.shelf.image(cell.value());
            if (image!=null) g.drawImage(image,u,v,scale,scale);
            g.setStroke(Color.YELLOW);
            g.strokeRect(u+.5,v+.5,scale-1,scale-1);
        }
    }

    /** Clear all privileged content on exit. */
    void clear() {
        ++serial;
        draft=null;
        comparison.clear();
        uses.setText("");
        summary.setText("");
        note.clear();
        version.clear();
    }
}
