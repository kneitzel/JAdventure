package org.jadv.client;

import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.util.Duration;
import java.util.function.Consumer;
import org.jadv.protocol.*;
import static org.jadv.client.Controls.*;

/** Shared game surface and tools for both transports. */
final class PlayScreen implements AutoCloseable {
    /** Name of the local character. */
    private final String profile;
    /** Window scene reused when returning to login. */
    private final Scene scene;
    /** Attached while displaying a level. */
    private GameWorkspace workspace;

    /** @return mode switch of this game */
    javafx.scene.control.MenuItem wizard() { return workspace.wizard; }

    /** @param active whether a journey already owns the next transition */
    void travelling(boolean active) {
        workspace.travelling(active);
    }
    /** Request a portal at the active character location. */
    Runnable journey=()->{};
    /** Group membership and coordination. */
    GroupTools group;
    /** Personal inventory tools on the account connection. */
    PossessionTools possessions;
    /** Private learned and granted abilities. */
    SkillTools skills;
    /** Released combat reports. */
    FightTools fight;
    /** Private collection and history. */
    LootTools loot;
    /** Optional merchant dock. */
    MarketTools market;
    /** Personal workshop. */
    WorkshopTools workshop;
    /** Personal conversation. */
    StoryTools story;
    /** Personal journal. */
    JournalTools journal;
    /** Personal exchange. */
    TradeTools trade;
    /** Personal class and training. */
    ClassTools career;
    /** Current map. */
    private Field field;
    /** Exploration exists only in account games. */
    private final Explorer explorer;
    /** Character sheet mounted to the right of the meadow. */
    private Sheet inventory;
    /** Action keys. */
    private Bar bar;
    /** Response shown above the command bar. */
    private final Label feedback=text("","feedback");
    /** Automatic dismissal of the response. */
    private final PauseTransition fade=new PauseTransition(Duration.seconds(2.6));
    /** Compact personal menu, anchored inside this game only. */
    private final VBox conversation=new VBox(6);
    /** Asynchronous channel supplied by the account session. */
    Consumer<com.google.protobuf.Struct> dialogue;
    /** True between submission and the corresponding private response. */
    private boolean awaiting;
    /** Most recent frame accepted for this session. */
    private Frame current;

    /**
     * @param window existing main window
     * @param welcome public world description
     * @param race attributes or null for local test profiles
     * @param send input dispatcher
     * @param leave return to the owning session
     */
    PlayScreen(Stage window,Welcome welcome,Race race,Consumer<Command> send,Runnable leave) {
        this(window,welcome,race,send,leave,null,null);
    }

    /** @param window parent stage
     * @param welcome description
     * @param race selected race
     * @param send input dispatcher
     * @param leave sign out
     * @param hero local profile or null
     * @param checks personal pending bookings, null in the local demo */
    PlayScreen(Stage window,Welcome welcome,Race race,Consumer<Command> send,Runnable leave,java.util.UUID hero,BookingChecks checks) {
        scene=window.getScene();
        fade.setOnFinished(e->feedback.setVisible(false));
        profile=welcome.player();
        window.setTitle(profile+"  ·  "+welcome.title()+"  ·  JAdventure");
        field=new Field(welcome,send,race==null);
        inventory=new Sheet(welcome,send);
        inventory.race=race;
        var repeat=new javafx.scene.control.CheckBox("Angriff wiederholen");
        repeat.setId("repeatAttack");
        repeat.setSelected(true);
        field.attack=()->{
            long ref=field.targets.attack();
            if (ref>0) send.accept(Link.action(repeat.isSelected()?"attack":"once",Long.toString(ref)));
            else toast("Kein angreifbares Ziel oder Schutz aktiv");
        };
        bar=new Bar(command->{
            if (hero!=null && command.op().equals("attack")) field.attack.run();
            else send.accept(command);
        });
        var title=new HBox(10,icon("map"),text(welcome.title(),"zone"));
        title.getStyleClass().add("badge");
        title.setAlignment(Pos.CENTER_LEFT);
        title.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        title.setMouseTransparent(true);
        var percent=text("","zone");
        percent.setId("cameraStatus");
        percent.textProperty().bind(field.status());
        var zoom=new HBox(6,button("follow","Zentrieren",field::follow),
                button("minus","−",()->field.zoom(-.16)),percent,button("plus","+",()->field.zoom(.16)));
        if (race!=null) zoom.getChildren().add(button("journey","Reisen",()->journey.run()));
        zoom.setAlignment(Pos.CENTER);
        zoom.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        zoom.getStyleClass().add("zoom");
        var bottom=new VBox(12,feedback,bar);
        bottom.setAlignment(Pos.CENTER);
        bottom.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        bottom.setPickOnBounds(false);
        feedback.setMouseTransparent(true);
        var map=new StackPane(field,title,zoom,bottom,conversation);
        conversation.setVisible(false);
        conversation.getStyleClass().add("badge");
        conversation.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        StackPane.setAlignment(conversation,Pos.CENTER_LEFT);
        StackPane.setMargin(conversation,new Insets(18));
        field.speak=()->ask(Wizard.data("action","menu"));
        inventory.surroundings.setOnMouseClicked(event->inventory.choose(field,event.getClickCount()==2
                || event.getButton()==javafx.scene.input.MouseButton.SECONDARY));
        resetMenu();
        map.setMinSize(0,0);
        var clip=new javafx.scene.shape.Rectangle();
        clip.widthProperty().bind(map.widthProperty());
        clip.heightProperty().bind(map.heightProperty());
        map.setClip(clip);
        StackPane.setAlignment(title,Pos.TOP_LEFT);
        StackPane.setAlignment(zoom,Pos.TOP_RIGHT);
        StackPane.setAlignment(bottom,Pos.BOTTOM_CENTER);
        for (var node:new javafx.scene.Node[]{title,zoom,bottom}) StackPane.setMargin(node,new Insets(18));
        workspace=new GameWorkspace(window,map,leave,this::toast,ToolLayout.GAME,hero);
        workspace.tool("character","Charakter",inventory.character,"gear",true);
        var slots = new ScrollPane(inventory.equipment);
        slots.setFitToWidth(true);
        slots.getStyleClass().add("inventory");
        workspace.tool("equipment","Ausrüstung",slots,"gear",true);
        workspace.tool("inventory","Inventar",inventory.inventory,"bag",true);
        workspace.tool("surroundings","Umgebung",inventory.surroundings,"left",false);
        workspace.tool("events","Ereignisse",inventory.events,"bottom",false);
        feedback.setVisible(false);
        explorer=race==null?null:new Explorer(field);
        if (explorer!=null) workspace.tool("explorer","Erkunderkarte",explorer,"left",false);
        if (race!=null) {
            field.character=()->workspace.show(new de.neitzel.fx.docking.DockableId("character"));
            var safety=new javafx.scene.control.CheckBox("Freundliche NPCs schützen");
            safety.setId("targetGuard");
            var directory=ToolLayout.GAME.file(hero).getParent();
            var setting=directory.resolve("attack-friendly-"+hero+".enabled");
            field.targets.protect=!java.nio.file.Files.isRegularFile(setting);
            safety.setSelected(field.targets.protect);
            safety.setOnAction(event->{
                try {
                    java.nio.file.Files.createDirectories(directory);
                    if (safety.isSelected()) java.nio.file.Files.deleteIfExists(setting);
                    else java.nio.file.Files.createFile(setting);
                    field.targets.protect=safety.isSelected();
                } catch (java.io.IOException failure) {
                    safety.setSelected(field.targets.protect);
                    toast("Angriffsschutz konnte nicht gespeichert werden");
                }
            });
            workspace.tool("targets","Ziel und Fokus",new VBox(6,field.targetStatus,safety,repeat,
                    button("cancelAttack","Angriff beenden",()->send.accept(Link.action("cancel",null))),
                    button("sprint","Sprint",()->send.accept(Link.action("sprint",null))),
                    button("pinFocus","Fokus setzen",()->{field.targets.pin(); field.targetStatus.setText(field.targets.status());}),
                    button("useFocus","Fokus wählen",()->{field.targets.recall(); field.selectMember(field.targets.key());}),
                    button("selfTarget","Eigene Figur",()->field.selectMember(profile))),"left",false);
            group=new GroupTools(workspace,field,this::toast);
            career=new ClassTools(workspace,this::toast);
            loot=new LootTools(workspace);
            market=new MarketTools(workspace,checks);
            workshop=new WorkshopTools(workspace,checks);
            story=new StoryTools(workspace);
            journal=new JournalTools(workspace);
            trade=new TradeTools(workspace);
            fight=new FightTools(workspace,field,this::toast);
            skills=new SkillTools(workspace,field);
            bar.getChildren().add(skills.shortcut);
            possessions=new PossessionTools(workspace,this::toast);
            bottom.getChildren().addFirst(possessions.strip);
        }
        workspace.start();
        scene.setOnKeyReleased(e->{ if (possessions!=null) possessions.release(e.getCode()); });
        if (possessions!=null) {
            scene.getWindow().focusedProperty().addListener(focus);
            scene.focusOwnerProperty().addListener(control);
        }
        scene.setOnKeyPressed(e->{
            if (workspace.leave.isDisable() || e.getTarget() instanceof javafx.scene.control.TextInputControl || awaiting
                    || conversation.isVisible() && conversation.getChildren().size()>1) return;
            if (possessions!=null && possessions.shortcut(e)) { e.consume(); return; }
            double offset=e.isShiftDown()?32:3;
            switch (e.getCode()) {
                case LEFT -> field.pan(-offset,0);
                case RIGHT -> field.pan(offset,0);
                case UP -> field.pan(0,offset);
                case DOWN -> field.pan(0,-offset);
                case HOME -> field.follow();
                default -> { }
            }
            if (e.getText().matches("[1-4]")) bar.actions.get(Integer.parseInt(e.getText())-1).fire();
        });
    }

    /** Reset held shortcuts before text entry or moving between tools. */
    private final javafx.beans.value.ChangeListener<javafx.scene.Node> control=(observable,before,after)->{
        if (possessions!=null) possessions.release(null);
    };

    /** Release client key state before focus can move to another window. */
    private final javafx.beans.value.ChangeListener<Boolean> focus=(observable,before,after)->{
        if (!after && possessions!=null) possessions.release(null);
    };

    /** @return current camera request, independent of movement */
    Point camera() { return field.camera(); }

    /** @param patch optional refreshed terrain */
    void terrain(Patch patch) { field.terrain(patch); }

    /**
     * @param type observed version
     * @param bytes validated optional image
     */
    void material(org.jadv.protocol.Surface type,byte[] bytes) {
        field.material(type,bytes);
        if (explorer!=null) explorer.material(type.symbol());
    }

    /** Close offers without retaining the previous request token. */
    private void resetMenu() {
        conversation.getChildren().setAll(button("smithOpen","Dorfschmied ansprechen",field.speak));
    }

    /** @param request menu query or selected offer */
    private void ask(com.google.protobuf.Struct request) {
        if (dialogue==null || awaiting || !conversation.isVisible()) return;
        if (possessions!=null) possessions.release(null);
        awaiting=true;
        conversation.setDisable(true);
        dialogue.accept(request);
    }

    /** @param result private response for this game, null on connection loss */
    void answer(AccountPacket result) {
        awaiting=false;
        conversation.setDisable(false);
        resetMenu();
        if (result==null || result.special()==null) {
            toast(result==null ? "Gespräch erneut öffnen." : result.message());
            return;
        }
        if (!conversation.isVisible()) return;
        var body=result.special();
        var greeting=text(Wizard.text(body,"message"),"zone");
        greeting.setId("accountGreeting");
        conversation.getChildren().setAll(greeting);
        for (var entry:Wizard.rows(body,"offers")) {
            String code=Wizard.text(entry,"action");
            conversation.getChildren().add(button("smith-"+code,Wizard.text(entry,"label"),
                    ()->ask(Wizard.data("action",code,"ticket",Wizard.text(body,"ticket")))));
        }
        conversation.getChildren().add(button("smithClose","Gespräch beenden",this::resetMenu));
    }

    /** Hide previous information immediately while a personal baseline is missing. */
    void conceal() {
        field.setVisible(false);
        field.withdraw();
        inventory.conceal();
        group.conceal();
        wizard().setVisible(false);
        conversation.setVisible(false);
        current=null;
        displayed=0;
    }

    /** Last sequence actually applied on the JavaFX thread. */
    private long displayed;

    /** Advance the display from a validated game view.
     * @param play complete, contiguous personal projection */
    void confirmed(org.jadv.protocol.Play play) {
        field.confirmed(play.tick(),play.base()==0 || play.base()!=displayed);
        displayed=play.sequence();
        field.setVisible(true);
        update(play.frame());
    }

    /** Record a correlated pickup response independently of display coalescing.
     * @param intent submitted command, absent for view and receipt queries */
    void received(Command intent) {
        if (intent!=null && intent.op().equals("take")) field.submittedPickup=intent;
    }

    /** @param next server-confirmed snapshot */
    void update(Frame next) {
        if (current!=null && (next.revision()<current.revision() || displayed==0 && next.revision()==current.revision())) return;
        boolean changed=current==null || !next.replyId().equals(current.replyId())
                || !next.notice().equals(current.notice());
        current=next;
        boolean present=dialogue!=null && next.actors().stream().anyMatch(a->a.reference()>0 && Game.SMITH.equals(a.name()));
        if (!present && conversation.isVisible()) resetMenu();
        conversation.setVisible(present);
        var local=next.actors().stream().filter(a->a.name().equals(profile)).findFirst().orElseThrow();
        field.update(next);
        if (fight!=null) fight.observe(next);
        inventory.show(next,local);
        bar.select(next.gait(),local.action());
        if (changed && !next.notice().isBlank()) toast(next.notice());
    }

    /** Displays personal messages without delaying input.
     * @param value localized feedback
     */
    void toast(String value) {
        inventory.notice(value);
        feedback.setText(value);
        feedback.setVisible(true);
        fade.playFromStart();
    }

    @Override public void close() {
        scene.setOnKeyPressed(null);
        fade.stop();
        scene.setOnKeyReleased(null);
        if (possessions!=null) {
            scene.getWindow().focusedProperty().removeListener(focus);
            scene.focusOwnerProperty().removeListener(control);
            possessions.release(null);
            group.stop();
            career.stop();
            trade.stop();
            loot.stop();
            workshop.stop();
            fight.stop();
            skills.stop();
            possessions.stop();
        }
        workspace.close();
        field.stop();
    }
}
