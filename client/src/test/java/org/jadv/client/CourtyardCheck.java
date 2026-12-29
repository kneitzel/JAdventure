package org.jadv.client;

import java.nio.file.Files;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.QuestFlower;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;

/** P162. The published courtyard through two ordinary account views on one isolated server. */
public final class CourtyardCheck extends StoryCheck {
    /** Original key position before the group door. */
    private static final Point KEY = new Point(9.5, 7.5);
    /** First personal flower, observed concurrently by both visitors. */
    private static final Point FLOWER = new Point(13.5, 7.5);
    /** Field edge on the approach between the entrance and both rooms. */
    private static final String DOOR = "verliestuer";

    /** @param args isolated endpoint, directory and role */
    private CourtyardCheck(String[] args) { super(args); }

    /** @param args isolated endpoint, directory and role */
    public static void main(String[] args) { new CourtyardCheck(args).startWindow(); }

    /** @throws Exception on failed admission, visibility, controls, item exchange or personal progress */
    @Override void scenario() throws Exception {
        signIn();
        move(leader ? new Point(17.5, 20) : new Point(18.5, 20));
        joinParty();
        travel("hof");
        move(leader ? new Point(9.5, 11.5) : new Point(17.5, 12.5));
        travel("hof-verlies");
        meetAtDoor();
        acceptFlowers();
        together("tasks");
        if (leader) {
            String key = rendered(() -> item(app.getAccount().getSession().world().frame(), "ornate-key", KEY));
            ground(KEY, 0);
            await("key picked up", s -> s.world().frame().inventory().contains(key));
            move(new Point(10.43, 7.5));
            ground(new Point(11, 7.5), .64);
            await("key consumed and door open", s -> door(s) != null && !door(s).blocksMovement()
                    && !door(s).blocksSight() && !s.world().frame().inventory().contains(key));
        }
        await("shared door open", s -> door(s) != null && !door(s).blocksMovement() && !door(s).blocksSight());
        move(new Point(12.5, 7.5));
        await("shared milestone", s -> s.story() != null && s.story().book() != null
                && rows(s.story().book(), "milestones").stream().anyMatch(stage ->
                        DOOR.equals(text(stage, "id")) && stage.getFieldsOrThrow("done").getBoolValue()));
        ownFlower();
        open(Tool.LOOT);
        await("personal stage claim", s -> {
            var view = s.rewards(0, false, false);
            return view != null && view.view() != null && rows(view.view(), "items").size() == (leader ? 1 : 0);
        });
        together("claim");
        run(AccountSession::leave);
        await("departure", s -> s.page() == Page.ROSTER);
    }

    /** @throws Exception when the actual account controller fails to enter a fresh visit */
    private void signIn() throws Exception {
        openEntry();
        run(s -> s.enter(url, leader ? "Robin" : "Mira", System.getenv("JADV_TEST_SECRET"), false));
        await("login", s -> s.page() == Page.ACCOUNT);
        run(AccountSession::list);
        await("roster", s -> s.page() == Page.ROSTER && s.roster().heroes().size() == 1);
        run(s -> s.select(s.roster().heroes().getFirst().id()));
        await("selected", s -> s.roster().selected() != null);
        run(s -> s.join(""));
        await("meadow", s -> s.page() == Page.WORLD && s.world() != null && desk().camera() != null);
    }

    /** @throws Exception if the ordinary invitation/acceptance exchange fails */
    private void joinParty() throws Exception {
        together("meadow");
        open(Tool.GROUP);
        await("group ready", s -> s.group() != null);
        if (leader) {
            run(s -> {
                if (!s.social(data("action", "invite", "name", "Mira"))) throw new AssertionError("invite");
            });
        } else {
            await("invitation", s -> s.group() != null && !rows(s.group(), "offers").isEmpty());
            run(s -> {
                String invitation = text(rows(s.group(), "offers").getFirst(), "key");
                if (!s.social(data("action", "accept", "key", invitation))) throw new AssertionError("accept");
            });
        }
        await("own group", s -> s.group() != null && rows(s.group(), "members").size() == 2);
    }

    /**
     * @param level expected released destination
     * @throws Exception on refused travel or a stale visit
     */
    private void travel(String level) throws Exception {
        await("travel request sent", s -> {
            if (s.page() != Page.WORLD) return false;
            s.journey();
            return s.page() == Page.BUSY;
        });
        await("arrival " + level.replace('-', ' '), s -> s.page() == Page.WORLD && level.equals(s.roster().level())
                && s.world() != null && desk().camera() != null);
    }

    /** @throws Exception on a missing closed door, original key, body form or class release */
    private void meetAtDoor() throws Exception {
        move(leader ? new Point(9.5, 8.5) : new Point(10.4, 7.5));
        await("released bodies and classes", s -> {
            var world = s.world();
            if (world == null) return false;
            var frame = world.frame();
            return appearance(frame, "Robin", BodyForm.HUMAN_FEMALE, "mage")
                    && appearance(frame, "Mira", BodyForm.ORC_MALE, "warrior")
                    && door(s) != null && door(s).blocksMovement() && door(s).blocksSight()
                    && item(frame, "ornate-key", KEY) != null;
        });
        together("vestibule");
    }

    /** @throws Exception when the rendered journal does not submit its released quest */
    private void acceptFlowers() throws Exception {
        arrange(Tool.JOURNAL);
        await("flower journal loaded", s -> s.story() != null && s.story().book() != null
                && s.story().book().getFieldsOrThrow("flowerWalk").getBoolValue());
        click(Tool.JOURNAL, "accept-flower-walk", "blumenweg");
        await("flower task accepted", s -> chapter(s, "blumenweg", "sammeln") != null);
    }

    /** @throws Exception when either visitor consumes the other visitor's visible flower or gets a piece */
    private void ownFlower() throws Exception {
        await("own visible flower", s -> item(s.world().frame(), QuestFlower.TYPE, FLOWER) != null);
        String id = rendered(() -> item(app.getAccount().getSession().world().frame(), QuestFlower.TYPE, FLOWER));
        Files.writeString(folder.resolve(leader ? "rose-first" : "rose-second"), id);
        together("roses");
        if (id.equals(Files.readString(folder.resolve(leader ? "rose-second" : "rose-first"))))
            throw new AssertionError("shared flower identity");
        if (!leader) together("first flower");
        await("personal flower remains", s -> id.equals(item(s.world().frame(), QuestFlower.TYPE, FLOWER)));
        ground(FLOWER, 0);
        await("flower gathered", s -> !s.world().frame().ground().containsKey(id)
                && !s.world().frame().inventory().contains(id));
        await("personal progress", s -> {
            var progress = chapter(s, "blumenweg", "sammeln");
            return progress != null && text(progress, "label").contains("rose · 1/2");
        });
        if (leader) together("first flower");
    }

    /**
     * @param step boundary shared by only the two test processes
     * @throws Exception if the other client fails to complete the step
     */
    private void together(String step) throws Exception {
        Files.createFile(folder.resolve(step + (leader ? "-first" : "-second")));
        await(step, s -> Files.isRegularFile(folder.resolve(step + (leader ? "-second" : "-first"))));
    }

    /**
     * @param target legal planned world position
     * @throws Exception when a common game move cannot reach the expected point
     */
    private void move(Point target) throws Exception {
        run(s -> desk().visit().move(target, false));
        await("movement", s -> s.world() != null && s.world().frame().actors().stream()
                .filter(a -> a.observation() == 0 && a.target() == null)
                .anyMatch(a -> Math.hypot(a.x() - target.x(), a.y() - target.y()) < .15));
    }

    /**
     * @param point observed ground item or closed door position
     * @param height projection height of the desired hit
     * @throws Exception when the native game view cannot submit the gesture
     */
    private void ground(Point point, double height) throws Exception {
        run(s -> {
            var camera = desk().camera();
            camera.pan(point.x() - camera.centre().x(), point.y() - camera.centre().y());
        });
        run(s -> {
            var camera = desk().camera();
            var pixel = camera.screen(point.x(), point.y(), height);
            if (!camera.box().contains((int) pixel.x(), (int) pixel.y())) throw new AssertionError("offscreen target");
            var settings = app.getContext().getSettings();
            float x = (float) (pixel.x() * settings.getWindowWidth() / desk().width());
            float y = (float) (pixel.y() * settings.getWindowHeight() / (desk().height() + Desk.BAR));
            try (var event = org.lwjgl.sdl.SDL_Event.calloc()) {
                event.type(SDL_EVENT_MOUSE_BUTTON_DOWN).button().x(x).y(y).button((byte) 1).down(true);
                app.getAccount().workspace(event);
                event.type(SDL_EVENT_MOUSE_BUTTON_UP).button().down(false);
                app.getAccount().workspace(event);
            }
        });
    }

    /** @param session same live visit
     * @return the personally visible door only */
    private static FieldEdge door(AccountSession session) {
        var world = session.world();
        return world == null || world.patch() == null ? null : world.patch().edges().stream()
                .filter(edge -> DOOR.equals(edge.id())).findFirst().orElse(null);
    }

    /** @param frame current visible scene
     * @param type expected catalogue key
     * @param at authored position
     * @return current confirmed identity, or null until visible */
    private static String item(Frame frame, String type, Point at) {
        return frame.ground().entrySet().stream().filter(entry -> entry.getValue().equals(at)
                && type.equals(frame.types().get(entry.getKey()))).map(java.util.Map.Entry::getKey).findFirst().orElse(null);
    }

    /** @param frame current visible scene
     * @param name displayed character name
     * @param form selected appearance
     * @param role coarse class for the attached mark
     * @return whether the model inputs reached this player's normal sight */
    private static boolean appearance(Frame frame, String name, BodyForm form, String role) {
        return frame.actors().stream()
                .anyMatch(a -> name.equals(a.name()) && form.equals(a.form()) && role.equals(a.vocation()));
    }
}
