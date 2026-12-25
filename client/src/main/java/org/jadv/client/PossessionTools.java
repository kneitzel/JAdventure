package org.jadv.client;

import com.google.protobuf.Struct;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.Timeline;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** Character-private dockable tools sharing a single confirmed snapshot. */
final class PossessionTools {
    /** One request in flight per game window. */
    private java.util.function.Predicate<Struct> channel;
    /** Send failures even when a tool is floating. */
    private final Consumer<String> toast;
    /** Last accepted server response. */
    private Struct state;
    /** Server responses are serialized with mutations. */
    private boolean waiting;
    /** Item UUID or type references only, scoped to this character. */
    private final Properties shortcuts=new Properties();
    /** Local shortcut bindings. */
    private java.nio.file.Path file;
    /** List and grid tools. */
    private final List<Browser> browsers=new ArrayList<>();
    /** Approved ongoing effects. */
    private final Label effects=new Label();
    /** Compact effect strip. */
    final Label strip=new Label();
    /** Effective strength. */
    private final TitledPane strength=new TitledPane();
    /** Current source breakdown. */
    private final Label sources=new Label();
    /** Shortcut buttons. */
    private final FlowPane keys=new FlowPane(6,6);
    /** Active binding until the corresponding release. */
    private final java.util.Set<KeyCode> held=new java.util.HashSet<>();
    /** Captured by an internal drag. The dragboard contains no private data. */
    private Struct dragging;
    /** Source and destination must belong to this same revision. */
    private String dragVersion;
    /** Refresh times without attaching a handler to the global pulse. */
    private final Timeline timer=new Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(1),e->read()));

    /** @param workspace restored after all registrations
     * @param toast transient feedback */
    PossessionTools(GameWorkspace workspace,Consumer<String> toast) {
        this.toast=toast;
        strip.setMouseTransparent(true);
        effects.setWrapText(true);
        strength.setContent(sources);
        strength.setExpanded(false);
        workspace.tool("values","Charakterwerte",scroll(new VBox(8,strength)),"gear",false);
        workspace.tool("effects","Effekte",scroll(effects),"left",false);
        workspace.tool("quick","Schnellzugriff",scroll(keys),"bottom",false);
        for (int i=0;i<=4;i++) {
            var browser=new Browser(i);
            browsers.add(browser);
            workspace.tool("pack"+i,browser.title,scroll(browser.root),"left",false);
        }
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    /** @param node preferred content
     * @return wrapping tool accepting narrow groups */
    private static ScrollPane scroll(javafx.scene.Node node) {
        var pane=new ScrollPane(node);
        pane.setFitToWidth(true);
        pane.setMinSize(0,0);
        pane.getStyleClass().add("panel");
        if (node instanceof Region region) region.setPadding(new javafx.geometry.Insets(8));
        return pane;
    }

    /** @param hero local character key
     * @param channel async account operation */
    void connect(UUID hero,java.util.function.Predicate<Struct> channel) {
        this.channel=channel;
        file=ToolLayout.GAME.file().resolveSibling("shortcuts-"+hero+".properties");
        if (Files.isRegularFile(file)) try (var in=Files.newInputStream(file)) {
            shortcuts.load(in);
            shortcuts.keySet().removeIf(k->!k.toString().matches("F([1-9]|1[0-2])"));
        } catch (java.io.IOException | IllegalArgumentException bad) {
            shortcuts.clear();
            toast.accept("Schnellzugriff konnte nicht geladen werden.");
        }
        timer.play();
        read();
    }

    /** End polling before logging out. */
    void stop() { timer.stop(); channel=null; }

    /** Read timers and slot positions from the server. */
    private void read() {
        if (waiting) return;
        boolean active=state==null || !shortcuts.isEmpty() || strength.getScene()!=null ||
                browsers.stream().anyMatch(b->b.root.getScene()!=null);
        send(data("action",active?"read":"effects"));
    }

    /** Dispatch at most one inventory request at a time.
     * @param input one operation
     * @return whether the channel accepted the operation */
    private boolean send(Struct input) {
        if (channel==null || waiting) { toast.accept("Bitte Antwort abwarten."); return false; }
        waiting=true;
        if (channel.test(input)) return true;
        waiting=false;
        return false;
    }

    /** @return current confirmed rows */
    private List<Struct> items() { return state==null?List.of():rows(state,"items"); }

    /** @param result current private response or null on disconnect */
    void answer(AccountPacket result) {
        waiting=false;
        if (result==null || result.special()==null) {
            String notice=result==null?"Verbindung prüfen.":result.message();
            browsers.forEach(b->b.notice.setText(notice));
            toast.accept(notice);
            return;
        }
        if (!result.special().containsFields("items")) {
            showEffects(result.special());
            return;
        }
        var previous=items();
        state=result.special();
        String message=text(state,"message");
        if (!message.isBlank()) browsers.forEach(b->b.notice.setText(message));
        showEffects(state);
        strength.setText(text(state,"strength"));
        sources.setText(text(state,"sources"));
        for (var browser:browsers) browser.load.setText(text(state,"load")+"\n"+text(state,"bank"));
        if (!items().equals(previous) || keys.getChildren().isEmpty()) {
            browsers.forEach(Browser::render);
            renderKeys();
        }
    }

    /** @param reply complete or timer-only projection */
    private void showEffects(Struct reply) {
        String active=text(reply,"effects");
        effects.setText(active.isBlank()?"Keine aktiven Effekte":active);
        strip.setText(active.lines().limit(3).collect(java.util.stream.Collectors.joining("   ")));
    }

    /** @param item current piece
     * @param action verb
     * @param target optional bag or stack key
     * @param amount stack quantity
     * @return whether the action was sent */
    private boolean act(Struct item,String action,String target,int amount) {
        String consent="NONE";
        String revision=text(state,"version");
        if (action.equals("drop") || action.equals("destroy")) {
            consent=text(item,"warning");
            String verb=action.equals("drop")?"auf den Boden legen":"endgültig zerstören";
            var prompt=new Alert(Alert.AlertType.CONFIRMATION,text(item,"name")+" ×"+amount+" "+verb+"?");
            prompt.setHeaderText(consent.equals("VALUABLE")?"Achtung, individuelles Stück!":"Verlust bestätigen");
            if (prompt.showAndWait().orElse(ButtonType.CANCEL)!=ButtonType.OK) return false;
        }
        return send(data("action",action,"id",text(item,"id"),"units",amount,"target",target,
                "consent",consent,"version",revision,"request",UUID.randomUUID().toString()));
    }

    /** @param key keyboard name
     * @return available matching individual or first usable item of this type */
    private Struct resolve(String key) {
        String ref=shortcuts.getProperty(key,"");
        return items().stream().filter(i->!text(i,"place").equals("Lager") &&
                (ref.equals(text(i,"id")) || ref.equals("type/"+text(i,"type")))).findFirst().orElse(null);
    }

    /** @param key requested slot */
    private void invoke(String key) {
        var item=resolve(key);
        if (item==null) toast.accept("Verknüpfung nicht verfügbar.");
        else act(item,"toggle","",1);
    }

    /** @param event unconsumed key from the main game
     * @return whether a personal binding handled it */
    boolean shortcut(KeyEvent event) {
        String name=event.getCode().name();
        if (!shortcuts.containsKey(name) || event.isShortcutDown() || event.isAltDown()) return false;
        if (held.add(event.getCode())) invoke(name);
        return true;
    }

    /** @param key released binding or null on focus loss */
    void release(KeyCode key) {
        if (key==null) held.clear();
        else held.remove(key);
    }

    /** Show unresolved links without silently selecting another individual. */
    private void renderKeys() {
        keys.getChildren().clear();
        for (String code:shortcuts.stringPropertyNames().stream().sorted().toList()) {
            var item=resolve(code);
            var button=new Button(code+" · "+(item==null?"Nicht verfügbar":text(item,"name")));
            button.setId("quick-"+code);
            button.setOnAction(e->invoke(code));
            keys.getChildren().add(button);
        }
        if (keys.getChildren().isEmpty()) keys.getChildren().add(new Label("Tasten unter Besitz belegen"));
    }

    /** One independent filter, focus and selection for each container. */
    private final class Browser {
        /** Dock caption. */
        final String title;
        /** Tool body. */
        final VBox root=new VBox(7);
        /** Shared personal load. */
        final Label load=new Label();
        /** Last server notice. */
        final Label notice=new Label();
        /** Current view. */
        final FlowPane cells=new FlowPane(5,5);
        /** Filter by name and location. */
        final TextField filter=new TextField();
        /** Sort key. */
        final ComboBox<String> sort=new ComboBox<>();
        /** Compact view. */
        final CheckBox grid=new CheckBox("Raster");
        /** Selected item's actions. */
        final VBox detail=new VBox(6);
        /** Retain selection by exact key. */
        String selected="";

        /** @param number zero for all pieces or a mounted slot */
        Browser(int number) {
            title=number==0?"Besitz":"Tasche "+number;
            load.setId("packLoad"+number);
            notice.setId("packNotice"+number);
            notice.setWrapText(true);
            filter.setPromptText("Name oder Ort");
            filter.textProperty().addListener((o,a,b)->render());
            sort.getItems().addAll("Name","Menge","Gewicht","Stufe");
            sort.getSelectionModel().selectFirst();
            sort.setOnAction(e->render());
            grid.setOnAction(e->render());
            cells.setPrefWrapLength(220);
            root.getChildren().addAll(load,filter,new HBox(6,sort,grid),notice,cells,detail);
            root.setOnDragOver(event->{
                if (dragging!=null) event.acceptTransferModes(javafx.scene.input.TransferMode.MOVE);
                event.consume();
            });
            root.setOnDragDropped(event->{
                if (dragging==null) return;
                String destination=number==0?"":items().stream().filter(i->title.equals(text(i,"bag")))
                        .map(i->text(i,"id")).findFirst().orElse(null);
                boolean sent=false;
                if (destination==null) notice.setText("Tasche nicht angelegt.");
                else if (state!=null && dragVersion.equals(text(state,"version")) && items().contains(dragging))
                    sent=act(dragging,"move",destination,1);
                else notice.setText("Auswahl veraltet.");
                event.setDropCompleted(sent);
                event.consume();
            });
        }

        /** Rebuild the filtered list only when rows or filters change. */
        void render() {
            cells.getChildren().clear();
            detail.getChildren().clear();
            Comparator<Struct> order=switch (sort.getValue()) {
                case "Menge" -> Comparator.comparingInt(i->index(i,"units"));
                case "Gewicht" -> Comparator.comparingInt(i->index(i,"mass"));
                case "Stufe" -> Comparator.comparingInt(i->index(i,"rank"));
                default -> Comparator.comparing(i->text(i,"name"));
            };
            for (var row:items().stream().sorted(order).toList()) {
                String place=text(row,"place"), name=text(row,"name"), id=text(row,"id");
                if (!title.equals("Besitz") && !title.equals(place)) continue;
                if (!(name+" "+place).toLowerCase().contains(filter.getText().toLowerCase())) continue;
                String caption=name+" ×"+index(row,"units")+" · "+text(row,"grade");
                String info=place+" · "+index(row,"mass")+" g "+text(row,"detail");
                var tile=new Button(grid.isSelected()?"◆ "+caption:caption+"\n"+info);
                tile.setWrapText(true);
                tile.setPrefWidth(grid.isSelected()?112:225);
                tile.setStyle("-fx-text-fill: "+text(row,"colour")+";");
                tile.setTooltip(new Tooltip(caption+"\n"+info));
                tile.setId("piece-"+id);
                tile.setOnDragDetected(e->{
                    dragging=row;
                    dragVersion=text(state,"version");
                    var board=tile.startDragAndDrop(javafx.scene.input.TransferMode.MOVE);
                    var content=new javafx.scene.input.ClipboardContent();
                    content.putString("JAdventure");
                    board.setContent(content);
                    e.consume();
                });
                tile.setOnDragDone(e->dragging=null);
                tile.setOnAction(e->{ selected=id; show(row,info); });
                tile.setOnKeyPressed(e->{
                    if (e.getCode()==KeyCode.ENTER) { tile.fire(); e.consume(); }
                });
                cells.getChildren().add(tile);
                if (selected.equals(id)) show(row,info);
            }
            if (cells.getChildren().isEmpty()) cells.getChildren().add(new Label("Keine Stücke"));
        }

        /** @param item selected private row
         * @param info released description */
        void show(Struct item,String info) {
            String comparison="";
            var catalogue=org.jadv.protocol.Game.ACCOUNT_TYPES;
            var type=catalogue.get(text(item,"type"));
            if (type==null) {
                var basic=new Label(text(item,"name")+" · "+info+" · Typ lokal unbekannt");
                basic.setWrapText(true);
                detail.getChildren().setAll(basic);
                return;
            }
            var slots=type.slots();
            for (var other:items()) if (text(other,"place").equals("Angelegt")
                    && catalogue.containsKey(text(other,"type"))
                    && !text(other,"id").equals(text(item,"id")) && !java.util.Collections.disjoint(slots,
                    org.jadv.protocol.Game.ACCOUNT_TYPES.get(text(other,"type")).slots()))
                comparison+="\nAngelegt · "+text(other,"name")+" · "+text(other,"grade")+" "+text(other,"detail");
            var label=new Label(text(item,"name")+" · "+info+comparison);
            label.setWrapText(true);
            var actions=new FlowPane(5,5);
            detail.getChildren().setAll(label,actions);
            var count=new Spinner<Integer>(1,index(item,"units"),1);
            if (index(item,"units")>1) detail.getChildren().add(count);
            Consumer<Button> add=button->actions.getChildren().add(button);
            String place=text(item,"place");
            if (place.equals("Lager")) {
                add.accept(control("Entnehmen","fetch",item,"",count));
                return;
            }
            boolean worn=place.equals("Angelegt");
            if (!slots.isEmpty())
                add.accept(control(worn?"Ablegen":"Anlegen","toggle",item,"",count));
            add.accept(control("Schutz ändern","lock",item,"",count));
            if (!worn) {
                if (!place.equals("Inventar")) add.accept(control("Inventar","move",item,"",count));
                for (var other:items()) {
                    String bag=text(other,"bag");
                    if (!bag.isEmpty() && !bag.equals(place))
                        add.accept(control(bag,"move",item,text(other,"id"),count));
                    if (!text(item,"id").equals(text(other,"id")) && !text(other,"place").equals("Lager")
                            && text(other,"type").equals(text(item,"type"))
                            && slots.isEmpty())
                        add.accept(control("Zu "+text(other,"place")+" ×"+index(other,"units"),"merge",item,text(other,"id"),count));
                }
                if (index(item,"units")>1) add.accept(control("Teilen","split",item,"",count));
                add.accept(control("Einlagern","store",item,"",count));
                add.accept(control("Weglegen","drop",item,"",count));
                add.accept(control("Zerstören","destroy",item,"",count));
            }
            if (slots.isEmpty()) return;
            var key=new ComboBox<String>();
            for (int i=1;i<=12;i++) key.getItems().add("F"+i);
            key.getSelectionModel().selectFirst();
            var mode=new ComboBox<String>();
            mode.getItems().addAll("Stück","Typ","Löschen");
            mode.getSelectionModel().selectFirst();
            var bind=new Button("Belegen");
            bind.setId("packBind");
            bind.setOnAction(e->{
                String code=key.getValue();
                switch (mode.getValue()) {
                    case "Stück" -> shortcuts.setProperty(code,text(item,"id"));
                    case "Typ" -> shortcuts.setProperty(code,"type/"+text(item,"type"));
                    default -> shortcuts.remove(code);
                }
                renderKeys();
                try {
                    Files.createDirectories(file.getParent());
                    try (var out=Files.newOutputStream(file)) { shortcuts.store(out,null); }
                    notice.setText(code+" · "+mode.getValue());
                } catch (java.io.IOException failure) { notice.setText("Zuordnung nur für diese Sitzung."); }
            });
            detail.getChildren().add(new FlowPane(4,4,key,mode,bind));
        }

        /** @param caption accessible button text
         * @param verb operation
         * @param item source row
         * @param target optional destination
         * @param count selected quantity
         * @return keyboard and pointer control */
        Button control(String caption,String verb,Struct item,String target,Spinner<Integer> count) {
            var result=new Button(caption);
            result.setId("pack-"+verb);
            result.setOnAction(e->act(item,verb,target,count.getValue()));
            return result;
        }
    }
}
