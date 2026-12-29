package org.jadv.client;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import javax.imageio.ImageIO;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.*;

/** Authored settlements and the private soup quest in the ordinary native account client. */
public final class M1NativeCheck extends StoryCheck {
    /** Stable bundled soup quest. */
    private static final String SOUP="a1180000-0000-4000-8000-000000000032";
    /** Private directory created by the native runner for this evidence. */
    private final Path evidence=Path.of(System.getenv("JADV_TEST_M1_EVIDENCE"));
    /** A fresh visit registers, while a reopened visit signs in again. */
    private final boolean fresh="fresh".equals(System.getenv("JADV_TEST_M1_STAGE"));
    /** Current test route for local diagnostics and captures. */
    private final String district=leader?"alderwell":"clayspear";
    /** Body form selected through the ordinary roster. */
    private final BodyForm form=leader?BodyForm.HUMAN_FEMALE:BodyForm.ORC_MALE;
    /** Test-only phase data, shared across restarts without sharing authentication state. */
    private final Path checkpoint=folder.getParent().resolve(district+"-quest");

    /** @param args isolated local account runner arguments */
    private M1NativeCheck(String[] args) { super(args); }

    /** @param args local address, disposable profile root and visitor role */
    public static void main(String[] args) { new M1NativeCheck(args).startWindow(); }

    /** Exercise both starting districts and resume each visitor's private quest after a real server restart. */
    @Override void scenario() throws Exception {
        connect();
        marker("entered");
        if (fresh) {
            capture("settlement");
            var cook=cook(Actor.QuestHint.OFFER);
            capture("quest-offer");
            acceptSoup(cook);
            await("active cook marker",s->actingCook(s)!=null && actingCook(s).questHint()==Actor.QuestHint.ACTIVE);
            capture("quest-active");
            readJournal();
            var initial=rendered(()->chapter(app.getAccount().getSession()));
            var run=text(initial,"run");
            String details=text(initial,"label");
            require(details.contains("Auftraggeber:") && details.contains("0/10") && details.contains("75 EP · 10 Kupfer"),
                    "journal details");
            click(Tool.JOURNAL,"pin",run);
            await("persistent pin",s->s.story()!=null && s.story().pinned(run));
            arrange(Tool.PINS);
            capture("pinned-journal");
            travel(new Point(leader?45.0:75.0,54.5),"hare meadow approach");
            await("visible live hare",s->hare(s)!=null);
            capture("hare");
            travel(cookApproach(),"return to settlement");
            Files.writeString(checkpoint,run);
            marker("accepted-pinned");
            run(AccountSession::leave);
            await("departure",s->s.page()==Page.ROSTER);
        } else {
            var run=Files.readString(checkpoint);
            readJournal();
            await("personal pin restored",s->s.story()!=null && s.story().pinned(run)
                    && chapter(s)!=null && text(chapter(s),"label").contains("0/10") && near(s,cookApproach()));
            capture("reopened-journal");
            marker("reopened-pin");
            merchant();
            danger();
        }
    }

    /** Register on the first process or sign in again with an isolated ordinary profile. */
    private void connect() throws Exception {
        openEntry();
        String login=leader?"AlderProbe":"ClayProbe";
        String password=System.getenv("JADV_TEST_SECRET");
        if (fresh) {
            run(s->s.enter(url,login,password,true));
            await("register",s->s.page()==Page.ENTRY && s.status().contains("Konto erstellt"));
        }
        run(s->s.enter(url,login,password,false));
        await("login",s->s.page()==Page.ACCOUNT);
        run(AccountSession::list);
        await("roster",s->s.page()==Page.ROSTER);
        if (fresh) {
            run(s->s.create(leader?"Lea":"Runa",form.race(),"mage",form));
            await("create",s->s.page()==Page.ROSTER && s.roster().heroes().size()==1);
        }
        run(s->s.select(s.roster().heroes().getFirst().id()));
        await("select",s->s.page()==Page.ROSTER && s.roster().selected()!=null);
        run(s->s.join(""));
        await("authored world",s->s.world()!=null && s.roster().level().equals(leader?
                "authored-0ae55775-95a5-5730-93e8-abb1c10b09ef":"authored-01449905-061d-53d5-8b33-3b15dc7a4d66")
                && self(s)!=null && self(s).form()==form && !s.wizardAvailable());
        run(s->desk().visit().actions().perform(Tools.Action.RUN));
        await("running gait confirmed",s->s.world()!=null && s.world().patch()!=null
                && "run".equals(s.world().frame().gait()));
    }

    /** @param hint current private progression marker @return only the personally identified local cook */
    private Actor cook(Actor.QuestHint hint) throws Exception {
        travel(cookApproach(),"cook approach");
        await("private cook marker",s->actingCook(s)!=null && actingCook(s).questHint()==hint);
        return rendered(()->actingCook(app.getAccount().getSession()));
    }

    /** @return same safe point for the initial conversation and the ordinary saved departure */
    private Point cookApproach() { return new Point(leader?28.0:92.0,60.5); }

    /** @param session ordinary account @return the released local cook, or null */
    private static Actor actingCook(AccountSession session) { return service(session,Actor.ServiceRole.COOK); }

    /** @param actor originally observed local cook offering the soup quest */
    private void acceptSoup(Actor actor) throws Exception {
        arrange(Tool.STORY);
        run(s->desk().visit().actions().openService(actor));
        await("cook offers choice",s->s.story()!=null && s.story().offer()!=null
                && "menu".equals(text(s.story().offer(),"state"))
                && rows(s.story().offer(),"rows").stream().anyMatch(row->"accept".equals(text(row,"id"))));
        String menu=rendered(()->text(app.getAccount().getSession().story().offer(),"key"));
        click(Tool.STORY,"preview",menu+"/accept");
        await("visible choice preview",s->s.story()!=null && s.story().offer()!=null
                && "preview".equals(text(s.story().offer(),"state")) && "accept".equals(text(s.story().offer(),"id")));
        var terms=rendered(()->app.getAccount().getSession().story().offer());
        click(Tool.STORY,"confirm",text(terms,"key"));
        await("visible choice receipt",s->s.story()!=null && s.story().receipt()==null
                && s.story().offer()==null && !s.story().busy() && s.story().dialogueStatus().equals(text(terms,"message")));
    }

    /** Open the rendered book and await the personalized quest branch. */
    private void readJournal() throws Exception {
        arrange(Tool.JOURNAL);
        run(s->s.story(data("action","journal","page",0)));
        await("loaded private journal",s->chapter(s)!=null);
    }

    /** @param session verified viewer @return closest living identified hare */
    private static Actor hare(AccountSession session) {
        var player=self(session);
        return player==null?null:actors(session).stream().filter(a->a.animal()==AnimalAppearance.HARE && a.harmfulTarget())
                .min(Comparator.comparingDouble(a->Math.hypot(player.x()-a.x(),player.y()-a.y()))).orElse(null);
    }

    /** Open a real merchant and verify the character-specific released upgrades and prices. */
    private void merchant() throws Exception {
        travel(new Point(leader?20.5:99.5,60.5),"merchant approach");
        await("merchant personally known",s->service(s,Actor.ServiceRole.MERCHANT)!=null);
        var contact=rendered(()->service(app.getAccount().getSession(),Actor.ServiceRole.MERCHANT));
        arrange(Tool.MARKET);
        run(s->desk().visit().actions().openService(contact));
        await("personal priced upgrades",s->s.merchant()!=null && text(s.merchant(),"message").contains("0 Kupfer")
                && rows(s.merchant(),"offers").stream().anyMatch(row->row.containsFields("improvement")
                && index(row,"itemLevel")==1 && text(row,"label").contains("Zauberstab") && text(row,"label").contains("6 Kupfer"))
                && rows(s.merchant(),"offers").stream().anyMatch(row->row.containsFields("reason") && index(row,"itemLevel")==2
                && text(row,"label").contains("Zauberstab") && text(row,"reason").contains("Stufe 2")));
        var upgrade=rendered(()->rows(app.getAccount().getSession().merchant(),"offers").stream()
                .filter(row->row.containsFields("reason") && index(row,"itemLevel")==2
                && text(row,"label").contains("Zauberstab")).findFirst().orElseThrow());
        click(Tool.MARKET,"select",text(upgrade,"id"));
        run(s->{ desk().visit().forms().getCart().scroll(-128); desk().redraw(); });
        capture("merchant");
        marker("priced-offers");
    }

    /** Capture a live recognized hostile animal and its native danger ring. */
    private void danger() throws Exception {
        run(s->{
            var desk=desk();
            desk.getTools().hide(Tool.MARKET);
            desk.releaseChanged();
            var viewport=desk.getTools().world();
            desk.camera().zoom(-5,viewport.x()+viewport.width()/2.0,Desk.BAR+viewport.y()+viewport.height()/2.0);
            desk.redraw();
        });
        double roadside=leader?20.5:99.5;
        double meadow=leader?77.5:42.5;
        for (int step=0;step<=5;step++) {
            double east=roadside+(meadow-roadside)*step/5;
            travel(new Point(east,63.5),"road to the hunting ground");
        }
        for (double south:new double[]{74.5,84.5,91.5,97.5}) {
            travel(new Point(meadow,south),"wolf country approach");
            if (rendered(()->hostileWolf(app.getAccount().getSession()))) {
                capture("hostile-wolf");
                marker("hostile-ring");
                return;
            }
        }
        capture("no-wolf-diagnostic");
        throw new AssertionError("hostile wolf personally known");
    }

    /** @param session personally authenticated visitor @return whether the danger ring has a live recognized source */
    private static boolean hostileWolf(AccountSession session) {
        return actors(session).stream().anyMatch(actor->actor.animal()==AnimalAppearance.WOLF
                && actor.reference()>0 && actor.attitude()<0 && actor.inspection()!=null);
    }

    /** @param destination safe ordinary walk goal @param step diagnostic without account data */
    private void travel(Point destination,String step) throws Exception {
        var origin=rendered(()->self(app.getAccount().getSession()));
        long retryAt=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        var retried=new java.util.concurrent.atomic.AtomicBoolean();
        run(s->desk().visit().move(destination,false));
        try {
            await(step,s->{
                if (near(s,destination)) return true;
                var own=self(s);
                if (origin!=null && own!=null && own.target()==null && Math.hypot(own.x()-origin.x(),own.y()-origin.y())<.05
                        && System.nanoTime()>=retryAt && retried.compareAndSet(false,true)) {
                    // A first click sent before the visit has consumed its initial releases may need to be repeated.
                    desk().visit().move(destination,false);
                    marker("movement-reissued");
                }
                return false;
            });
        } catch (AssertionError incomplete) {
            capture("travel-diagnostic");
            var status=rendered(()->{
                var s=app.getAccount().getSession();
                var own=self(s);
                return own==null?"no personal frame":"position="+new Point(own.x(),own.y())+
                        " target="+own.target()+" gait="+s.world().frame().gait()+" notice="+s.world().frame().notice();
            });
            throw new AssertionError(step+" · "+status,incomplete);
        }
    }

    /** @param session ordinary account @param destination expected settled position @return exact stop on the confirmed view */
    private static boolean near(AccountSession session,Point destination) {
        var own=self(session);
        return own!=null && own.target()==null && Math.hypot(own.x()-destination.x(),own.y()-destination.y())<.35;
    }

    /** @param session ordinary account @return only the current authenticated renderer rows */
    private static List<Actor> actors(AccountSession session) {
        return session.world()==null || session.world().frame()==null?List.of():session.world().frame().actors();
    }

    /** @param session ordinary account @return current self actor */
    private static Actor self(AccountSession session) {
        return actors(session).stream().filter(actor->actor.observation()==0).findFirst().orElse(null);
    }

    /** @param session ordinary account @param role authored service @return personally granted live reference */
    private static Actor service(AccountSession session,Actor.ServiceRole role) {
        return actors(session).stream().filter(actor->actor.serviceRole()==role && actor.reference()>0).findFirst().orElse(null);
    }

    /** @param session ordinary account @return private book release */
    private static Struct book(AccountSession session) { return session.story()==null?null:session.story().book(); }

    /** @param session ordinary account @return private soup chapter */
    private static Struct chapter(AccountSession session) {
        var book=book(session);
        return book==null?null:rows(book,"chapters").stream().filter(row->text(row,"story").equals(SOUP)).findFirst().orElse(null);
    }

    /** @param label page or world state photographed from the actual launcher backbuffer */
    private void capture(String label) throws Exception {
        rendered(()->{
            var context=app.getContext();
            int width=context.getFramebufferWidth(),height=context.getFramebufferHeight();
            var bytes=ByteBuffer.allocateDirect(width*height*4);
            app.getRenderer().readFrameBuffer(null,bytes);
            var pixels=new int[width*height];
            for (int y=height-1;y>=0;y--) for (int x=0;x<width;x++) pixels[y*width+x]=bytes.getInt()>>>8;
            var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            image.setRGB(0,0,width,height,pixels,0,width);
            require(java.util.Arrays.stream(pixels).distinct().limit(40).count()==40,"nonempty native raster");
            require(ImageIO.write(image,"png",evidence.resolve(district+"-"+label+".png").toFile()),"native png written");
            return null;
        });
    }

    /** @param step bounded progress label without private account data */
    private void marker(String step) { System.out.println("M1_NATIVE "+district+" "+step); }

    /** @param condition expected application result @param message bounded test step */
    private static void require(boolean condition,String message) { if (!condition) throw new AssertionError(message); }
}
