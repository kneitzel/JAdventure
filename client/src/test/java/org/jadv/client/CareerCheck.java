package org.jadv.client;

import org.jadv.client.combat.CombatProbe;
import java.net.URI;
import org.jadv.client.session.CareerView;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.session.facade.AccountSession.Page.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** JADV-90, JADV-103–108, JADV-124. Exercise one real window against an isolated five-class roster. */
public final class CareerCheck extends AccountWindowCheck {
    /** Prepare the inherited window driver with an isolated endpoint.
     * @param args temporary test endpoint, folder and role
     * @throws IllegalArgumentException on an invalid isolation configuration
     */
    private CareerCheck(String[] args) { super(args); }

    /** Exercise the career and abilities panels through the native client.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException on an invalid isolation configuration
     */
    public static void main(String[] args) { new CareerCheck(args).startWindow(); }

    /** Reuse one window for all five classes and reenter the trained mage twice.
     * @throws Exception on a failed account or gameplay assertion
     */
    @Override void scenario() throws Exception {
        String secret = System.getenv("JADV_TEST_SECRET");
        try (var connection = new AccountConnection(URI.create(url))) {
            connection.send("hello");
            var account = connection.send("login", "Robin", secret, "", "");
            if (!"account".equals(account.operation()) || account.wizard())
                throw new AssertionError("mage account permissions");
            var roster = connection.send("roster", org.jadv.protocol.codec.Roster.EMPTY).roster();
            var mage = roster.heroes().stream().filter(hero -> hero.vocation().equals("mage")).findFirst().orElseThrow();
            connection.send("select", org.jadv.protocol.codec.Roster.command("", "", mage.id()));
            connection.send("enter", org.jadv.protocol.codec.Roster.command("", "", mage.id()));
            if (!"error".equals(connection.wizard(data("action", "enable")).operation()))
                throw new AssertionError("mage editor access");
            connection.send("leave", org.jadv.protocol.codec.Roster.EMPTY);
            connection.send("logout", "", "", "", "");
        }
        openEntry();
        run(s -> s.enter(url, "Robin", secret, false));
        await("login", s -> s.page() == ACCOUNT);
        run(AccountSession::list);
        await("roster", s -> s.page() == ROSTER && s.roster().heroes().size() == 5);
        mage();
        warrior();
        priest();
        rogue();
        paladin();
    }

    /** Enter a selected class and check that its form and ability pool belong to the same hero.
     * @param key shared class identifier
     * @param pool expected personal resource and amount
     * @throws Exception on failed admission or wrong release
     */
    private void enterClass(String key, String pool) throws Exception {
        run(s -> s.select(s.roster().heroes().stream().filter(h -> h.vocation().equals(key)).findFirst().orElseThrow().id()));
        await("class selected", s -> s.page() == ROSTER && s.roster().heroes().stream()
                .anyMatch(h -> h.id().equals(s.roster().selected()) && h.vocation().equals(key)));
        run(s -> s.join(""));
        await("class admitted", s -> s.world() != null && desk().camera() != null);
        run(s -> {
            var desk = desk();
            desk.getTools().hide(Tool.CHAT);
            desk.getTools().hide(Tool.GROUP);
            desk.getTools().hide(Tool.INVENTORY);
            desk.getTools().hide(Tool.EQUIPMENT);
            desk.getTools().dock(Tool.CAREER, Tools.Dock.RIGHT);
            desk.getTools().dock(Tool.SKILLS, Tools.Dock.LEFT);
            desk.releaseChanged();
        });
        await("class resources", s -> resources(s).contains(pool));
        var unique = java.util.Map.of("warrior", "Schwerer Schlag", "mage", "Feuerball 1",
                "priest", "Grundheilung 1", "rogue", "Gezielter Schuss", "paladin", "Handauflegen 1");
        run(s -> {
            for (var entry : unique.entrySet())
                if (skill(s, entry.getValue()) != key.equals(entry.getKey()))
                    throw new AssertionError("mixed class grants");
        });
        if (!rendered(() -> new CombatProbe(desk().visit().forms().getCombat()).shortcut()).isEmpty())
            throw new AssertionError("previous class shortcut");
    }

    /** Read private resource lines released for this visit.
     * @param session active session
     * @return owner balances and class posture
     */
    private static String resources(AccountSession session) {
        return session.skills() == null ? "" : text(session.skills(), "resources");
    }

    /** Read the currently painted development selection.
     * @param session active session
     * @return validation of the panel's path and attribute choice
     */
    private CareerView view(AccountSession session) {
        return session.career(desk().visit().forms().getCareer().choice());
    }

    /** List only the current character's matching skill.
     * @param session active session
     * @param key exact technique name
     * @return whether the skill appears in the personal reply
     */
    private static boolean skill(AccountSession session, String key) {
        return session.skills() != null && rows(session.skills(), "skills").stream()
                .anyMatch(row -> ("Technik/" + key).equals(text(row, "selection")));
    }

    /** Invoke a skill through the focused search result.
     * @param name exact displayed label
     * @throws Exception on render or focus failure
     */
    private void cast(String name) throws Exception {
        selectSkill(name);
        keys(SDLK_RETURN, SDLK_ESCAPE, SDLK_ESCAPE);
    }

    /** Choose the nth action from the end of the development panel.
     * @param back one for the final control
     * @throws Exception on missing native focus
     */
    private void careerAction(int back) throws Exception {
        open(Tool.CAREER);
        for (int i = 0; i < back; i++) event(SDL_EVENT_KEY_DOWN,
                e -> e.key().key(SDLK_TAB).down(true).mod((short) SDL_KMOD_SHIFT));
        keys(SDLK_RETURN);
    }

    /** Walk to the given position and let the server settle the path.
     * @param x target column in metres
     * @param y target row in metres
     * @throws Exception on an incomplete route
     */
    private void walk(double x, double y) throws Exception {
        run(s -> desk().visit().move(new Point(x, y), false));
        await("arrived", s -> s.world() != null && self(s.world()).target() == null
                && Math.hypot(self(s.world()).x() - x, self(s.world()).y() - y) < .05);
    }

    /** Locate the controlled actor in the personal view.
     * @param play current release
     * @return caster's published body
     * @throws java.util.NoSuchElementException if mandatory self is missing
     */
    private static Actor self(Play play) {
        return play.frame().actors().stream().filter(a -> a.observation() == 0).findFirst().orElseThrow();
    }

    /** Test formal departure, including peaceful recovery after combat.
     * @param waitForCombat whether to wait out the prior offensive use first
     * @throws Exception on an unconfirmed departure
     */
    private void leave(boolean waitForCombat) throws Exception {
        if (waitForCombat) {
            walk(17.5, 15);
            open(Tool.EVENTS);
            await("combat ended", s -> new CombatProbe(desk().visit().forms().getCombat()).status().contains("Friedlich"));
        }
        run(AccountSession::leave);
        await("departure", s -> s.page() == ROSTER);
    }

    /** Practice the two Arcanist moves, receive training, allocate a point and switch to the learned path.
     * @throws Exception on a stale offer, failed progression or mixed grants
     */
    private void mage() throws Exception {
        enterClass("mage", "Mana");
        if (!rendered(() -> skill(app.getAccount().getSession(), "Feuerball 1"))) throw new AssertionError("mage school");
        keys(SDLK_S);
        cast("Feuerball 1");
        await("invalid target", s -> s.combatStatus().contains("Ziel"));
        walk(18, 15.5);
        open(Tool.CAREER);
        keys(SDLK_TAB, SDLK_RIGHT, SDLK_RIGHT, SDLK_RIGHT);
        await("locked school", s -> view(s) != null && view(s).selection().path().equals("Arkanist")
                && view(s).level() == 15 && !view(s).ready() && !view(s).learned() && view(s).remaining() == 28);
        careerAction(1);
        await("training started", s -> s.practice() != null && s.practice().turn() == 0);
        Thread.sleep(1100);
        careerAction(2);
        await("practice cast started", s -> s.practice() != null && s.practice().message().contains("Zauber läuft"));
        Thread.sleep(1100);
        careerAction(1);
        await("school earned", s -> view(s) != null && view(s).learned() && view(s).current().isEmpty());
        careerAction(1);
        await("point paid", s -> view(s) != null && view(s).remaining() == 27);
        careerAction(2);
        await("path confirmed", s -> view(s) != null && "Arkanist".equals(view(s).current())
                && skill(s, "Arkane Welle"));
        leave(false);
        enterClass("mage", "Mana");
        await("path persisted", s -> view(s) != null && "Arkanist".equals(view(s).current())
                && view(s).remaining() == 27 && skill(s, "Arkane Welle"));
        selectSkill("Arkane Welle");
        event(SDL_EVENT_KEY_DOWN, e -> e.key().key(SDLK_RETURN).down(true).mod((short) SDL_KMOD_SHIFT));
        await("path skill assigned", s -> new CombatProbe(desk().visit().forms().getCombat()).shortcut().contains("Arkane Welle"));
        open(Tool.CAREER);
        careerAction(2);
        await("obsolete rank cleared", s -> view(s) != null && view(s).current().isEmpty()
                && s.skills() != null && new CombatProbe(desk().visit().forms().getCombat()).shortcut().equals("Rang nicht verfügbar"));
        leave(false);
    }

    /** Spend fifteen stamina on a heavy strike with the starting warrior weapon.
     * @throws Exception on a failed combat move or departure
     */
    private void warrior() throws Exception {
        enterClass("warrior", "Wut 0");
        walk(15.5, 16.3);
        selectSmith();
        cast("Schwerer Schlag");
        await("warrior strike", s -> resources(s).contains("Ausdauer 133 / 148"));
        leave(true);
    }

    /** Spend exactly fifteen mana on the priest's initial healing rank.
     * @throws Exception on failed healing or departure
     */
    private void priest() throws Exception {
        enterClass("priest", "Mana 138 / 138");
        keys(SDLK_S);
        cast("Grundheilung 1");
        await("priest healing", s -> resources(s).contains("Mana 123 / 138"));
        leave(false);
    }

    /** Refuse a finisher without combo points and release exactly one arrow from the bow.
     * @throws Exception on a failed rejection, equip or shot
     */
    private void rogue() throws Exception {
        enterClass("rogue", "Energie 100");
        walk(15.5, 16.3);
        selectSmith();
        cast("Abschlussstoß");
        await("premature finisher", s -> s.combatStatus().contains("Keine freie Kombination"));
        equip("bow");
        cast("Gezielter Schuss");
        await("missing ammunition", s -> s.combatStatus().contains("Pfeile fehlen"));
        equip("arrow");
        await("full quiver", s -> resources(s).contains("Pfeile 40"));
        cast("Gezielter Schuss");
        await("single arrow spent", s -> resources(s).contains("Pfeile 39"));
        leave(true);
    }

    /** Equip one exact carried item and wait for its release.
     * @param type bow or arrow type
     * @throws Exception on unconfirmed equipment
     */
    private void equip(String type) throws Exception {
        run(s -> {
            var play = s.world();
            var piece = play.frame().inventory().stream().filter(id -> type.equals(play.frame().types().get(id)))
                    .findFirst().orElseThrow();
            if (!s.item(Commands.action("equip", piece), play)) throw new AssertionError("equip item");
        });
        await("item equipped", s -> s.world() != null && self(s.world()).equipped().stream()
                .anyMatch(id -> type.equals(s.world().frame().types().get(id))));
    }

    /** Turn on the paladin's eligible aura, then switch it off again through the same skill.
     * @throws Exception on a missing aura state or departure
     */
    private void paladin() throws Exception {
        enterClass("paladin", "Mana 100 / 100");
        cast("Aura der Standhaftigkeit");
        await("aura on", s -> resources(s).contains("Aura der Standhaftigkeit"));
        cast("Aura der Standhaftigkeit");
        await("aura off", s -> s.skills() != null && !resources(s).contains("Aura der Standhaftigkeit"));
        leave(false);
    }
}
