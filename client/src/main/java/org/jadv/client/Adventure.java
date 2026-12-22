package org.jadv.client;

import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.Screen;
import javafx.util.Duration;
import org.jadv.protocol.*;
import java.util.Set;

import static org.jadv.client.Controls.*;

/** The two-player meadow, from profile selection to the live character sheet. */
public final class Adventure extends Application {
    /** Connection options retained on return to the entrance. */
    private final TextField address=new TextField("ws://127.0.0.1:8787");
    /** Login status. */
    private final Label status=text("","muted");
    /** Active character name. */
    private String profile="Robin";
    /** Native window retaining its profile in the macOS window list. */
    private Stage window;
    /** Current window contents. */
    private Scene scene;
    /** Network owner for this login. */
    private Link link;
    /** Current map. */
    private Field field;
    /** Character sheet mounted to the right of the meadow. */
    private Sheet inventory;
    /** Action keys. */
    private Bar bar;
    /** Response shown above the command bar. */
    private final Label feedback=text("","feedback");
    /** Automatic dismissal of the response. */
    private final PauseTransition fade=new PauseTransition(Duration.seconds(2.6));
    /** Most recent frame accepted for this session. */
    private Frame current;
    /** Join control. */
    private final Button join=button("join","Welt betreten",this::connect);

    /** Creates the client on the JavaFX thread. */
    public Adventure() {}

    /** {@inheritDoc} */
    @Override public void start(Stage stage) {
        scene=new Scene(new StackPane(),1250,780);
        scene.getStylesheets().add(Adventure.class.getResource("/game.css").toExternalForm());
        window=stage;
        stage.setMinWidth(980);
        stage.setMinHeight(690);
        stage.setScene(scene);
        fade.setOnFinished(e->feedback.setVisible(false));
        var args=getParameters().getNamed();
        address.setText(args.getOrDefault("server",address.getText()));
        profile="Mira".equals(args.get("player"))?"Mira":"Robin";
        address.setOnAction(e->{if (!join.isDisabled()) connect();});
        entry("");
        stage.show();
        if (args.containsKey("pair")) {
            var area=Screen.getPrimary().getVisualBounds();
            double width=Math.clamp(area.getWidth()/2,stage.getMinWidth(),stage.getWidth());
            stage.setWidth(width);
            stage.setX(area.getMinX()+("Robin".equals(profile)?0:Math.max(0,area.getWidth()-width)));
        }
        if (args.containsKey("player") && !join.isDisabled()) connect();
    }

    /** Shows the two profile choices, retaining the server address.
     * @param message last connection error, if any
     */
    private void entry(String message) {
        stop();
        scene.setOnKeyPressed(null);
        window.setTitle("JAdventure  ·  Anmeldung");
        current=null;
        join.setDisable(!Platform.isSupported(ConditionalFeature.SCENE3D));
        status.setText(join.isDisabled()?"Diese Grafikumgebung unterstützt kein JavaFX 3D.":message);
        address.setDisable(false);
        address.setId("server");
        var choices=new HBox(12);
        choices.setAlignment(Pos.CENTER);
        for (String name:new String[]{"Robin","Mira"}) {
            var choice=button("profile-"+name,name,()->{
                profile=name;
                for (var n:choices.getChildren()) n.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("active"),
                        n.getId().equals("profile-"+profile));
            });
            choice.setGraphic(portrait(name,Set.of(),132));
            choice.setContentDisplay(ContentDisplay.TOP);
            choice.getStyleClass().add("profile");
            choice.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("active"),profile.equals(name));
            choices.getChildren().add(choice);
        }
        join.getStyleClass().add("primary");
        join.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        var form=new VBox(12,text("JAdventure","title"),text("A N M E L D U N G","gold"),
                choices,text("Serveradresse","muted"),address,join,status);
        form.setAlignment(Pos.CENTER);
        form.setMaxSize(420,Region.USE_PREF_SIZE);
        form.getStyleClass().add("entrance");
        VBox.setMargin(choices,new Insets(12,0,8,0));
        scene.setRoot(new StackPane(form));
    }

    /** Starts a new login and prevents concurrent sessions in this window. */
    private void connect() {
        join.setDisable(true);
        address.setDisable(true);
        scene.lookup("#profile-Robin").getParent().setDisable(true);
        status.setText("Verbinde mit der Spielwelt …");
        link=new Link(this::accept,this::entry);
        link.connect(address.getText(),profile);
    }

    /** Processes ordered messages on the JavaFX thread.
     * @param response welcome packet or replacement snapshot
     */
    private void accept(Message response) {
        if (response.welcome()!=null) {
            var hello=response.welcome();
            if (hello.version()!=Game.VERSION || !Game.CONTENT.equals(hello.content())
                    || !Game.ITEM_TYPES.equals(hello.itemTypes()) || hello.map()==null || hello.instanceId()==null
                    || hello.title()==null || hello.title().isBlank() || hello.title().length()>48
                    || hello.levelId()==null || !hello.levelId().matches("[a-z0-9-]{1,48}")
                    || hello.mapId()==null || !hello.mapId().matches("[a-z0-9-]{1,48}")
                    || !profile.equals(hello.player())) {
                entry("Die Spielversionen passen nicht zusammen.");
                return;
            }
            showWorld(hello);
            return;
        }
        Frame next=response.frame();
        if (current!=null && next.revision()<=current.revision()) return;
        boolean changed=current==null || !next.replyId().equals(current.replyId())
                || !next.notice().equals(current.notice());
        current=next;
        var local=next.actors().stream().filter(a->a.name().equals(profile)).findFirst().orElseThrow();
        field.update(next);
        inventory.show(next,local);
        bar.select(next.gait(),local.action());
        if (changed && !next.notice().isBlank()) toast(next.notice());
    }

    /** Displays personal messages without delaying input.
     * @param value localized feedback
     */
    private void toast(String value) {
        feedback.setText(value);
        feedback.setVisible(true);
        fade.playFromStart();
    }

    /** Lays out the world once admission has succeeded.
     * @param welcome server-provided map
     */
    private void showWorld(Welcome welcome) {
        profile=welcome.player();
        window.setTitle(profile+"  ·  "+welcome.title()+"  ·  JAdventure");
        field=new Field(welcome,link::send);
        inventory=new Sheet(welcome,link::send,()->entry(""));
        bar=new Bar(link::send);
        var title=new HBox(10,icon("map"),text(welcome.title(),"zone"));
        title.getStyleClass().add("badge");
        title.setAlignment(Pos.CENTER_LEFT);
        title.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        title.setMouseTransparent(true);
        var zoom=new HBox(3,button("minus","−",()->field.zoom(-.16)),button("plus","+",()->field.zoom(.16)));
        zoom.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        zoom.getStyleClass().add("zoom");
        var bottom=new VBox(12,feedback,bar);
        bottom.setAlignment(Pos.CENTER);
        bottom.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        bottom.setPickOnBounds(false);
        feedback.setMouseTransparent(true);
        var map=new StackPane(field,title,zoom,bottom);
        map.setMinSize(0,0);
        var clip=new javafx.scene.shape.Rectangle();
        clip.widthProperty().bind(map.widthProperty());
        clip.heightProperty().bind(map.heightProperty());
        map.setClip(clip);
        StackPane.setAlignment(title,Pos.TOP_LEFT);
        StackPane.setAlignment(zoom,Pos.TOP_RIGHT);
        StackPane.setAlignment(bottom,Pos.BOTTOM_CENTER);
        for (var node:new javafx.scene.Node[]{title,zoom,bottom}) StackPane.setMargin(node,new Insets(18));
        var pane=new BorderPane(map);
        pane.setRight(inventory);
        scene.setRoot(pane);
        scene.setOnKeyPressed(e->{
            if (e.getText().matches("[1-4]")) bar.actions.get(Integer.parseInt(e.getText())-1).fire();
        });
        feedback.setVisible(false);
    }

    /** {@inheritDoc} */
    @Override public void stop() {
        fade.stop();
        if (link!=null) link.close();
        if (field!=null) field.stop();
        link=null;
        field=null;
    }
}
