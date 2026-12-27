package org.jadv.client;

import javafx.animation.PauseTransition;
import javafx.util.Duration;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Roster;
import org.jadv.protocol.Race;
import org.jadv.protocol.Game;
import org.jadv.protocol.Welcome;
import org.jadv.protocol.Command;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.jadv.client.Controls.text;

/** Desktop account flow. All controls and state transitions run on the JavaFX thread. */
public final class Login extends Application {
    /** Server history contains validated base addresses only. */
    private final Path history = Path.of(System.getProperty("user.home"),".jadventure","servers.txt");
    /** Editable endpoint picker. */
    private final ComboBox<String> servers = new ComboBox<>();
    /** Private account identifier, never persisted. */
    private final TextField name = new TextField();
    /** Current or initial password. */
    private final PasswordField password = new PasswordField();
    /** Password replacement. */
    private final PasswordField replacement = new PasswordField();
    /** Status or actionable failure. */
    private final Label status = text("","muted");
    /** Current form. */
    private final VBox form = new VBox(10);
    /** Active transport, read by the shutdown path during a request. */
    private volatile AccountConnection connection;
    /** Stops any pending callbacks after closing the application. */
    private volatile boolean closed;
    /** Active server address, independent of form edits. */
    private URI address;
    /** Active game credential, retained in memory only. */
    private String token = "";

    /** One outstanding status check or recovery attempt at a time. */
    private final PauseTransition pulse = new PauseTransition(Duration.seconds(2));
    /** Shared budget for the countdown and transport checks. */
    private static final int RECOVERY_SECONDS=30;
    /** Upper bound on recovery, independent of a blocked network request. */
    private final PauseTransition deadline = new PauseTransition(Duration.seconds(RECOVERY_SECONDS));
    /** Monotonic end of the current recovery, even when FX is busy. */
    private long resumeUntil;
    /** The only supported operator price in this release, in copper. */
    private static final long FARE=1;
    /** Pending connection, cancelled before showing sign-in again. */
    private Recovery recovery;
    /** Invalidates old callbacks when the account changes. */
    private long generation;

    /** One candidate, including the time spent opening its transport. */
    static final class Recovery {
        /** Cancellation also applies when the socket has not yet opened. */
        private boolean cancelled;
        /** Closing the socket interrupts hello or resume without blocking FX. */
        private Runnable abort;

        /** Create a pending attempt. */
        Recovery() {}

        /** Close a late connection if cancellation won the race.
         * @param close candidate transport cleanup */
        synchronized void opened(Runnable close) {
            if (cancelled) close.run();
            else abort=close;
        }

        /** Cancel before another login can reuse the screen. */
        synchronized void cancel() {
            cancelled=true;
            if (abort!=null) abort.run();
            abort=null;
        }

        /** Determine whether this attempt may still send the resume credential.
         * @param until end of the recovery window in monotonic nanoseconds
         * @throws IOException if sending any more data would exceed the active attempt */
        synchronized void check(long until) throws IOException {
            if (cancelled || System.nanoTime()-until>=0) throw new IOException("Wiederanschluss beendet.");
        }
    }

    /** The isolated reference run selects polling before opening any socket. */
    private boolean streaming=true;

    /** Reused main stage. */
    private Stage window;
    /** Login and selection container. */
    private StackPane entrance;
    /** Present only after server admission. */
    private PlayScreen game;
    /** Separate privileged display, never reused on a new login. */
    private WizardWindow wizard;
    /** Serialises transitions even across rapid window changes. */
    private final java.util.concurrent.Executor wizardQueue=java.util.concurrent.Executors
            .newSingleThreadExecutor(Thread.ofVirtual().factory());
    /** Bounded input for the current transport only. */
    private final java.util.ArrayDeque<Command> pending = new java.util.ArrayDeque<>();
    /** Unconfirmed action retained across transport recovery only. */
    private String outstandingItem;
    /** Monotonic deadline for reading a blocked item receipt. */
    private long receiptDue;
    /** Only the original session and hero may recover the pending receipts on a new screen. */
    private final java.util.Map<java.util.UUID,BookingChecks> checks=new java.util.HashMap<>();
    /** Outstanding local gate intent. */
    private Roster trip;
    /** Already accepted tool operations on the current screen, tracked by the FX thread. */
    private int toolRequests;
    /** Query this receipt once after automatic resume. */
    private String receiptQuery;

    /** Dispatcher for the current visit only. */
    private Visit visit;

    /** Created by the JavaFX launcher. */
    public Login() {}

    @Override public void start(Stage stage) {
        streaming=!getParameters().getRaw().contains("--pull");
        try {
            if (Files.exists(history)) servers.getItems().addAll(recent(Files.readAllLines(history)));
        } catch (IOException ignored) { /* Optional local history. */ }
        String last = servers.getItems().isEmpty() ? "ws://127.0.0.1:8787" : servers.getItems().getFirst();
        servers.setEditable(true);
        servers.setValue(getParameters().getNamed().getOrDefault("server",last));
        servers.setMaxWidth(Double.MAX_VALUE);
        servers.setId("accountServer");
        name.setId("accountName");
        password.setId("accountPassword");
        replacement.setId("accountReplacement");
        status.setId("accountStatus");
        status.setWrapText(true);
        form.getStyleClass().add("entrance");
        form.setMaxSize(440,Region.USE_PREF_SIZE);
        form.setAlignment(Pos.CENTER_LEFT);
        window = stage;
        entrance = new StackPane(form);
        var scene = new Scene(entrance,900,720);
        scene.getStylesheets().add(Login.class.getResource("/game.css").toExternalForm());
        stage.setTitle("JAdventure · Konto");
        stage.setMinWidth(480);
        stage.setMinHeight(650);
        stage.setScene(scene);
        entry("");
        stage.show();
    }

    /** Replace the form heading, clear both passwords and set the status.
     * @param title form purpose
     * @param message initial status
     */
    private void heading(String title,String message) {
        form.getChildren().setAll(text("JAdventure","title"),text(title,"gold"));
        password.clear();
        replacement.clear();
        status.setText(message);
    }

    /** Bind a form button to one server operation and optionally make it the default.
     * @param id stable control key
     * @param label visible action
     * @param op protocol operation
     * @param primary whether Enter should invoke the button
     */
    private void action(String id,String label,String op,boolean primary) {
        Button button = new Button(label);
        button.setId(id);
        button.setMaxWidth(Double.MAX_VALUE);
        if (primary) button.getStyleClass().add("primary");
        button.setDefaultButton(primary);
        button.setOnAction(event -> submit(op));
        form.getChildren().add(button);
    }

    /** Disconnect the previous session and show the sign-in form.
     * @param message reason for returning to sign-in */
    private void entry(String message) {
        outstandingItem = receiptQuery = null;
        disconnect();
        form.setDisable(false);
        heading("Anmelden oder registrieren",message);
        form.getChildren().addAll(text("Serveradresse","muted"),servers,text("Benutzername","muted"),name,
                text("Passwort · mindestens 12 Zeichen bei Registrierung","muted"),password);
        action("accountLogin","Anmelden","login",true);
        action("accountRegister","Neues Konto erstellen","register",false);
        form.getChildren().add(status);
    }

    /** Offers explicit takeover before replacing an existing session. */
    private void offer() {
        heading("Bereits angemeldet","Eine Übernahme beendet die Steuerung im anderen Fenster.");
        form.getChildren().add(status);
        action("accountTake","Sitzung übernehmen","take",false);
        action("accountCancel","Abbrechen","logout",false);
    }

    /** Enter an already selected character or show account actions subject to mandatory password change.
     * @param reply current server account
     * @param changed whether a password change just succeeded
     */
    private void account(AccountPacket reply,boolean changed) {
        if (!reply.token().isEmpty()) token = reply.token();
        if (reply.roster().selected()!=null) { enter(reply.roster()); return; }
        heading(reply.login(),changed ? "Passwort geändert." : "");
        var state = text(reply.change() ? "Bitte zuerst das Einmalpasswort ändern." :
                "Angemeldet","online");
        state.setId("accountState");
        state.setWrapText(true);
        form.getChildren().add(state);
        if (!reply.change()) command("Figures","Spielfiguren",() -> characters("roster",Roster.EMPTY));
        form.getChildren().addAll(text("Aktuelles Passwort","muted"),password,
                text("Neues Passwort · 12 bis 256 Zeichen","muted"),replacement);
        action("accountChange","Passwort ändern","password",true);
        action("accountLogout","Abmelden","logout",false);
        form.getChildren().add(status);
        watch();
    }

    /** Add a button that invokes a local action on this form.
     * @param key control name
     * @param label visible caption
     * @param work action on the current form
     */
    private void command(String key,String label,Runnable work) {
        var button = new Button(label);
        button.setId("account"+key);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setOnAction(event -> work.run());
        form.getChildren().add(button);
    }

    /** Disable the form for one request and discard late roster responses after a screen change.
     * @param op character operation, never automatically repeated
     * @param request public fields
     */
    private void characters(String op,Roster request) {
        if (form.isDisabled()) return;
        pulse.stop();
        long expected = ++generation;
        form.setDisable(true);
        var active = connection;
        Thread.startVirtualThread(() -> {
            try {
                var response = active.send(op,request);
                Platform.runLater(() -> {
                    if (generation != expected) return;
                    form.setDisable(false);
                    switch (response.operation()) {
                        case "roster" -> {
                            if ("enter".equals(op)) { enter(response.roster()); return; }
                            if ("create".equals(op)) {
                                var created=response.roster().heroes().stream().filter(h->h.name().equals(
                                        java.text.Normalizer.normalize(request.name().strip(),java.text.Normalizer.Form.NFC))).findFirst();
                                if (created.isPresent()) {
                                    characters("enter",Roster.command("","",created.get().id()));
                                    return;
                                }
                            }
                            if ("prepareDelete".equals(op)) confirmation(response.roster());
                            else figures(response.roster());
                        }
                        case "error" -> status.setText(response.message());
                        default -> { entry("Sitzung beendet. Bitte erneut anmelden."); return; }
                    }
                    watch();
                });
            } catch (IOException | RuntimeException failure) {
                Platform.runLater(() -> {
                    if (generation == expected) recover("Figurenliste erneut prüfen. ");
                });
            }
        });
    }

    /** Rebuild the character list from a confirmed roster.
     * @param roster last confirmed character list */
    private void figures(Roster roster) {
        outstandingItem = receiptQuery = null;
        var heroes = roster.heroes();
        heading("Spielfiguren · "+heroes.size()+" / "+roster.limit(),heroes.isEmpty() ? "Noch keine Spielfigur." : "");
        if (!heroes.isEmpty()) {
            var choices = new ComboBox<String>();
            choices.setId("accountHeroes");
            choices.setMaxWidth(Double.MAX_VALUE);
            for (var hero : heroes) {
                String race = roster.races().stream().filter(r -> r.id().equals(hero.race()))
                        .map(Race::label).findFirst().orElse(hero.race());
                choices.getItems().add(hero.name()+" · "+race);
                if (hero.id().equals(roster.selected())) {
                    choices.getSelectionModel().selectLast();
                    status.setText("Ausgewählt · "+hero.name());
                }
            }
            if (choices.getValue()==null) choices.getSelectionModel().selectFirst();
            form.getChildren().add(choices);
            command("Select","Welt betreten",() -> {
                var hero=heroes.get(choices.getSelectionModel().getSelectedIndex());
                var enter=Roster.command("","",hero.id());
                if (hero.vocation().isBlank()) {
                    heading("Klasse für "+hero.name(),"Dein Besitz bleibt erhalten. Startgaben findest du unter Beute.");
                    var job=classes();
                    command("Adopt","Dauerhaft wählen und eintreten",()->characters("enter",enter.choose(job.getValue().key())));
                    command("Discard","Abbrechen",()->figures(roster));
                    form.getChildren().add(status);
                } else characters("enter",enter);
            });
            command("Delete","Figur löschen …",() -> characters("prepareDelete",Roster.command("","",
                    heroes.get(choices.getSelectionModel().getSelectedIndex()).id())));
        }
        if (heroes.size()<roster.limit()) command("New","Neue Figur",() -> creation(roster));
        else status.setText("Alle Plätze belegt.");
        action("accountBack","Zum Konto","state",false);
        form.getChildren().add(status);
    }

    /** Request explicit confirmation for deletion of the selected character.
     * @param roster validated identity for the pending deletion */
    private void confirmation(Roster roster) {
        var hero=roster.heroes().stream().filter(h -> h.id().equals(roster.selected())).findFirst().orElseThrow();
        heading("Figur löschen","Die Figur verliert alle Gegenstände und ihre Ausrüstung. Das lässt sich nicht rückgängig machen.");
        var title=text(hero.name(),"name");
        title.setWrapText(true);
        title.setId("accountDeleteName");
        form.getChildren().addAll(title,status);
        command("Keep","Abbrechen",() -> characters("roster",Roster.EMPTY));
        command("Confirm","Endgültig löschen",() -> characters("delete",Roster.command(hero.name(),"",hero.id())));
    }

    /** Build the permanent class selector.
     * @return permanent class selector with a live resource preview */
    private ComboBox<org.jadv.protocol.Vocation> classes() {
        var job=new ComboBox<org.jadv.protocol.Vocation>();
        job.setId("accountClass");
        job.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(org.jadv.protocol.Vocation v) { return v==null?"":v.name(); }
            @Override public org.jadv.protocol.Vocation fromString(String value) { throw new UnsupportedOperationException(); }
        });
        job.getItems().addAll(org.jadv.protocol.Vocation.HUMAN);
        var summary=new javafx.scene.control.Label();
        summary.setId("accountStart");
        summary.setWrapText(true);
        job.valueProperty().addListener((o,old,v)->summary.setText(v.summary()+" · "+String.join(" / ",v.paths())));
        job.getSelectionModel().selectFirst();
        form.getChildren().addAll(job,summary);
        return job;
    }

    /** Show a race and class preview before submitting the new name.
     * @param roster current catalogue, restored on cancellation */
    private void creation(Roster roster) {
        var races = roster.races().stream().filter(Race::playable).filter(r -> "human".equals(r.model())).toList();
        heading("Neue Figur",races.isEmpty() ? "Keine spielbare Rasse verfügbar." : "");
        if (!races.isEmpty()) {
            var race = new ComboBox<String>();
            race.setMaxWidth(Double.MAX_VALUE);
            race.setId("accountRace");
            races.forEach(r -> race.getItems().add(r.label()));
            var preview = Controls.portrait("Mensch",java.util.Set.of(),96);
            preview.setId("accountPreview");
            var description = text("","muted");
            description.setWrapText(true);
            race.setOnAction(event -> description.setText(races.get(race.getSelectionModel().getSelectedIndex()).description()));
            race.getSelectionModel().selectFirst();
            description.setText(races.getFirst().description());
            var field = new TextField();
            field.setId("accountHeroName");
            field.setPromptText("Öffentlicher Name · 1 bis 32 Zeichen");
            var display=new StackPane(preview);
            form.getChildren().addAll(display,race,description);
            var job=classes();
            Runnable dress=()->{
                var models=new java.util.HashSet<>(java.util.Set.of("chest","legs"));
                String weapons=switch (job.getValue().key()) {
                    case "warrior" -> { models.addAll(java.util.Set.of("sword","shield")); yield "Kurzschwert und Schild"; }
                    case "paladin" -> { models.add("shield"); yield "Streitkolben und Schild"; }
                    case "mage" -> "Zauberstab";
                    case "priest" -> "Stab";
                    default -> "Zwei Dolche";
                };
                var figure=Controls.portrait("Mensch",models,96);
                figure.setId("accountPreview");
                display.getChildren().setAll(figure);
                description.setText(races.get(race.getSelectionModel().getSelectedIndex()).description()+" · "+weapons);
            };
            job.setOnAction(e->dress.run());
            race.setOnAction(e->dress.run());
            dress.run();
            form.getChildren().add(field);
            command("Create","Figur erstellen",() -> characters("create",Roster.command(field.getText(),
                    races.get(race.getSelectionModel().getSelectedIndex()).id(),null).choose(job.getValue().key())));
        }
        command("Discard","Abbrechen",() -> figures(roster));
        form.getChildren().add(status);
    }

    /** One request on the current account connection. */
    @FunctionalInterface
    private interface Request {
        /** Exchange a private tool message.
         * @param session captured session
         * @param body request to send
         * @return matching reply
         * @throws java.io.IOException on transport failure */
        AccountPacket send(AccountConnection session,com.google.protobuf.Struct body) throws java.io.IOException;
    }

    /** Tool dispatch with an immediate acceptance result for drag and drop. */
    private interface Channel extends java.util.function.Consumer<com.google.protobuf.Struct> {
        /** @param body request to send
         * @return true if submitted on the owning connection */
        boolean dispatch(com.google.protobuf.Struct body);
        @Override default void accept(com.google.protobuf.Struct body) { dispatch(body); }
    }

    /** Ignore stale callbacks after a screen change.
     * @param expected owning game generation
     * @param request server operation
     * @param answer screen-local callback, receiving null on transport failure
     * @return asynchronous channel bound to this screen */
    private Channel channel(long expected,Request request,java.util.function.Consumer<AccountPacket> answer) {
        return body->{
            if (generation!=expected) return false;
            if (trip!=null) {
                Platform.runLater(()->{ if (generation==expected) answer.accept(null); });
                return false;
            }
            var active=connection;
            toolRequests++;
            Thread.startVirtualThread(()->{
                AccountPacket result;
                try { result=request.send(active,body); }
                catch (java.io.IOException | RuntimeException failure) { result=null; }
                var reply=result;
                Platform.runLater(()->{
                    if (generation!=expected) return;
                    toolRequests--;
                    answer.accept(active.authorised(reply));
                });
            });
            return true;
        };
    }

    /** @return true while a tool still holds an unsent action or work in progress */
    private boolean toolsBusy() {
        return visit!=null && visit.disabling || game.group.queued() || game.loot.queued() || game.fight.queued() || game.workshop.busy();
    }

    /** Install a fresh game view and bind its tools to this generation.
     * @param roster authoritative selection after entry, takeover or resume */
    private void enter(Roster roster) {
        pulse.stop();
        var hero = roster.heroes().stream().filter(h -> h.id().equals(roster.selected())).findFirst().orElseThrow();
        var race = roster.races().stream().filter(r -> r.id().equals(hero.race())).findFirst().orElseThrow();
        boolean large="grenzland".equals(roster.level());
        String level=large?"grenzland":"drachenwiese";
        var welcome = new Welcome(Game.VERSION,Game.CONTENT,hero.name(),large?level:"meadow",level,
                large?"Grenzland":"Drachenwiese",
                java.util.UUID.nameUUIDFromBytes(level.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                null,Game.ACCOUNT_TYPES);
        window.setMinWidth(980);
        window.setMinHeight(690);
        window.setWidth(Math.max(window.getWidth(),1250));
        window.setHeight(Math.max(window.getHeight(),780));
        long expected=++generation;
        game=new PlayScreen(window,welcome,race,cmd -> {
            if (expected!=generation || trip!=null) return;
            if (cmd.op().equals("move") && !pending.isEmpty() && pending.getLast().op().equals("move")) {
                pending.removeLast();
            }
            if (pending.size()<32) {
                pending.addLast(cmd);
                if (visit!=null) visit.drive();
            }
            else game.toast("Warteschlange voll. Eingabe verworfen, bitte erneut versuchen.");
        },() -> {
            if (expected!=generation) return;
            if (trip==null) {
                if (toolsBusy()) {
                    game.toast("Ausstehende Aktionen abwarten, dann erneut verlassen.");
                    return;
                }
                trip=Roster.EMPTY;
                game.travelling(true);
                pending.clear();
                visit.drive();
            }
        },hero.id(),checks.computeIfAbsent(hero.id(),ignored->new BookingChecks()));
        game.toast("Ziel anklicken · Dorfschmied ansprechen · Inventar und Klasse im Ansichtsmenü");
        game.journey=()->{
            if (expected!=generation) return;
            if (trip==null && wizard==null && !visit.retryDisable) {
                if (toolsBusy()) {
                    game.toast("Ausstehende Aktionen abwarten, dann erneut reisen.");
                    return;
                }
                trip=Roster.command(java.util.UUID.randomUUID().toString(),level,hero.id());
                game.travelling(true);
                visit.drive();
            } else game.toast("Reise läuft oder Magiermodus aktiv.");
        };
        game.group.connect(channel(expected,AccountConnection::social,game.group::answer));
        game.career.select(hero.vocation());
        game.career.channel=channel(expected,AccountConnection::belongings,game.career::answer);
        game.loot.channel=channel(expected,AccountConnection::belongings,game.loot::answer);
        game.market.channel=channel(expected,AccountConnection::belongings,game.market::answer);
        game.trade.channel=channel(expected,AccountConnection::belongings,game.trade::answer);
        game.workshop.channel=channel(expected,AccountConnection::belongings,game.workshop::answer);
        game.story.channel=channel(expected,AccountConnection::belongings,game.story::answer);
        game.journal.channel=channel(expected,AccountConnection::belongings,game.journal::answer);
        game.fight.channel=channel(expected,AccountConnection::belongings,game.fight::answer);
        game.skills.channel=channel(expected,AccountConnection::belongings,game.skills::answer);
        game.possessions.connect(hero.id(),channel(expected,AccountConnection::belongings,game.possessions::answer)::dispatch);
        game.dialogue=channel(expected,AccountConnection::dialogue,game::answer);
        game.wizard().setOnAction(event -> {
            if (expected!=generation || trip!=null || game.wizard().isDisable()) return;
            if (wizard!=null) wizard.close();
            else if (visit.retryDisable) visit.disableEditor();
            else if (game.wizard().isVisible()) {
                game.wizard().setText("Magiermodus beenden");
                wizard=new WizardWindow(window,connection,wizardQueue,visit::disableEditor);
            }
        });
        visit=new Visit(expected,connection);
        visit.invalidated=connection.invalidations();
        visit.editor=connection.editorLosses();
        connection.observe(visit::notice);
        visit.drive();
    }

    /** Identify the matching closure confirmation and preserve an explicit refusal.
     * @param reply correlated server response
     * @return empty on confirmed closure, otherwise the reason to show */
    static String disableFailure(AccountPacket reply) {
        if ("wizard".equals(reply.operation()) && reply.special()!=null
                && "disable".equals(org.jadv.protocol.Wizard.text(reply.special(),"action"))) return "";
        return reply.message().isBlank()?"Magiermodus nicht bestätigt.":reply.message();
    }

    /** One JavaFX visit. The receiver applies the ordered stream before signalling the display. */
    @lombok.RequiredArgsConstructor
    private final class Visit {
        /** Generation captured at entry. */
        private final long expected;
        /** Immutable transport owner. */
        private final AccountConnection active;
        /** At most one outstanding display callback, even when FX is stalled. */
        private final java.util.concurrent.atomic.AtomicBoolean queued=new java.util.concurrent.atomic.AtomicBoolean();
        /** Authorised surface versions, independent of the editor. */
        private final Materials materials=new Materials();
        /** Most recent requested camera. */
        private org.jadv.protocol.Point camera;
        /** Visible terrain, retained only for this visit. */
        private org.jadv.protocol.Patch patch;
        /** Latest terrain waiting for a background material lookup. */
        private org.jadv.protocol.Patch needed;
        /** Subscription, one ordered input and one independent resource fetch. */
        private boolean started,busy,fetching;
        /** Applies to one exact request and is cleared before transport admission. */
        private Roster confirmed;
        /** Last displayed sequence on this visit. */
        private long shown;

        /** Last transport invalidation already applied to every detached tool. */
        private long invalidated;
        /** Last explicit loss of editor access handled on this screen. */
        private long editor;
        /** Only one retry for a failed material batch until another view arrives. */
        private boolean retried;

        /** Suppress a second click until the serial editor queue finishes the closure. */
        private boolean disabling;
        /** A rejected closure requires a deliberate retry before opening or travelling. */
        private boolean retryDisable;

        /** Clear the local owner immediately and check the server result on the same visit. */
        private void disableEditor() {
            wizard=null;
            if (expected!=generation || disabling) return;
            var latest=active.latest();
            // The server already closed inspection on revocation. A second disable could delay leaving.
            if (editor!=active.editorLosses() || latest!=null && !latest.wizard()) {
                retryDisable=false;
                game.wizard().setText("Magiermodus");
                return;
            }
            disabling=true;
            var menu=game.wizard();
            menu.setDisable(true);
            wizardQueue.execute(()->{
                String failure;
                try { failure=disableFailure(active.wizard(org.jadv.protocol.Wizard.data("action","disable"))); }
                catch (java.io.IOException | RuntimeException unavailable) { failure="Keine Bestätigung erhalten."; }
                var reason=failure;
                Platform.runLater(()->{
                    if (expected!=generation) return;
                    disabling=false;
                    var view=active.latest();
                    retryDisable=!reason.isEmpty() && (view==null || view.wizard());
                    menu.setDisable(trip!=null);
                    menu.setText(retryDisable?"Magiermodus beenden":"Magiermodus");
                    if (!reason.isEmpty()) game.toast(reason);
                });
            });
        }

        /** Hide an old permission before showing any successor, even in one FX pulse. */
        private void refresh() {
            if (active.inputClosed()) { lost(); return; }
            if (editor!=active.editorLosses()) {
                if (wizard!=null) wizard.close();
                editor=active.editorLosses();
            }
            var latest=active.latest();
            var losses=active.invalidations();
            if (losses!=invalidated) {
                invalidated=losses;
                display(null);
                latest=active.latest();
            }
            if (latest!=null) display(latest);
        }

        /** Only unexpected transport loss permits reconnection. */
        private void lost() {
            if (active.revoked()) entry("Sitzung beendet.");
            else recover("");
        }

        /** Called by the WebSocket reader. Never touch JavaFX or wait for rendering here. */
        void notice() {
            if (!queued.compareAndSet(false,true)) return;
            Platform.runLater(()->{
                queued.set(false);
                if (expected!=generation) return;
                refresh();
            });
        }

        /** Display only the latest authorised reconstruction.
         * @param response permitted personal view or null on withdrawal */
        private void display(AccountPacket response) {
            if (response==null) {
                game.conceal();
                patch=needed=null;
                return;
            }
            game.wizard().setVisible(response.wizard());
            if (!response.wizard()) {
                retryDisable=false;
                game.wizard().setText("Magiermodus");
                if (wizard!=null) wizard.close();
            }
            var view=response.play();
            if (view.sequence()<=shown) return;
            long reset=active.mapReset();
            if (shown!=0 && reset>shown && reset<=view.sequence()) {
                game.terrain(null);
                patch=needed=null;
            }
            shown=view.sequence();
            if ((streaming || view.base()==0 || view.patch()!=null) && !java.util.Objects.equals(patch,view.patch())) {
                patch=view.patch();
                game.terrain(patch);
                needed=patch;
                retried=false;
                fetch();
            }
            game.confirmed(view);
            if (outstandingItem!=null && outstandingItem.equals(view.frame().replyId())) {
                receiptQuery=outstandingItem;
                if (!busy) drive();
            }
        }

        /** Resolve authorised materials independently of input, coalescing unstarted windows. */
        private void fetch() {
            if (fetching || needed==null) return;
            var terrain=needed;
            long losses=active.invalidations();
            needed=null;
            fetching=true;
            Thread.startVirtualThread(()->{
                try {
                    var additions=materials.fetch(active,terrain);
                    Platform.runLater(()->{
                        if (expected!=generation) return;
                        fetching=false;
                        if (losses==active.invalidations() && terrain.equals(patch) && (!streaming || active.latest()!=null)) {
                            additions.forEach(game::material);
                            materials.applied(additions.keySet());
                        }
                        fetch();
                    });
                } catch (IOException | RuntimeException failure) {
                    Platform.runLater(()->{
                        if (expected!=generation) return;
                        fetching=false;
                        if (active.inputClosed()) { lost(); return; }
                        if (!retried && losses==active.invalidations() && terrain.equals(patch)) {
                            retried=true;
                            needed=patch;
                        }
                        fetch();
                    });
                }
            });
        }

        /** Local checks for camera movement, outstanding receipts and delayed travel. No idle image request.
         * @param millis time until the next check */
        private void later(int millis) {
            pulse.setDuration(Duration.millis(millis));
            pulse.setOnFinished(event->drive());
            pulse.playFromStart();
        }

        /** Submit the next pending action as soon as its predecessor is settled. */
        void drive() {
            if (busy || expected!=generation) return;
            pulse.stop();
            var head=pending.peekFirst();
            boolean item=head!=null && java.util.Set.of("take","equip","unequip").contains(head.op());
            if (outstandingItem!=null && System.nanoTime()-receiptDue>=0) receiptQuery=outstandingItem;
            String query=receiptQuery;
            var intent=query==null && (!item || outstandingItem==null)?pending.pollFirst():null;
            if (intent!=null && item) {
                outstandingItem=intent.requestId();
                receiptDue=System.nanoTime()+5_000_000_000L;
            }
            var travel=intent==null && query==null && outstandingItem==null && toolRequests==0?trip:null;
            var centre=game.camera();
            if (streaming && started && !active.needsMemory() && travel==null && query==null && intent==null && java.util.Objects.equals(camera,centre)) {
                later(50);
                return;
            }
            boolean paid=travel!=null && travel==confirmed;
            if (travel!=null) confirmed=null;
            busy=started=true;
            camera=centre;
            Thread.startVirtualThread(()->{
                try {
                    active.look(centre);
                    var reply=paid?active.depart(travel,FARE):travel!=null?active.send(travel==Roster.EMPTY?"leave":"journey",travel)
                            :query!=null?active.receipt(query):intent==null?active.send("frame"):active.play(intent);
                    Platform.runLater(()->complete(reply,travel,intent,query));
                } catch (IOException | RuntimeException failure) {
                    Platform.runLater(()->{ if (expected==generation) lost(); });
                }
            });
        }

        /** Apply the result only while its owning screen is active.
         * @param response correlated result
         * @param travel transition or null
         * @param intent input or null
         * @param query requested receipt or null */
        private void complete(AccountPacket response,Roster travel,Command intent,String query) {
            if (expected!=generation) return;
            if ("resync".equals(response.operation())) { recover("Reiseziel prüfen. "); return; }
            if ("expired".equals(response.operation())) { entry("Sitzung beendet."); return; }
            if ("destination".equals(response.operation())) { transfer(response); return; }
            if (travel!=null) {
                if ("fare".equals(response.operation()) && travel!=Roster.EMPTY && Long.toString(FARE).equals(response.message())) {
                    var dialog=new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION,
                            "Für "+FARE+" Kupfer zum anderen Spielserver reisen?");
                    dialog.initOwner(window);
                    dialog.setHeaderText("Reise bestätigen");
                    var answer=dialog.showAndWait();
                    if (expected!=generation) return;
                    busy=false;
                    trip=confirmed=answer.orElse(null)==javafx.scene.control.ButtonType.OK?travel:null;
                    if (trip==null) game.travelling(false);
                    drive();
                    return;
                }
                busy=false;
                trip=null;
                game.travelling(false);
                if ("roster".equals(response.operation())) {
                    var lines=game.group.chat.displayed();
                    closeGame();
                    if (travel==Roster.EMPTY) {
                        figures(response.roster());
                        watch();
                    } else {
                        enter(response.roster());
                        if (travel.selected().equals(response.roster().selected())) lines.forEach(game.group.chat::append);
                    }
                    return;
                }
                game.toast("fare".equals(response.operation())?"Reisepreis nicht unterstützt.":response.message());
                drive();
                return;
            }
            if ("outcome".equals(response.operation())) {
                if (active.latest()!=null && active.invalidations()==invalidated) game.received(intent);
                if (response.play()!=null && response.play().result()!=null) {
                    game.toast(response.play().result().message());
                    receiptQuery=outstandingItem=null;
                } else if (query!=null) {
                    game.toast("Kein Beleg. Inventar prüfen.");
                    receiptQuery=outstandingItem=null;
                } else if (!response.message().isBlank()) game.toast(response.message());
                busy=false;
                drive();
                return;
            }
            if (response.play()==null) {
                busy=false;
                game.toast(response.message().isEmpty()?"Auftrag abgewiesen.":response.message());
                if (outstandingItem!=null) receiptQuery=outstandingItem;
                started=false;
                later(1000);
                return;
            }
            if (active.invalidations()!=invalidated) refresh();
            if (expected!=generation) return;
            var permitted=streaming?active.latest():active.currentPull(response)?response:null;
            // A queued push may already have displayed the correlated view.
            if (permitted!=null) game.received(intent);
            display(permitted);
            if (query!=null || response.play().result()!=null) {
                var result=response.play().result();
                game.toast(result==null?"Kein Beleg. Inventar prüfen."
                        :"Bestätigt · "+result.message()+" · Stand "+result.revision());
                receiptQuery=outstandingItem=null;
            } else if (outstandingItem!=null && intent!=null
                    && java.util.Set.of("move","stop","attack","once").contains(intent.op())) {
                receiptQuery=outstandingItem;
            }
            busy=false;
            if (streaming) drive();
            else later(50);
        }
    }

    /** Detaches floating windows and drops input before replacing a connection. */
    private void closeGame() {
        if (game==null) return;
        if (visit!=null) visit.active.observe(()->{});
        visit=null;
        generation++;
        pulse.stop();
        pulse.setDuration(Duration.seconds(2));
        pending.clear();
        trip=null;
        toolRequests=0;
        if (wizard!=null) wizard.close();
        game.close();
        game=null;
        window.setMinWidth(480);
        window.setMinHeight(650);
        window.setTitle("JAdventure · Konto");
        window.getScene().setRoot(entrance);
    }

    /** Refreshes authority without resetting a password the player is typing. */
    private void watch() {
        pulse.setOnFinished(event -> {
            AccountConnection active = connection;
            long expected = generation;
            Thread.startVirtualThread(() -> {
                try {
                    var reply = active.send("state");
                    Platform.runLater(() -> {
                        if (expected != generation) return;
                        if ("account".equals(reply.operation())) watch();
                        else entry("Sitzung beendet. Bitte erneut anmelden.");
                    });
                } catch (IOException | RuntimeException failure) {
                    Platform.runLater(() -> {
                        if (expected == generation) recover("");
                    });
                }
            });
        });
        pulse.playFromStart();
    }

    /** Retain the outstanding receipt and start a bounded reconnect attempt.
     * @param warning uncertain outcome of a pending action */
    private void recover(String warning) {
        receiptQuery = outstandingItem;
        closeGame();
        generation++;
        pulse.stop();
        connection.close();
        connection = null;
        heading("Wiederanschluss",warning+"Verbindung unterbrochen. Wiederanschluss für bis zu "+RECOVERY_SECONDS+" Sekunden …");
        form.getChildren().add(status);
        form.setDisable(false);
        deadline.setOnFinished(event -> entry(warning+"Frist abgelaufen. Bitte erneut anmelden."));
        resumeUntil=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(RECOVERY_SECONDS);
        deadline.playFromStart();
        retry(warning);
    }

    /** Negotiate a replacement connection before transmitting a credential.
     * @param endpoint previously validated address
     * @param attempt cancellation scope
     * @param until original monotonic deadline
     * @return negotiated, unauthenticated transport
     * @throws IOException on timeout, cancellation or protocol rejection */
    private AccountConnection negotiate(URI endpoint,Recovery attempt,long until) throws IOException {
        attempt.check(until);
        var candidate=new AccountConnection(endpoint,streaming);
        attempt.opened(candidate::close);
        try {
            attempt.check(until);
            if (!"ready".equals(candidate.send("hello").operation())) throw new IOException();
            attempt.check(until);
            return candidate;
        } catch (IOException | RuntimeException failure) {
            candidate.close();
            throw failure;
        }
    }

    /** Retry only within the original deadline and install a confirmed session once.
     * @param warning message to retain after reconnecting */
    private void retry(String warning) {
        pulse.setOnFinished(event -> {
            long expected = generation;
            String previous = token;
            URI endpoint = address;
            long until=resumeUntil;
            var attempt=new Recovery();
            recovery=attempt;
            Thread.startVirtualThread(() -> {
                AccountConnection candidate = null;
                try {
                    candidate=negotiate(endpoint,attempt,until);
                    var reply = candidate.send("resume","","","",previous);
                    if (reply.operation().equals("resync")) throw new IOException("Wiederanschluss ausstehend");
                    AccountConnection resumed = candidate;
                    Platform.runLater(() -> {
                        if (generation != expected) { resumed.close(); return; }
                        if (System.nanoTime()-until>=0) {
                            entry(warning+"Frist abgelaufen. Bitte erneut anmelden.");
                            return;
                        }
                        recovery=null;
                        deadline.stop();
                        connection = resumed;
                        if ("destination".equals(reply.operation())) { transfer(reply); return; }
                        if ("account".equals(reply.operation()) && !reply.token().isEmpty()) {
                            account(reply,false);
                            form.setDisable(false);
                            String restored=warning+"Verbindung wiederhergestellt.";
                            if (game==null) status.setText(restored);
                            else game.toast(restored);
                        } else entry(warning+"Sitzung beendet. Bitte erneut anmelden.");
                    });
                } catch (IOException | RuntimeException unavailable) {
                    if (candidate != null) candidate.close();
                    Platform.runLater(() -> {
                        if (generation == expected) retry(warning);
                    });
                }
            });
        });
        pulse.playFromStart();
    }

    /** Serialize form actions and keep uncertain password changes out of retries.
     * @param op requested action */
    private void submit(String op) {
        if (form.isDisabled()) return;
        pulse.stop();
        generation++;
        String login = name.getText();
        String current = password.getText();
        String next = replacement.getText();
        String endpoint = servers.getEditor().getText().strip();
        password.clear();
        replacement.clear();
        status.setText("Verbindung wird geprüft …");
        form.setDisable(true);
        Thread.startVirtualThread(() -> {
            try {
                boolean entering = op.equals("login") || op.equals("register");
                if (entering) {
                    try {
                        address = AccountConnection.endpoint(endpoint);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException(invalid.getMessage());
                    }
                    connection = new AccountConnection(address,streaming);
                    if (closed) { connection.close(); return; }
                    var hello = connection.send("hello");
                    if (!"ready".equals(hello.operation())) {
                        throw new IOException("Protokollversion nicht unterstützt.");
                    }
                    if (op.equals("register") && !hello.registration()) {
                        throw new IOException("Registrierung geschlossen.");
                    }
                }
                var answer = connection.send(op,entering?login:"",current,next,"");
                Platform.runLater(() -> result(op,answer));
            } catch (IOException | RuntimeException failure) {
                String message = failure instanceof IOException ? failure.getMessage()
                        : "Server nicht erreichbar. Adresse und Zertifikat prüfen.";
                Platform.runLater(() -> {
                    if (closed) return;
                    if (op.equals("password")) recover("Passwortwechsel unbestätigt. ");
                    else entry(message);
                });
            }
        });
    }

    /** Route the reply to its form, retaining the takeover offer while waiting.
     * @param op original action
     * @param reply correlated server response
     */
    private void result(String op,AccountPacket reply) {
        if (closed) return;
        form.setDisable(false);
        switch (reply.operation()) {
            case "registered" -> { remember(); entry("Konto erstellt. Bitte anmelden."); }
            case "destination" -> transfer(reply);
            case "offer" -> offer();
            case "waiting" -> status.setText(reply.message());
            case "account" -> { account(reply,op.equals("password")); remember(); }
            case "signedOut" -> entry("Abgemeldet.");
            case "error" -> {
                if (token.isEmpty()) entry(reply.message());
                else { status.setText(reply.message()); watch(); }
            }
            default -> entry("Bitte erneut anmelden.");
        }
    }

    /** Drop the complete previous visit and send only the one-use permit to the approved address.
     * @param reply matching departure or recovery reply */
    private void transfer(AccountPacket reply) {
        var source=connection;
        disconnect();
        receiptQuery=null;
        outstandingItem=null;
        URI target;
        try {
            target=source.destination(reply.message());
        } catch (IllegalArgumentException unsafe) { entry("Reiseziel prüfen. Bitte erneut anmelden."); return; }
        long expected=generation;
        var attempt=new Recovery();
        recovery=attempt;
        heading("Unterwegs","Verbindung zum Ziel wird aufgebaut …");
        form.getChildren().add(status);
        form.setDisable(true);
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(RECOVERY_SECONDS);
        servers.setValue(target.toString());
        String missing="Ankunft unbestätigt. Bitte am Ziel "+target+" erneut anmelden. Reise nicht erneut buchen.";
        deadline.setOnFinished(event->entry(missing));
        deadline.playFromStart();
        Thread.startVirtualThread(()->{
            try {
                var candidate=negotiate(target,attempt,until);
                var result=candidate.arrive(reply.token(),reply.roster());
                Platform.runLater(()->{
                    if (generation!=expected) { candidate.close(); return; }
                    if (System.nanoTime()-until>=0 || !"account".equals(result.operation()) || result.token().isEmpty()
                            || !java.util.Objects.equals(reply.roster().selected(),result.roster().selected())) {
                        entry(missing);
                        return;
                    }
                    recovery=null;
                    deadline.stop();
                    connection=candidate;
                    address=target;
                    form.setDisable(false);
                    account(result,false);
                    remember();
                });
            } catch (IOException | RuntimeException unavailable) {
                Platform.runLater(()->{ if (generation==expected) entry(missing); });
            }
        });
    }

    /** Maintains a bounded, most recently used list without user or credential data. */
    private void remember() {
        var list = new ArrayList<>(servers.getItems());
        list.remove(address.toString());
        list.addFirst(address.toString());
        List<String> recent = recent(list);
        servers.getItems().setAll(recent);
        servers.setValue(recent.getFirst());
        try {
            Files.createDirectories(history.getParent());
            Files.write(history,recent);
        } catch (IOException failure) {
            status.setText("Serverliste konnte nicht gespeichert werden.");
        }
    }

    /** Drops the transport without reusing credentials for a different endpoint. */
    private void disconnect() {
        closeGame();
        checks.clear();
        generation++;
        pulse.stop();
        deadline.stop();
        if (recovery!=null) recovery.cancel();
        recovery=null;
        token = "";
        if (connection != null) connection.close();
        connection = null;
    }

    @Override public void stop() {
        closed = true;
        disconnect();
    }

    /** Filter invalid and repeated addresses before displaying the history.
     * @param entries untrusted server history
     * @return the first ten distinct validated addresses in visit order */
    static List<String> recent(List<String> entries) {
        var addresses=new java.util.LinkedHashSet<String>();
        for (String entry:entries) {
            try {
                addresses.add(AccountConnection.endpoint(entry).toString());
                if (addresses.size()==10) break;
            } catch (IllegalArgumentException ignored) {
                // Never display, log or persist an invalid address.
            }
        }
        return List.copyOf(addresses);
    }
}
