package org.jadv.client;

import com.google.protobuf.Struct;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.jadv.protocol.AccountConnection;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import static org.jadv.protocol.Wizard.*;

/** One privileged session with its own camera, terrain and dockable tools. */
final class WizardWindow implements AutoCloseable {
    /** Server region edge. */
    private static final int SIDE=256;
    /** Privileged view owner. */
    private final Stage stage=new Stage();
    /** Tool lifecycle, independent of the player's manager. */
    private final GameWorkspace workspace;
    /** Privileged type selection. */
    final SurfaceShelf shelf;
    /** Private catalogue. */
    private final StudioTools studio;

    /** @param work background wizard operation */
    void background(Runnable work) { queue.execute(()->{ if (!closed) work.run(); }); }

    /** Separate edits and history panel. */
    private final MapTools edits;
    /** Invalidate late region replies after target or version changes. */
    private int epoch;
    /** Shared ordered connection. */
    private final AccountConnection connection;
    /** Serialises privileged calls off the FX thread. */
    private final Executor queue;
    /** Clears the login's reference. */
    private final Runnable finished;
    /** No callbacks after disposal. */
    private volatile boolean closed;
    /** Full or partial terrain indexed by region number. */
    private final Map<Integer,String> terrain=new HashMap<>();
    /** Regions waiting for the server. */
    private final Set<Integer> loading=new HashSet<>();
    /** Visible terrain and markers. */
    private final Canvas map=new Canvas(480,480);
    /** List of server rows independent of the filter. */
    private final List<Struct> entries=new ArrayList<>();
    /** Filtered index. */
    private final ListView<Struct> list=new ListView<>();
    /** Search by object label, category or technical identifier. */
    private final TextField search=new TextField();
    /** Target coordinates in metres. */
    private final TextField x=new TextField("17.5"), y=new TextField("15");
    /** Object template for creation and conversion. */
    private final ComboBox<String> type=new ComboBox<>();
    /** Feedback kept separate from background transfers. */
    private final Label status=new Label();
    /** Amount loaded. */
    private final Label progress=new Label();
    /** Selected entity details. */
    private final Label details=new Label();
    /** Local overview refresh. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.seconds(1),e->inspect()));
    /** Prevent overlapping paged reads. */
    private boolean inspecting;
    /** Width and height in cells. */
    private int width,height;
    /** Camera position in metres. */
    private double cx=17.5,cy=15;
    /** Pixels per metre. */
    private int scale=8;
    /** Index of next region in a full transfer, negative when idle. */
    private int next=-1;

    /**
     * @param owner active game
     * @param connection current game socket
     * @param queue background worker
     * @param finished release hook
     */
    WizardWindow(Stage owner,AccountConnection connection,Executor queue,Runnable finished) {
        this.connection=connection;
        this.queue=queue;
        this.finished=finished;
        stage.initOwner(owner);
        stage.setTitle("JAdventure · Magier");
        stage.setScene(new Scene(new StackPane(),1140,730));
        stage.getScene().getStylesheets().addAll(owner.getScene().getStylesheets());
        status.setId("wizardStatus");
        progress.setId("wizardProgress");
        map.setId("wizardMap");
        var centre=new VBox(8,map,progress,status);
        centre.setAlignment(javafx.geometry.Pos.CENTER);
        workspace=new GameWorkspace(stage,centre,this::close,status::setText,ToolLayout.WIZARD);
        workspace.tool("index","Übersicht",overview(),"left",true);
        workspace.tool("actions","Eingriffe",actions(),"gear",true);
        shelf=new SurfaceShelf(this,connection);
        edits=new MapTools(this);
        studio=new StudioTools(this::send);
        workspace.tool("studio","Spielinhalte",studio,"bag",false);
        workspace.tool("edits","Welteditor",edits,"bag",false);
        workspace.tool("types","Geländetypen",shelf,"gear",false);
        workspace.start();
        stage.setOnHidden(event->close());
        stage.show();
        map.setOnMouseClicked(e->{
            double a=Math.floor(cx+(e.getX()-240)/scale)+.5;
            double b=Math.floor(cy-(e.getY()-240)/scale)+.5;
            if (!(a>=0 && a<width && b>=0 && b<height)) return;
            x.setText(Double.toString(a));
            y.setText(Double.toString(b));
            jump();
        });
        timer.setCycleCount(Animation.INDEFINITE);
        send(data("action","enable"),reply->{
            width=index(reply,"width");
            height=index(reply,"height");
            stage.setTitle("JAdventure · Magier · "+text(reply,"level")+" · "+width+" × "+height);
            studio.send(data("action","studio","mode","read"));
            edits.reload();
            inspect();
            timer.play();
        });
    }

    /**
     * @param caption readable operation
     * @param id stable control key
     * @param action user action
     * @return configured button
     */
    private Button button(String caption,String id,Runnable action) {
        var b=new Button(caption);
        b.setId(id);
        b.setOnAction(e->{
            try { action.run(); }
            catch (IllegalArgumentException ex) { status.setText("Bitte gültige Koordinaten eingeben."); }
        });
        return b;
    }

    /** @return search, navigation and loading controls */
    private VBox overview() {
        search.setPromptText("Name, Art oder ID");
        search.setId("wizardSearch");
        search.textProperty().addListener((o,a,b)->filter());
        list.setId("wizardList");
        list.setCellFactory(view->new ListCell<>() {
            @Override protected void updateItem(Struct entry,boolean empty) {
                super.updateItem(entry,empty);
                setText(empty?null:text(entry,"kind")+" · "+text(entry,"label"));
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            if (b==null) details.setText("");
            else {
                double seconds=number(b,"seconds");
                details.setText(text(b,"key")+"\n"+number(b,"x")+" / "+number(b,"y")+
                        (seconds<0?"":" · noch "+(int)seconds+" s"));
            }
        });
        details.setWrapText(true);
        details.setMinHeight(65);
        VBox.setVgrow(list,Priority.ALWAYS);
        var box=new VBox(8,search,list,details,button("Zum Objekt","seek",()->{
            var row=list.getSelectionModel().getSelectedItem();
            if (row==null) { status.setText("Objekt auswählen."); return; }
            x.setText(Double.toString(number(row,"x")));
            y.setText(Double.toString(number(row,"y")));
            jump();
        }),button("Alles laden","loadAll",()->{ if (next<0 && width>0) { next=0; advance(); } }));
        box.setPadding(new Insets(10));
        box.setPrefWidth(260);
        return box;
    }

    /** @return target and server-validated commands */
    private VBox actions() {
        x.setId("wizardX");
        y.setId("wizardY");
        type.getItems().setAll("sword","legs","greatsword","shield","chest");
        type.getSelectionModel().selectFirst();
        type.setId("wizardType");
        var box=new VBox(7,new Label("Ziel in Metern · X / Y"),new HBox(6,x,y),
                new HBox(6,button("Springen","jump",this::jump),
                        button("−","farther",()->{ scale=Math.max(2,scale/2); draw(); }),
                        button("+","closer",()->{ scale=Math.min(32,scale*2); draw(); })),
                new Separator(),type);
        box.setPadding(new Insets(10));
        box.setPrefWidth(240);
        add(box,"Spieler teleportieren","teleport","player");
        add(box,"NPC versetzen","relocate","npc");
        add(box,"Stück erzeugen","createItem","");
        add(box,"Stück ändern","changeItem","item");
        add(box,"Stück versetzen","moveItem","item");
        add(box,"Stück entfernen","removeItem","item");
        add(box,"Nachschub auslösen","refill","vacant");
        return box;
    }

    /**
     * @param box command container
     * @param caption readable operation
     * @param action protocol command
     * @param kind required selection or empty for creation
     */
    private void add(VBox box,String caption,String action,String kind) {
        var control=button(caption,action,()->{
            var row=list.getSelectionModel().getSelectedItem();
            String key=kind.isEmpty()?"":text(row,"key");
            String arrival=action.equals("teleport")?text(row,"arrival"):"";
            send(data("action",action,"key",key,"arrival",arrival,"type",type.getValue(),"x",coordinate(x),"y",coordinate(y)),reply->{
                status.setText("Gespeichert · "+text(reply,"key"));
                inspect();
            });
        });
        if (!kind.isEmpty()) control.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->{
            var row=list.getSelectionModel().getSelectedItem();
            return row==null || !kind.equals(text(row,"kind"));
        },list.getSelectionModel().selectedItemProperty()));
        box.getChildren().add(control);
    }

    /**
     * @param input coordinate control
     * @return finite value with German or decimal point notation
     */
    private double coordinate(TextField input) {
        double n=Double.parseDouble(input.getText().replace(',','.'));
        if (!Double.isFinite(n)) throw new IllegalArgumentException();
        return n;
    }

    /** Move the camera alone. */
    private void jump() {
        double a=coordinate(x),b=coordinate(y);
        if (a<0 || b<0 || a>=width || b>=height) throw new IllegalArgumentException();
        cx=a;
        cy=b;
        draw();
    }

    /** Refresh each page in order. */
    private void inspect() {
        if (inspecting) return;
        inspecting=true;
        page(new ArrayList<>());
    }

    /** @param result accumulated private records */
    private void page(List<Struct> result) {
        send(data("action","inspect","offset",result.size()),reply->{
            shelf.observe(index(reply,"types"));
            edits.observed(index(reply,"version"));
            var entriesOnPage=rows(reply,"rows");
            if (entriesOnPage.isEmpty() && result.size()<index(reply,"total")) {
                inspecting=false;
                message("Unvollständige Übersicht. Aktualisierung folgt.");
                return;
            }
            result.addAll(entriesOnPage);
            if (result.size()<index(reply,"total")) page(result);
            else {
                inspecting=false;
                entries.clear();
                entries.addAll(result);
                filter();
                draw();
            }
        });
    }

    /** Keep selection by stable identifier during refresh. */
    private void filter() {
        var old=list.getSelectionModel().getSelectedItem();
        String filter=search.getText().toLowerCase(Locale.ROOT);
        list.getItems().setAll(entries.stream().filter(row->(text(row,"kind")+" "+text(row,"label")+" "+
                text(row,"key")).toLowerCase(Locale.ROOT).contains(filter)).toList());
        if (old!=null) list.getItems().stream().filter(row->text(row,"key").equals(text(old,"key"))
                && text(row,"kind").equals(text(old,"kind"))).findFirst().ifPresent(list.getSelectionModel()::select);
    }

    /** @return number of rectangles per row */
    private int columns() { return (width+SIDE-1)/SIDE; }

    /** @return total number of rectangles */
    private int count() { return columns()*((height+SIDE-1)/SIDE); }

    /** Enqueue only one background rectangle at a time. */
    private void advance() {
        if (next<0) return;
        while (next<count() && terrain.containsKey(next)) next++;
        if (next==count()) { next=-1; return; }
        load(next);
    }

    /** @param id region in row-major order */
    private void load(int id) {
        if (!loading.add(id)) return;
        int expected=epoch;
        send(data("action","region","target",edits.layer().name(),"x",id%columns()*SIDE,"y",id/columns()*SIDE),reply->{
            if (expected!=epoch) return;
            loading.remove(id);
            var cells=reply.getFieldsOrDefault("cells",com.google.protobuf.Value.getDefaultInstance()).getStringValue();
            int columnsHere=Math.min(SIDE,width-id%columns()*SIDE);
            int rowsHere=Math.min(SIDE,height-id/columns()*SIDE);
            if (cells.length()!=columnsHere*rowsHere) {
                if (id==next) next=-1;
                message("Kartenbereich unvollständig. Bitte erneut laden.");
                return;
            }
            terrain.put(id,cells);
            if (id==next) advance();
            draw();
        });
    }

    /** @param message editor result */
    void message(String message) { status.setText(message); }

    /** @return target column */
    int column() { return (int)Math.floor(coordinate(x)); }

    /** @return target row */
    int row() { return (int)Math.floor(coordinate(y)); }

    /** @param scope new scope or refreshed version */
    void scope(de.jadventure.world.GroundDraft.Scope scope) {
        epoch++;
        terrain.clear();
        loading.clear();
        next=-1;
        width=scope.width();
        height=scope.height();
        if (cx>=width || cy>=height) {
            cx=cy=.5;
            x.setText("0.5");
            y.setText("0.5");
        }
        draw();
    }

    /**
     * @param cell terrain symbol
     * @return preview colour
     */
    Color colour(char cell) {
        var custom=shelf.colour(cell);
        if (custom!=null) return custom;
        return switch (cell) {
            case '~' -> Color.STEELBLUE;
            case '#' -> Color.SLATEGRAY;
            case 'f' -> Color.DARKGREEN;
            case 'g' -> Color.DARKOLIVEGREEN;
            case '=', 'w' -> Color.TAN;
            default -> Color.SIENNA;
        };
    }

    /** Draw a local sample only, regardless of how much has been downloaded. */
    void draw() {
        var g=map.getGraphicsContext2D();
        g.setFill(Color.BLACK);
        g.fillRect(0,0,480,480);
        int half=240/scale;
        for (int j=Math.max(0,(int)cy-half);j<Math.min(height,cy+half+1);j++) {
            for (int i=Math.max(0,(int)cx-half);i<Math.min(width,cx+half+1);i++) {
                int id=j/SIDE*columns()+i/SIDE;
                var cells=terrain.get(id);
                if (cells==null) { load(id); continue; }
                char cell=cells.charAt(j%SIDE*Math.min(SIDE,width-i/SIDE*SIDE)+i%SIDE);
                g.setFill(colour(cell));
                double u=240+(i-cx)*scale,v=240+(cy-j-1)*scale;
                g.fillRect(u,v,scale,scale);
                var image=shelf.image(cell);
                if (image!=null) g.drawImage(image,u,v,scale,scale);
                if (scale>=16 && !org.jadv.protocol.Surface.dynamic(cell)) {
                    g.setFill(Color.WHITE);
                    g.fillText(String.valueOf(cell),u+2,v+13);
                }
            }
        }
        edits.overlay(g,cx,cy,scale);
        if (edits.layer()==de.jadventure.world.GroundDraft.Target.INSTANCE) for (var row:entries) {
            g.setFill(switch (text(row,"kind")) {
                case "player" -> Color.AQUA;
                case "npc" -> Color.ORANGERED;
                case "vacant" -> Color.GRAY;
                default -> Color.GOLD;
            });
            g.fillOval(237+(number(row,"x")-cx)*scale,237+(cy-number(row,"y"))*scale,6,6);
        }
        g.setStroke(Color.WHITE);
        g.strokeOval(234,234,12,12);
        progress.setText(terrain.size()+" / "+count()+" Bereiche · "+cx+" / "+cy);
    }

    /**
     * @param request wizard command
     * @param accept FX callback for a successful response
     */
    void send(Struct request,Consumer<Struct> accept) {
        int expected=epoch;
        var losses=connection.editorLosses();
        queue.execute(()->{
            if (closed) return;
            try {
                var response=connection.wizard(request);
                Platform.runLater(()->{
                    if (closed) return;
                    if (losses!=connection.editorLosses()) { close(); return; }
                    if (expected!=epoch && text(request,"action").equals("region")) return;
                    if (response.special()!=null) accept.accept(response.special());
                    else {
                        status.setText(response.message());
                        if (text(request,"action").startsWith("edit")) edits.ready();
                        switch (text(request,"action")) {
                            case "inspect" -> {
                                inspecting=false;
                                if (response.message().startsWith("Magier")) close();
                            }
                            case "region" -> {
                                int id=index(request,"y")/SIDE*columns()+index(request,"x")/SIDE;
                                loading.remove(id);
                                if (next==id) next=-1;
                            }
                            case "palette" -> shelf.rejected();
                            case "studio" -> {
                                if (text(request,"mode").equals("compare")) studio.endUpload();
                            }
                            case "enable" -> close();
                        }
                    }
                });
            } catch (IOException | RuntimeException failure) {
                Platform.runLater(this::close);
            }
        });
    }

    @Override public void close() {
        if (closed) return;
        closed=true;
        timer.stop();
        edits.clear();
        shelf.clear();
        studio.discard();
        entries.clear();
        list.getItems().clear();
        terrain.clear();
        loading.clear();
        map.getGraphicsContext2D().clearRect(0,0,480,480);
        for (var field:List.of(x,y,search)) field.clear();
        for (var label:List.of(details,status,progress)) label.setText("");
        workspace.close();
        stage.hide();
        finished.run();
    }
}
