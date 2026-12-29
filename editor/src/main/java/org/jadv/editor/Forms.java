package org.jadv.editor;

import de.jadventure.world.adapter.file.WorldCatalog.Offer;
import de.jadventure.world.adapter.file.WorldCatalog.Placement;
import de.jadventure.world.level.model.Milestone;
import java.util.Collection;
import java.util.List;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;
import org.jadv.editor.model.WorldDraft;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

import static org.jadv.editor.model.WorldDraft.*;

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
        var maps=draft.data().maps();
        var id=field("level-id",free(draft.data().levels(),"level-"));
        var title=field("title","Neues Level");
        if (!newMap) {
            var map=choose(maps.keySet(),draft.level().map(),"map-id");
            return form("Level anlegen",() -> draft.create(id.getText().strip(),title.getText().strip(),
                    map.getValue(),null,0,0),"Karte",map,"Level-ID",id,"Titel",title);
        }
        var name=field("map-id",free(maps,"karte-"));
        var parts=draft.data().parts();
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

    /** @param old previous rule or the automatic default
     * @param accept writer for the complete confirmed rule
     * @return true when the door was configured */
    boolean door(de.jadventure.world.level.model.DoorRule old,java.util.function.Consumer<de.jadventure.world.level.model.DoorRule> accept) {
        var scopes=java.util.Map.of("Standard nach Map",de.jadventure.world.level.model.DoorRule.Scope.DEFAULT,
                "Persönlich",de.jadventure.world.level.model.DoorRule.Scope.PERSONAL,"Gemeinsam",de.jadventure.world.level.model.DoorRule.Scope.SHARED);
        var keys=java.util.Map.of("Ohne Schlüssel","","Einfacher Schlüssel",de.jadventure.world.level.model.DoorRule.PLAIN,
                "Verzierter Schlüssel",de.jadventure.world.level.model.DoorRule.ORNATE);
        var scope=choose(List.of("Standard nach Map","Persönlich","Gemeinsam"),scopes.entrySet().stream()
                .filter(row->row.getValue()==old.scope()).map(java.util.Map.Entry::getKey).findFirst().orElseThrow(),"door-scope");
        var key=choose(List.of("Ohne Schlüssel","Einfacher Schlüssel","Verzierter Schlüssel"),keys.entrySet().stream()
                .filter(row->row.getValue().equals(old.key())).map(java.util.Map.Entry::getKey).findFirst().orElseThrow(),"door-key");
        var consumed=new CheckBox("Schlüssel beim Öffnen verbrauchen");
        consumed.setId("door-consume");
        consumed.setSelected(old.consumes());
        return form("Tür und Schloss",()->accept.accept(new de.jadventure.world.level.model.DoorRule(scopes.get(scope.getValue()),
                keys.get(key.getValue()),consumed.isSelected())),"Türzustand",scope,"Schloss",key,"",consumed);
    }

    /** @param existing stage being revised or null to add one
     * @return true for an accepted authoring change */
    boolean milestone(String existing) {
        var level=draft.level();
        var old=existing==null?null:level.milestones().get(existing);
        var name=field("stage-id",existing==null?free(level.milestones(),"etappe-"):existing);
        var title=field("stage-title",old==null?"":old.title());
        var types=java.util.Map.of("Ort erreichen",Milestone.Trigger.ARRIVE,
                "Objekt benutzen",Milestone.Trigger.USE,"Gegner besiegen",Milestone.Trigger.VICTORY);
        var type=choose(List.of("Ort erreichen","Objekt benutzen","Gegner besiegen"),old==null?"Ort erreichen":types.entrySet()
                .stream().filter(row->row.getValue()==old.trigger()).map(java.util.Map.Entry::getKey).findFirst().orElseThrow(),"stage-trigger");
        var required=new CheckBox("Für Erfolg erforderlich");
        required.setId("stage-required");
        required.setSelected(old==null || old.required());
        var x=field("stage-x",old==null || old.point()==null?"1.5":Double.toString(old.point().x()));
        var y=field("stage-y",old==null || old.point()==null?"1.5":Double.toString(old.point().y()));
        var target=field("stage-target",old==null?"":old.target());
        var opens=field("stage-doors",old==null?"":String.join(", ",old.opens().stream().sorted().toList()));
        var reward=field("stage-reward",old==null?"":old.reward());
        var predecessor=field("stage-alias","");
        predecessor.setPromptText("Vorherige Kennung, falls ausdrücklich ersetzt");
        return form("Etappenziel",()->{
            String key=name.getText().strip();
            String former=predecessor.getText().strip();
            if (!Milestone.key(key) || !key.equals(existing) && level.milestones().containsKey(key))
                throw new IllegalArgumentException("Freie Etappenkennung angeben.");
            var trigger=types.get(type.getValue());
            Point point=trigger==Milestone.Trigger.ARRIVE?new Point(coordinate(x,draft.width()*draft.map().layout().getFirst().size()),
                    coordinate(y,draft.height()*draft.map().layout().size())):null;
            var doors=java.util.Arrays.stream(opens.getText().split(",")).map(String::strip).filter(value->!value.isEmpty())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            var updated=new Milestone(title.getText().strip(),trigger,point,trigger==Milestone.Trigger.ARRIVE?"":target.getText().strip(),
                    required.isSelected(),doors,reward.getText().strip());
            var stages=new java.util.LinkedHashMap<>(level.milestones());
            var aliases=new java.util.LinkedHashMap<>(level.aliases());
            if (existing!=null) {
                stages.remove(existing);
                if (!existing.equals(key)) {
                    aliases.values().removeIf(existing::equals);
                    if (former.isEmpty()) former=existing;
                }
            }
            if (!former.isEmpty()) {
                if (!Milestone.key(former) || former.equals(key) || stages.containsKey(former))
                    throw new IllegalArgumentException("Vorherige Etappenkennung prüfen.");
                aliases.put(former,key);
            }
            stages.put(key,updated);
            draft.milestones(stages,aliases);
        },"Kennung",name,"Titel",title,"Ereignis",type,"Ortskoordinate X / Y",new javafx.scene.layout.HBox(8,x,y),
                "Objekt oder Gegner (dragon)",target,"Wiederhergestellte Türen",opens,"Beute-Typ",reward,"Alte Kennung",predecessor,"",required);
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
            var personal=new CheckBox("Persönliche Questfundstelle");
            personal.setId("personal-site");
            personal.setSelected(old.personal()!=null);
            var type=itemType(old.personal()==null?old.typeId():"shield");
            var quest=field("site-quest",old.personal()==null?"":old.personal().quest());
            var phase=field("site-phase",old.personal()==null?"":old.personal().phase());
            var action=field("site-action",old.personal()==null?"":old.personal().action());
            for (var input:List.of(quest,phase,action)) input.disableProperty().bind(personal.selectedProperty().not());
            type.disableProperty().bind(personal.selectedProperty());
            var seconds=field("seconds",old.respawnSeconds()==null?"":old.respawnSeconds().toString());
            seconds.setPromptText("Leer für einmaligen Fund");
            seconds.disableProperty().bind(personal.selectedProperty());
            return form("Fundstelle",() -> {
                if (personal.isSelected()) {
                    var condition=new de.jadventure.world.level.model.PersonalSite.Requirement(quest.getText().strip(),
                            phase.getText().strip(),action.getText().strip());
                    draft.set(key.get(),position.get(),new Offer(org.jadv.protocol.model.QuestFlower.TYPE,null,null,condition),null);
                    return;
                }
                String text=seconds.getText().strip();
                Long delay=text.isEmpty()?null:Long.valueOf(text);
                if (delay!=null && (delay<1 || delay>Integer.MAX_VALUE))
                    throw new IllegalArgumentException("Positive ganze Sekunden eingeben oder Feld leeren.");
                draft.set(key.get(),position.get(),new Offer(type.getValue(),null,delay),null);
            },"ID",name,"",personal,"Gegenstand",type,"Nachschub in s",seconds,
                    "Auftrag",quest,"Phase",phase,"Sammelziel",action,"Position X / Y",location);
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
