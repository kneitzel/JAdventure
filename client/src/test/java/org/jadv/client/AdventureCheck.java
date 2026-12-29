package org.jadv.client;

import org.jadv.client.combat.CombatProbe;
import com.google.protobuf.Struct;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_UP;
import static org.lwjgl.sdl.SDLKeycode.*;

/** P125. Follow an ordinary native player through the continuous, booked adventure. */
public final class AdventureCheck extends StoryCheck {
    /** First village quest followed by Drachenwache and Heimkehr. */
    private static final String VILLAGE = "finde_bauer";
    /** Profession and victory must be the same admitted character. */
    private static final String WATCH = "drachenwache";
    /** Only an earned victory opens the last return. */
    private static final String HOME = "heimkehr";
    /** Known reachable contact next to the smith. */
    private static final Point SMITH = new Point(15.5, 16.3);
    /** Known reachable path from the village to the habitat. */
    private static final Point HABITAT = new Point(18, 12.5);

    /** Use the existing native account and personal story driver.
     * @param args isolated server endpoint, temporary folder and role
     */
    private AdventureCheck(String[] args) { super(args); }

    /** Launch on the same SDL thread as the game.
     * @param args isolated driver parameters
     */
    public static void main(String[] args) { new AdventureCheck(args).startWindow(); }

    /** Select a prepared ordinary account with no seeded objectives, receipts or materials.
     * @throws Exception on native sign-in or admission failure
     */
    private void enterProfile() throws Exception {
        if (rendered(() -> app.getAccount() == null || app.getAccount().getSession().page() != Page.ENTRY)) openEntry();
        run(s -> s.enter(url, "Robin", System.getenv("JADV_TEST_SECRET"), false));
        await("login", s -> s.page() == Page.ACCOUNT);
        run(AccountSession::list);
        await("roster", s -> s.page() == Page.ROSTER && s.roster().heroes().size() == 1);
        run(s -> s.select(s.roster().heroes().getFirst().id()));
        await("selected", s -> s.roster().selected() != null);
        run(s -> s.join(""));
        await("world", s -> s.world() != null && desk().camera() != null);
    }

    /** Complete the chosen village delivery, forge, dragon and return on the same account.
     * @throws Exception on unbooked progress, lost authority or native failure
     */
    @Override void scenario() throws Exception {
        enterProfile();
        approach();
        arrange(Tool.STORY);
        choose("accept");
        choose("clue");
        choose("letter");
        arrange(Tool.JOURNAL);
        await("letter chapter", s -> chapter(s, VILLAGE, "smith") != null);
        collectLetter();
        arrive(SMITH);
        arrange(Tool.JOURNAL);
        deliver(VILLAGE, "smith", "deliver", "reward");
        deliver(VILLAGE, "reward", "coins", "closed");
        approach();
        accept(WATCH, "forge");

        forge();
        defeatDragon();
        approach();
        open(Tool.EVENTS);
        await("peaceful farmer contact", s -> s.battle() != null
                && text(s.battle(), "status").startsWith("Friedlich"));
        arrange(Tool.JOURNAL);
        deliver(WATCH, "reward", "coins", "closed");
        accept(HOME, "return");
        arrange(Tool.STORY);
        choose("räuber");
        arrange(Tool.JOURNAL);
        deliver(HOME, "return", "return", "reward");
        deliver(HOME, "reward", "coins", "closed");

        run(AccountSession::leave);
        await("left after completion", s -> s.page() == Page.ROSTER);
        run(AccountSession::logout);
        await("signed out after completion", s -> s.page() == Page.ENTRY);
        enterProfile();
        arrange(Tool.JOURNAL);
        await("private completion restored", s -> chapter(s, HOME, "closed") != null
                && chapter(s, WATCH, "closed") != null);
        run(AccountSession::leave);
        await("departure", s -> s.page() == Page.ROSTER);
    }

    /** Recover the story's actual protected letter through the personal reward tool.
     * @throws Exception on missing private claim or rejected collection
     */
    private void collectLetter() throws Exception {
        open(Tool.LOOT);
        await("personal letter claim", s -> loot(s) != null && rows(loot(s), "items").stream()
                .anyMatch(item -> text(item, "name").contains("Brief")));
        String letter = rendered(() -> rows(loot(app.getAccount().getSession()), "items").stream()
                .filter(item -> text(item, "name").contains("Brief")).map(item -> text(item, "key"))
                .findFirst().orElseThrow());
        run(s -> {
            if (!s.chooseReward(data("action", "collect", "item", letter, "request", UUID.randomUUID().toString())))
                throw new AssertionError("letter request");
        });
        await("letter collected", s -> {
            var claims = s.rewards(0, false, false);
            if ("Kein Abholbeleg. Inventar prüfen.".equals(claims.notice()))
                throw new AssertionError("letter receipt absent");
            if ("Auswahl nicht gesendet. Angebot erneut prüfen.".equals(claims.notice()))
                throw new AssertionError("letter selection changed");
            return s.world().frame().inventory().contains(letter)
                    && "Abholung bestätigt.".equals(claims.notice());
        });
    }

    /** @param session current playing character
     * @return personal claim view, when already received
     */
    private static Struct loot(AccountSession session) {
        var rewards = session.rewards(0, false, false);
        return rewards == null ? null : rewards.view();
    }

    /** Approach a normal contact and wait for server-confirmed arrival.
     * @param point walkable centre
     * @throws Exception if the route did not complete
     */
    private void arrive(Point point) throws Exception {
        run(s -> desk().visit().move(point, false));
        await("native route", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(actor -> actor.observation() == 0 && actor.target() == null
                        && Math.hypot(point.x() - actor.x(), point.y() - actor.y()) < .12));
    }

    /** Submit the exact current journal row and wait for a new server phase.
     * @param story stable story key
     * @param phase current chapter state
     * @param mode displayed action
     * @param next resulting chapter state
     * @throws Exception on missing control or a failed booking
     */
    private void deliver(String story, String phase, String mode, String next) throws Exception {
        String step = switch (story) {
            case VILLAGE -> "village " + mode;
            case WATCH -> "watch " + mode;
            case HOME -> "home " + mode;
            default -> throw new IllegalArgumentException("Unbekanntes Kapitel");
        };
        await(step + " chapter", s -> chapter(s, story, phase) != null);
        var row = rendered(() -> chapter(app.getAccount().getSession(), story, phase));
        var request = data("action", "delivery", "story", story, "mode", mode, "run", text(row, "run"),
                "revision", text(row, "revision"), "key", UUID.randomUUID().toString());
        await(step + " dispatch", s -> s.story() != null && !s.story().busy() && s.story(request));
        String receipt = mode.equals("coins") ? "Abgeschlossen · " + index(row, "coins") + " Kupfer" : "";
        await(step + " booked", s -> chapter(s, story, next) != null
                && (receipt.isEmpty() || receipt.equals(s.story().journalStatus())));
    }

    /** Accept the offered continuation and verify the authoritative initial phase.
     * @param story next advertised story
     * @param phase expected initial chapter
     * @throws Exception on missing offer or inactive quest
     */
    private void accept(String story, String phase) throws Exception {
        await("available follow up", s -> s.story() != null && s.story().book() != null
                && s.story().book().containsFields("next") && story.equals(text(s.story().book(), "next")));
        var request = data("action", "delivery", "story", story, "mode", "adventure", "run", "",
                "key", UUID.randomUUID().toString());
        await("follow up dispatch", s -> s.story() != null && !s.story().busy() && s.story(request));
        await("follow up accepted", s -> chapter(s, story, phase) != null);
    }

    /** Train, study, gather all recipe materials and approve one completed forge.
     * @throws Exception on a failed native action or missing durable recipe progress
     */
    private void forge() throws Exception {
        arrive(SMITH);
        arrange(Tool.WORKSHOP);
        String station = workshop();
        click(Tool.WORKSHOP, "train", station);
        await("training", s -> s.workshop().status().contains("Grundausbildung"));
        click(Tool.WORKSHOP, "study", workshop());
        await("short sword study", s -> s.workshop().status().contains("Kurzschwert gelernt"));
        gather("ore");
        long mined = System.nanoTime();
        gather("wood");
        await("ore replenishes", s -> System.nanoTime() - mined >= TimeUnit.SECONDS.toNanos(10));
        gather("ore");
        click(Tool.WORKSHOP, "preview", workshop());
        await("forge preview", s -> s.workshop().preview() != null);
        var preview = rendered(() -> app.getAccount().getSession().workshop().preview());
        click(Tool.WORKSHOP, "approve", text(preview, "key") + "/" + index(preview, "unit"));
        await("forge booking", s -> !s.workshop().working() && s.workshop().receipt() == null
                && s.workshop().status().contains("Kurzschwert"));
        arrange(Tool.JOURNAL);
        await("dragon objective", s -> chapter(s, WATCH, "dragon") != null);
    }

    /** Complete one real gathering task at the smith's station.
     * @param material advertised material key
     * @throws Exception on an unavailable or unsettled operation
     */
    private void gather(String material) throws Exception {
        click(Tool.WORKSHOP, "gather", workshop() + "/" + material);
        await("gathering started", s -> s.workshop().working());
        await("material booked", s -> !s.workshop().working() && s.workshop().status().contains("Gewonnen"));
    }

    /** Open the server-backed menu and return its exact station release.
     * @return current station key
     * @throws Exception on an unavailable station
     */
    private String workshop() throws Exception {
        click(Tool.WORKSHOP, "menu", "");
        await("workshop menu", s -> s.workshop().menu() != null && !s.workshop().busy());
        return rendered(() -> text(app.getAccount().getSession().workshop().menu(), "station"));
    }

    /** Perform an actual native fight and wait for the watch quest's booked victory.
     * @throws Exception if an ordinary cast or world settlement does not succeed
     */
    private void defeatDragon() throws Exception {
        arrive(HABITAT);
        selectSkill("Feuerball 1");
        event(SDL_EVENT_KEY_DOWN, e -> e.key().key(SDLK_RETURN).down(true).mod((short) SDL_KMOD_SHIFT));
        event(SDL_EVENT_KEY_UP, e -> e.key().key(SDLK_RETURN).down(false));
        await("fireball bound", s -> new CombatProbe(desk().visit().forms().getCombat()).shortcut().contains("Feuerball"));
        keys(SDLK_ESCAPE, SDLK_ESCAPE);
        selectDragon();
        for (int attempt = 0; attempt < 6; attempt++) {
            run(s -> {
                desk().visit().forms().getCombat().quick();
                if (!s.casting()) throw new AssertionError("dragon cast dispatch");
            });
            await("dragon cast accepted", s -> {
                if (!s.casting() && s.combatStatus().startsWith("Außer Reichweite"))
                    throw new AssertionError("dragon cast range");
                if (!s.casting() && s.combatStatus().contains("nicht mehr verfügbar"))
                    throw new AssertionError("dragon cast target");
                if (!s.casting() && "Zauber gesperrt.".equals(s.combatStatus()))
                    throw new AssertionError("dragon casting lock");
                return dragonGone(s) || "Fähigkeit angenommen.".equals(s.combatStatus())
                        || "Annahme der Technik bestätigt.".equals(s.combatStatus());
            });
            await("cast settled", s -> dragonGone(s) || s.skills() != null
                    && text(s.skills(), "preparing").isEmpty());
            if (rendered(() -> dragonGone(app.getAccount().getSession()))) break;
            long released = System.nanoTime();
            // The one-second spell recovery follows preparation and is independent of the rank's cooldown.
            await("spell recovery", s -> System.nanoTime() - released >= TimeUnit.MILLISECONDS.toNanos(1100));
        }
        arrange(Tool.JOURNAL);
        await("dragon victory booked", s -> chapter(s, WATCH, "reward") != null);
    }

    /** Select a public hostile actor through the existing Surroundings rows.
     * @throws Exception if the dragon is out of sight or has no ordinary interaction right
     */
    private void selectDragon() throws Exception {
        open(Tool.SURROUNDINGS);
        await("visible dragon", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(actor -> Game.ACCOUNT_DRAGON.equals(actor.name()) && actor.reference() > 0));
        run(s -> {
            var body = desk().group(Tool.SURROUNDINGS).body();
            for (int y = body.y() + 30; y < body.y() + body.height(); y += 24) {
                targets().row(body.x() + 16, y, body, false);
                if (targets().target() != null && Game.ACCOUNT_DRAGON.equals(targets().target().name())) break;
            }
            if (targets().target() == null || !Game.ACCOUNT_DRAGON.equals(targets().target().name()))
                throw new AssertionError("dragon target");
            desk().getTools().hide(Tool.SURROUNDINGS);
            desk().releaseChanged();
        });
    }

    /** @param session controlling fighter
     * @return whether the already selected dragon is dead or no longer a valid target
     */
    private static boolean dragonGone(AccountSession session) {
        return session.world() != null && session.world().frame().actors().stream()
                .noneMatch(actor -> Game.ACCOUNT_DRAGON.equals(actor.name()) && !"dead".equals(actor.action()));
    }

}
