package org.jadv.client;

import com.google.protobuf.Struct;
import com.jme3.system.lwjgl.LwjglWindow;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.content.exchange.ContentPackage;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.wizard.WizardCanvas;
import org.jadv.client.wizard.WizardSurface;
import org.jadv.client.wizard.WizardVisit;
import org.jadv.client.wizard.WizardWindow;
import org.jadv.client.wizard.authoring.WizardWorldExchange;
import org.jadv.client.wizard.authoring.WizardWorldSession;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Game;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowID;
import static org.lwjgl.sdl.SDLVideo.SDL_RaiseWindow;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** A native world publication from a disposable H2 world, with a second ordinary wizard writing concurrently. */
public final class WizardWorldWindowCheck extends AccountWindowCheck {
    private static final String QUEST="Kitchen/Soup",LOCAL="Suppe aus dem Offlineentwurf",LIVE="Suppe aus der Serveränderung";
    private static final String LIVE_EN="This English change was made on the server";
    private int window;
    private int capturedX=-1,capturedY;

    private WizardWorldWindowCheck(String[] args) { super(args); }

    /** @param args ordinary loopback endpoint, private fixture folder and the role first */
    public static void main(String[] args) { new WizardWorldWindowCheck(args).startWindow(); }

    @Override void scenario() throws Exception {
        openEntry();
        run(session->session.enter(url,"test-editor",password("test-editor"),false));
        await("wizard account",session->session.page()==AccountSession.Page.ACCOUNT && !session.mandatory());
        run(AccountSession::list);
        await("wizard roster",session->session.page()==AccountSession.Page.ROSTER);
        run(session->session.create("Weltredaktion","human","warrior"));
        await("wizard created",session->session.page()==AccountSession.Page.ROSTER && session.roster().heroes().size()==1);
        run(session->session.select(session.roster().heroes().getFirst().id()));
        await("wizard selected",session->session.page()==AccountSession.Page.ROSTER && session.roster().selected()!=null);
        run(session->session.join(""));
        await("wizard play",session->session.world()!=null && session.wizardAvailable());
        long game=rendered(()->((LwjglWindow)app.getContext()).getWindowHandle());
        rendered(()->SDL_RaiseWindow(game));
        int gameId=rendered(()->SDL_GetWindowID(game));
        if (!awaitFocus(game)) {
            rendered(()->{
                ((LwjglWindow)app.getContext()).registerSdlEventListener(event->lockedDesktop(event,game,gameId));
                return null;
            });
            System.out.println("NATIVE_WORLD operating own SDL surface without foreground OS focus");
        }
        key(gameId,SDLK_F10,0);
        waitFor("wizard surface",()->observed(()->surface()!=null));
        long surface=rendered(()->(long)field(surface(),"handle"));
        window=rendered(()->SDL_GetWindowID(surface));
        rendered(()->SDL_RaiseWindow(surface));
        awaitFocus(surface);
        click(rendered(()->canvas().worldButton()));
        System.out.println("NATIVE_WORLD wizard-opened");
        var exported=folder.resolve("author-base");
        export(exported);
        var baseline=ContentPackage.snapshot(exported,Map.of());
        var original=quest(baseline);
        var offline=WorldDocuments.fromPackage(exported,folder.resolve("working-draft"),Map.of());
        var local=offline.document(original.id()).orElseThrow().data();
        local.withObject("name").put("de",LOCAL);
        local.putObject("description").put("de","Ein eigenständiger Offlinezusatz.");
        require(offline.edit(original.id(),local),"offline edit");
        offline.save();
        System.out.println("NATIVE_WORLD base-exported offline-saved");

        try (var connection=new AccountConnection(AccountConnection.endpoint(url))) {
            var hello=connection.send("hello");
            require("ready".equals(hello.operation()),"peer hello");
            var login=connection.send("login","test-player-2",password("test-player-2"),"","");
            require("account".equals(login.operation()) && login.wizard(),"independent wizard");
            var roster=connection.send("create",Roster.command("Weltpruefung","human",null).choose("warrior")).roster();
            require(roster.heroes().size()==1,"peer actor");
            require("roster".equals(connection.send("enter",Roster.command("","",roster.heroes().getFirst().id())
                    .choose("warrior")).operation()),"peer entered");
            require("wizard".equals(connection.wizard(data("action","enable")).operation()),"peer wizard enable");
            require(head(connection).equals(baseline.edition().fingerprint()),"offline save changed live head");
            var parallel=WorldDocuments.fromPackage(exported,folder.resolve("parallel-draft"),Map.of());
            var serverData=parallel.document(original.id()).orElseThrow().data();
            serverData.withObject("name").put("de",LIVE).put("en",LIVE_EN);
            require(parallel.edit(original.id(),serverData),"peer edit");
            parallel.save();
            var payload=WizardWorldExchange.load(parallel.root(),exported,null);
            var proposal=request(connection,"preview","transfer",upload(connection,payload));
            confirmPeer(connection,proposal);
            var secondHead=head(connection);
            require(!baseline.edition().fingerprint().equals(secondHead),"server head did not advance");

            compare(offline.root(),exported);
            waitFor("one real contest",()->state(model->model.comparison()!=null && model.comparison().unresolved()==1
                    && !model.busy() && model.comparePage().rows().size()==1));
            for (String side:java.util.List.of("base","current","incoming")) {
                click("value-"+side);
                String value=switch (side) {
                    case "base" -> original.data().path("name").path("de").asText();
                    case "current" -> LIVE;
                    default -> LOCAL;
                };
                waitFor("exact "+side,()->state(model->model.value()!=null && model.value().side().equals(side)
                        && model.value().value().contains(value)));
            }
            capture("world-conflict");
            require(observed(()->canvas().worldControl("compare-apply")==null),"unresolved compare accepted");
            click("choose-incoming");
            waitFor("choice recorded",()->state(model->model.comparison()!=null && model.choicesOutstanding()==0 && !model.busy()));
            click("compare-apply");
            waitFor("preview checked",()->state(model->model.preview()!=null && !model.busy()));
            click("preview-confirm");
            waitFor("explicit confirmation",()->controlReady("decision-accept"));
            require(secondHead.equals(head(connection)),"confirmation prompt published early");
            capture("world-confirm");
            confirmAfterPrompt("world confirmed");
            click("world-files");
            var combined=folder.resolve("author-combined");
            export(combined);
            var merged=quest(ContentPackage.snapshot(combined,Map.of())).data();
            require(LOCAL.equals(merged.path("name").path("de").asText()),"resolved title");
            require(LIVE_EN.equals(merged.path("name").path("en").asText()),"parallel English change");
            require(merged.path("description").path("de").asText().contains("Offlinezusatz"),"independent offline description");
            System.out.println("NATIVE_WORLD reviewed both branches and published combined content");

            click("world-status");
            click("status-refresh");
            waitFor("release groups",()->state(model->!model.history().rows().isEmpty() && !model.busy()));
            click("status-active");
            waitFor("effective definitions",()->state(model->!model.definitions().rows().isEmpty() && !model.busy()));
            capture("world-status");
            long originalRevision=baseline.edition().definitions().getFirst().revision();
            fill("rollback-revision",Long.toString(originalRevision));
            long rollbackStarted=System.nanoTime();
            click("rollback");
            waitFor("rollback proposal",()->state(model->model.preview()!=null && !model.busy()));
            System.out.println("NATIVE_WORLD rollback-preview-ms="+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-rollbackStarted));
            var beforeRollback=head(connection);
            click("preview-confirm");
            waitFor("rollback confirmation",()->controlReady("decision-accept"));
            require(beforeRollback.equals(head(connection)),"rollback prompt published early");
            confirmAfterPrompt("rollback confirmed");
            click("world-files");
            var restored=folder.resolve("author-restored");
            export(restored);
            var snapshot=ContentPackage.snapshot(restored,Map.of());
            require(snapshot.edition().definitions().getFirst().revision()>originalRevision,"rollback revision");
            require(quest(snapshot).data().path("name").equals(original.data().path("name")),"rollback restored exact title");
            require(offline.document(original.id()).orElseThrow().data().path("name").path("de").asText().equals(LOCAL),
                    "rollback touched local draft");
            System.out.println("NATIVE_WORLD rollback new revision preserved local draft");
        }
        checkInvalidPathAndWithdrawal(offline.root(),exported);
    }

    private void checkInvalidPathAndWithdrawal(Path working,Path exported) throws Exception {
        click("world-files");
        fill("draft-source",folder.resolve("missing-draft").toString());
        fill("base-source","");
        click("compare-start");
        waitFor("native path error",()->state(model->!model.busy() && model.notice().contains("missing-draft")));
        capture("world-file-error");
        System.out.println("NATIVE_WORLD invalid local path shown");
        compare(working,exported);
        waitFor("revocable review",()->state(model->model.comparison()!=null && !model.busy()));
        click("compare-apply");
        waitFor("checked revocable release preview",()->state(model->model.preview()!=null && model.canConfirm() && !model.busy()));
        Files.createFile(folder.resolve("revoke"));
        waitFor("privileged window withdrawn",()->observed(()->surface()==null));
        await("ordinary play now",session->!session.wizardAvailable() && session.world()!=null);
        System.out.println("NATIVE_WORLD authority withdrawal at checked release preview retained ordinary play");
    }

    private void confirmAfterPrompt(String step) throws Exception {
        for (int attempt=0;attempt<5;attempt++) {
            click("decision-accept");
            waitFor(step,()->state(model->!model.busy() && (model.notice().contains("bestätigt")
                    || model.notice().contains("Status vor erneuter Bestätigung"))));
            if (state(model->model.notice().contains("bestätigt"))) return;
            click("world-status");
            click("status-refresh");
            waitFor("head checked after temporary service refusal",()->state(model->!model.busy() && model.canConfirm()));
            click("world-preview");
            click("preview-confirm");
        }
        throw new AssertionError(step);
    }

    private void compare(Path draft,Path basis) throws Exception {
        click("world-files");
        fill("draft-source",draft.toString());
        fill("base-source",basis.toString());
        click("compare-start");
    }

    private void export(Path destination) throws Exception {
        fill("export-target",destination.toString());
        click("export");
        waitFor("checked complete export",()->Files.isRegularFile(destination.resolve("Manifest.json")));
        require(Files.isRegularFile(destination.resolve("Manifest.json")),
                "export refused "+rendered(()->model().notice()));
    }

    private String password(String account) {
        try {
            Path access=Path.of(System.getenv("JADV_WORLD_ACCESS"));
            return Game.JSON.readTree(Files.readAllBytes(access)).valueStream()
                    .filter(row->account.equals(row.path("name").asText())).findFirst().orElseThrow().path("password").asText();
        } catch (IOException failure) { throw new IllegalStateException("test account file missing",failure); }
    }

    private static WorldProject.Definition quest(ContentPackage.Snapshot snapshot) throws IOException {
        return WorldProject.fromDefinitions(snapshot.edition().definitions()).resolve(WorldProject.Kind.QUESTS,QUEST).definition();
    }

    private static String head(AccountConnection connection) throws IOException { return text(request(connection,"status","offset",0),"base"); }

    private static String upload(AccountConnection connection,WizardWorldExchange.Upload payload) throws IOException {
        var start=request(connection,"begin","base",payload.base());
        String key=text(start,"transfer");
        int limit=Math.min(3000,index(start,"partLimit"));
        for (int offset=0;offset<payload.size();) {
            var part=payload.part(offset,limit);
            var answer=request(connection,"part","transfer",key,"offset",offset,"part",part);
            offset+=part.getBytes(StandardCharsets.UTF_8).length;
            require(index(answer,"offset")==offset,"peer upload acknowledgement");
        }
        return key;
    }

    private static void confirmPeer(AccountConnection connection,Struct preview) throws Exception {
        var body=data("action","world-release","mode","confirm","base",text(preview,"base"),
                "preview",text(preview,"preview"),"remove",false);
        for (int attempt=0;attempt<8;attempt++) {
            var answer=connection.wizard(body);
            if (answer.special()!=null && "confirmed".equals(text(answer.special(),"mode"))) return;
            require("Dienst nicht verfügbar.".equals(answer.message()),"independent release");
            require(head(connection).equals(text(preview,"base")),"peer head after transient refusal");
            Thread.sleep(25L+7L*attempt);
        }
        throw new AssertionError("independent release stayed paused");
    }

    private static Struct request(AccountConnection connection,String mode,Object... args) throws IOException {
        var fields=new Object[args.length+4];
        fields[0]="action";fields[1]="world-release";fields[2]="mode";fields[3]=mode;
        System.arraycopy(args,0,fields,4,args.length);
        var response=connection.wizard(data(fields));
        require(response.special()!=null && !"error".equals(text(response.special(),"mode")),"peer release "+mode);
        return response.special();
    }

    private void waitFor(String step,BooleanSupplier condition) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(185);
        do {
            if (condition.getAsBoolean()) return;
            Thread.sleep(25);
        } while (System.nanoTime()<end);
        String note=observed(()->surface()!=null && field(canvas(),"worldStudio")!=null)?rendered(()->model().notice()):"";
        throw new AssertionError(step+" · "+note);
    }

    private boolean state(java.util.function.Predicate<WizardWorldSession> condition) {
        return observed(()->condition.test(model()));
    }

    private boolean controlReady(String id) { return observed(()->canvas().worldControl(id)!=null); }
    /** A locked host can render the actual windows while its login screen keeps physical focus. */
    private boolean awaitFocus(long handle) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        do {
            if (nativeFocused(handle)) return true;
            Thread.sleep(25);
        } while (System.nanoTime()<end);
        return false;
    }

    /**
     * Exercise the same SDL input queue and canvas on a host without physical window focus.
     * Only the two native fixture windows are routed here. WizardWindow and AccountSession retain authority.
     */
    private void lockedDesktop(SDL_Event event,long game,int gameId) {
        try {
            var wizard=(WizardWindow)field(app,"wizard");
            int id=event.window().windowID();
            var view=surface();
            if (view==null) {
                if (id==gameId && SDL_GetKeyboardFocus()!=game && event.type()==SDL_EVENT_KEY_DOWN
                        && event.key().key()==SDLK_F10 && !event.key().repeat() && app.getAccount()!=null)
                    wizard.toggle(app.getAccount());
                return;
            }
            long nativeHandle=(long)field(view,"handle");
            var visit=(WizardVisit)field(wizard,"visit");
            if (id!=view.id() || SDL_GetKeyboardFocus()==nativeHandle || app.getAccount()==null
                    || !app.getAccount().getSession().owns(visit)) return;
            var canvas=(WizardCanvas)field(view,"canvas");
            switch (event.type()) {
                case SDL_EVENT_MOUSE_BUTTON_DOWN -> {
                    if (event.button().button()==SDL_BUTTON_LEFT) {
                        capturedX=(int)event.button().x();
                        capturedY=(int)event.button().y();
                    }
                }
                case SDL_EVENT_MOUSE_BUTTON_UP -> {
                    int x=(int)event.button().x(),y=(int)event.button().y();
                    if (event.button().button()==SDL_BUTTON_LEFT && capturedX>=0
                            && Math.abs(x-capturedX)<=6 && Math.abs(y-capturedY)<=6 && canvas.click(x,y)) wizard.requestClose();
                    capturedX=-1;
                }
                case SDL_EVENT_KEY_DOWN -> canvas.editorKey(event.key().key(),event.key().mod());
                case SDL_EVENT_TEXT_INPUT,SDL_EVENT_TEXT_EDITING -> canvas.editorText(event);
                default -> { }
            }
            var stamp=WizardSurface.class.getDeclaredField("stamp");
            stamp.setAccessible(true);
            stamp.setLong(view,-1);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Fixture SDL window changed",failure);
        }
    }

    private boolean nativeFocused(long handle) { return observed(()->SDL_GetKeyboardFocus()==handle); }

    private boolean observed(java.util.concurrent.Callable<Boolean> read) {
        try { return rendered(read); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    private WizardSurface surface() throws ReflectiveOperationException {
        return (WizardSurface)field(field(app,"wizard"),"surface");
    }
    private WizardCanvas canvas() throws ReflectiveOperationException {
        return (WizardCanvas)field(surface(),"canvas");
    }
    private WizardWorldSession model() throws ReflectiveOperationException {
        return (WizardWorldSession)field(field(canvas(),"worldStudio"),"model");
    }
    private static Object field(Object owner,String name) throws ReflectiveOperationException {
        Field member=owner.getClass().getDeclaredField(name);
        member.setAccessible(true);
        return member.get(owner);
    }

    private void fill(String id,String value) throws Exception {
        click(id);
        key(window,SDLK_A,SDL_KMOD_CTRL);
        if (value.isEmpty()) {
            key(window,SDLK_BACKSPACE,0);
            waitFor("native clear "+id,()->observed(()->input(id).value().isEmpty()));
            return;
        }
        var nativeText=memUTF8(value);
        try {
            rendered(()->{
                try (var event=SDL_Event.calloc()) {
                    event.type(SDL_EVENT_TEXT_INPUT).text().windowID(window).text(nativeText);
                    require(SDL_PushEvent(event),"SDL text input");
                }
                return null;
            });
            waitFor("native text "+id,()->observed(()->value.equals(input(id).value())));
        } finally { memFree(nativeText); }
    }

    private EntryField input(String id) throws ReflectiveOperationException {
        return (EntryField)((Map<?,?>)field(field(canvas(),"worldStudio"),"fields")).get(id);
    }

    private void click(String id) throws Exception {
        waitFor(id,()->controlReady(id));
        click(rendered(()->canvas().worldControl(id)));
    }

    private void click(Rectangle control) throws Exception {
        rendered(()->{
            for (int type:new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN,SDL_EVENT_MOUSE_BUTTON_UP}) try (var event=SDL_Event.calloc()) {
                event.type(type).button().windowID(window).button((byte)SDL_BUTTON_LEFT)
                        .x((int)control.getCenterX()).y((int)control.getCenterY());
                require(SDL_PushEvent(event),"SDL pointer input");
            }
            return null;
        });
        rendered(()->null);
    }

    private void key(int id,int key,int modifier) throws Exception {
        rendered(()->{
            try (var event=SDL_Event.calloc()) {
                event.type(SDL_EVENT_KEY_DOWN).key().windowID(id).key(key).mod((short)modifier).down(true);
                require(SDL_PushEvent(event),"SDL key input");
            }
            return null;
        });
    }

    private void capture(String label) throws Exception {
        rendered(()->null);
        rendered(()->{
            var image=(BufferedImage)field(surface(),"image");
            require(image!=null && ImageIO.write(image,"png",folder.resolve(label+".png").toFile()),"native surface evidence");
            return null;
        });
    }

    private static void require(boolean condition,String failure) { if (!condition) throw new AssertionError(failure); }
}
