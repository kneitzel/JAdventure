package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Point;

import static org.jadv.protocol.Wizard.*;

/** Group tools share one serialized response stream for this visit only. */
final class GroupTools {
    /** Distinct group and chat dockables. */
    final ChatPane chat=new ChatPane(this::send);
    /** Current playfield. */
    private final Field field;
    /** Addressed character. */
    private final TextField name=new TextField();
    /** Only roster-derived text expires on loss of the current member list. */
    private boolean fromSeat;
    /** A periodic refresh must not replace messages in the chat history. */
    private boolean background;
    /** Visible status. */
    private final Label status=new Label();
    /** One row per stable seat. */
    private final VBox seats=new VBox(5);
    /** Reuse focused controls even when coordinates change. */
    private final java.util.Map<Integer,Button> seatButtons=new java.util.HashMap<>();
    /** Keep invitation controls by server ticket. */
    private final java.util.Map<String,VBox> invitations=new java.util.HashMap<>();
    /** Incoming requests. */
    private final VBox offers=new VBox(4);
    /** Active navigation. */
    private final Label tracking=new Label();
    /** Pin purpose. */
    private final ComboBox<String> meaning=new ComboBox<>();
    /** Discrete pending inputs. */
    private final ArrayDeque<Struct> queue=new ArrayDeque<>();
    /** Only one call in flight. */
    private boolean waiting;
    /** Client account adapter. */
    private Consumer<Struct> channel;
    /** Poll even when the tool is undocked to receive invitations. */
    private final Timeline polls=new Timeline(new KeyFrame(Duration.millis(500),e->poll()));
    /** Top-level notifications for hidden tools. */
    private final Consumer<String> toast;
    /** Last reported invitation. */
    private java.util.Set<String> previous=java.util.Set.of();

    /** @param workspace game docking authority
     * @param field current field
     * @param toast transient game feedback */
    GroupTools(GameWorkspace workspace,Field field,Consumer<String> toast) {
        this.field=field;
        this.toast=toast;
        name.setPromptText("Vollständiger Figurenname");
        name.setId("groupName");
        status.setWrapText(true);
        tracking.setId("following");
        meaning.getItems().addAll("Treffen","Gefahr","Hier");
        meaning.getSelectionModel().selectFirst();
        field.pin=this::pin;
        name.textProperty().addListener((o,before,after)->fromSeat=false);
        field.address=who->{ name.setText(who); fromSeat=false; };
        var membership=new FlowPane(5,5,command("Einladen","invite"),command("Anfragen","request"),
                command("Austreten","leave"),command("Folgen","follow"),command("Anhalten","stop"));
        var orders=new FlowPane(5,5,command("Übergeben","delegate"),command("Entfernen","remove"),
                command("Nur Leitung lädt ein","restrict"),command("Alle laden ein","open"),command("Auflösen","dissolve"));
        var flags=new FlowPane(5,5,meaning,new Label("Umschalt + Klick ins Feld"));
        var symbols=new FlowPane(5,5,new Label("Jungdrache"));
        for (String rank:java.util.List.of("1","2","3")) symbols.getChildren().add(button("symbol"+rank,"◆ "+rank,
                ()->send(data("action","symbol","label",rank))));
        var root=new VBox(7,status,offers,seats,name,membership,tracking,flags,symbols,
                new TitledPane("Leitung",orders),new FlowPane(4,4,command("Einladungen sperren","suppress"),
                command("Zulassen","allow")));
        root.setPadding(new javafx.geometry.Insets(8));
        var pane=new ScrollPane(root);
        pane.setFitToWidth(true);
        pane.setMinSize(0,0);
        workspace.tool("chat","Chat",chat,"bottom",false);
        workspace.tool("group","Gruppe",pane,"left",false);
        workspace.register(polls);
        polls.setCycleCount(Timeline.INDEFINITE);
    }

    /** @param id stable key
     * @param title caption
     * @param run action
     * @return focusable control */
    private Button button(String id,String title,Runnable run) {
        var control=new Button(title);
        control.setId("group-"+id);
        control.setOnAction(e->run.run());
        return control;
    }

    /** @param title caption
     * @param action verb
     * @return command addressed by full name */
    private Button command(String title,String action) {
        return button(action,title,()->send(data("action",action,"name",name.getText())));
    }

    /** @param point manually chosen location */
    private void pin(Point point) {
        send(data("action","pin","x",point.x(),"y",point.y(),"label",meaning.getValue()));
    }

    /** @param connection session adapter */
    void connect(Consumer<Struct> connection) { channel=connection; polls.play(); poll(); }

    /** Detach all outstanding controls. */
    void stop() { polls.stop(); channel=null; queue.clear(); }

    /** @return whether accepted actions are still awaiting dispatch */
    boolean queued() { return !queue.isEmpty(); }

    /** Revision of the displayed group controls, absent with a standalone server. */
    private String revision="";

    /** Submit a group action and report local acceptance.
     * @param request one discrete action
     * @return whether the request entered the local queue */
    private boolean send(Struct request) {
        if (channel==null || queue.size()>=8) { toast.accept("Gruppe beschäftigt."); return false; }
        if (!revision.isEmpty() && changesGroup(text(request,"action")))
            request=request.toBuilder().putAllFields(data("groupRevision",revision).getFieldsMap()).build();
        queue.add(request);
        poll();
        return true;
    }

    /** Coalesce reads while awaiting the server. */
    private void poll() {
        if (channel==null || waiting) return;
        waiting=true;
        background=queue.isEmpty();
        channel.accept(background?data("action","read"):queue.remove());
    }

    /** Format only the values in the latest member projection.
     * @param member public seat with optional current resource values
     * @return current display text, empty for an offline seat or an older server */
    static String details(Struct member) {
        if (!member.containsFields("vitals")) return "";
        var line=new StringBuilder(" · ").append(text(member,"combat"));
        if (!text(member,"area").isEmpty()) line.append(" · ").append(text(member,"area"));
        for (var value:rows(member,"vitals")) {
            int balance=index(value,"current");
            line.append("\n").append(text(value,"name")).append(' ')
                .append(balance>0 && balance<1000?"<1":Integer.toString(balance/1000))
                .append(" / ").append(index(value,"max")/1000);
        }
        String effects=text(member,"effects");
        if (!effects.isEmpty()) line.append("\n").append(effects);
        return line.toString();
    }

    /** Revoke group positions and pending invitations without changing the chat log. */
    void conceal() {
        revision="";
        offers.getChildren().clear();
        invitations.clear();
        seats.getChildren().clear();
        seatButtons.clear();
        if (fromSeat) name.clear();
        tracking.setText("");
        field.signal(null,"","");
    }

    /** @param result response for the still-active login */
    void answer(AccountPacket result) {
        waiting=false;
        if (result==null || result.special()==null) {
            status.setText(result==null?"Verbindung prüfen.":result.message());
            conceal();
            if (!background) {
                toast.accept(status.getText());
                chat.append(status.getText());
            }
            return;
        }
        status.setText("");
        var body=result.special();
        revision=body.containsFields("groupRevision")?text(body,"groupRevision"):"";
        chat.receive(body);
        tracking.setText(text(body,"following"));
        var pins=rows(body,"pins");
        var pin=pins.isEmpty()?null:pins.getFirst();
        field.signal(pin==null?null:new Point(number(pin,"x"),number(pin,"y")),
                pin==null?"":text(pin,"name")+" · "+text(pin,"label"),text(body,"symbol"));
        boolean addressed=false;
        var occupied=new java.util.HashSet<Integer>();
        for (var member:rows(body,"members")) {
            int number=index(member,"seat");
            occupied.add(number);
            String who=text(member,"name");
            if (who.equals(name.getText())) addressed=true;
            var location=member.containsFields("x")?String.format(" · %.1f / %.1f",number(member,"x"),number(member,"y")):"";
            var seat=seatButtons.computeIfAbsent(number,n->{
                var control=button("seat"+n,"",()->{});
                control.setWrapText(true);
                seats.getChildren().add(control);
                return control;
            });
            seat.setText(number+" · "+who+" · "+text(member,"role")+" · "+text(member,"race")
                    +"\n"+text(member,"state")+location+details(member));
            seat.setOnAction(e->{ name.setText(who); fromSeat=true; field.selectMember(who); });
        }
        if (fromSeat && !addressed) name.clear();
        seatButtons.entrySet().removeIf(e->!occupied.contains(e.getKey()) && seats.getChildren().remove(e.getValue()));
        var received=new java.util.HashSet<String>();
        for (var offer:rows(body,"offers")) {
            String key=text(offer,"key");
            String caption=text(offer,"kind")+" · "+text(offer,"name");
            if (!invitations.containsKey(key)) {
                var box=new VBox(4,new Label(caption),new HBox(4,
                    button("accept","Annehmen",()->send(data("action","accept","key",key))),
                    button("decline","Ablehnen",()->send(data("action","decline","key",key)))));
                invitations.put(key,box);
                offers.getChildren().add(box);
            }
            if (!previous.contains(key)) toast.accept(caption+" · Ansicht → Gruppe");
            received.add(key);
        }
        invitations.entrySet().removeIf(e->!received.contains(e.getKey()) && offers.getChildren().remove(e.getValue()));
        previous=received;
        if (!queue.isEmpty()) poll();
    }
}
