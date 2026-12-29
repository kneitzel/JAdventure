package org.jadv.client;

import org.jadv.client.combat.CombatProbe;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.terrain.Point;

/** JADV-89/94/97. Lose reach during windup and change both weapons during the same combat. */
public final class WeaponCheck extends AccountWindowCheck {
    /** Prepare one isolated account window.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException without an isolated profile or with an invalid endpoint or role
     */
    private WeaponCheck(String[] args) { super(args); }

    /** Exercise the account client against the disposable meadow.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException when the isolated window configuration is invalid
     */
    public static void main(String[] args) { new WeaponCheck(args).startWindow(); }

    /** Use the rogue's starting daggers and carried bow, then leave after combat ends.
     * @throws Exception on a failed check or window error
     */
    @Override
    void scenario() throws Exception {
        enter("rogue");
        run(s -> desk().visit().move(new Point(15.5, 17.15), false));
        await("dagger reach", s -> s.world() != null && at(s.world(), 17.15));
        selectSmith();
        open(Tool.EVENTS);
        await("personal target", s -> battle().target().contains("Bedrohung")
                && battle().status().contains("Energie 100"));
        loseReach();
        changeWeapon();
        await("combat ended", s -> battle().status().contains("Friedlich"));
        run(AccountSession::leave);
        await("departure", s -> s.page() == AccountSession.Page.ROSTER);
    }

    /** Inspect the current personal battle page on the render thread.
     * @return the active visit's panel
     */
    private CombatProbe battle() { return new CombatProbe(desk().visit().forms().getCombat()); }

    /** Locate the controlled actor without relying on a character name.
     * @param view current personal release
     * @return the controlled actor
     * @throws AssertionError when the released frame lacks the player
     */
    private static Actor self(Play view) {
        return view.frame().actors().stream().filter(a -> a.observation() == 0).findFirst()
                .orElseThrow(() -> new AssertionError("missing player"));
    }

    /** Check arrival on the clear strip south of the smith.
     * @param view current personal release
     * @param y requested coordinate in metres
     * @return true after the server has ended the route at the requested position
     */
    private static boolean at(Play view, double y) {
        var actor = self(view);
        return actor.target() == null && Math.abs(actor.x() - 15.5) < .01 && Math.abs(actor.y() - y) < .01;
    }

    /** Queue both commands in one frame. At 2.15 m the two radii leave 1.42 m to cross.
     * Walking away during the six windup ticks exceeds the dagger's 1.5 m reach.
     * @throws Exception on a missing range rejection, an applied hit or a window error
     */
    private void loseReach() throws Exception {
        var before = rendered(() -> app.getAccount().getSession().world());
        run(s -> {
            desk().visit().actions().perform(Tools.Action.STRIKE);
            desk().visit().move(new Point(15.5, 18), false);
        });
        await("lost reach", s -> s.world() != null && at(s.world(), 18)
                && "Ziel außer Reichweite".equals(s.world().frame().notice()));
        await("weapon recovered", s -> battle().status().contains("Im Kampf · Bereit")
                && battle().status().contains("Waffe 0 ms"));
        run(s -> {
            if (battle().contains("Trefferwert") || !battle().status().contains("Energie 100")
                    || !before.inventoryRevision().equals(s.world().inventoryRevision())
                    || !before.frame().amounts().equals(s.world().frame().amounts()))
                throw new AssertionError("cost or hit after miss");
        });
    }

    /** Require the delayed switch, the matching durable receipt and the newly released equipment.
     * @throws Exception on an invalid starting kit, premature change, missing confirmation or window error
     */
    private void changeWeapon() throws Exception {
        var before = rendered(() -> app.getAccount().getSession().world());
        var frame = before.frame();
        var blades = self(before).equipped().stream().filter(id -> "dagger".equals(frame.types().get(id))).toList();
        if (blades.size() != 2) throw new AssertionError("starting daggers");
        var bow = frame.inventory().stream().filter(id -> "bow".equals(frame.types().get(id))).findFirst()
                .orElseThrow(() -> new AssertionError("starting bow"));
        var order = Commands.action("equip", bow);
        run(s -> {
            if (!s.item(order, before)) throw new AssertionError("equip submission");
        });
        await("switch started", s -> battle().status().contains("Im Kampf · Wechsel"));
        run(s -> {
            if (s.receipt() != null || !self(s.world()).equipped().containsAll(blades)
                    || !s.world().frame().inventory().contains(bow)) throw new AssertionError("early switch");
        });
        await("bow receipt", s -> s.receipt() != null && s.world() != null
                && s.world().inventoryRevision() >= s.receipt().revision());
        run(s -> {
            var receipt = s.receipt();
            var current = s.world();
            if (!receipt.request().equals(order.requestId()) || !receipt.action().equals("equip")
                    || !receipt.item().equals(bow) || receipt.revision() != before.inventoryRevision() + 1
                    || current.inventoryRevision() != receipt.revision() || s.uncertain() != null
                    || !self(current).equipped().contains(bow) || current.frame().inventory().contains(bow)
                    || !current.frame().inventory().containsAll(blades)
                    || blades.stream().anyMatch(self(current).equipped()::contains)
                    || !frame.amounts().equals(current.frame().amounts()) || battle().contains("Trefferwert"))
                throw new AssertionError("weapon settlement");
        });
    }
}
