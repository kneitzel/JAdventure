package org.jadv.client;

import org.jadv.client.combat.CombatProbe;
import java.nio.file.Files;
import org.jadv.client.combat.CombatTools;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.text;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** JADV-88–97. Two independent profiles with different spells and the same visible attack. */
public final class CombatCheck extends AccountWindowCheck {
    /** Prepare the isolated combat check.
     * @param args endpoint, shared directory and scenario
     * @throws IllegalArgumentException without an isolated profile or with an invalid scenario
     */
    private CombatCheck(String[] args) { super(args); }

    /** Start two ordinary account views via the local desktop check.
     * @param args endpoint, shared directory and scenario
     * @throws IllegalArgumentException without an isolated profile or with an invalid scenario
     */
    public static void main(String[] args) { new CombatCheck(args).startWindow(); }

    /** Locate the current tools on the render thread.
     * @return tools of this character
     */
    private CombatTools combat() { return desk().visit().forms().getCombat(); }

    /** Verify personal mana, spell interruption, the distinct gesture and one directed blow.
     * @throws Exception on a failed check or window error
     */
    @Override
    void scenario() throws Exception {
        enter(leader ? "mage" : "priest");
        event(SDL_EVENT_WINDOW_FOCUS_GAINED, e -> { });
        run(s -> {
            var desk = desk();
            desk.getTools().hide(Tool.CHAT);
            desk.getTools().hide(Tool.GROUP);
            desk.getTools().hide(Tool.INVENTORY);
            desk.getTools().hide(Tool.EQUIPMENT);
            desk.getTools().dock(Tool.EVENTS, Tools.Dock.RIGHT);
            desk.getTools().dock(Tool.SKILLS, Tools.Dock.LEFT);
            desk.releaseChanged();
        });
        await("initial battle", s -> new CombatProbe(combat()).status().contains("Leben") && s.skills() != null);
        if (leader) attack();
        else observe();
        await("flight", s -> new CombatProbe(combat()).contains("Drache · Flug"));
        await("landing", s -> new CombatProbe(combat()).contains("Drache · Landung"));
        open(Tool.EVENTS);
        keys(SDLK_TAB);
        type("trefferwert");
        await("filter", s -> app.getAccount().editing() && new CombatProbe(combat()).matches() == (leader ? 1 : 0));
        Files.createFile(folder.resolve(leader ? "hit" : "private"));
        await("peer filter", s -> Files.exists(folder.resolve(leader ? "private" : "hit")));
        if (leader) {
            skill("Atemholen 1", false);
            mana("Mana 162 / 172");
        }
        run(AccountSession::leave);
        await("departure", s -> s.page() == AccountSession.Page.ROSTER);
    }

    /** Walk to the smith or back into the safe arrival area.
     * @param x horizontal position in metres
     * @throws Exception on lost admission or missing arrival
     */
    private void walk(double x) throws Exception {
        run(s -> desk().visit().move(new Point(x, 15), false));
        await("arrival", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(a -> a.observation() == 0 && Math.abs(a.x() - x) < .05 && a.target() == null));
    }

    /** Select a single rank through the actual editor and assign or invoke it.
     * @param filter exact caption
     * @param bind whether to exercise the quick slot
     * @throws Exception on a lost focus or application failure
     */
    private void skill(String filter, boolean bind) throws Exception {
        selectSkill(filter);
        if (bind) {
            event(SDL_EVENT_KEY_DOWN, e -> e.key().key(SDLK_RETURN).down(true).mod((short) SDL_KMOD_SHIFT));
            event(SDL_EVENT_KEY_UP, e -> e.key().key(SDLK_RETURN));
            await("assignment", s -> new CombatProbe(combat()).shortcut().contains(filter));
            keys(SDLK_ESCAPE, SDLK_ESCAPE, SDLK_5);
        } else keys(SDLK_RETURN, SDLK_ESCAPE, SDLK_ESCAPE);
    }

    /** Check the HUD's personally released resource text.
     * @param expected balance and optional reservation
     * @throws Exception on timeout
     */
    private void mana(String expected) throws Exception {
        await("mana " + (expected.contains("reserviert 10") ? "reserved" : "balance"),
                s -> s.skills() != null && text(s.skills(), "resources").contains(expected));
    }

    /** Pick the visible smith row and verify default protection before changing it.
     * @throws Exception on an unavailable marker or stale reference
     */
    private void smith() throws Exception {
        selectSmith();
        await("target", s -> new CombatProbe(combat()).target().contains("Bedrohung"));
    }

    /** Move during fireball preparation, then release one strike and immediately switch to self.
     * @throws Exception on a missing acknowledgement, retained target or repeated attack
     */
    private void attack() throws Exception {
        mana("Mana 172 / 172");
        walk(16.2);
        smith();
        skill("Feuerball 1", true);
        mana("Mana 172 / 172 · reserviert 10");
        walk(17.5);
        mana("Mana 172 / 172 · reserviert 0");
        walk(16.2);
        keys(SDLK_5);
        mana("Mana 172 / 172 · reserviert 10");
        keys(SDLK_S);
        run(s -> desk().visit().actions().perform(Tools.Action.PROTECT));
        mana("Mana 172 / 172 · reserviert 0");
        smith();
        await("watch", s -> Files.exists(folder.resolve("watch")));
        keys(SDLK_4);
        await("block", s -> Files.exists(folder.resolve("block")));
        await("ready", s -> new CombatProbe(combat()).status().contains("Bereit"));
        keys(SDLK_3, SDLK_S);
        await("withdraw", s -> targets().target() != null && targets().target().observation() == 0
                && new CombatProbe(combat()).target().isEmpty());
        await("hit", s -> new CombatProbe(combat()).contains("Trefferwert"));
        walk(17.5);
        await("recovery", s -> new CombatProbe(combat()).status().contains("Friedlich"));
    }

    /** Heal self at full health. Only the opponent's public poses may enter this log.
     * @throws Exception on a missing public gesture or leaked private result
     */
    private void observe() throws Exception {
        mana("Mana 138 / 138");
        skill("Grundheilung 1", false);
        mana("Mana 123 / 138");
        Files.createFile(folder.resolve("watch"));
        await("visible block", s -> new CombatProbe(combat()).contains("Falk · Block"));
        Files.createFile(folder.resolve("block"));
        await("visible attack", s -> new CombatProbe(combat()).contains("Falk · Angriff"));
    }
}
