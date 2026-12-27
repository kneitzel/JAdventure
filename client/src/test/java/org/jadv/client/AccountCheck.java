// JADV-87 P83
// JADV-86 P82
// JADV-85 P81
// JADV-83 P79
// JADV-37 JADV-38 JADV-39 JADV-40 JADV-42 JADV-46 JADV-47 JADV-48 JADV-50 JADV-51 JADV-52 JADV-53 JADV-54 · P39 P38 P34 P35 P18–P20 P27 P28 P29 P30
package org.jadv.client;

import org.jadv.protocol.Actor;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Game;
import org.jadv.protocol.Welcome;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.stage.Window;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Drives the public account form in a private copy of the packaged application. */
public final class AccountCheck {
    /** Entry point only. */
    private AccountCheck() {}

    /**
     * @param args server address, scenario and test login
     */
    public static void main(String[] args) {
        var outcome=new FxFailure();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                for (int i=0;i<100;i++) {
                    Thread.sleep(100);
                    try {
                        if (fx(() -> !Window.getWindows().isEmpty())) break;
                    } catch (IllegalStateException starting) { /* Platform starting. */ }
                }
                check(args[0],args[1],args[2]);
                outcome.passed();
                System.out.println("OK: "+args[1]);
                fx(() -> {
                    var settle=new javafx.animation.PauseTransition(javafx.util.Duration.millis(600));
                    settle.setOnFinished(event -> Window.getWindows().getFirst().hide());
                    settle.play();
                    return null;
                });
            } catch (Throwable failure) {
                outcome.stop(failure);
            }
        });
        Application.launch(Login.class,"yes".equals(System.getenv("JADV_TEST_PULL"))?new String[]{"--pull"}:new String[0]);
        outcome.finish();
    }

    /**
     * @param action interface work
     * @param <T> materialised result
     * @return value from UI thread
     * @throws Exception if the UI fails
     */
    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10,TimeUnit.SECONDS);
    }

    /**
     * @param id production control ID
     * @return current control
     */
    private static Node find(String id) { return Window.getWindows().getFirst().getScene().lookup("#account"+id); }

    /**
     * @param status visible failure on the enabled sign-in form
     * @return fixed diagnostic category without account or endpoint data
     */
    private static String rejection(String status) {
        if (status.startsWith("Serveradresse prüfen")) return "address";
        if (status.startsWith("Server nicht erreichbar")) return "connection";
        if (status.startsWith("Anmeldung fehlgeschlagen")) return "credentials";
        return "other";
    }

    /**
     * @param id expected label
     * @param text expected fragment
     * @throws Exception if the UI does not reach this state
     */
    private static void waitFor(String id,String text) throws Exception {
        for (int i=0;i<600;i++) {
            String outcome=fx(()->{
                if (find(id) instanceof Label label && !label.isDisabled() && label.getText().contains(text)) return "ok";
                if ("State".equals(id) && find("Status") instanceof Label status && !status.isDisabled()) {
                    if (find("Take")!=null) return "offer";
                    if (find("Login")!=null && !status.getText().isBlank()) return rejection(status.getText());
                }
                return "";
            });
            if (outcome.equals("ok")) return;
            if (!outcome.isEmpty()) throw new AssertionError("Login rejected: "+outcome);
            Thread.sleep(75);
        }
        throw new AssertionError(id+" expected "+text);
    }

    /**
     * @param id button to fire
     * @param password current secret
     * @param replacement replacement secret
     * @throws Exception if unavailable
     */
    private static void submit(String id,String password,String replacement) throws Exception {
        fx(() -> {
            if (password!=null) ((TextField)find("Password")).setText(password);
            if (replacement!=null) ((TextField)find("Replacement")).setText(replacement);
            ((Button)find(id)).fire();
            return null;
        });
    }

    /**
     * @param id control to click
     * @throws Exception on UI failure
     */
    private static void click(String id) throws Exception {
        submit(id,null,null);
        String target=switch (id) {
            case "Figures","Discard","Keep","Confirm" -> "Back";
            case "Back" -> "State";
            case "New" -> "HeroName";
            case "Delete" -> "DeleteName";
            default -> throw new AssertionError(id);
        };
        until(()->find(target)!=null && !find(target).isDisabled(),"Destination "+target);
    }

    /**
     * @param value public character name
     * @throws Exception on UI failure
     */
    private static void create(String value) throws Exception {
        fx(() -> { ((TextField)find("HeroName")).setText(value); return null; });
        submit("Create",null,null);
    }

    /**
     * @param selector expected live game node
     * @throws Exception on timeout
     */
    private static void visible(String selector) throws Exception {
        for (int i=0;i<200;i++) {
            if (fx(() -> Window.getWindows().getFirst().getScene().lookup(selector)!=null)) return;
            Thread.sleep(60);
        }
        throw new AssertionError("Missing "+selector);
    }

    /** @param fresh first contact before the restart
     * @param introduce whether to introduce this character
     * @throws Exception on missing or leaked offers */
    private static void smith(boolean fresh,boolean introduce) throws Exception {
        until(() -> Window.getWindows().getFirst().getScene().lookup("#smithOpen") instanceof Button open
                && open.getParent().isVisible(),"smith nearby");
        fx(()->{ ((Button)Window.getWindows().getFirst().getScene().lookup("#smithOpen")).fire(); return null; });
        waitFor("Greeting",fresh || !introduce ? "noch nicht" : "zurück");
        fx(()->{
            var greeting=find("Greeting");
            var field=(Field)greeting.getScene().lookup("#field");
            var before=field.camera();
            greeting.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "","",javafx.scene.input.KeyCode.RIGHT,false,false,false,false));
            if (!java.util.Objects.equals(before,field.camera())) throw new AssertionError("dialogue moved camera");
            return null;
        });
        if (fresh && introduce) {
            fx(()->{ ((Button)Window.getWindows().getFirst().getScene().lookup("#smith-talk")).fire(); return null; });
            waitFor("Greeting","kennenzulernen");
        }
        if (introduce) visible("#smith-special");
        else if (fx(()->find("Greeting").getScene().lookup("#smith-special")!=null))
            throw new AssertionError("foreign introduction");
        fx(()->{ ((Button)Window.getWindows().getFirst().getScene().lookup("#smithClose")).fire(); return null; });
    }

    /** @return original ground piece
     * @throws Exception on missing pickup */
    private static String pickSword() throws Exception {
        // An unmanaged label enters the scene before the first projected position is available.
        until(()->Window.getWindows().getFirst().getScene().lookup(".loot-sword") instanceof Label label
                && label.isVisible() && label.getWidth()>1 && label.getHeight()>1
                && label.getLayoutX()>0 && label.getLayoutY()>0,"projected sword");
        String id=fx(() -> {
            var scene=Window.getWindows().getFirst().getScene();
            var field=(Field)scene.lookup("#field");
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            var tag=scene.lookup(".loot-sword");
            var bounds=tag.getBoundsInParent();
            var p=field.localToScene(bounds.getCenterX(),bounds.getCenterY());
            field.fireEvent(new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                    p.getX(),p.getY(),p.getX(),p.getY(),javafx.scene.input.MouseButton.PRIMARY,1,
                    false,false,false,false,false,false,false,false,false,true,null));
            return tag.getId().substring(5);
        });
        visible("#equip-"+id);
        return id;
    }

    /**
     * @param fresh whether the item is still on the ground
     * @throws Exception if a click or restart loses the equipped sword
     */
    private static void sword(boolean fresh) throws Exception {
        if (fresh) {
            String id=pickSword();
            fx(() -> {
                ((Button)Window.getWindows().getFirst().getScene().lookup("#equip-"+id)).fire();
                return null;
            });
        }
        visible("#slot-main");
    }

    /** @param level expected destination
     * @throws Exception on missing map or stale screen */
    private static void travel(String level) throws Exception {
        var before=fx(()->{
            var scene=Window.getWindows().getFirst().getScene();
            var old=(Field)scene.lookup("#field");
            ((Button)scene.lookup("#journey")).fire();
            return old;
        });
        until(()->Window.getWindows().getFirst() instanceof javafx.stage.Stage stage
                && stage.getTitle().contains(level) && stage.getScene().lookup("#field") instanceof Field field
                && field!=before && field.lookup(".hero")!=null,"arrival "+level);
        waitFor("Position","17,5 / 15,0");
        if (fx(()->before.window()!=null || before.textured()!=0)) throw new AssertionError("prior instance retained");
        System.out.println("OK: portal "+level);
    }

    /** @param owner whether this profile has the sword
     * @param fresh before saving the personal layout
     * @throws Exception on projection, input or layout failure */
    private static void backpack(boolean owner,boolean fresh) throws Exception {
        if (fresh) {
            fx(()->{
                var menu=(javafx.scene.control.MenuBar)Window.getWindows().getFirst().getScene().lookup("#gameMenu");
                menu.getMenus().get(1).getItems().stream().filter(i->"view-skills".equals(i.getId())).findFirst().orElseThrow().fire();
                return null;
            });
            visible("#skill-0");
            fx(()->{
                var scene=Window.getWindows().getFirst().getScene();
                var button=(Button)scene.lookup("#skill-0");
                if (!button.getText().contains("Atemholen 1") || button.isDisabled()) throw new AssertionError("skill rank");
                if (owner) button.fire();
                return null;
            });
            if (owner) until(()->Window.getWindows().getFirst().getScene().lookup("#skillResources") instanceof Label label
                    && label.getText().contains("Mana 88 / 98"),"personal skill cost");
        }
        if (fresh) fx(()->{
            var menu=(javafx.scene.control.MenuBar)Window.getWindows().getFirst().getScene().lookup("#gameMenu");
            menu.getMenus().get(1).getItems().stream().filter(i->"view-pack0".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        visible("#packLoad0");
        until(()->{
            var scene=Window.getWindows().getFirst().getScene();
            var load=(Label)scene.lookup("#packLoad0");
            return load!=null && load.getText().contains(owner?"/ 34000 g":"/ 22000 g");
        },"private weight");
        if (!owner) {
            if (fx(()->piece()!=null)) throw new AssertionError("foreign item");
            return;
        }
        until(()->piece()!=null && piece().getText().contains("Angelegt")
                && piece().getText().contains("Gewöhnlich"),"worn common sword");
        if (!fresh) {
            fx(()->{
                var menu=(javafx.scene.control.MenuBar)piece().getScene().lookup("#gameMenu");
                menu.getMenus().get(1).getItems().stream().filter(i->"view-quick".equals(i.getId())).findFirst().orElseThrow().fire();
                return null;
            });
            until(()->Window.getWindows().getFirst().getScene().lookup("#quick-F12") instanceof Button missing
                    && missing.getText().contains("Nicht verfügbar")
                    && missing.getScene().lookup("#quick-F1") instanceof Button available
                    && !available.getText().contains("Nicht verfügbar"),"unresolved shortcut");
            return;
        }
        fx(()->{
            var button=piece();
            button.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "","",javafx.scene.input.KeyCode.ENTER,false,false,false,false));
            var scene=button.getScene();
            ((Button)scene.lookup("#packBind")).fire();
            ((Button)scene.lookup("#pack-toggle")).fire();
            return null;
        });
        until(()->piece()!=null && piece().getText().contains("Inventar"),"pack unequip");
        fx(()->{
            piece().fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "","",javafx.scene.input.KeyCode.F1,false,false,false,false));
            return null;
        });
        until(()->piece()!=null && piece().getText().contains("Angelegt"),"shortcut equip");
        try (var files=Files.list(ToolLayout.GAME.file().getParent())) {
            Path bindings=files.filter(p->p.getFileName().toString().startsWith("shortcuts-")).findFirst().orElseThrow();
            Files.writeString(bindings,"\nF12="+java.util.UUID.randomUUID()+"\n",java.nio.file.StandardOpenOption.APPEND);
        }
    }

    /** @return only the first test character's piece in the docked tool */
    private static Button piece() {
        return Window.getWindows().getFirst().getScene().getRoot().lookupAll(".button").stream()
                .filter(b->b.getId()!=null && b.getId().startsWith("piece-")).map(Button.class::cast)
                .filter(b->b.getText().contains("Einhandschwert")).findFirst().orElse(null);
    }

    /** @param value new display name
     * @param index permanent class
     * @throws Exception on wrong preview, entry, path grant or unexpected privilege */
    private static void createAndReturn(String value,int index) throws Exception {
        var job=org.jadv.protocol.Vocation.HUMAN.get(index);
        fx(()->{
            ((ComboBox<?>)find("Class")).getSelectionModel().select(index);
            if (!((Label)find("Start")).getText().contains(job.summary())) throw new AssertionError("preview");
            ((TextField)find("HeroName")).setText(value);
            ((Button)find("Create")).fire();
            return null;
        });
        waitFor("Attributes","Sehstärke 100");
        var field=fx(()->(Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        openTool(field,"career");
        until(()->field.getScene().lookup("#classDetails") instanceof Label l && l.getText().contains(job.name()),"class");
        fx(()->{
            ((ComboBox<?>)field.getScene().lookup("#classPaths")).getSelectionModel().select(1);
            return null;
        });
        until(()->field.getScene().lookup("#classPreview") instanceof Label l && l.getText().contains("Stufe 10")
                && field.getScene().lookup("#classSwitch").isDisabled()
                && field.getScene().lookup("#academyStart").isDisabled()
                && !((Label)field.getScene().lookup("#academyLesson")).getText().isBlank(),"training gate");
        if (System.getenv("JADV_TEST_MARKET")!=null) {
            openTool(field,"market");
            visible("#marketOpen");
            fx(()->{ ((Button)field.getScene().lookup("#marketOpen")).fire(); return null; });
            until(()->field.getScene().lookup("#marketOffers") instanceof javafx.scene.control.ListView<?> l
                    && !l.getItems().isEmpty() && l.getItems().getFirst().toString().contains("1 persönlich"),"private supply");
            fx(()->{
                ((Button)field.getScene().lookup("#marketAdd")).fire();
                ((Button)field.getScene().lookup("#marketCheck")).fire();
                return null;
            });
            until(()->!field.getScene().lookup("#marketPay").isDisabled(),"proposal");
            fx(()->{ ((Button)field.getScene().lookup("#marketCheck")).fire(); return null; });
            until(()->!field.getScene().lookup("#marketPay").isDisabled(),"second proposal");
            fx(()->{ ((Button)field.getScene().lookup("#marketPay")).fire(); return null; });
            until(()->((Label)field.getScene().lookup("#marketState")).getText().contains("Gebucht"),"market receipt");
            fx(()->{ ((Button)field.getScene().lookup("#marketOpen")).fire(); return null; });
            until(()->field.getScene().lookup("#marketOffers") instanceof javafx.scene.control.ListView<?> l
                    && !l.getItems().isEmpty() && l.getItems().getFirst().toString().contains("0 persönlich"),"personal quota");
            System.out.println("OK: confirmed private cart");
            openTool(field,"workshop");
            visible("#craftTrain");
            for (String step:java.util.List.of("Train:Grundausbildung","Study:Kurzschwert gelernt","Menu:Herstellbar in Weiß 0")) {
                var parts=step.split(":");
                fx(()->{ ((Button)field.getScene().lookup("#craft"+parts[0])).fire(); return null; });
                until(()->((Label)field.getScene().lookup("#craftStatus")).getText().contains(parts[1]),step);
            }
            System.out.println("OK: private craft training and preview");
            openTool(field,"story");
            for (String id:java.util.List.of("open","accept","confirm")) {
                visible("#story-"+id);
                fx(()->{ ((Button)field.getScene().lookup("#story-"+id)).fire(); return null; });
            }
            until(()->((Label)field.getScene().lookup("#storyStatus")).getText().contains("Bestätigt"),"private farmer");
            System.out.println("OK: farmer approved for "+value);
        }
        if (System.getenv("JADV_TEST_CLASSES")!=null) {
            openTool(field,"skills");
            visible("#skill-0");
            if (index==0) {
                until(()->field.getScene().lookup("#skillResources") instanceof Label l && l.getText().contains("Wut 0 / 100"),"anger");
                fx(()->{ ((Button)field.getScene().lookup("#skill-0")).fire(); return null; });
                until(()->((Label)field.getScene().lookup("#skillResources")).getText().contains("· Deckung"),"guard");
                fx(()->{ ((Button)field.getScene().lookup("#skill-2")).fire(); return null; });
                until(()->((Label)field.getScene().lookup("#skillResources")).getText().contains("Offensiv · Deckung"),"stance");
            } else if (index==1) {
                until(()->field.getScene().lookup("#skillResources") instanceof Label l && l.getText().contains("Mana 172 / 172")
                        && !l.getText().contains("Deckung") && !l.getText().contains("Wut"),"mage resources");
                fx(()->{ field.move(new org.jadv.protocol.Point(16.2,15)); return null; });
                waitFor("Position","16,2 / 15,0");
                openTool(field,"targets");
                visible("#targetGuard");
                fx(()->{
                    field.selectMember(org.jadv.protocol.Game.SMITH);
                    var guard=(javafx.scene.control.CheckBox)field.getScene().lookup("#targetGuard");
                    if (guard.isSelected()) guard.fire();
                    if (field.targets.attack()==0) throw new AssertionError("mage target");
                    return null;
                });
                if (fx(()->field.getScene().lookup("#skill-1")==null)) openTool(field,"skills");
                visible("#skill-1");
                until(()->{
                    var button=(Button)field.getScene().lookup("#skill-1");
                    if (!button.getText().contains("Feuerball 1")) throw new AssertionError("mage rank");
                    if (((Label)field.getScene().lookup("#skillResources")).getText().contains("reserviert 10")) return true;
                    button.fire();
                    return false;
                },"reserved fireball");
                fx(()->{ field.move(new org.jadv.protocol.Point(17.5,15)); return null; });
                waitFor("Position","17,5 / 15,0");
                until(()->((Label)field.getScene().lookup("#skillResources")).getText().contains("Mana 172 / 172 · reserviert 0"),"released reservation");
                System.out.println("OK: mage movement interrupts reserved rank");
            } else if (index==2) {
                visible("#skill-1");
                until(()->{
                    var label=(Label)field.getScene().lookup("#skillResources");
                    if (label.getText().contains("Mana 123 / 138")) return true;
                    if (!label.getText().contains("Mana 138 / 138") || label.getText().contains("reserviert 15")) return false;
                    var button=(Button)field.getScene().lookup("#skill-1");
                    if (!button.getText().contains("Grundheilung 1")) throw new AssertionError("priest rank");
                    button.fire();
                    return false;
                },"own priest heal");
                System.out.println("OK: personal heal at full health");
            } else if (index==3) {
                until(()->field.getScene().lookup("#skillResources") instanceof Label l && l.getText().contains("Energie 100 / 100")
                        && l.getText().contains("Kombopunkte 0 / 5") && !l.getText().contains("Mana "),"rogue pools");
                fx(()->{
                    var button=(Button)field.getScene().lookup("#skill-1");
                    if (!button.getText().contains("Abschlussstoß")) throw new AssertionError("finisher");
                    button.fire();
                    return null;
                });
                until(()->field.getScene().lookup("#skillMessage") instanceof Label l && !l.getText().isBlank(),"finisher refused");
                System.out.println("OK: private rogue resources and refused finisher");
            } else {
                until(()->field.getScene().lookup("#skillResources") instanceof Label l && l.getText().contains("Mana ")
                        && !l.getText().contains("Wut ") && !l.getText().contains("Deckung"),"private class resources");
                fx(()->{
                    var button=(Button)field.getScene().lookup("#skill-1");
                    if (!button.getText().contains("Handauflegen 1")) throw new AssertionError("paladin rank");
                    button.fire();
                    return null;
                });
                until(()->field.getScene().lookup("#skillResources") instanceof Label l && l.getText().contains("Mana 83 / 98")
                        && !l.getText().contains("reserviert 15"),"paladin payment");
                System.out.println("OK: paladin paid after preparation");
            }
        }
        fx(()->{
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
        until(()->find("Back")!=null && !find("Back").isDisabled(),"Roster");
        System.out.println("OK: class "+job.name());
    }

    /**
     * @param login test identity
     * @param fresh first run or server restart
     * @throws Exception if the list diverges from committed changes
     */
    private static void figures(String login,boolean fresh) throws Exception {
        click("Figures");
        if (System.getenv("JADV_TEST_MARKET")!=null) {
            waitFor("Status","Noch keine");
            click("New");
            createAndReturn(login+"a",0);
            click("Back");
            waitFor("State","Angemeldet");
            return;
        }
        if (System.getenv("JADV_TEST_CLASSES")!=null) {
            waitFor("Status","Noch keine");
            for (int i:login.equals("Robin")?new int[]{0,1,2,3,4}:new int[]{1}) {
                click("New");
                createAndReturn(login+i,i);
            }
            click("Back");
            waitFor("State","Angemeldet");
            return;
        }
        int count = login.equals("Robin") ? 5 : 1;
        if (fresh) {
            waitFor("Status","Noch keine");
            click("New");
            if (!fx(() -> find("Preview") instanceof javafx.scene.SubScene scene &&
                    !scene.getRoot().getChildrenUnmodifiable().isEmpty() &&
                    "Mensch".equals(((ComboBox<?>)find("Race")).getValue()))) throw new AssertionError("preview");
            click("Discard");
            waitFor("Status","Noch keine");
            for (int i=1;i<=count;i++) {
                click("New");
                if (i==1) {
                    create("!");
                    waitFor("Status","Buchstaben");
                    if (login.equals("Mira")) {
                        create("falk1");
                        waitFor("Status","vergeben");
                    }
                }
                createAndReturn((login.equals("Robin") ? "Falk" : "Luna")+i,
                        login.equals("Robin")?new int[]{4,0,1,2,3}[i-1]:1);
            }
        }
        if (!fx(() -> ((ComboBox<?>)find("Heroes")).getItems().size()==count &&
                (find("New")==null)==(count==5))) throw new AssertionError("unexpected roster");
        if (login.equals("Mira") && fresh) {
            click("New");
            createAndReturn("Abschied",2);
            fx(()->{ ((ComboBox<?>)find("Heroes")).getSelectionModel().selectFirst(); return null; });
            click("Delete");
            waitFor("DeleteName","Abschied");
            click("Keep");
            if (!fx(() -> ((ComboBox<?>)find("Heroes")).getItems().size()==2)) throw new AssertionError("cancel");
            fx(()->{ ((ComboBox<?>)find("Heroes")).getSelectionModel().selectFirst(); return null; });
            click("Delete");
            waitFor("DeleteName","Abschied");
            click("Confirm");
            if (!fx(() -> ((ComboBox<?>)find("Heroes")).getItems().size()==1)) throw new AssertionError("delete");
        }
        fx(()->{ ((ComboBox<?>)find("Heroes")).getSelectionModel().selectFirst(); return null; });
        submit("Select",null,null);
        waitFor("Attributes","Sehstärke 100");
        if (System.getenv("JADV_TEST_FRONTIER")==null) smith(fresh,login.equals("Robin"));
        if (login.equals("Mira") && fresh && System.getenv("JADV_TEST_FRONTIER")==null) {
            travel("Grenzland");
            travel("Drachenwiese");
        }
        if (login.equals("Mira")) camera();
        if (login.equals("Robin")) sword(fresh);
        if (System.getenv("JADV_TEST_FRONTIER")==null) backpack(login.equals("Robin"),fresh);
        fx(() -> {
            var scene = Window.getWindows().getFirst().getScene();
            var menu = (javafx.scene.control.MenuBar)scene.lookup("#gameMenu");
            menu.getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
        until(()->find("Back")!=null && !find("Back").isDisabled(),"Roster");
        click("Back");
        waitFor("State","Angemeldet");
    }

    /**
     * @param field active play surface
     * @param local location relative to the surface
     */
    private static void point(javafx.scene.Node field,javafx.geometry.Point2D local) {
        var p=field.localToScene(local);
        field.fireEvent(new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                p.getX(),p.getY(),p.getX(),p.getY(),javafx.scene.input.MouseButton.PRIMARY,1,
                false,false,false,false,false,false,false,false,false,true,null));
    }

    /**
     * @param ready condition on the FX thread
     * @param state expected result
     * @throws Exception on timeout or assertion failure
     */
    private static void until(Callable<Boolean> ready,String state) throws Exception {
        awaitValue(()->ready.call()?Boolean.TRUE:null,state);
    }

    /** Read a value in the same FX task that confirms its availability.
     * @param <T> result type
     * @param read observation on the FX thread, null while waiting
     * @param state expected result
     * @return the first available value
     * @throws Exception on timeout or failed observation */
    private static <T> T awaitValue(Callable<T> read,String state) throws Exception {
        for (int i=0;i<240;i++) {
            var value=fx(read);
            if (value!=null) return value;
            Thread.sleep(60);
        }
        throw new AssertionError(state);
    }

    /** @param field game view
     * @param action private choice
     * @throws Exception on unexpected offer */
    private static void farmerChoice(Field field,String action) throws Exception {
        if (fx(()->field.getScene().lookup("#story-open")==null)) openTool(field,"story");
        for (String id:java.util.List.of("open",action,"confirm")) {
            visible("#story-"+id);
            fx(()->{ ((Button)field.getScene().lookup("#story-"+id)).fire(); return null; });
        }
        until(()->((Label)field.getScene().lookup("#storyStatus")).getText().contains("Bestätigt"),action);
    }

    /** @param login isolated participant
     * @throws Exception on missing offer or receipt */
    private static void exchange(String login) throws Exception {
        click("Figures");
        submit("Select",null,null);
        waitFor("Attributes","Sehstärke 100");
        boolean first=login.equals("Robin");
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        if (first) Files.writeString(sync.resolve("sword.id"),pickSword());
        var field=fx(()->(Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        fx(()->{ field.move(new org.jadv.protocol.Point(17.5,15)); return null; });
        waitFor("Position","17,5 / 15,0");
        openTool(field,"exchange");
        visible("#swapInvite");
        Files.createFile(sync.resolve(login+".ready"));
        until(()->Files.exists(sync.resolve((first?"Mira":"Robin")+".ready")),"partner");
        var exact=Files.readString(sync.resolve("sword.id"));
        if (first) {
            until(()->{
                var status=(Label)field.getScene().lookup("#swapStatus");
                if (status.getText().contains("Revision 1")) return true;
                ((TextField)field.getScene().lookup("#swapName")).setText("Miraa");
                ((Button)field.getScene().lookup("#swapInvite")).fire();
                return false;
            },"invitation");
            until(()->{
                var status=(Label)field.getScene().lookup("#swapStatus");
                if (status.getText().contains("Revision 2")) return true;
                var list=(javafx.scene.control.ListView<?>)field.getScene().lookup("#swapGoods");
                if (list.getItems().isEmpty()) return false;
                list.getSelectionModel().selectFirst();
                ((Button)field.getScene().lookup("#swapEdit")).fire();
                return false;
            },"gift");
        }
        until(()->{
            var status=((Label)field.getScene().lookup("#swapStatus")).getText();
            if (status.contains("Tausch gebucht")) return status.contains(exact);
            if (status.contains("Revision 2") && status.contains(exact) && !status.contains(login+"a ✓"))
                ((Button)field.getScene().lookup("#swapSign")).fire();
            return false;
        },"signed exchange");
        Files.createFile(sync.resolve(login+".exchange"));
        System.out.println("OK: signed transfer "+login);
        openTool(field,"group");
        visible("#groupName");
        if (!first) visible("#group-accept");
        fx(()->{
            ((TextField)field.getScene().lookup("#groupName")).setText(first?"Miraa":"Robina");
            ((Button)field.getScene().lookup(first?"#group-invite":"#group-accept")).fire();
            return null;
        });
        visible("#group-seat2");
        if (first) {
            farmerChoice(field,"clue");
            Files.createFile(sync.resolve("clue.ready"));
        } else until(()->Files.exists(sync.resolve("clue.ready")),"shared clue");
        farmerChoice(field,first?"letter":"help");
        openTool(field,"journal");
        visible("#journalOpen");
        fx(()->{ ((Button)field.getScene().lookup("#journalOpen")).fire(); return null; });
        visible(first?"#chapter-smith":"#chapter-mill");
        if (fx(()->field.getScene().lookup(first?"#chapter-mill":"#chapter-smith")!=null))
            throw new AssertionError("foreign decision");
        System.out.println("OK: private branch "+login);
        if (first) {
            openTool(field,"loot");
            until(()->field.getScene().lookup("#rewardItems") instanceof javafx.scene.control.ListView<?> l
                    && !l.getItems().isEmpty(),"letter available");
            fx(()->{ ((Button)field.getScene().lookup("#collectAll")).fire(); return null; });
            until(()->((javafx.scene.control.ListView<?>)field.getScene().lookup("#rewardItems")).getItems().isEmpty(),"letter carried");
            openTool(field,"journal");
        }
        for (String action:java.util.List.of(first?"deliver":"help","coins","adventure")) {
            visible("#journal-"+action);
            fx(()->{ ((Button)field.getScene().lookup("#journal-"+action)).fire(); return null; });
        }
        visible("#chapter-forge");
        System.out.println("OK: village follow-up "+login);
    }

    /** Synchronise two test processes inside their FX tasks.
     * @param sync test directory
     * @param login current player
     * @param peer other player
     * @param step unique point in this pickup race
     * @throws Exception on file or thread failure */
    private static void barrier(java.nio.file.Path sync,String login,String peer,String step) throws Exception {
        Files.createFile(sync.resolve(login+"."+step));
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while (!Files.exists(sync.resolve(peer+"."+step))) {
            if (System.nanoTime()-limit>=0) throw new AssertionError("missing peer "+step);
            Thread.sleep(10);
        }
    }

    /**
     * @param login one of the two test users
     * @throws Exception when a button or confirmed motion is missing
     */
    private static void group(String login) throws Exception {
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        boolean first=login.equals("Robin");
        boolean crowd=Files.exists(sync.resolve("crowd.ready"));
        String other=first?"Luna1":"Falk2";
        click("Figures");
        fx(() -> {
            var list=(ComboBox<?>)find("Heroes");
            int index=list.getItems().indexOf((first?"Falk2":"Luna1")+" · Mensch");
            if (index<0) throw new AssertionError("roster");
            list.getSelectionModel().select(index);
            return null;
        });
        submit("Select",null,null);
        waitFor("Position","17,5 / 15,0");
        var field=fx(() -> (Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        until(() -> field.lookup(".hero") instanceof Label hero && hero.getText().endsWith(crowd ? "+99" : "+1")
                && hero.getWidth()>1 && hero.getHeight()>1 && hero.getLayoutX()>0,"group size");
        fx(() -> {
            var hero=(Label)field.lookup(".hero");
            var bounds=hero.getBoundsInParent();
            var centre=new javafx.geometry.Point2D(bounds.getCenterX(),bounds.getCenterY());
            point(field,centre);
            var menu=(javafx.scene.control.ScrollPane)field.lookup("#targetChoices");
            if (menu==null) throw new AssertionError("no menu for "+hero.getText()+" at "+bounds);
            var buttons=((javafx.scene.layout.VBox)menu.getContent()).getChildren();
            if (buttons.size()!=(crowd?100:2)) throw new AssertionError(buttons.size());
            if (!crowd) {
                for (var code:java.util.List.of(javafx.scene.input.KeyCode.DOWN,javafx.scene.input.KeyCode.ENTER))
                    menu.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                            "","",code,false,false,false,false));
                if (field.targets.selected().isEmpty() || field.lookup("#targetChoices")!=null)
                    throw new AssertionError("keyboard selection");
                point(field,centre);
                menu=(javafx.scene.control.ScrollPane)field.lookup("#targetChoices");
                buttons=((javafx.scene.layout.VBox)menu.getContent()).getChildren();
            }
            buttons.stream().map(Button.class::cast).filter(b -> b.getText().equals(other))
                    .findFirst().orElseThrow().fire();
            if (!hero.getText().contains(other) || field.lookup("#targetChoices")!=null) {
                throw new AssertionError("selection");
            }
            if (!first) point(field,centre);
            return null;
        });
        Files.createFile(sync.resolve(login+".picked"));
        until(() -> Files.exists(sync.resolve((first?"Mira":"Robin")+".picked")),"other player ready");
        if (crowd) until(() -> Files.exists(sync.resolve("crowd.left")),"crowd left");
        if (first) {
            fx(() -> {
                var scene=(javafx.scene.SubScene)field.getChildrenUnmodifiable().getFirst();
                var marker=scene.getRoot().lookup("#destination");
                for (double x : new double[]{19,20}) {
                    point(field,field.project(x,15,0));
                    if (!marker.isVisible() || Math.abs(marker.getTranslateX()-x)>.001
                            || !((Label)find("Position")).getText().contains("17,5")) {
                        throw new AssertionError("marker before acknowledgement");
                    }
                }
                return null;
            });
            waitFor("Position","20,0 / 15,0");
        }
        until(() -> field.lookup("#targetChoices")==null && !((Label)field.lookup(".hero")).getText().contains("+1")
                && field.lookupAll(".actor").stream().anyMatch(a -> ((Label)a).getText().startsWith(other)),
                "separated players");
        Files.createFile(sync.resolve(login+".split"));
        until(() -> Files.exists(sync.resolve((first?"Mira":"Robin")+".split")),"both split");
        fx(() -> { field.zoom(-.4); return null; });
        // Both competitors must actually see the shield before the race.
        fx(() -> {
            point(field,field.project(first?13:14,9.5,0));
            return null;
        });
        waitFor("Position",first?"13,0 / 9,5":"14,0 / 9,5");
        String shield=awaitValue(()->field.lookup(".loot-shield") instanceof Label tag && tag.isVisible()
                && tag.getLayoutX()>0?tag.getId().substring(5):null,"shield on screen");
        Files.writeString(sync.resolve(login+".race"),shield);
        String peer=first?"Mira":"Robin";
        until(() -> Files.exists(sync.resolve(peer+".race")) && Files.readString(sync.resolve(peer+".race")).equals(shield),
                "same shield on both screens");
        fx(() -> {
            // The camera can move between observing the key and entering this FX task.
            // Hold both FX queues so neither can apply removal before the other click.
            barrier(sync,login,peer,"aim");
            var tag=field.lookup(".loot-shield");
            if (tag==null || !tag.isVisible() || !tag.getId().substring(5).equals(shield))
                throw new AssertionError("different pickup target");
            var bounds=tag.getBoundsInParent();
            point(field,new javafx.geometry.Point2D(bounds.getCenterX(),bounds.getCenterY()));
            if (field.lookup("#targetChoices")!=null) throw new AssertionError("ambiguous pickup");
            barrier(sync,login,peer,"clicked");
            return null;
        });
        String request=awaitValue(()->{
            var pickup=field.submittedPickup;
            return pickup!=null && shield.equals(pickup.item())?pickup.requestId():null;
        },"pickup submitted");
        Files.writeString(sync.resolve(login+".take"),request);
        until(() -> {
            var path=sync.resolve(peer+".take");
            if (!Files.exists(path)) return false;
            var otherRequest=Files.readString(path);
            return !otherRequest.isBlank() && !request.isBlank() && !otherRequest.equals(request);
        },"two distinct pickup requests");
        until(() -> field.lookup(".loot-shield")==null,"shield claimed");
        // A new inventory ScrollPane attaches its controls during CSS and layout.
        // Removal of the ground label alone does not confirm that the new skin exists.
        var claimed=fx(field::rendered);
        until(()->field.rendered()>=claimed+2,"inventory layout after pickup");
        boolean winner=fx(()->{
            var scene=field.getScene();
            if (field.lookup(".loot-shield")!=null) throw new AssertionError("shield returned");
            return scene.lookup("#equip-"+shield)!=null;
        });
        if (winner) Files.createFile(sync.resolve(login+".winner"));
        System.out.println("Shield in personal inventory after layout: "+winner);
        tactics(field,first,other,sync);
        // Only the meadow hosts the smith. Both maps still exercise group tactics and the shield race.
        if (!crowd && System.getenv("JADV_TEST_FRONTIER")==null) {
            battle(field,first,sync);
            rewards(field,first,sync);
        }
        fx(() -> {
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
        until(()->find("Back")!=null && !find("Back").isDisabled(),"Roster");
        click("Back");
        waitFor("State","Angemeldet");
        submit("Logout",null,null);
        waitFor("Status","Abgemeldet");
    }

    /** @param tools privileged scene
     * @throws Exception on rejected valid drafts */
    private static void studio(javafx.scene.Scene tools) throws Exception {
        fx(()->{
            var bar=(javafx.scene.control.MenuBar)tools.lookup("#gameMenu");
            bar.getMenus().get(1).getItems().stream().filter(i->"view-studio".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        until(()->((ComboBox<?>)tools.lookup("#studioLogic")).getItems().size()==3
                && ((javafx.scene.control.Label)tools.lookup("#studioContracts")).getText().contains("grade=0"),"contracts");
        int count=0;
        for (String id:java.util.List.of("stahl","schmied","lehrling")) {
            fx(()->{
                ((ComboBox<?>)tools.lookup("#studioKind")).getSelectionModel().select(id.equals("stahl")?0:1);
                ((TextField)tools.lookup("#studio-id")).setText(id);
                ((TextField)tools.lookup("#studio-field")).setText("kraft");
                ((TextField)tools.lookup("#studio-value")).setText("5");
                if (id.equals("lehrling")) {
                    ((TextField)tools.lookup("#studio-base")).setText("schmied");
                    ((ComboBox<?>)tools.lookup("#studioMode")).getSelectionModel().select(1);
                    ((ComboBox<?>)tools.lookup("#studioLogic")).getSelectionModel().select(1);
                }
                ((Button)tools.lookup("#studioPut")).fire();
                return null;
            });
            int expected=++count;
            until(()->((javafx.scene.control.ListView<?>)tools.lookup("#studioList")).getItems().size()==expected,id);
        }
        if (!fx(()->((javafx.scene.control.ListView<?>)tools.lookup("#studioList")).getItems().toString().contains("3 (Vorgabe)")))
            throw new AssertionError("behaviour");
        System.out.println("OK: privileged draft with inherited default");
        fx(()->{ ((Button)tools.lookup("#rulesOpen")).fire(); return null; });
        until(()->tools.lookup("#rule-class-mage")!=null,"rules");
        fx(()->{
            ((TextField)tools.lookup("#rule-class-mage")).setText("sword");
            ((Button)tools.lookup("#rulesCheck")).fire();
            return null;
        });
        until(()->((Label)tools.lookup("#studioStatus")).getText().contains("class.mage"),"missing magic weapon");
        fx(()->{
            ((TextField)tools.lookup("#rule-class-mage")).setText("wand");
            ((Button)tools.lookup("#rulesCheck")).fire();
            return null;
        });
        until(()->((Label)tools.lookup("#studioStatus")).getText().contains("Entwurf geprüft"),"corrected package");
        System.out.println("OK: invalid mage equipment rejected and corrected");
        for (String pair:java.util.List.of("Preview:PRIEST","Export:Kopie gespeichert","Compare:Vergleich","Adopt:Importiert")) {
            var step=pair.split(":");
            fx(()->{ ((Button)tools.lookup("#studio"+step[0])).fire(); return null; });
            until(()->((Label)tools.lookup("#studioStatus")).getText().contains(step[1]),pair);
        }
        System.out.println("OK: isolated preview, local compare and adoption");
        fx(()->{ ((Button)tools.lookup("#studioPublish")).fire(); return null; });
        until(()->((Label)tools.lookup("#studioStatus")).getText().contains("Aktiv · Revision 1"),"publish");
        System.out.println("OK: published validated revision");
    }

    /** @param field active character
     * @param tool hidden dock identifier
     * @throws Exception on missing tool */
    private static void openTool(Field field,String tool) throws Exception {
        fx(()->{
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().get(1).getItems().stream().filter(i->("view-"+tool).equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
    }

    /** @param field current scene
     * @param text part of a released event
     * @return matching visible entries */
    private static long count(Field field,String text) {
        return ((javafx.scene.control.ListView<?>)field.getScene().lookup("#battleLines")).getItems().stream()
                .filter(line->line.toString().contains(text)).count();
    }

    /** @param field current scene
     * @param first owner of the single strike
     * @param sync isolated rendezvous
     * @throws Exception on stale detail, missing animation or repeated damage */
    private static void battle(Field field,boolean first,Path sync) throws Exception {
        openTool(field,"battle");
        openTool(field,"battleLog");
        until(()->field.getScene().lookup("#battleStatus") instanceof Label l && l.getText().contains("Leben"),"battle");
        visible("#battleLines");
        if (first) {
            fx(()->{ field.move(new org.jadv.protocol.Point(16.2,15)); return null; });
            waitFor("Position","16,2 / 15,0");
            fx(()->{ field.selectMember(org.jadv.protocol.Game.SMITH); return null; });
            until(()->((Label)field.getScene().lookup("#battleTarget")).getText().contains("Bedrohung"),"smith detail");
            openTool(field,"targets");
            visible("#targetGuard");
            until(()->Files.exists(sync.resolve("watch")),"observer");
            fx(()->{
                if (field.targets.attack()!=0) throw new AssertionError("guard");
                for (String id:new String[]{"#targetGuard","#repeatAttack"})
                    ((javafx.scene.control.CheckBox)field.getScene().lookup(id)).fire();
                ((Button)field.getScene().lookup("#block")).fire();
                return null;
            });
            until(()->Files.exists(sync.resolve("blocked")),"block pose");
            Thread.sleep(800);
            fx(()->{
                ((Button)field.getScene().lookup("#attack")).fire();
                field.selectMember("Falk2");
                return null;
            });
            until(()->count(field,"Trefferwert")==1,"released strike");
            fx(()->{ field.move(new org.jadv.protocol.Point(17.5,15)); return null; });
            waitFor("Position","17,5 / 15,0");
            openTool(field,"battle");
            until(()->field.getScene().lookup("#battleTarget") instanceof Label l && l.getText().isEmpty(),"old target cleared");
            until(()->((Label)field.getScene().lookup("#battleStatus")).getText().contains("Friedlich"),"recovery");
        } else {
            Files.createFile(sync.resolve("watch"));
            until(()->count(field,"Falk2 · Block")>0,"visible block");
            Files.createFile(sync.resolve("blocked"));
            until(()->count(field,"Falk2 · Angriff")>0,"visible attack");
        }
        until(()->count(field,"Drache · Flug")>0,"dragon flight");
        until(()->count(field,"Drache · Landung")>0,"landing");
        fx(()->{
            ((TextField)field.getScene().lookup("#battleFilter")).setText("trefferwert");
            if (count(field,"")!=(first?1:0)) throw new AssertionError("private result");
            return null;
        });
        System.out.println("OK: combat poses, landing and personal filter "+first);
    }

    /** Observe two successful replies. The first could still answer an earlier poll.
     * @param field client showing the private reward window
     * @throws Exception if a fresh confirmed history does not arrive */
    private static void refreshClaims(Field field) throws Exception {
        var updates=new java.util.concurrent.atomic.AtomicInteger();
        javafx.beans.InvalidationListener count=ignored->updates.incrementAndGet();
        var history=fx(()->((javafx.scene.control.ListView<?>)field.getScene().lookup("#rewardHistory")).getItems());
        fx(()->{ history.addListener(count); return null; });
        try { until(()->updates.get()>=2 && !history.isEmpty(),"fresh reward history after return"); }
        finally { fx(()->{ history.removeListener(count); return null; }); }
    }

    /** Return a fallen contributor to play before attempting a personal collection.
     * @param field active client with an earned claim
     * @return whether the character used the level start
     * @throws Exception on missing recovery, an ambiguous offer or lost claims */
    private static boolean recoverContributor(Field field) throws Exception {
        openTool(field,"battle");
        Callable<String> state=()->((Label)field.getScene().lookup("#battleStatus")).getText();
        until(()->state.call().startsWith("Gefallen") || state.call().startsWith("Friedlich"),"combat settled");
        if (fx(state).startsWith("Friedlich")) return false;
        until(()->{
            var offers=(javafx.scene.layout.VBox)field.getScene().lookup("#battleOffers");
            if (offers.isDisabled() || offers.getChildren().isEmpty()) return false;
            var rows=offers.getChildren();
            if (rows.size()!=2 || !(rows.getFirst() instanceof Label label)
                    || !label.getText().startsWith("Rückkehr zum Levelstart"))
                throw new AssertionError("unexpected recovery offer");
            var buttons=(javafx.scene.layout.HBox)rows.getLast();
            var accept=(Button)buttons.getChildren().getFirst();
            if (!accept.getText().equals("Annehmen")) throw new AssertionError("recovery choice");
            accept.fire();
            return true;
        },"return offer after death");
        until(()->state.call().startsWith("Schwäche"),"return accepted");
        waitFor("Position","17,5 / 15,0");
        System.out.println("OK: contributor returned after death");
        return true;
    }

    /** @param field controlling map
     * @param first profile declining equipment
     * @param sync test rendezvous
     * @throws Exception if a group kill is missing or one private filter affects another */
    private static void rewards(Field field,boolean first,Path sync) throws Exception {
        openTool(field,"loot");
        until(()->field.getScene().lookup("#rewardStatus") instanceof Label l && l.getText().contains("Kupfer"),"purse");
        fx(()->{
            var filter=(ComboBox<?>)field.getScene().lookup("#rewardFilter");
            if (filter.getSelectionModel().getSelectedIndex()!=0) throw new AssertionError("foreign preference");
            if (first) filter.getSelectionModel().select(6);
            return null;
        });
        openTool(field,"targets");
        visible("#targetGuard");
        fx(()->{
            var protect=(javafx.scene.control.CheckBox)field.getScene().lookup("#targetGuard");
            var repeat=(javafx.scene.control.CheckBox)field.getScene().lookup("#repeatAttack");
            if (protect.isSelected()) protect.fire();
            if (first && !repeat.isSelected()) repeat.fire();
            field.move(new org.jadv.protocol.Point(16.2,15));
            return null;
        });
        waitFor("Position","16,2 / 15,0");
        if (!first) {
            openTool(field,"skills");
            visible("#skill-1");
        }
        Files.createFile(sync.resolve(first?"fight.a":"fight.b"));
        for (int i=0;i<320 && !Files.exists(sync.resolve(first?"fight.b":"fight.a"));i++) Thread.sleep(100);
        if (!Files.exists(sync.resolve(first?"fight.b":"fight.a"))) throw new AssertionError("partner");
        fx(()->{
            field.selectMember(org.jadv.protocol.Game.SMITH);
            if (field.targets.attack()==0) throw new AssertionError("smith");
            if (first) ((Button)field.getScene().lookup("#attack")).fire();
            return null;
        });
        // The mage's wand is not a melee weapon. Use the learned rank while the warrior attacks.
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(48);
        while (!fx(()->{
            var scene=field.getScene();
            if (!((javafx.scene.control.ListView<?>)scene.lookup("#rewardHistory")).getItems().isEmpty()) return true;
            if (!first && field.targets.attack()!=0) {
                var spell=(Button)scene.lookup("#skill-1");
                if (!spell.getText().contains("Feuerball 1")) throw new AssertionError("mage rank");
                if (!spell.isDisabled()) spell.fire();
            }
            return false;
        })) {
            if (System.nanoTime()>=deadline) throw new AssertionError("missing shared victory");
            Thread.sleep(200);
        }
        var claims=fx(()->java.util.List.copyOf(
                ((javafx.scene.control.ListView<?>)field.getScene().lookup("#rewardItems")).getItems()));
        boolean returned=recoverContributor(field);
        openTool(field,"loot");
        if (returned) refreshClaims(field);
        fx(()->{
            var wallet=((Label)field.getScene().lookup("#rewardStatus")).getText();
            if (!(wallet.startsWith("50 Kupfer") || wallet.startsWith("51 Kupfer"))) throw new AssertionError(wallet);
            var filter=(ComboBox<?>)field.getScene().lookup("#rewardFilter");
            if (filter.getSelectionModel().getSelectedIndex()!=(first?6:0)) throw new AssertionError("preference");
            var pending=((javafx.scene.control.ListView<?>)field.getScene().lookup("#rewardItems")).getItems();
            if (pending.isEmpty() || first && pending.size()!=1 || !claims.equals(pending))
                throw new AssertionError("personal claims lost or changed");
            ((Button)field.getScene().lookup("#collectAll")).fire();
            return null;
        });
        until(()->((javafx.scene.control.ListView<?>)field.getScene().lookup("#rewardItems")).getItems().isEmpty(),"collection");
        openTool(field,"chat");
        until(()->field.getScene().lookup("#chatLines") instanceof javafx.scene.control.ListView<?> log
                && log.getItems().stream().filter(line->line.toString().contains("Belohnung")).count()==2,"group rewards");
        openTool(field,"battle");
        until(()->field.getScene().lookup("#battleStatus") instanceof Label l
                && l.getText().startsWith(returned?"Schwäche":"Friedlich"),"post-combat state");
        System.out.println("OK: shared victory, personal filter and collection "+first);
    }

    /** @param field current field
     * @param first inviting profile
     * @param other exact counterpart
     * @param sync private shared test directory
     * @throws Exception on failed admission or unobserved pin */
    private static void tactics(Field field,boolean first,String other,Path sync) throws Exception {
        fx(()->{
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().get(1).getItems().stream().filter(i->"view-group".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        visible("#groupName");
        if (!first) visible("#group-accept");
        fx(()->{
            ((TextField)field.getScene().lookup("#groupName")).setText(other);
            ((Button)field.getScene().lookup(first?"#group-invite":"#group-accept")).fire();
            return null;
        });
        visible("#group-seat2");
        if (first) fx(()->{
            var p=field.localToScene(field.project(14,11,0));
            field.fireEvent(new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                    p.getX(),p.getY(),p.getX(),p.getY(),javafx.scene.input.MouseButton.PRIMARY,1,
                    true,false,false,false,false,false,false,false,false,true,null));
            return null;
        });
        until(()->field.lookup("#groupPin") instanceof Label pin && pin.isVisible()
                && pin.getText().contains("Falk2"),"group rendezvous");
        if (!first) {
            fx(()->{ ((Button)field.getScene().lookup("#group-follow")).fire(); return null; });
            until(()->((Label)field.getScene().lookup("#following")).getText().contains("aktiv"),"follow");
            Files.createFile(sync.resolve("follow.ready"));
        } else until(()->Files.exists(sync.resolve("follow.ready")),"other following");
        fx(()->{
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().get(1).getItems().stream().filter(i->"view-chat".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        until(()->field.getScene().lookup("#chatBody") instanceof TextField input && !input.isDisabled(),"chat controls");
        fx(()->{
            var input=(TextField)field.getScene().lookup("#chatBody");
            input.requestFocus();
            String camera=((Label)field.getScene().lookup("#cameraStatus")).getText();
            input.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "","",javafx.scene.input.KeyCode.RIGHT,false,false,false,false));
            if (!camera.equals(((Label)field.getScene().lookup("#cameraStatus")).getText()))
                throw new AssertionError("chat moved camera");
            input.setText(first?"Am Brunnen":"Bin bereit");
            input.fireEvent(new javafx.event.ActionEvent());
            return null;
        });
        until(()->((javafx.scene.control.ListView<?>)field.getScene().lookup("#chatLines")).getItems().stream()
                .anyMatch(line->line.toString().contains(first?"Luna1 · Bin bereit":"Falk2 · Am Brunnen")),"group delivery");
        Files.createFile(sync.resolve(first?"chat.a":"chat.b"));
        until(()->Files.exists(sync.resolve(first?"chat.b":"chat.a")),"group receipt");
    }

    /** @throws Exception if camera controls change the character or break projection */
    private static void camera() throws Exception {
        boolean large=System.getenv("JADV_TEST_FRONTIER")!=null;
        var field=fx(() -> (Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        until(() -> field.lookup(".hero") instanceof Label hero && hero.getLayoutX()>0
                && (!large || field.drawn()>0),"visible terrain");
        String before=fx(() -> ((Label)find("Position")).getText());
        fx(() -> {
            for (double zoom : new double[]{.5,1.5}) {
                for (int i=0;i<10;i++) ((Button)field.getScene().lookup(zoom<1?"#minus":"#plus")).fire();
                if (field.magnification()!=zoom) throw new AssertionError("zoom boundary");
                var screen=field.project(17.5,15,0);
                var coords=field.unproject(screen.getX(),screen.getY());
                if (Math.hypot(coords.x()-17.5,coords.y()-15)>.0001) throw new AssertionError("projection");
            }
            field.zoom(Math.log(1/field.magnification()));
            field.pan(large?4096:5,large?4096:2);
            if (large && (field.window().left()!=4000 || !field.window().cells().equals("?".repeat(9216))))
                throw new AssertionError("waiting for remote reply or disclosed unvisited cells");
            return null;
        });
        until(() -> field.camera()!=null && (!large || field.window().left()==4000 && field.drawn()>0),"free pan");
        int remote=fx(field::drawn);
        fx(() -> {
            ((Button)field.getScene().lookup("#follow")).fire();
            if (large && field.window().left()!=0) throw new AssertionError("delayed follow");
            return null;
        });
        until(() -> field.camera()==null && (!large || field.window().left()==0 && field.drawn()>0),"return");
        int home=fx(field::drawn);
        if (!fx(() -> before.equals(((Label)find("Position")).getText())) || home>=9216 || remote>=9216) {
            throw new AssertionError("unexpected movement or window");
        }
        System.out.println("OK: zoom 50/150, projection, free pan and follow, cells "+home+" / "+remote);
    }

    /**
     * @param restarted true to verify persisted arrival in a new server process
     * @throws Exception on missing checkpoints, failed movement or incorrect projection
     */
    private static void journey(boolean restarted) throws Exception {
        click("Figures");
        submit("Select",null,null);
        waitFor("Attributes","Sehstärke 100");
        var field=fx(() -> (Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        until(() -> field.window()!=null && field.drawn()>0,"initial window");
        boolean fresh=System.getenv("JADV_TEST_FRESH")!=null;
        if (!restarted || fresh) {
            fx(() -> {
                var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
                menu.getMenus().get(1).getItems().stream().filter(i->"view-explorer".equals(i.getId()))
                        .findFirst().orElseThrow().fire();
                return null;
            });
        }
        until(()->field.getScene().lookup("#exploration") instanceof javafx.scene.canvas.Canvas canvas
                && canvas.isVisible() && canvas.getWidth()>0,"docked exploration map");
        if (!restarted) {
            fx(() -> {
                ((Button)field.getScene().lookup("#run")).fire();
                return null;
            });
            for (double[] goal : new double[][]{{14.5,20.5},{28.5,9.5},{32.5,19.5},{47.5,23.5},
                    {61.5,15.5},{70.5,15.5},{81.5,19.5},{96.5,14.5},{120.5,15.5}}) {
                double x=goal[0],y=goal[1];
                fx(() -> {
                    var current=field.unproject(field.getWidth()*.5,field.getHeight()*.5);
                    field.pan(x-current.x(),y-current.y());
                    return null;
                });
                until(() -> field.window().left()<=x && field.window().left()+96>x && field.drawn()>0,"next window");
                fx(() -> {
                    if (x==14.5) {
                        var window=field.window();
                        if (window.cells().charAt(20*96+14)!='?') throw new AssertionError("room already visible");
                        var canvas=field.getScene().lookup("#exploration");
                        point(canvas,new javafx.geometry.Point2D(x*2.5,(96-y)*2.5));
                    } else point(field,field.project(x,y,0));
                    var scene=(javafx.scene.SubScene)field.getChildrenUnmodifiable().getFirst();
                    var marker=scene.getRoot().lookup("#destination");
                    if (!marker.isVisible() || Math.hypot(marker.getTranslateX()-x,marker.getTranslateZ()-y)>.001) {
                        throw new AssertionError("incorrect click at "+x+" / "+y);
                    }
                    ((Button)field.getScene().lookup("#follow")).fire();
                    return null;
                });
                String expected=String.format(java.util.Locale.ROOT,"%.1f / %.1f",x,y).replace('.',',');
                waitFor("Position",expected);
                until(() -> !((javafx.scene.SubScene)field.getChildrenUnmodifiable().getFirst()).getRoot()
                        .lookup("#destination").isVisible(),"arrival "+expected);
                System.out.println("OK: reached "+expected+" window="+fx(() -> field.window().left())
                        +" drawn="+fx(field::drawn));
            }
        }
        waitFor("Position","120,5 / 15,5");
        until(() -> field.window().left()>0 && field.drawn()>0,"returned to dragon district");
        until(()->{
            var window=field.window();
            int cave=(19-window.top())*96+81-window.left();
            int here=(15-window.top())*96+120-window.left();
            return window.cells().charAt(cave)=='c' && window.remembered(cave)
                    && window.cells().charAt(here)=='w' && !window.remembered(here);
        },"remembered cave and visible road");
        if (System.getenv("JADV_TEST_SURFACE")!=null) {
            until(()->{
                var map=field.window();
                int at=(15-map.top())*96+83-map.left();
                return map.remembered(at) && map.remembered(at+1) && field.textured()==1
                        && map.cells().charAt(at)==org.jadv.protocol.Surface.FIRST
                        && map.cells().charAt(at+1)==org.jadv.protocol.Surface.FIRST+1;
            },"remembered versions");
            var directory=Path.of(System.getProperty("user.home"),".jadventure","textures");
            try (var files=Files.list(directory)) {
                if (files.filter(p->p.getFileName().toString().endsWith(".png")).count()!=1)
                    throw new AssertionError("image cache");
            }
            System.out.println("OK: two remembered versions, one texture in "+(fresh?"fresh":restarted?"restored":"new")+" profile");
        }
        fx(()->{
            var canvas=(javafx.scene.canvas.Canvas)field.getScene().lookup("#exploration");
            var snapshot=canvas.snapshot(null,null);
            int x=(int)((81.5-field.window().left())*2.5);
            int y=(int)((96-19.5+field.window().top())*2.5);
            int expected=org.jadv.client.terrain.Landscape.grey(org.jadv.client.terrain.Landscape.colour('c'));
            if ((snapshot.getPixelReader().getArgb(x,y)&0xffffff)!=expected)
                throw new AssertionError("incorrect memory shade");
            field.pan(4096,4096);
            if (field.window().left()!=4000 || !field.window().cells().equals("?".repeat(9216)))
                throw new AssertionError("stale window");
            int dark=org.jadv.client.terrain.Landscape.colour('?');
            if ((canvas.snapshot(null,null).getPixelReader().getArgb(x,y)&0xffffff)!=dark)
                throw new AssertionError("stale exploration pixels");
            field.follow();
            var home=field.window();
            int cave=(19-home.top())*96+81-home.left();
            if (!home.remembered(cave) || home.cells().charAt(cave)!='c'
                    || (canvas.snapshot(null,null).getPixelReader().getArgb(x,y)&0xffffff)!=expected)
                throw new AssertionError("local follow lost memory");
            return null;
        });
        System.out.println("OK: remembered cave in "+(fresh?"fresh":restarted?"restored":"new")+" layout");
        fx(() -> {
            var menu=(javafx.scene.control.MenuBar)field.getScene().lookup("#gameMenu");
            menu.getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
        until(()->find("Back")!=null && !find("Back").isDisabled(),"Roster");
        if (fx(()->field.window()!=null || field.textured()!=0)) throw new AssertionError("visit retained");
        click("Back");
        waitFor("State","Angemeldet");
        submit("Logout",null,null);
        waitFor("Status","Abgemeldet");
    }

    /**
     * JADV-61 and JADV-62 in the same authorised session.
     * @param tools wizard scene
     * @param status operator feedback
     * @throws Exception on preview or publication failure
     */
    private static void editor(javafx.scene.Scene tools,Label status) throws Exception {
        fx(()->{
            var bar=(javafx.scene.control.MenuBar)tools.lookup("#gameMenu");
            bar.getMenus().get(1).getItems().stream().filter(i->"view-edits".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        until(()->tools.lookup("#edit-paint")!=null,"editor");
        fx(()->{
            ((TextField)tools.lookup("#wizardX")).setText("64");
            ((TextField)tools.lookup("#wizardY")).setText("15");
            ((Button)tools.lookup("#jump")).fire();
            ((javafx.scene.control.ToggleButton)tools.lookup("#brush-water")).fire();
            for (String step:java.util.List.of("paint","undo","redo"))
                ((Button)tools.lookup("#edit-"+step)).fire();
            ((TextField)tools.lookup("#editNote")).setText("Durchlass");
            ((Button)tools.lookup("#edit-check")).fire();
            return null;
        });
        until(()->status.getText().startsWith("Prüfung erfolgreich"),"preflight");
        fx(()->{ ((Button)tools.lookup("#edit-apply")).fire(); return null; });
        until(()->((Label)tools.lookup("#editSummary")).getText().startsWith("Basis 1 "),"commit");
        fx(()->{ ((Button)tools.lookup("#edit-compare")).fire(); return null; });
        until(()->((javafx.scene.control.TextArea)tools.lookup("#editDiff")).getText().contains("64/15 · = → ~"),"history");
        fx(()->{
            ((javafx.scene.control.CheckBox)tools.lookup("#editReverse")).fire();
            ((TextField)tools.lookup("#editNote")).setText("Wiederherstellung");
            ((Button)tools.lookup("#edit-apply")).fire();
            return null;
        });
        until(()->((Label)tools.lookup("#editSummary")).getText().startsWith("Basis 2 "),"restore");
        System.out.println("OK: editor preview, apply, compare, restore");
    }

    /**
     * JADV-63 and JADV-64. An already running client receives a new type and verified image.
     * @param tools wizard scene
     * @param status operator feedback
     * @param field ordinary viewport
     * @throws Exception on preview, transfer, type resolution or reversal failure
     */
    private static void surfaces(javafx.scene.Scene tools,Label status,Field field) throws Exception {
        Path path=Path.of(System.getProperty("user.home"),"swamp.png");
        var pattern=new java.awt.image.BufferedImage(48,48,java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int j=0;j<48;j++) for (int i=0;i<48;i++)
            pattern.setRGB(i,j,0x354e21+((i*3+j*11)%29)*0x010201);
        javax.imageio.ImageIO.write(pattern,"png",path.toFile());
        var bytes=Files.readAllBytes(path);
        String digest=org.jadv.protocol.Texture.digest(bytes);
        fx(()->{
            ((TextField)tools.lookup("#wizardX")).setText("20");
            ((TextField)tools.lookup("#wizardY")).setText("15");
            ((Button)tools.lookup("#jump")).fire();
            var bar=(javafx.scene.control.MenuBar)tools.lookup("#gameMenu");
            bar.getMenus().get(1).getItems().stream().filter(i->"view-types".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        until(()->tools.lookup("#surface-id")!=null,"type form");
        fx(()->{
            ((TextField)tools.lookup("#surface-id")).setText("swamp");
            ((TextField)tools.lookup("#surface-name")).setText("Sumpf");
            ((TextField)tools.lookup("#surface-description")).setText("Moor am Weg");
            ((TextField)tools.lookup("#surface-speed")).setText("50");
            ((Button)tools.lookup("#surfaceTest")).fire();
            return null;
        });
        until(()->status.getText().equals("Lokale Vorschau"),"plain preview");
        fx(()->{
            ((TextField)tools.lookup("#surface-file")).setText(path.toString());
            ((Button)tools.lookup("#surfaceSubmit")).fire();
            if (!status.getText().contains("Nutzungsrechte")) throw new AssertionError("declaration");
            ((TextField)tools.lookup("#surface-origin")).setText("Eigene Pixel · lokaler Test");
            ((javafx.scene.control.CheckBox)tools.lookup("#surfaceConsent")).fire();
            ((Button)tools.lookup("#surfaceTest")).fire();
            return null;
        });
        until(()->status.getText().equals("Lokale Vorschau"),"image preview");
        fx(()->{ ((Button)tools.lookup("#surfaceSubmit")).fire(); return null; });
        until(()->status.getText().startsWith("Angelegt") && !((ComboBox<?>)tools.lookup("#surfaceList")).getItems().isEmpty(),
                "new terrain type");
        fx(()->{
            ((ComboBox<?>)tools.lookup("#surfaceList")).getSelectionModel().selectFirst();
            ((Button)tools.lookup("#edit-paint")).fire();
            ((TextField)tools.lookup("#editNote")).setText("Sumpf");
            ((Button)tools.lookup("#edit-apply")).fire();
            return null;
        });
        until(()->field.textured()==1 && field.window().cells().charAt(15*96+20)==org.jadv.protocol.Surface.FIRST
                && field.baseColour((char)org.jadv.protocol.Surface.FIRST)==0x526e3b,"ordinary surface");
        var cache=path.resolveSibling(".jadventure/textures/"+digest+".png");
        if (!java.util.Arrays.equals(bytes,Files.readAllBytes(cache))) throw new AssertionError("cache content");
        until(()->((Label)tools.lookup("#editSummary")).getText().startsWith("Basis 3 "),"swamp applied");
        fx(()->{ ((Button)tools.lookup("#edit-compare")).fire(); return null; });
        until(()->!tools.lookup("#editReverse").isDisabled(),"undo available");
        fx(()->{
            ((javafx.scene.control.CheckBox)tools.lookup("#editReverse")).fire();
            ((TextField)tools.lookup("#editNote")).setText("Weg");
            ((Button)tools.lookup("#edit-apply")).fire();
            return null;
        });
        until(()->field.window().cells().charAt(15*96+20)=='w',"weg");
        until(()->((Label)tools.lookup("#editSummary")).getText().startsWith("Basis 4 "),"restored");
        fx(()->{
            ((TextField)tools.lookup("#surface-file")).clear();
            ((TextField)tools.lookup("#surface-speed")).setText("75");
            ((Button)tools.lookup("#surfaceSubmit")).fire();
            return null;
        });
        until(()->((ComboBox<?>)tools.lookup("#surfaceList")).getItems().size()==2,"two versions");
        fx(()->{
            var bar=(javafx.scene.control.MenuBar)tools.lookup("#gameMenu");
            bar.getMenus().get(1).getItems().stream().filter(i->"view-actions".equals(i.getId())).findFirst().orElseThrow().fire();
            return null;
        });
        until(()->tools.lookup("#wizardX")!=null,"target coordinates");
        fx(()->{
            for (int i=0;i<2;i++) {
                ((ComboBox<?>)tools.lookup("#surfaceList")).getSelectionModel().select(i);
                ((TextField)tools.lookup("#wizardX")).setText(Integer.toString(83+i));
                ((Button)tools.lookup("#edit-paint")).fire();
            }
            ((TextField)tools.lookup("#editNote")).setText("Zwei Versionen");
            ((Button)tools.lookup("#edit-apply")).fire();
            return null;
        });
        until(()->((Label)tools.lookup("#editSummary")).getText().startsWith("Basis 5 "),"two placements");
        System.out.println("OK: terrain preview, declaration, upload, patch, cache and reversal "+digest);
    }

    /**
     * JADV-59 and JADV-60 with live web revocation.
     * @throws Exception on access, layout, isolation or transport failures
     */
    private static void wizard() throws Exception {
        var denied=new org.jadv.protocol.AccountPacket(1,org.jadv.protocol.AccountPacket.VERSION,"error",
                "","","","","Eingang ausgelastet.",false,false,false,org.jadv.protocol.Roster.EMPTY,null,null);
        if (!"Eingang ausgelastet.".equals(Login.disableFailure(denied)))
            throw new AssertionError("editor refusal hidden");
        click("Figures");
        submit("Select",null,null);
        waitFor("Attributes","Sehstärke 100");
        var scene=fx(()->Window.getWindows().getFirst().getScene());
        var field=fx(()->(Field)scene.lookup("#field"));
        var menu=fx(()->((javafx.scene.control.MenuBar)scene.lookup("#gameMenu")).getMenus().getFirst().getItems().get(1));
        until(()->field.window()!=null && field.drawn()>0,"initial game");
        if (fx(menu::isVisible)) throw new AssertionError("ordinary user");
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        Files.createFile(sync.resolve("grant"));
        until(menu::isVisible,"grant");
        var before=fx(field::window);
        fx(()->{ menu.fire(); return null; });
        until(()->Window.getWindows().size()==2,"wizard window");
        var tools=fx(()->Window.getWindows().getLast().getScene());
        var list=fx(()->(javafx.scene.control.ListView<?>)tools.lookup("#wizardList"));
        var status=fx(()->(Label)tools.lookup("#wizardStatus"));
        until(()->!list.getItems().isEmpty(),"entries");
        if (System.getenv("JADV_TEST_STUDIO")!=null) {
            studio(tools);
        } else {
        fx(()->{
            ((TextField)tools.lookup("#wizardSearch")).setText("dragon");
            if (list.getItems().size()!=1) throw new AssertionError("search");
            list.getSelectionModel().selectFirst();
            ((Button)tools.lookup("#seek")).fire();
            ((Button)tools.lookup("#loadAll")).fire();
            return null;
        });
        until(()->((Label)tools.lookup("#wizardProgress")).getText().startsWith("256 / 256"),"full load");
        if (!fx(()->before.equals(field.window()) && field.camera()==null)) throw new AssertionError("map leak");
        fx(()->{
            ((TextField)tools.lookup("#wizardX")).setText("-1");
            ((Button)tools.lookup("#createItem")).fire();
            return null;
        });
        until(()->"Ungültiger Ablageort.".equals(status.getText()),"invalid target");
        fx(()->{
            ((TextField)tools.lookup("#wizardX")).setText("19");
            ((TextField)tools.lookup("#wizardY")).setText("15");
            ((Button)tools.lookup("#createItem")).fire();
            return null;
        });
        until(()->status.getText().startsWith("Gespeichert"),"create item");
        fx(()->{
            ((TextField)tools.lookup("#wizardSearch")).setText(status.getText().split(" · ")[1]);
            return null;
        });
        until(()->list.getItems().size()==1,"created item");
        fx(()->{
            list.getSelectionModel().selectFirst();
            ((Button)tools.lookup("#removeItem")).fire();
            return null;
        });
        until(()->list.getItems().isEmpty(),"removed item");
        editor(tools,status);
        surfaces(tools,status,field);
        }
        fx(()->{
            menu.fire();
            if (!menu.isDisable()) throw new AssertionError("disable still in flight");
            menu.fire();
            if (Window.getWindows().size()!=1) throw new AssertionError("premature wizard reopening");
            return null;
        });
        until(()->Window.getWindows().size()==1 && status.getText().isEmpty()
                && menu.isVisible() && !menu.isDisable() && menu.getText().equals("Magiermodus"),"mode off and new grant available");
        if (!Files.isRegularFile(ToolLayout.WIZARD.file())) throw new AssertionError("wizard layout");
        fx(()->{ menu.fire(); return null; });
        until(()->Window.getWindows().size()==2,"wizard reopened");
        var restored=fx(()->(javafx.scene.control.ListView<?>)Window.getWindows().getLast().getScene().lookup("#wizardList"));
        until(()->!restored.getItems().isEmpty(),"fresh overview");
        Files.createFile(sync.resolve("revoke"));
        until(()->!menu.isVisible() && Window.getWindows().size()==1 && restored.getItems().isEmpty(),"revocation");
        if (!fx(()->before.equals(field.window()))) throw new AssertionError("personal terrain");
        fx(()->{
            ((javafx.scene.control.MenuBar)scene.lookup("#gameMenu")).getMenus().getFirst().getItems().getFirst().fire();
            return null;
        });
        until(()->find("Back")!=null && !find("Back").isDisabled(),"Roster");
        click("Back");
        waitFor("State","Angemeldet");
        submit("Logout",null,null);
        waitFor("Status","Abgemeldet");
    }

    /**
     * @param address endpoint
     * @param scenario initial admin, registration or returning user
     * @param login test identity
     * @throws Exception on control failure
     */
    private static void check(String address,String scenario,String login) throws Exception {
        String password = System.getenv("JADV_TEST_SECRET");
        String next = System.getenv("JADV_TEST_NEXT");
        until(()->find("Login")!=null && !find("Login").isDisabled(),"Login form");
        if (scenario.equals("errors")) {
            fx(()->{ ClientStateCheck.run(); return null; });
            for (String endpoint:java.util.List.of("broken","ws://127.0.0.1:65536",address)) {
                fx(()->{
                    ((ComboBox<?>)find("Server")).getEditor().setText(endpoint);
                    ((TextField)find("Name")).setText(login);
                    return null;
                });
                submit("Login",password,null);
                try {
                    waitFor("State","Angemeldet");
                    throw new AssertionError("Unexpected sign-in");
                } catch (AssertionError rejected) {
                    String kind=endpoint.equals(address)?"connection":"address";
                    if (!("Login rejected: "+kind).equals(rejected.getMessage())) throw rejected;
                }
                if (!fx(()->((TextField)find("Password")).getText().isEmpty())) throw new AssertionError("Password");
            }
            return;
        }
        if (scenario.equals("return")) {
            until(() -> address.equals(((ComboBox<?>)find("Server")).getEditor().getText()),"server history");
        }
        fx(() -> {
            var editor = ((ComboBox<?>)find("Server")).getEditor();
            if (!scenario.equals("return")) editor.setText(scenario.equals("new") ? "broken" : address);
            ((TextField)find("Name")).setText(login);
            return null;
        });
        if (scenario.equals("new")) {
            fx(()->{ namesakes(); return null; });
            submit("Login",password,null);
            waitFor("Status","Serveradresse prüfen");
            fx(() -> { ((ComboBox<?>)find("Server")).getEditor().setText(address); return null; });
            submit("Register",password,null);
            waitFor("Status","Konto erstellt");
            submit("Login","incorrect-password",null);
            waitFor("Status","fehlgeschlagen");
        }
        if (scenario.equals("blocked")) {
            submit("Register",password,null);
            waitFor("Status","Registrierung geschlossen");
            submit("Login",password,null);
            waitFor("Status","fehlgeschlagen");
            return;
        }
        submit("Login",password,null);
        if (scenario.equals("take")) {
            waitFor("Status","Übernahme");
            submit("Cancel",null,null);
            waitFor("Status","Abgemeldet");
            submit("Login",password,null);
            waitFor("Status","Übernahme");
            submit("Take",null,null);
        }
        waitFor("State",scenario.equals("admin")?"Einmalpasswort":"Angemeldet");
        switch (scenario) {
            case "load" -> { measure(); return; }
            case "wizard" -> { wizard(); return; }
            case "journey","arrival" -> {
                journey(scenario.equals("arrival"));
                return;
            }
            case "group" -> {
                if (System.getenv("JADV_TEST_EXCHANGE")!=null) exchange(login);
                else group(login);
                return;
            }
            case "hold", "take", "resume", "deadline", "suspend" -> {
                Path sync = Path.of(System.getenv("JADV_TEST_SYNC"));
                Files.createFile(sync.resolve(scenario));
                if (scenario.equals("resume")) {
                    waitFor("Status","wiederhergestellt");
                    submit("Logout",null,null);
                    waitFor("Status","Abgemeldet");
                } else {
                    waitFor("Status",scenario.equals("deadline") ? "Frist abgelaufen" : "erneut anmelden");
                    if (!fx(() -> find("Login") != null)) throw new AssertionError("login missing");
                }
                return;
            }
        }
        if (scenario.equals("admin") && fx(() -> find("Figures")!=null)) throw new AssertionError("mandatory change");
        if (!scenario.equals("return")) {
            submit("Change",password,next);
            waitFor("Status","Passwort geändert");
        }
        if (!login.equals("admin")) figures(login,scenario.equals("new"));
        if (login.equals("Mira") && System.getenv("JADV_TEST_COUNTER_SECRET")!=null)
            CounterCheck.run(address);
        submit("Logout",null,null);
        waitFor("Status","Abgemeldet");
    }

    /** Exercise the real JavaFX list and double-click actions with two personal
     * namesakes, a borrowed replacement, the smith and equipped ammunition. */
    private static void namesakes() {
        var hello=new Welcome(Game.VERSION,Game.CONTENT,"Ada","meadow","drachenwiese","Probe",
                java.util.UUID.randomUUID(),null,Game.ACCOUNT_TYPES);
        var field=new Field(hello,command->{ throw new AssertionError(command); },false);
        try {
            var sheet=new Controls.Sheet(hello,command->{ throw new AssertionError(command); });
            var empty=java.util.Set.<String>of();
            var me=new Actor("Ada",1,1,0,"idle",0,java.util.Set.of("stock","weapon"),null);
            var one=new Actor("Wache",3,1,0,"idle",0,empty,null,7,0);
            var two=new Actor("Wache",3,1,0,"idle",0,empty,null,8,0);
            var donor=new Actor("Wache",3,1,0,"idle",0,empty,null,0,0,9);
            var smith=new Actor(Game.SMITH,4,1,0,"idle",0,empty,null,10,1);
            var actions=new java.util.ArrayList<String>();
            field.address=actions::add;
            field.speak=()->actions.add("talk");
            for (var peer:java.util.List.of(two,donor)) {
                var frame=new Frame(1,java.util.List.of(me,one,peer,smith),java.util.Map.of(),
                        java.util.Map.of("stock","arrow","weapon","staff"),empty,"walk","","",java.util.Map.of("stock",39));
                field.targets.update(frame.actors());
                sheet.show(frame,me);
                var pieces=sheet.equipment.lookupAll(".item").stream().map(Label.class::cast).map(Label::getText).toList();
                if (java.util.Collections.frequency(pieces,"Stab")!=2 || !pieces.contains("Pfeil × 39"))
                    throw new AssertionError("equipment "+pieces);
                var rows=sheet.surroundings;
                if (rows.getSelectionModel().getSelectedIndex()!=-1 || rows.getItems().size()!=3
                        || rows.getItems().get(1).equals(rows.getItems().get(2))) throw new AssertionError(rows.getItems());
                rows.getSelectionModel().select(0);
                sheet.choose(field,false);
                field.activate();
                rows.getSelectionModel().select(1);
                sheet.choose(field,false);
                if (!field.targets.key().equals(one.key())) throw new AssertionError("first row");
                field.activate();
                rows.getSelectionModel().select(2);
                sheet.choose(field,false);
                if (!field.targets.key().equals(peer==donor?"":two.key())) throw new AssertionError("second row");
            }
            if (!actions.equals(java.util.List.of("talk","Wache","talk","Wache"))) throw new AssertionError(actions);
            System.out.println("OK: namesakes, borrowed replacement, smith, address and ammunition");
        } finally { field.stop(); }
    }

    /** Sample visible rendering for the same duration as the simulated connections.
     * @throws Exception when a load window never opens or loses its player */
    private static void measure() throws Exception {
        click("Figures");
        submit("Select",null,null);
        waitFor("Attributes","Sehstärke 100");
        var field=fx(() -> (Field)Window.getWindows().getFirst().getScene().lookup("#field"));
        until(() -> field.window()!=null && field.rendered()>1,"active game view");
        Path sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        // Measure the first visible pulse after a matched command before starting the load window.
        for (double x:new double[]{16.5,17.5}) {
            fx(()->{ field.move(new org.jadv.protocol.Point(x,15)); return null; });
            until(()->field.renderedMove()>0,"confirmed movement on screen");
            System.out.println("visibleMoveNs="+fx(field::renderedMove));
        }
        Files.createFile(sync.resolve("visible"));
        long deadline=System.nanoTime()+240_000_000_000L;
        while (!Files.exists(sync.resolve("begin"))) {
            if (System.nanoTime()-deadline>=0) throw new AssertionError("no measurements");
            Thread.sleep(25);
        }
        int seconds=PollWindow.duration();
        deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds+60L);
        var rates=new java.util.ArrayList<Double>();
        var ages=new java.util.ArrayList<Long>();
        long initial=fx(field::rendered), start=System.nanoTime();
        long count=initial, previous=start;
        long duration=TimeUnit.SECONDS.toNanos(seconds);
        boolean moving="move".equals(System.getenv("JADV_TEST_WORKLOAD"));
        int submitted=0,confirmed=0,hidden=0,unfocused=0,minimized=0;
        var stage=fx(()->(javafx.stage.Stage)field.getScene().getWindow());
        while (previous-start<duration) {
            if (moving && previous-start>=TimeUnit.SECONDS.toNanos(3L*submitted)) {
                if (submitted>0 && fx(field::renderedMove)>0) confirmed++;
                double x=(submitted++%2==0?16.5:18.5);
                fx(()->{ field.move(new org.jadv.protocol.Point(x,15)); return null; });
            }
            long until=PollWindow.nextReading(previous-start,duration);
            TimeUnit.NANOSECONDS.sleep(until-(System.nanoTime()-start));
            long next=fx(field::rendered), now=System.nanoTime();
            rates.add(1e9*(next-count)/(now-previous));
            ages.add(fx(field::age));
            if (!fx(stage::isShowing)) hidden++;
            if (!fx(stage::isFocused)) unfocused++;
            if (fx(stage::isIconified)) minimized++;
            previous=now;
            count=next;
        }
        if (moving) {
            if (fx(field::renderedMove)>0) confirmed++;
            System.out.println("visibleInputs planned="+(seconds/3)+" sent="+submitted+" rendered="+confirmed);
        }
        System.out.println("window hidden="+hidden+" unfocused="+unfocused+" minimized="+minimized
                +" under60="+rates.stream().filter(value->value<60).count());
        System.out.printf(java.util.Locale.ROOT,"FPS mean=%.2f min=%.2f max=%.2f samples=%d seconds=%.3f%n",
                1e9*(count-initial)/(previous-start),
                java.util.Collections.min(rates),java.util.Collections.max(rates),rates.size(),(previous-start)/1e9);
        System.out.println("display unavailable="+ages.stream().filter(value->value<0).count()
                +" age=["+PollWindow.distribution(ages.stream().filter(value->value>=0).toList())+"]");
        while (!Files.exists(sync.resolve("done"))) {
            if (System.nanoTime()-deadline>=0) throw new AssertionError("test timed out");
            Thread.sleep(25);
        }
    }
}
