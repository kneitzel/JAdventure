package org.jadv.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.session.Commands;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;

/** JADV-48/51/72/73/82/88/137/149–152. Drive two independent game controllers against the isolated H2 server. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ClientStateCheck {
    /** Loopback access and bounded waits shared with the account checks. */
    private final AccountCheck accounts;

    /** Visit the same world before and after a controlled server restart.
     * @param args local server port and phase selected by the test runner
     * @throws IOException if setup or the disposable profile fails
     * @throws InterruptedException if the test is stopped
     * @throws IllegalArgumentException for an unrecognised phase or nonnumeric port
     * @throws IllegalStateException if the disposable profile guard is absent
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        var accounts = AccountCheck.loopback(args[0]);
        var check = new ClientStateCheck(accounts);
        boolean fresh = switch (args[1]) {
            case "create" -> true;
            case "return" -> false;
            default -> throw new IllegalArgumentException("Unknown test phase");
        };
        if (fresh) accounts.create();
        var saved = Path.of(System.getProperty("user.home"), "sword.txt");
        try (var robin = new AccountSession()) {
            accounts.login(robin, "Robin", System.getenv("JADV_TEST_ROBIN"));
            robin.list();
            accounts.await(robin, Page.ROSTER, "geladen");
            if (fresh) {
                try (var mira = new AccountSession()) {
                    accounts.login(mira, "Mira", System.getenv("JADV_TEST_MIRA"));
                    mira.list();
                    accounts.await(mira, Page.ROSTER, "geladen");
                    Files.writeString(saved, check.visit(robin, mira), StandardOpenOption.CREATE_NEW);
                }
            } else {
                var view = check.enter(robin, "Falk");
                equipped(view, Files.readString(saved));
                Files.createFile(Path.of("revoke-ready"));
                accounts.await(robin, Page.ENTRY, "Sitzung beendet");
                withdrawn(robin);
                if (!Roster.EMPTY.equals(robin.roster())) throw new AssertionError("Revoked roster");
            }
        }
    }

    /** Exercise entry, passive observation, recovery and a second visit by another character.
     * @param robin owner of the collected sword
     * @param mira stationary observer with independent inventory
     * @return the private sword UUID to check after restarting both processes
     * @throws InterruptedException if the test is stopped
     */
    private String visit(AccountSession robin, AccountSession mira) throws InterruptedException {
        robin.create("Falk", "human", "paladin");
        accounts.await(robin, Page.ROSTER, "erstellt");
        robin.create("Birk", "human", "priest");
        accounts.await(robin, Page.ROSTER, "erstellt");
        mira.create("Luna", "human", "mage");
        accounts.await(mira, Page.ROSTER, "erstellt");
        var first = enter(mira, "Luna");
        var before = mira.statistics();
        var owner = enter(robin, "Falk");
        var seen = await(mira, view -> present(view, "Falk"));
        if (seen.sequence() <= first.sequence() || present(first, "Falk")) throw new AssertionError("Arrival");
        String sword = owner.frame().ground().keySet().stream()
                .filter(key -> "sword".equals(owner.frame().types().get(key))).findFirst().orElseThrow();
        if (!seen.frame().ground().containsKey(sword)) throw new AssertionError("Missing shared offer");
        collect(robin, mira, sword);
        if (mira.statistics().requests() != before.requests() || mira.statistics().applied() <= before.applied()
                || !mira.world().frame().inventory().equals(first.frame().inventory()) || mira.receipt() != null) {
            throw new AssertionError("Idle observer polled or received private changes");
        }

        movement(robin);
        // Retire a release whose completion has not yet been consumed by the game thread.
        robin.stop();
        leave(robin);
        await(mira, view -> !present(view, "Falk"));
        var next = enter(robin, "Birk");
        if (next.frame().types().containsKey(sword) || present(next, "Falk")
                || !next.frame().replyId().isEmpty()) throw new AssertionError("Previous visit");
        await(mira, view -> present(view, "Birk") && !present(view, "Falk"));
        custody(mira, robin);
        // The same request key belongs to a different character. This pickup requires an approach.
        var legs = next.frame().ground().keySet().stream()
                .filter(key -> "legs".equals(next.frame().types().get(key))).findFirst().orElseThrow();
        if (!robin.play(new Command("take", "pick", legs, 0, 0))) throw new AssertionError("Distant pickup");
        var collected = await(robin, view -> view.frame().inventory().contains(legs));
        await(robin, view -> robin.receipt() != null);
        if (!"pick".equals(robin.receipt().request()) || !legs.equals(robin.receipt().item())
                || robin.receipt().revision() != collected.inventoryRevision()) {
            throw new AssertionError("Receipt from another visit");
        }
        contest(robin, mira);
        leave(robin);
        leave(mira);
        return sword;
    }

    /** Follow a private stack through storage, public ground and irreversible removal.
     * @param owner stationary visitor next to the smith
     * @param guest second visitor with no access to the first bag
     * @throws InterruptedException if the test is stopped
     */
    private void custody(AccountSession owner, AccountSession guest) throws InterruptedException {
        var before = await(owner, view -> self(view).target() == null);
        var farmer = org.jadv.protocol.connection.AccountConnection.trainer(before);
        if (farmer == null || farmer.attitude() != 0) throw new AssertionError("Personal trainer contact");
        String id = before.frame().inventory().stream().filter(key -> "bread".equals(before.frame().types().get(key)))
                .findFirst().orElseThrow();
        if (before.frame().amounts().get(id) != 5) throw new AssertionError("Starter stack");
        long revision = rearrange(owner, guest, id, before.inventoryRevision());
        if (!owner.readItems()) throw new AssertionError("Initial read");
        await(owner, view -> owner.items() != null);
        if (!"Lager zugänglich".equals(Wizard.text(owner.items(), "bank"))) throw new AssertionError("Bank contact");
        var stored = change(owner, "store", id, "NONE", revision);
        if (stored.frame().types().containsKey(id) || !owner.readItems()) throw new AssertionError("Deposit");
        await(owner, view -> owner.items() != null);
        if (Wizard.rows(owner.items(), "items").stream().noneMatch(row -> id.equals(Wizard.text(row, "id"))
                && "Lager".equals(Wizard.text(row, "place")) && Wizard.index(row, "units") == 5)) {
            throw new AssertionError("Stored stack");
        }
        var taken = change(owner, "fetch", id, "NONE", revision + 1);
        if (taken.frame().amounts().get(id) != 5) throw new AssertionError("Withdrawal");
        var order = Commands.action("drop", id);
        if (!owner.manage(new ItemOrder(order, revision + 2, "CONFIRMED"))) throw new AssertionError("Drop");
        var observed = await(guest, view -> view.frame().ground().containsKey(id));
        if (observed.frame().amounts().containsKey(id) || observed.frame().inventory().contains(id)) {
            throw new AssertionError("Ground leaked private stack");
        }
        // Sever the owner's link before processing the response, after independent confirmation of the drop.
        owner.disconnect();
        accounts.await(owner, Page.RECOVERING, "Wiederanschluss");
        withdrawn(owner);
        accounts.await(owner, Page.WORLD, "");
        var recovered = confirm(owner, order, revision + 3);
        if (!recovered.frame().ground().containsKey(id) || recovered.frame().amounts().containsKey(id)) {
            throw new AssertionError("Drop after recovery");
        }
        var claim = Commands.action("take", id);
        if (!guest.play(claim)) throw new AssertionError("Protected attempt");
        var denied = await(guest, view -> !guest.pending(claim));
        if (guest.receipt() != null || !denied.frame().ground().containsKey(id)
                || denied.frame().amounts().containsKey(id) || !guest.rejection().contains("Geschützt")) {
            throw new AssertionError("Protection period");
        }
        var pickup = Commands.action("take", id);
        if (!owner.play(pickup)) throw new AssertionError("Reclaim");
        var back = confirm(owner, pickup, revision + 4);
        if (back.frame().amounts().get(id) != 5 || !back.frame().inventory().contains(id)) {
            throw new AssertionError("Reclaimed stack");
        }
        var hidden = await(guest, view -> !view.frame().ground().containsKey(id));
        if (hidden.frame().types().containsKey(id) || hidden.frame().amounts().containsKey(id)) {
            throw new AssertionError("Ownership disclosed");
        }
        var requests = owner.statistics().requests();
        if (owner.manage(new ItemOrder(Commands.action("destroy", id), revision + 4, "NONE"))
                || owner.manage(new ItemOrder(Commands.action("destroy", id), revision, "CONFIRMED"))
                || requests != owner.statistics().requests()) throw new AssertionError("Unsafe destruction");
        var gone = change(owner, "destroy", id, "CONFIRMED", revision + 4);
        if (gone.frame().types().containsKey(id) || gone.frame().amounts().containsKey(id)) {
            throw new AssertionError("Removed stack");
        }
    }

    /** Split the starter bread and rejoin it under the original identity.
     * @param owner controlling account
     * @param witness second connection in the same scene
     * @param id carried stack
     * @param version initial private revision
     * @return revision after restoring the unlocked stack
     * @throws InterruptedException if the test is stopped
     */
    private static long rearrange(AccountSession owner, AccountSession witness, String id, long version)
            throws InterruptedException {
        change(owner, "lock", id, "NONE", version);
        change(owner, "lock", id, "NONE", version + 1);
        var split = Commands.action("split", id);
        if (!owner.manage(new ItemOrder(split, version + 2, "NONE", "", 2))) throw new AssertionError("Split");
        var divided = confirm(owner, split, version + 3);
        String part = divided.frame().inventory().stream().filter(key -> !key.equals(id)
                && "bread".equals(divided.frame().types().get(key))).findFirst().orElseThrow();
        if (divided.frame().amounts().get(id) != 3 || divided.frame().amounts().get(part) != 2)
            throw new AssertionError("Split quantities");
        witness.tick();
        if (witness.world().frame().types().containsKey(part) || witness.world().frame().amounts().containsKey(id))
            throw new AssertionError("Private quantity");
        var merge = Commands.action("merge", part);
        if (owner.manage(new ItemOrder(merge, version + 2, "NONE", id, 2))
                || !owner.manage(new ItemOrder(merge, version + 3, "NONE", id, 2))) throw new AssertionError("Merge");
        var reunited = confirm(owner, merge, version + 4);
        if (reunited.frame().inventory().contains(part) || reunited.frame().amounts().get(id) != 5)
            throw new AssertionError("Original identity");
        return reunited.inventoryRevision();
    }

    /** Require one revision for one conditional order, even after losing its first reply.
     * @param session controlling visitor
     * @param operation private verb
     * @param id instance key
     * @param consent explicit acceptance
     * @param version current private revision
     * @return matching personal release
     * @throws InterruptedException if the test is stopped
     */
    private static Play change(AccountSession session, String operation, String id, String consent, long version)
            throws InterruptedException {
        var order = Commands.action(operation, id);
        if (!session.manage(new ItemOrder(order, version, consent)) || session.manage(new ItemOrder(order, version, consent))) {
            throw new AssertionError("Operation admission");
        }
        return confirm(session, order, version + 1);
    }

    /** Wait for both the correlated historical answer and the separate ownership update.
     * @param session controlling visitor
     * @param order original intent
     * @param expected exact new revision
     * @return matching release
     * @throws InterruptedException if the test is stopped
     */
    private static Play confirm(AccountSession session, Command order, long expected) throws InterruptedException {
        var current = await(session, view -> view.inventoryRevision() >= expected && session.receipt() != null);
        var receipt = session.receipt();
        if (!receipt.request().equals(order.requestId()) || !receipt.action().equals(order.op())
                || !receipt.item().equals(order.item()) || receipt.revision() != expected
                || current.inventoryRevision() != expected || session.uncertain() != null) {
            throw new AssertionError("Unexpected ownership receipt");
        }
        return current;
    }

    /** Claim one shared shield with two independent controllers.
     * @param first first guest
     * @param second second guest
     * @throws InterruptedException if the test is stopped
     */
    private static void contest(AccountSession first, AccountSession second) throws InterruptedException {
        // Return from the eastern leg armour to a position where both can see the western shield.
        for (var player : java.util.List.of(first, second)) {
            var approach = new Command("move", "west", "", 13, 15);
            if (!player.play(approach)) throw new AssertionError("Move west");
            await(player, view -> self(view).target() == null && Math.hypot(self(view).x() - 13, self(view).y() - 15) < .1);
        }
        var frame = first.world().frame();
        String id = frame.ground().keySet().stream().filter(key -> "shield".equals(frame.types().get(key)))
                .findFirst().orElseThrow();
        await(second, view -> view.frame().ground().containsKey(id));
        var one = Commands.action("take", id);
        var two = Commands.action("take", id);
        if (!first.play(one) || !second.play(two)) throw new AssertionError("Contested admission");
        var left = await(first, view -> !first.pending(one) && !view.frame().ground().containsKey(id));
        var right = await(second, view -> !second.pending(two) && !view.frame().ground().containsKey(id));
        boolean leftWon = left.frame().inventory().contains(id);
        var loser = leftWon ? second : first;
        var winner = leftWon ? first : second;
        if (leftWon == right.frame().inventory().contains(id) || loser.world().frame().types().containsKey(id)
                || loser.receipt() != null || winner.receipt() == null || !id.equals(winner.receipt().item())) {
            throw new AssertionError("Exactly one private shield");
        }
    }

    /** Redirect an actual walk, release under queue pressure and discard a lost target.
     * @param session controlling connection after reconnect
     * @throws InterruptedException if the test is stopped
     */
    private static void movement(AccountSession session) throws InterruptedException {
        var smith = session.world().frame().actors().stream().filter(a -> a.name().equals(Game.SMITH)
                && a.attitude() > 0 && a.reference() != 0).findFirst().orElseThrow();
        var first = new Point(24, 15);
        var second = new Point(18, 22);
        if (!session.play(new Command("move", "first", "", first.x(), first.y()))) throw new AssertionError("Walk");
        var walk = await(session, view -> first.equals(self(view).target()));
        if (!session.play(new Command("run", "gait", "", 0, 0))) throw new AssertionError("Gait");
        await(session, view -> "run".equals(view.frame().gait()) && first.equals(self(view).target())
                && self(view).x() > self(walk).x());
        if (!session.play(new Command("move", "second", "", second.x(), second.y()))) throw new AssertionError("Redirect");
        await(session, view -> second.equals(self(view).target()) && self(view).y() > self(walk).y());

        long count = session.statistics().requests();
        for (int i = 0; i < 4; i++) {
            if (!session.play(new Command("walk", "queue" + i, "", 0, 0))) throw new AssertionError("Early limit");
        }
        if (session.play(new Command("move", "overflow", "", 24, 15)) || session.rejection().isEmpty()
                || !session.rejection().isEmpty()) throw new AssertionError("Refusal");
        session.stop();
        session.stop();
        if (session.play(new Command("move", "late", "", 24, 15)) || session.statistics().requests() != count + 5)
            throw new AssertionError("Release ordering");
        if (session.rejection().isEmpty()) throw new AssertionError("Missing busy feedback");
        var stopped = self(await(session, view -> self(view).target() == null && "idle".equals(self(view).action())
                && "Stopp bestätigt.".equals(session.status())));
        if (stopped.y() >= second.y()) throw new AssertionError("Arrived instead of stopping");
        if (session.statistics().requests() != count + 5) throw new AssertionError("Unexpected retry");
        if (!session.play(new Command("move", "pond", "", 22.7, 10.3))) throw new AssertionError("Pond");
        var denied = self(await(session, view -> "pond".equals(view.frame().replyId())
                && "Ziel nicht erreichbar.".equals(session.rejection())));
        if (!session.rejection().isEmpty()
                || denied.x() != stopped.x() || denied.y() != stopped.y()) throw new AssertionError("Invalid goal");

        if (!session.play(new Command("move", "away", "", 31, 20))) throw new AssertionError("Walk away");
        await(session, view -> !present(view, Game.SMITH));
        long before = session.statistics().requests();
        if (session.strike(smith, true) || session.statistics().requests() != before)
            throw new AssertionError("Attack after personal sight loss");
        if (!session.play(new Command("move", "return", "", first.x(), first.y()))) throw new AssertionError("Return");
        var returned = await(session, view -> present(view, Game.SMITH) && self(view).target() == null);
        var current = returned.frame().actors().stream().filter(a -> a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        long reappeared = session.statistics().requests();
        if (current.observation() == smith.observation() || session.strike(smith, false)
                || session.statistics().requests() != reappeared || !session.strike(current, true))
            throw new AssertionError("Replaced observation");
        // Release the repeated attack while still approaching the smith, before weapon range.
        await(session, view -> new Point(current.x(), current.y()).equals(self(view).target()));
    }

    /** Locate the sole controlled actor in a confirmed view.
     * @param view current personal release
     * @return the controlled actor
     * @throws java.util.NoSuchElementException if the view lost its owner
     */
    private static Actor self(Play view) {
        return view.frame().actors().stream().filter(actor -> actor.observation() == 0).findFirst().orElseThrow();
    }

    /** Check simultaneous intents and drop the second inventory response before the game consumes it.
     * @param owner controlling account
     * @param witness passive observer at the same spawn
     * @param sword exact shared piece
     * @throws InterruptedException if the test is stopped
     */
    private void collect(AccountSession owner, AccountSession witness, String sword) throws InterruptedException {
        // Approach first so the transfer can complete during the original command.
        var position = owner.world().frame().ground().get(sword);
        if (!owner.play(new Command("move", "approach", "", position.x(), position.y()))) {
            throw new AssertionError("Approach");
        }
        await(owner, view -> view.frame().actors().stream().anyMatch(actor -> actor.observation() == 0
                && Math.hypot(actor.x() - position.x(), actor.y() - position.y()) < 1));
        long requests = owner.statistics().requests();
        var take = new Command("take", "pick", sword, 0, 0);
        if (!owner.play(take) || owner.play(take) || !owner.play(new Command("cancel", "stop", "", 0, 0))) {
            throw new AssertionError("Overlapping requests");
        }
        // The two intents are admitted together. The server requires one additional receipt read.
        if (owner.statistics().requests() != requests + 2) throw new AssertionError("Command admission");
        var bag = await(owner, view -> view.frame().inventory().contains(sword) && owner.receipt() != null);
        var pickup = owner.receipt();
        if (!pickup.request().equals("pick") || !pickup.action().equals("take") || !pickup.item().equals(sword)
                || pickup.revision() != bag.inventoryRevision() || owner.statistics().requests() != requests + 3) {
            throw new AssertionError("Pickup correlation");
        }
        var gone = await(witness, view -> !view.frame().ground().containsKey(sword));
        if (gone.frame().types().containsKey(sword)) throw new AssertionError("Private pickup disclosed");

        if (!owner.play(new Command("equip", "wear", sword, 0, 0))) throw new AssertionError("Equip");
        var publicView = await(witness, view -> view.frame().actors().stream().anyMatch(actor ->
                actor.name().equals("Falk") && actor.equipped().stream()
                        .anyMatch(key -> "sword".equals(view.frame().types().get(key)))));
        if (publicView.frame().types().containsKey(sword)) throw new AssertionError("Equipment UUID disclosed");
        owner.disconnect();
        accounts.await(owner, Page.RECOVERING, "Wiederanschluss");
        withdrawn(owner);
        accounts.await(owner, Page.WORLD, "");
        var recovered = await(owner, view -> owner.receipt() != null);
        var wear = owner.receipt();
        if (!wear.request().equals("wear") || !wear.action().equals("equip") || !wear.item().equals(sword)
                || wear.revision() != pickup.revision() + 1 || wear.revision() != recovered.inventoryRevision()) {
            throw new AssertionError("Unconfirmed equipment after reconnect");
        }
        equipped(recovered, sword);
    }

    /** Require the same piece in the owner's hand only.
     * @param view current personal baseline
     * @param sword original piece UUID
     */
    private static void equipped(Play view, String sword) {
        var frame = view.frame();
        if (!"sword".equals(frame.types().get(sword)) || frame.inventory().contains(sword)
                || frame.ground().containsKey(sword) || frame.actors().stream().noneMatch(actor ->
                actor.name().equals("Falk") && actor.observation() == 0 && actor.equipped().contains(sword))) {
            throw new AssertionError("Sword ownership");
        }
    }

    /** Select a trained character, reject a conflicting class and retry with the confirmed selection.
     * @param session game controller on the roster page
     * @param name unique public name in this fixture
     * @return first released personal view
     * @throws InterruptedException if the test is stopped
     */
    private Play enter(AccountSession session, String name) throws InterruptedException {
        Hero hero = session.roster().heroes().stream().filter(item -> name.equals(item.name())).findFirst().orElseThrow();
        session.select(hero.id());
        accounts.await(session, Page.ROSTER, "ausgewählt");
        var before = session.roster();
        session.join("warrior");
        if (session.page() != Page.ROSTER || !session.roster().equals(before)
                || !session.status().contains("bereits festgelegt")) throw new AssertionError("Class change");
        withdrawn(session);
        session.join("");
        withdrawn(session);
        accounts.await(session, Page.WORLD, "");
        var first = await(session, view -> true);
        if (!hero.id().equals(session.roster().selected()) || session.receipt() != null || first.sequence() < 1
                || first.inventoryRevision() == null || first.patch() == null || first.frame().actors().stream()
                .noneMatch(actor -> actor.observation() == 0 && actor.name().equals(name))) {
            throw new AssertionError("Personal view");
        }
        return first;
    }

    /** Verify immediate withdrawal and the authorised selection after server acknowledgement.
     * @param session visiting controller
     * @throws InterruptedException if the test is stopped
     */
    private void leave(AccountSession session) throws InterruptedException {
        var selected = session.roster().selected();
        session.leave();
        withdrawn(session);
        accounts.await(session, Page.ROSTER, "");
        withdrawn(session);
        if (!selected.equals(session.roster().selected())) throw new AssertionError("Selection after departure");
    }

    /** Check that the previous view cannot be consulted or acted on.
     * @param session controller outside a confirmed visit
     */
    private static void withdrawn(AccountSession session) {
        if (session.world() != null || session.receipt() != null
                || session.window(null) != null || !session.surfaces().isEmpty()
                || session.play(new Command("cancel", "blocked", "", 0, 0))) throw new AssertionError("Stale authority");
    }

    /** Identify a public character in the synthetic world.
     * @param view current observation
     * @param name unique public character name
     * @return whether the character is visible
     */
    private static boolean present(Play view, String name) {
        return view.frame().actors().stream().anyMatch(actor -> name.equals(actor.name()));
    }

    /** Pump game updates without issuing any network commands.
     * @param session controller receiving the stream
     * @param ready condition on one complete projection
     * @return the matching projection
     * @throws InterruptedException if the test is stopped
     */
    private static Play await(AccountSession session, Predicate<Play> ready) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            session.tick();
            session.look(null);
            var view = session.world();
            if (view != null && session.window(null) != view.patch()) throw new AssertionError("Mismatched map");
            if (view != null && view.result() != null) throw new AssertionError("Receipt applied as a view");
            if (view != null && ready.test(view)) return view;
            Thread.sleep(10);
        } while (System.nanoTime() < until);
        throw new AssertionError("Missing update on " + session.page());
    }
}
