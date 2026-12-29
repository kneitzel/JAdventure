package org.jadv.client;

import org.jadv.client.session.VisitRewards;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** JADV-98 to JADV-102. A fallen recipient and an independent observer open the same real tool. */
public final class RewardCheck extends AccountWindowCheck {
    /** Open the native window for one test account.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException without an isolated profile
     */
    private RewardCheck(String[] args) { super(args); }

    /** Exercise the native account game against the prepared disposable fixture.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException without an isolated profile
     */
    public static void main(String[] args) { new RewardCheck(args).startWindow(); }

    /** Verify return from an earlier recorded death, a personal claim and no other account's history.
     * @throws Exception on failed admission, visibility or collection
     */
    @Override void scenario() throws Exception {
        openEntry();
        run(s -> s.enter(url, leader ? "Robin" : "Mira", System.getenv("JADV_TEST_SECRET"), false));
        await("login", s -> s.page() == Page.ACCOUNT);
        run(AccountSession::list);
        await("roster", s -> s.page() == Page.ROSTER && s.roster().heroes().size() == 1);
        run(s -> s.select(s.roster().heroes().getFirst().id()));
        await("selected", s -> s.roster().selected() != null);
        enterWorld();
        if (leader) {
            await("restored return", s -> available(s) && !state(s).fallen() && s.world().frame().actors().stream()
                    .anyMatch(a -> a.observation() == 0 && !"dead".equals(a.action())));
            open(Tool.EVENTS);
            await("return weakness", s -> s.battle() != null && text(s.battle(), "status").contains("Schwäche"));
            open(Tool.LOOT);
            await("private reward", s -> available(s) && !rows(state(s).view(), "history").isEmpty()
                    && "101".equals(text(state(s).view(), "balance"))
                    && text(rows(state(s).view(), "history").getFirst(), "line").contains("100 Erfahrung"));
            keys(SDLK_TAB, SDLK_TAB, SDLK_RETURN);
            await("collection", s -> available(s) && "Abholung bestätigt.".equals(state(s).notice())
                    && rows(state(s).view(), "items").isEmpty());
        } else {
            await("observer ledger", s -> available(s) && !state(s).fallen()
                    && "0".equals(text(state(s).view(), "balance"))
                    && rows(state(s).view(), "history").isEmpty() && rows(state(s).view(), "items").isEmpty());
        }
        run(AccountSession::leave);
        await("departure", s -> s.page() == Page.ROSTER);
        if (leader) {
            enterWorld();
            await("no duplicate", s -> available(s) && !state(s).fallen()
                    && "101".equals(text(state(s).view(), "balance"))
                    && rows(state(s).view(), "history").size() == 1 && rows(state(s).view(), "items").isEmpty());
            run(AccountSession::leave);
            await("departure", s -> s.page() == Page.ROSTER);
        }
    }

    /** Enter and focus the real reward tool for this visit.
     * @throws Exception on failed admission or unavailable desk
     */
    private void enterWorld() throws Exception {
        run(s -> s.join(""));
        await("world", s -> s.world() != null && desk().camera() != null);
        open(Tool.LOOT);
    }

    /** Inspect this window's current personal state without issuing another read.
     * @param session active test session
     * @return reward state
     */
    private static VisitRewards state(AccountSession session) { return session.rewards(0, false, false); }

    /** Ensure the personal release arrived before inspecting fields.
     * @param session active test session
     * @return whether the released view is available
     */
    private static boolean available(AccountSession session) { return state(session) != null && state(session).view() != null; }
}
