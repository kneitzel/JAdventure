package org.jadv.server;

import de.jadventure.world.combat.model.Participation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;

/** Prepare a disposable reward recipient and independent observer for the native window check. */
public final class RewardFixture {
    /** Test launcher only. */
    private RewardFixture() { }

    /** Create two accounts and commit one victory for the fallen participant.
     * @param args no command-line arguments
     * @throws Exception on an unsafe target or a failed fixture write
     */
    public static void main(String[] args) throws Exception {
        var folder = Path.of("").toRealPath();
        var secret = System.getenv("JADV_TEST_SECRET");
        if (args.length != 0 || !folder.getFileName().toString().equals("jadv-rewards")
                || secret == null || !secret.matches("[A-Za-z0-9_-]{32}"))
            throw new IllegalArgumentException("Nur im isolierten Prüfprofil.");
        try (var files = Files.list(folder)) {
            if (files.findAny().isPresent()) throw new IllegalArgumentException("Prüfprofil muss leer sein.");
        }
        var database = new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", folder.resolve("accounts").toString()));
        try {
            database.initialize();
            var accounts = new Accounts(database);
            accounts.bootstrap(password -> { });
            var recipient = accounts.create("Robin", secret, false, false, false);
            var observer = accounts.create("Mira", secret, false, false, false);
            var hero = accounts.getHeroes().create(recipient.id(), "Falk", "human", "mage");
            accounts.getHeroes().create(observer.id(), "Luna", "human", "priest");
            var clock = Clock.systemUTC();
            var groups = new Groups(clock, 6);
            var worlds = new Worlds(accounts, groups, clock, 8, 2);
            groups.enter(hero);
            worlds.enter(hero, new org.jadv.protocol.model.Race("human", "Mensch", "", 180, 43, 100, 100, "human", true));
            var party = worlds.party(hero.id());
            party.abilities(hero.id()).adjust("Leben", -172_000, clock.millis());
            worlds.tick(true);
            if (party.living(hero.id())) throw new IllegalStateException("Fehlender Todesfall");
            worlds.leave(hero.id());
            var fight = new Participation(UUID.randomUUID(), false);
            fight.credit(1, hero.id(), UUID.randomUUID(), "damage", 50, true);
            fight.death(hero.id());
            accounts.getRewards().book(fight.finish("dragon"), clock.millis());
        } finally {
            database.release();
        }
        System.out.println("REWARD_FIXTURE_OK");
    }
}
