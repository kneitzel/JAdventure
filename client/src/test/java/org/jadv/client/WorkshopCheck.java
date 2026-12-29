package org.jadv.client;

import java.nio.file.Files;
import org.jadv.client.session.VisitWorkshop;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;

/** JADV-76, JADV-114 and JADV-115 in two ordinary native account windows. */
public final class WorkshopCheck extends AccountWindowCheck {
    /** Prepare one isolated native game account.
     * @param args endpoint, shared directory and participant role */
    private WorkshopCheck(String[] args) { super(args); }

    /** Exercise the native smith and workshop controls.
     * @param args selected disposable scenario */
    public static void main(String[] args) { new WorkshopCheck(args).startWindow(); }

    /** Compare personalised offers, then restore occupation history after a fresh login.
     * @throws Exception on native input, authentication or an unexpected result */
    @Override void scenario() throws Exception {
        enter("warrior");
        arrive(leader?new Point(15.5,16.3):new Point(16.5,16.3));
        arrange();
        click("talk-menu","");
        await("initial offer",s -> s.workshop().dialogue()!=null && offered(s,"talk") && !offered(s,"special"));
        if (leader) {
            click("talk",rendered(() -> text(app.getAccount().getSession().workshop().dialogue(),"ticket"))+"/talk");
            await("introduced",s -> offered(s,"special"));
            Files.writeString(folder.resolve("smith-known"),"known");
            click("menu","");
            await("initial workshop",s -> s.workshop().menu()!=null);
            click("train",station());
            await("training",s -> s.workshop().status().contains("Grundausbildung"));
            click("menu","");
            await("trained",s -> s.workshop().menu()!=null && VisitWorkshop.flag(s.workshop().menu(),"trained"));
            click("study",station());
            await("learned",s -> s.workshop().status().contains("Kurzschwert gelernt"));
            click("menu","");
            await("recipe restored",s -> s.workshop().menu()!=null && VisitWorkshop.flag(s.workshop().menu(),"studied"));
            click("gather",station()+"/ore");
            await("preparation",s -> s.workshop().working());
            click("cancel","");
            await("cancelled",s -> !s.workshop().working() && s.workshop().status().contains("Abgebrochen"));
            click("menu","");
            await("workshop restored",s -> s.workshop().menu()!=null);
            click("gather",station()+"/ore");
            await("gathered",s -> s.workshop().status().contains("Gewonnen"));
            click("menu","");
            await("gathering history",s -> s.workshop().menu()!=null
                    && rows(s.workshop().menu(),"jobHistory").stream().anyMatch(x -> text(x,"line").contains("Gewonnen")));
            click("preview",station());
            await("missing ingredients",s -> !s.workshop().busy() && s.workshop().preview()==null
                    && s.workshop().status().contains("Material fehlt"));
            run(AccountSession::leave);
            await("departure",s -> s.page()==Page.ROSTER);
            run(AccountSession::logout);
            await("sign out",s -> s.page()==Page.ENTRY);
            run(s -> s.enter(url,"Robin",System.getenv("JADV_TEST_SECRET"),false));
            await("sign in again",s -> s.page()==Page.ACCOUNT);
            run(AccountSession::list);
            await("saved roster",s -> s.page()==Page.ROSTER && s.roster().heroes().size()==1);
            run(s -> s.select(s.roster().heroes().getFirst().id()));
            await("saved figure",s -> s.roster().selected()!=null);
            run(s -> s.join(""));
            await("return",s -> s.world()!=null && desk().camera()!=null);
            arrive(new Point(15.5,16.3));
            arrange();
            click("menu","");
            await("personal progress",s -> s.workshop().menu()!=null && VisitWorkshop.flag(s.workshop().menu(),"studied")
                    && rows(s.workshop().menu(),"jobHistory").stream().anyMatch(x -> text(x,"line").contains("Gewonnen")));
        } else {
            await("separate introduction",s -> Files.exists(folder.resolve("smith-known")));
            click("talk-menu","");
            await("private offers",s -> s.workshop().dialogue()!=null && offered(s,"talk") && !offered(s,"special"));
            click("menu","");
            await("private training",s -> s.workshop().menu()!=null
                    && !VisitWorkshop.flag(s.workshop().menu(),"trained") && rows(s.workshop().menu(),"jobHistory").isEmpty());
        }
        run(AccountSession::leave);
        await("departure",s -> s.page()==Page.ROSTER);
    }

    /** Find only an action explicitly offered to the active visitor.
     * @param session this window's session
     * @param action controlled operation name
     * @return whether the offer is present */
    private static boolean offered(AccountSession session,String action) {
        var menu=session.workshop().dialogue();
        return menu!=null && rows(menu,"offers").stream().anyMatch(row -> action.equals(text(row,"action")));
    }

    /** Approach a permitted place beside the smith.
     * @param point nearby distinct destination
     * @throws Exception on movement failure */
    private void arrive(Point point) throws Exception {
        run(s -> desk().visit().move(point,false));
        await("arrival",s -> s.world()!=null && s.world().frame().actors().stream().anyMatch(a -> a.observation()==0
                && a.target()==null && Math.hypot(a.x()-point.x(),a.y()-point.y())<.06));
    }

    /** Keep the native workshop large and visible for click verification.
     * @throws Exception on a missing tool */
    private void arrange() throws Exception {
        open(Tool.WORKSHOP);
        run(s -> {
            for (var tab:Tool.values()) if (tab!=Tool.WORKSHOP) desk().getTools().hide(tab);
            desk().getTools().dock(Tool.WORKSHOP,Tools.Dock.RIGHT);
            desk().releaseChanged();
        });
        open(Tool.WORKSHOP);
    }

    /** @return original server station identifier
     * @throws Exception if the menu disappeared */
    private String station() throws Exception {
        return rendered(() -> text(app.getAccount().getSession().workshop().menu(),"station"));
    }

    /** Navigate to the published native control and click its actual hit region.
     * @param action displayed operation
     * @param key exact published key
     * @throws Exception if the required control cannot be operated */
    private void click(String action,String key) throws Exception {
        run(s -> {
            for (int i=0;i<100;i++) desk().visit().forms().getWorkshop().scroll(-1);
            desk().redraw();
        });
        for (int i=0;i<100;i++) {
            boolean found=rendered(() -> {
                var panel=desk().visit().forms().getWorkshop();
                var box=panel.bounds(action,key);
                if (box==null) {
                    panel.scroll(1);
                    desk().redraw();
                    return false;
                }
                var settings=app.getContext().getSettings();
                float x=(box.x()+box.width()*.5f)*settings.getWindowWidth()/desk().width();
                float y=(Desk.BAR+box.y()+box.height()*.5f)*settings.getWindowHeight()/(desk().height()+Desk.BAR);
                for (int type:new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN,SDL_EVENT_MOUSE_BUTTON_UP}) {
                    try (var event=org.lwjgl.sdl.SDL_Event.calloc()) {
                        event.type(type).button().button((byte)SDL_BUTTON_LEFT).clicks((byte)1).x(x).y(y);
                        app.getAccount().workspace(event);
                    }
                }
                return true;
            });
            if (found) return;
        }
        throw new AssertionError("workshop control");
    }
}
