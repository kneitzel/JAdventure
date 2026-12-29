package org.jadv.client;

import com.google.protobuf.Struct;
import java.nio.file.Files;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.ScrollableToolForm;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.terrain.Point;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;

/** JADV-119–121, JADV-123. Two real windows with private choices and shared discovery. */
public class StoryCheck extends AccountWindowCheck {
    /** Setup with a disposable profile for one authenticated visitor.
     * @param args isolated endpoint, directory and role
     */
    StoryCheck(String[] args) { super(args); }

    /** Start one of the coordinated native account windows.
     * @param args isolated endpoint, directory and role
     */
    public static void main(String[] args) { new StoryCheck(args).startWindow(); }

    /** Compare a shared clue and two personal branches, then finish a daily task and re-enter.
     * @throws Exception on absent access, incorrect privacy or window failure
     */
    @Override void scenario() throws Exception {
        enter("mage");
        approach();
        party();
        arrange(Tool.STORY);
        var draft = preview("accept");
        click(Tool.STORY, "dismiss", draft);
        await("cancel choice", s -> s.story() != null && s.story().offer() == null);
        choose("accept");
        signal("accepted");
        if (leader) choose("clue");
        signal("shared");
        choose(leader ? "letter" : "help");
        arrange(Tool.JOURNAL);
        String ownPhase = leader ? "smith" : "mill";
        await("personal branch", s -> chapter(s, "finde_bauer", ownPhase) != null);
        var chapter = rendered(() -> chapter(app.getAccount().getSession(), "finde_bauer", ownPhase));
        String run = text(chapter, "run");
        click(Tool.JOURNAL, "pin", run);
        await("pinned objective", s -> s.story() != null && s.story().pinned(run));
        signal("branches");
        if (leader) daily();
        run(AccountSession::leave);
        await("left world", s -> s.page() == Page.ROSTER && s.story() == null);
        run(s -> s.join(""));
        await("admitted again", s -> s.world() != null && desk().camera() != null);
        arrange(Tool.JOURNAL);
        await("branch restored", s -> chapter(s, "finde_bauer", ownPhase) != null && !s.story().pinned(run));
        if (leader) await("proof restored", s -> chapter(s, "eicheln", "closed") != null
                && text(s.story().book(), "factions").contains("Ruf 20"));
        run(AccountSession::leave);
        await("departure", s -> s.page() == Page.ROSTER);
    }

    /** Move to a legal visible contact by the normal visit route.
     * @throws Exception on failed approach or missing speaker
     */
    final void approach() throws Exception {
        var target = new Point(leader ? 17.8 : 18.2, 15.5);
        run(s -> desk().visit().move(target, false));
        await("farmer contact", s -> s.world() != null && org.jadv.protocol.connection.AccountConnection.storyContact(s.world(), false) != null
                && s.world().frame().actors().stream().anyMatch(a -> a.observation() == 0 && a.target() == null
                && Math.hypot(a.x() - target.x(), a.y() - target.y()) < .1));
    }

    /** Form a two-person group through its ordinary account controls.
     * @throws Exception if a group request is rejected
     */
    private void party() throws Exception {
        arrange(Tool.GROUP);
        await("party ready", s -> s.group() != null);
        signal("nearby");
        if (leader) {
            run(s -> {
                if (!s.social(data("action", "invite", "name", "Luna"))) throw new AssertionError("invite");
            });
        } else {
            await("incoming invitation", s -> s.group() != null && !rows(s.group(), "offers").isEmpty());
            keys(org.lwjgl.sdl.SDLKeycode.SDLK_TAB, org.lwjgl.sdl.SDLKeycode.SDLK_TAB,
                    org.lwjgl.sdl.SDLKeycode.SDLK_TAB, org.lwjgl.sdl.SDLKeycode.SDLK_TAB,
                    org.lwjgl.sdl.SDLKeycode.SDLK_RETURN);
        }
        await("party formed", s -> s.group() != null && rows(s.group(), "members").size() == 2);
    }

    /** Request a menu and navigate to one exact optional response.
     * @param option observed choice identifier
     * @return the preview token selected in this window
     * @throws Exception on incomplete or wrong dialogue
     */
    private String preview(String option) throws Exception {
        click(Tool.STORY, "open", "");
        await("dialogue menu", s -> s.story() != null && s.story().offer() != null
                && "menu".equals(text(s.story().offer(), "state"))
                && rows(s.story().offer(), "rows").stream().anyMatch(row -> option.equals(text(row, "id"))));
        String menu = rendered(() -> text(app.getAccount().getSession().story().offer(), "key"));
        click(Tool.STORY, "preview", menu + "/" + option);
        await("dialogue preview", s -> s.story() != null && s.story().offer() != null
                && "preview".equals(text(s.story().offer(), "state"))
                && option.equals(text(s.story().offer(), "id")));
        return rendered(() -> text(app.getAccount().getSession().story().offer(), "key"));
    }

    /** Approve the exact displayed condition without replaying it.
     * @param option selected dialogue choice
     * @throws Exception on missing confirmation or unexpected authority
     */
    final void choose(String option) throws Exception {
        String token = preview(option);
        click(Tool.STORY, "confirm", token);
        await("choice confirmed", s -> s.story() != null && s.story().receipt() == null
                && s.story().dialogueStatus().startsWith("Bestätigt · "));
    }

    /** Gather two acorns, deliver a partial task, finish it and claim the original sale-independent reward.
     * @throws Exception on wrong revision, inventory or reward
     */
    private void daily() throws Exception {
        click(Tool.JOURNAL, "daily", "eicheln");
        await("daily accepted", s -> chapter(s, "eicheln", "acorns") != null);
        changeDaily("gather", "acorns", "Eichel dieses Durchlaufs gefunden");
        changeDaily("gather", "acorns", "Eichel dieses Durchlaufs gefunden");
        changeDaily("deliver", "acorns", "Abgegeben · 2");
        await("partial delivery", s -> chapter(s, "eicheln", "acorns") != null
                && text(chapter(s, "eicheln", "acorns"), "label").contains("2/3"));
        changeDaily("gather", "acorns", "Eichel dieses Durchlaufs gefunden");
        changeDaily("deliver", "acorns", "Abgegeben · 1");
        await("reward unlocked", s -> chapter(s, "eicheln", "reward") != null);
        changeDaily("coins", "reward", "Abgeschlossen · 20 Kupfer");
        await("daily recorded", s -> chapter(s, "eicheln", "closed") != null
                && text(s.story().book(), "daily").equals("no"));
    }

    /** Click an active chapter row with its current run and revision.
     * @param mode visible delivery verb
     * @param phase current chapter phase
     * @param feedback exact expected receipt
     * @throws Exception on missing row or unsettled receipt
     */
    private void changeDaily(String mode, String phase, String feedback) throws Exception {
        await("daily chapter", s -> chapter(s, "eicheln", phase) != null);
        var run = rendered(() -> chapter(app.getAccount().getSession(), "eicheln", phase));
        click(Tool.JOURNAL, mode, text(run, "run") + "/" + text(run, "revision"));
        await("daily receipt", s -> s.story() != null && s.story().receipt() == null && s.story().book() != null
                && feedback.equals(s.story().journalStatus()));
    }

    /** Read this visitor's own chapter only.
     * @param session controlling account
     * @param story story identifier
     * @param phase expected current chapter type
     * @return matching private row, or null until confirmed
     */
    static Struct chapter(AccountSession session, String story, String phase) {
        var current = session.story();
        var book = current == null ? null : current.book();
        if (book == null) return null;
        return rows(book, "chapters").stream().filter(row -> story.equals(text(row, "story")) && phase.equals(text(row, "phase")))
                .findFirst().orElse(null);
    }

    /** Wait for the other real window at a named step.
     * @param step public fixture marker
     * @throws Exception on registration failure or missing peer
     */
    private void signal(String step) throws Exception {
        Files.createFile(folder.resolve(step + (leader ? "-first" : "-second")));
        await("peer step", s -> Files.isRegularFile(folder.resolve(step + (leader ? "-second" : "-first"))));
    }

    /** Leave one active tool unobscured in the SDL window.
     * @param tool selected tool
     * @throws Exception on native window failure
     */
    final void arrange(Tool tool) throws Exception {
        open(tool);
        run(s -> {
            var desk = desk();
            for (var tab : Tool.values()) if (tab != tool) desk.getTools().hide(tab);
            desk.getTools().dock(tool, Tools.Dock.RIGHT);
            desk.releaseChanged();
        });
        open(tool);
    }

    /** Use the rendered control's hit box and the app's logical SDL pointer conversion.
     * @param tool selected view
     * @param action visible button verb
     * @param key exact selected proposal or row
     * @throws Exception on missing button or render failure
     */
    final void click(Tool tool, String action, String key) throws Exception {
        run(s -> {
            for (int i = 0; i < 128; i++) form(tool).scroll(-1);
            desk().redraw();
        });
        for (int i = 0; i < 128; i++) {
            boolean hit = rendered(() -> {
                var session = app.getAccount().getSession();
                if (switch (tool) {
                    case MARKET -> session.cartBusy();
                    case WORKSHOP -> session.workshop().busy();
                    default -> session.story().busy();
                }) return false;
                var form = form(tool);
                var bounds = form.bounds(action, key);
                if (bounds == null) {
                    form.scroll(1);
                    desk().redraw();
                    return false;
                }
                var settings = app.getContext().getSettings();
                float x = (bounds.x() + bounds.width() * .5f) * settings.getWindowWidth() / desk().width();
                float y = (Desk.BAR + bounds.y() + bounds.height() * .5f) * settings.getWindowHeight()
                        / (desk().height() + Desk.BAR);
                try (var event = SDL_Event.calloc()) {
                    event.type(SDL_EVENT_MOUSE_BUTTON_DOWN).button().x(x).y(y).button((byte) 1).down(true);
                    app.getAccount().workspace(event);
                    event.type(SDL_EVENT_MOUSE_BUTTON_UP).button().down(false);
                    app.getAccount().workspace(event);
                }
                return true;
            });
            if (hit) return;
        }
        throw new AssertionError("missing story control " + action);
    }
    /** Find the active form used for the same native click path.
     * @param tool selected story or trade tool
     * @return form handling the published control
     */
    private ScrollableToolForm form(Tool tool) {
        var forms = desk().visit().forms();
        return switch (tool) {
            case MARKET -> forms.getCart();
            case WORKSHOP -> forms.getWorkshop();
            default -> forms.getStory().get(tool);
        };
    }
}
