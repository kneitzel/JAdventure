package org.jadv.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;

/** JADV-42/46–48/103. Exercise the game controller against a disposable account server without entering a world. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class CharacterCheck {
    /** Common bounded waits, login and credential safeguards. */
    private final AccountCheck accounts;

    /** Run against an empty store or check the same identities after restarting the server.
     * @param args local server port and phase selected by the test runner
     * @throws IOException if a test socket or the temporary identity file is unavailable
     * @throws IllegalArgumentException for an unrecognised phase or nonnumeric port
     * @throws IllegalStateException when the test profile guard is absent
     * @throws InterruptedException if the test is stopped
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        var accounts = AccountCheck.loopback(args[0]);
        var check = new CharacterCheck(accounts);
        boolean fresh = switch (args[1]) {
            case "create" -> true;
            case "return" -> false;
            default -> throw new IllegalArgumentException("Unknown test phase");
        };
        if (fresh) {
            accounts.create();
            new PickerCheck(accounts).run();
        }
        try (var robin = new AccountSession(); var mira = new AccountSession()) {
            accounts.login(robin, "Robin", System.getenv("JADV_TEST_ROBIN"));
            accounts.login(mira, "Mira", System.getenv("JADV_TEST_MIRA"));
            check.list(robin);
            check.list(mira);
            if (fresh) {
                if (!robin.roster().heroes().isEmpty() || !mira.roster().heroes().isEmpty()) {
                    throw new AssertionError("Unexpected characters");
                }
                check.fill(robin);
                check.ownership(mira, robin.roster().heroes().getLast());
                check.deletion(mira);
            }
            check.identities(robin, mira, fresh);
            if (fresh) check.recover(robin);
        }
    }

    /** Fetch the current binding and verify the default capacity and playable catalogue.
     * @param session connected game controller
     * @throws InterruptedException if the test is stopped
     */
    private void list(AccountSession session) throws InterruptedException {
        session.list();
        accounts.await(session, Page.ROSTER, "geladen");
        var roster = session.roster();
        if (roster.limit() != 5 || roster.races().size() != 1) throw new AssertionError("Catalogue size");
        var race = roster.races().getFirst();
        if (!race.playable() || !race.id().equals("human") || !race.model().equals("human")
                || !race.label().equals("Mensch") || race.heightCm() != 180 || race.radiusCm() != 43
                || race.vision() != 100 || race.visibility() != 100) throw new AssertionError("Human attributes");
    }

    /** Verify a rejected creation preserves all released data, including the selected character.
     * @param session signed-in player
     * @param name proposed name
     * @param race proposed race key
     * @param vocation proposed class key
     * @param reason expected feedback
     * @throws InterruptedException if the test is stopped
     */
    private void reject(AccountSession session, String name, String race, String vocation, String reason)
            throws InterruptedException {
        var before = session.roster();
        session.create(name, race, vocation);
        accounts.await(session, Page.ROSTER, reason);
        if (!session.creationFailed() || !before.equals(session.roster())) throw new AssertionError("Rejected creation");
    }

    /** Require the newly assigned identity and class in the server response.
     * @param session signed-in player
     * @param name public character name
     * @param vocation published class key
     * @return the new character
     * @throws InterruptedException if the test is stopped
     */
    private Hero create(AccountSession session, String name, String vocation) throws InterruptedException {
        var before = session.roster().heroes();
        session.create(name, "human", vocation);
        accounts.await(session, Page.ROSTER, "erstellt");
        var heroes = session.roster().heroes();
        var hero = heroes.stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
        if (session.creationFailed() || heroes.size() != before.size() + 1 || !heroes.containsAll(before)
                || !hero.race().equals("human") || !hero.vocation().equals(vocation)) {
            throw new AssertionError("Incorrect character");
        }
        return hero;
    }

    /** Correct invalid inputs, fill Robin's five slots and select a character other than the first or last.
     * @param robin empty owner roster
     * @throws InterruptedException if the test is stopped
     */
    private void fill(AccountSession robin) throws InterruptedException {
        reject(robin, "Falk1", "dragon", "warrior", "Spielbare Rasse");
        reject(robin, "Falk1", "human", "", "Klasse wählen");
        reject(robin, "1Falk", "human", "warrior", "mit Buchstaben beginnen");
        if (Vocation.HUMAN.size() != 5) throw new AssertionError("Expected five classes");
        int slot = 0;
        for (var vocation : Vocation.HUMAN) create(robin, "Falk" + ++slot, vocation.key());
        var chosen = robin.roster().heroes().get(2);
        robin.select(chosen.id());
        accounts.await(robin, Page.ROSTER, "ausgewählt");
        if (!chosen.id().equals(robin.roster().selected())) throw new AssertionError("Selection");
        reject(robin, "Falk6", "human", "mage", "Höchstens fünf Figuren");
    }

    /** Reject a case-insensitive name collision and attempts to use another account's character.
     * @param mira second account
     * @param foreign confirmed character owned by Robin
     * @throws InterruptedException if the test is stopped
     */
    private void ownership(AccountSession mira, Hero foreign) throws InterruptedException {
        reject(mira, "fALK5", "human", "mage", "Figurenname bereits vergeben");
        var luna = create(mira, "Luna1", "mage");
        mira.select(luna.id());
        accounts.await(mira, Page.ROSTER, "ausgewählt");
        var own = mira.roster();
        if (!luna.id().equals(own.selected())) throw new AssertionError("Luna not selected");
        mira.select(foreign.id());
        accounts.await(mira, Page.ROSTER, "Figur nicht verfügbar");
        if (!own.equals(mira.roster())) throw new AssertionError("Foreign selection");
        list(mira);
        mira.prepareDelete(foreign.id());
        accounts.await(mira, Page.ROSTER, "Figur nicht verfügbar");
        if (mira.deletion() != null || !own.equals(mira.roster())) throw new AssertionError("Foreign deletion");
    }

    /** Decline and then confirm deletion of an unselected character while preserving Luna.
     * @param mira owner of the surviving character
     * @throws InterruptedException if the test is stopped
     */
    private void deletion(AccountSession mira) throws InterruptedException {
        var survivor = mira.roster();
        var extra = create(mira, "Abschied", "rogue");
        decide(mira, extra, false, mira.roster());
        decide(mira, extra, true, survivor);
        var replacement = create(mira, extra.name(), "warrior");
        if (extra.id().equals(replacement.id())) throw new AssertionError("Reused identity");
        mira.select(extra.id());
        accounts.await(mira, Page.ROSTER, "Figur nicht verfügbar");
        decide(mira, replacement, true, survivor);
    }

    /** Require a fresh offer for this exact identity, then read the result back from the server.
     * @param session character owner
     * @param target character to remove or retain
     * @param confirm true to delete, false to cancel
     * @param expected roster after the decision
     * @throws InterruptedException if the test is stopped
     */
    private void decide(AccountSession session, Hero target, boolean confirm, Roster expected) throws InterruptedException {
        var before = session.roster();
        session.prepareDelete(target.id());
        accounts.await(session, Page.ROSTER, "bestätigen");
        if (!target.equals(session.deletion()) || !before.equals(session.roster())) throw new AssertionError("Delete offer");
        if (confirm) session.delete();
        else session.keep();
        if (session.deletion() != null) throw new AssertionError("Reusable offer");
        accounts.await(session, Page.ROSTER, confirm ? "gelöscht" : "behalten");
        if (!expected.equals(session.roster())) throw new AssertionError("Delete response");
        list(session);
        if (!expected.equals(session.roster())) throw new AssertionError("Stored deletion result");
    }

    /** Check the public fields and permanent UUID of every synthetic character across JVM lifetimes.
     * @param robin first account
     * @param mira second account
     * @param fresh true to record the original identities, false to compare after restart
     * @throws IOException if the temporary identity file cannot be written or read
     */
    private void identities(AccountSession robin, AccountSession mira, boolean fresh) throws IOException {
        var first = robin.roster().heroes();
        var second = mira.roster().heroes();
        if (first.size() != 5 || second.size() != 1) throw new AssertionError("Ownership counts");
        var rows = Stream.concat(first.stream(), second.stream())
                .map(hero -> hero.id() + " " + hero.name() + " " + hero.race() + " " + hero.vocation()).toList();
        var file = Path.of(System.getProperty("user.home"), "characters.txt");
        if (fresh) Files.write(file, rows, StandardOpenOption.CREATE_NEW);
        else if (!Files.readAllLines(file).equals(rows)) throw new AssertionError("Character changed on restart");
    }

    /** Read the confirmed selection on the new binding after explicit takeover and again after connection loss.
     * @param robin previous owner of the game connection
     * @throws InterruptedException if the test is stopped
     */
    private void recover(AccountSession robin) throws InterruptedException {
        var expected = robin.roster();
        try (var next = new AccountSession()) {
            accounts.offer(next);
            if (!Roster.EMPTY.equals(next.roster())) throw new AssertionError("Roster before takeover");
            next.takeover();
            accounts.await(next, Page.ACCOUNT, "");
            accounts.await(robin, Page.ENTRY, "Sitzung beendet");
            if (!Roster.EMPTY.equals(robin.roster())) throw new AssertionError("Previous roster retained");
            list(next);
            if (!expected.equals(next.roster())) throw new AssertionError("Selection after takeover");
            next.disconnect();
            accounts.await(next, Page.RECOVERING, "Wiederanschluss");
            if (!Roster.EMPTY.equals(next.roster())) throw new AssertionError("Roster during outage");
            accounts.await(next, Page.ACCOUNT, "wiederhergestellt");
            list(next);
            if (!expected.equals(next.roster())) throw new AssertionError("Selection after reconnect");
        }
    }
}
