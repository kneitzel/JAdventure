package org.jadv.server.session.facade;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage.Snapshot;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.reward.Rewards;
import org.jadv.server.travel.RunLifetime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises ordinary character sessions and durable zero-fare arrivals in a small authored world. */
@Tag("JADV-185")
@Tag("JADV-186")
final class AuthoredTravelTest {
    /** Writer for the isolated original JSON fixtures. */
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Time limit for a local path with at most thirteen metres of walking. */
    private static final int TURN_LIMIT = 180;
    /** One point just inside the Human exit. */
    private static final Point HUMAN_GATE = new Point(15, 14);
    /** One point just west of the Human exit. */
    private static final Point HUMAN_APPROACH = new Point(12, 14);
    /** A legal source point from which the original road crosses the boundary in one step. */
    private static final Point HUMAN_THRESHOLD = new Point(13.95, 14);
    /** A point inside the alpha's ordinary acquisition area and outside the authored road exit. */
    private static final Point ALPHA_APPROACH = new Point(12.5, 17.8);
    /** Named return from the Orc route with its own heading. */
    private static final Point HUMAN_ARRIVAL = new Point(12.25, 14.75);
    /** Arrival inside the Orc exit deliberately stresses the no-rebound guard. */
    private static final Point ORC_ARRIVAL = new Point(23.5, 14.5);
    /** One point west of the Orc exit. */
    private static final Point ORC_APPROACH = new Point(20.5, 14.5);
    /** One point inside the Orc exit. */
    private static final Point ORC_GATE = new Point(23.75, 14.5);
    /** A reachable position in the private boss room, west of its entrance. */
    private static final Point KEEPER_APPROACH = new Point(20, 14.5);
    /** Past the far edge of the private exit. Return from here under own movement to take the exit. */
    private static final Point PRIVATE_EXIT_APPROACH = new Point(26, 14.5);

    /** Independent H2 state and source definitions. */
    @TempDir
    Path directory;

    /** A running private boss closes its own activation. A reserved visit and separate playthrough keep their rights.
     * @throws Exception on authored projection, admission or persistence failure */
    @Test @Tag("JADV-204")
    void privateBossLockIsLocalToItsRunAndTheSameVisitCanResume() throws Exception {
        Player attacker;
        String room;
        UUID run;
        Database database;
        Population.Resident original;
        long restart;
        try (var game=start(privateSnapshot("INSTANCE_WHILE_ACTIVE"))) {
            database=game.database;
            String source=game.startup.start("human").key();
            room=game.startup.level(source).passage(HUMAN_THRESHOLD,HUMAN_GATE).target();
            assertNull(game.startup.level(room));
            assertNotNull(game.startup.privateLevel(room));
            assertThrows(IllegalArgumentException.class,()->game.sessions.getWorlds().load(room));
            attacker=game.enter("keeper-fighter","Tara");
            var groupMember=game.enter("keeper-friend","Ilja");
            var outsider=game.enter("keeper-other-group","Rosa");
            var offer=game.sessions.getGroups().propose(attacker.hero,groupMember.hero,false);
            game.sessions.getGroups().decide(groupMember.hero,offer.id(),true);

            game.move(attacker,HUMAN_GATE);
            Player first=attacker;
            game.await(()->game.location(first).level().equals(room));
            assertEquals(room,game.sessions.relocation(attacker.token).level());
            var world=game.sessions.getWorlds();
            var party=world.party(attacker.hero);
            original=party.inhabitants().getFirst();
            run=world.getRuns().bound(attacker.hero,room).run().id();
            var stay=world.stay(attacker.hero);
            assertFalse(party.sealed());
            game.strikeKeeper(attacker);
            game.await(party::sealed);
            assertTrue(party.encounterOngoing());

            game.move(groupMember,HUMAN_GATE);
            game.advance(TURN_LIMIT);
            assertEquals(source,game.location(groupMember).level());
            assertTrue(trips(database,groupMember.hero).isEmpty());
            assertNull(world.getRuns().bound(groupMember.hero,room));

            game.move(outsider,HUMAN_GATE);
            game.await(()->game.location(outsider).level().equals(room));
            assertEquals(room,game.sessions.relocation(outsider.token).level());
            var separate=world.getRuns().bound(outsider.hero,room).run().id();
            assertNotEquals(run,separate);
            assertFalse(world.party(outsider.hero).sealed());

            game.sessions.lost(attacker.token);
            assertTrue(party.sealed());
            var resumed=game.sessions.resume(attacker.token);
            assertEquals(stay,world.stay(attacker.hero));
            assertEquals(run,world.getRuns().bound(attacker.hero,room).run().id());
            assertTrue(party.sealed());
            attacker=new Player(attacker.login,attacker.password,resumed.token(),attacker.hero);
            assertEquals(1,trips(database,attacker.hero).size());
            restart=game.clock.millis()+2_000;
        }
        database.release();
        var reopenedDatabase=fixtureDatabase();
        try {
            reopenedDatabase.migrate();
            try (var reopened=start(reopenedDatabase,restart)) {
                var player=reopened.reenter(attacker);
                assertEquals(room,reopened.location(player).level());
                assertEquals(run,reopened.sessions.getWorlds().getRuns().bound(player.hero,room).run().id());
                var party=reopened.sessions.getWorlds().party(player.hero);
                assertFalse(party.sealed());
                assertFalse(party.encounterOngoing());
                assertNull(party.victory());
                var recreated=party.inhabitants().getFirst();
                assertNotEquals(original.incarnation(),recreated.incarnation());
                assertEquals(original.home(),recreated.home());
                assertEquals(original.level(),recreated.level());
                assertEquals(1,trips(reopenedDatabase,player.hero).size());
            }
        } finally {
            reopenedDatabase.release();
        }
    }

    /** Returning to an ancestor in a private chain must leave a durable route back to public ground.
     * @throws Exception on authored projection, movement or deadline settlement failure */
    @Test @Tag("JADV-204")
    void nestedPrivateRouteRetainsPublicReturnAfterBothRunsExpire() throws Exception {
        try (var game=start(nestedSnapshot())) {
            var player=game.enter("nested-traveller","Jana");
            String first=game.walkToOtherLevel(player,HUMAN_GATE);
            var runs=game.sessions.getWorlds().getRuns();
            var original=runs.bound(player.hero,first);
            assertNull(original.sourceRun());
            String second=game.walkToOtherLevel(player,new Point(26.25,20));
            assertEquals(original.run().id(),runs.bound(player.hero,second).sourceRun());
            assertEquals(first,game.walkToOtherLevel(player,new Point(17.25,20.5)));
            assertEquals(original.entry(),runs.bound(player.hero,first).entry());
            assertNull(runs.bound(player.hero,first).sourceRun());

            game.sessions.logout(player.token);
            game.clock.advance(RunLifetime.IDLE+1);
            var reopened=game.reenter(player);
            assertEquals(original.entry(),game.location(reopened));
            assertNull(runs.bound(player.hero,first));
            assertNull(runs.bound(player.hero,second));
            assertEquals(3,trips(game.database,player.hero).size());
        }
    }

    /** The closed encounter area rejects an outside approach inside the same run and leaves its ordinary exit usable.
     * @throws Exception on authored projection, movement or definitive journey booking failure */
    @Test @Tag("JADV-204") @Tag("JADV-190")
    void bossRegionBlocksItsOwnBoundaryWhileTheOrdinaryExitStaysOpen() throws Exception {
        try (var game=start(privateSnapshot("AREA_WHILE_ACTIVE"))) {
            var attacker=game.enter("region-fighter","Dana");
            var watcher=game.enter("region-friend","Iris");
            String source=game.startup.start("human").key();
            var offer=game.sessions.getGroups().propose(attacker.hero,watcher.hero,false);
            game.sessions.getGroups().decide(watcher.hero,offer.id(),true);
            for (var player:List.of(attacker,watcher)) {
                game.move(player,HUMAN_GATE);
                game.await(()->!game.location(player).level().equals(source));
                assertEquals(game.location(player).level(),game.sessions.relocation(player.token).level());
            }
            var party=game.sessions.getWorlds().party(attacker.hero);
            assertEquals(party,game.sessions.getWorlds().party(watcher.hero));
            game.strikeKeeper(attacker);
            game.await(party::encounterOngoing);
            assertFalse(party.sealed());
            assertTrue(party.encounterEntryBlocked(watcher.hero,KEEPER_APPROACH,false));
            assertFalse(party.encounterEntryBlocked(attacker.hero,KEEPER_APPROACH,true));

            game.move(watcher,KEEPER_APPROACH);
            game.advance(40);
            assertTrue(game.location(watcher).point().x()>22);
            assertEquals(1,trips(game.database,watcher.hero).size());
            game.move(watcher,PRIVATE_EXIT_APPROACH);
            game.await(()->game.near(watcher,PRIVATE_EXIT_APPROACH));
            game.move(watcher,ORC_GATE);
            game.await(()->game.location(watcher).level().equals(source));
            assertEquals(2,trips(game.database,watcher.hero).size());
            assertTrue(party.encounterOngoing());
        }
    }

    /** Default summons never create a personal award, even when they share an ordinary loot template.
     * @throws Exception on test content, combat or durable booking failure */
    @Test @Tag("JADV-204") @Tag("JADV-197")
    void defaultSummonsPayNothingInRepeatedFailedAttempts() throws Exception { summonBooking(false); }

    /** An explicit contribution to a summon can share the ordinary boss budget after verified victory only.
     * @throws Exception on test content, combat or durable booking failure */
    @Test @Tag("JADV-204") @Tag("JADV-197")
    void budgetedSummonsShareOnlyTheConfirmedBossReceipt() throws Exception { summonBooking(true); }

    /** @param budgeted whether the explicit contribution exception is in effect */
    private void summonBooking(boolean budgeted) throws Exception {
        try (var game=start(summonSnapshot(budgeted))) {
            var lead=game.enter("summon-lead","Ada");
            var helper=game.enter("summon-helper","Enna");
            var invitation=game.sessions.getGroups().propose(lead.hero,helper.hero,false);
            game.sessions.getGroups().decide(helper.hero,invitation.id(),true);
            for (var player:List.of(lead,helper)) game.walkToOtherLevel(player,HUMAN_GATE);
            var party=game.sessions.getWorlds().party(lead.hero);
            assertEquals(party,game.sessions.getWorlds().party(helper.hero));
            var original=party.inhabitants().stream().filter(npc->npc.role().equals("BOSS")).findFirst().orElseThrow();
            var existing=party.inhabitants().stream().filter(npc->npc.role().equals("WOLF")).findFirst().orElseThrow();
            game.database.transaction(c->Rewards.money(c,helper.hero,3));
            var earlier=trips(game.database,helper.hero);

            game.strikeKeeper(lead);
            game.await(()->party.summons().size()==5);
            var old=party.summons().stream().map(Population.Resident::incarnation).collect(java.util.stream.Collectors.toSet());
            game.fightSummon(helper,party);
            assertEquals(List.of(),victoryReceipts(game.database));
            assertEquals(3L,game.database.transaction(c->Rewards.money(c,helper.hero,0)).longValue());

            party.abortEncounter();
            assertTrue(party.summons().isEmpty());
            game.await(()->!party.encounterOngoing());
            var recreated=party.inhabitants().stream().filter(npc->npc.role().equals("BOSS")).findFirst().orElseThrow();
            assertNotEquals(original.incarnation(),recreated.incarnation());
            assertEquals(original.home(),recreated.home());
            assertEquals(original.level(),recreated.level());
            assertTrue(party.inhabitants().stream().anyMatch(npc->npc.incarnation().equals(existing.incarnation())));
            assertEquals(earlier,trips(game.database,helper.hero));
            assertEquals(List.of(),victoryReceipts(game.database));

            game.strikeKeeper(lead);
            game.await(()->party.summons().size()==5);
            assertTrue(party.summons().stream().noneMatch(npc->old.contains(npc.incarnation())));
            game.fightSummon(helper,party);
            assertEquals(List.of(),victoryReceipts(game.database));
            var boss=party.inhabitants().stream().filter(npc->npc.incarnation().equals(recreated.incarnation()))
                    .findFirst().orElseThrow();
            assertTrue(party.living(lead.hero));
            game.finishFixtureEnemy(lead,party,boss);
            game.advance(20);
            var after=party.inhabitants().stream().filter(npc->npc.incarnation().equals(boss.incarnation()))
                    .findFirst().orElseThrow();
            assertFalse(after.alive(),"Boss pulse life "+boss.life()+" → "+after.life());
            assertFalse(party.encounterOngoing());
            var receipts=victoryReceipts(game.database);
            assertEquals(1,receipts.size(),"No durable boss victory after confirmed death");
            assertEquals(7L,game.database.transaction(c->Rewards.money(c,lead.hero,0)).longValue());
            assertEquals(budgeted?10L:3L,game.database.transaction(c->Rewards.money(c,helper.hero,0)).longValue());
            game.advance(30);
            assertEquals(receipts,victoryReceipts(game.database));
            assertEquals(earlier,trips(game.database,helper.hero));
        }
    }

    /** @param database authoritative fixture ledger @return settled victory keys */
    private static List<UUID> victoryReceipts(Database database) throws SQLException {
        return database.transaction(c->{
            try (var query=c.createStatement(); var rows=query.executeQuery("SELECT attempt FROM game_world.victory ORDER BY attempt")) {
                var ids=new ArrayList<UUID>();
                while (rows.next()) ids.add(rows.getObject(1,UUID.class));
                return List.copyOf(ids);
            }
        });
    }

    /**
     * A walk order and a subsequent run order each cross at most once and publish distinct authored arrivals.
     * @throws Exception on preparation, session or storage failure
     */
    @Test
    void ownMovementCrossesBothWaysForFreeAndPublishesExactArrivalsOnce() throws Exception {
        try (var game = start()) {
            var player = game.enter("traveller", "Lea");
            String human = game.startup.start("human").key();
            String orc = game.startup.start("orc").key();
            long startingBalance = game.database.transaction(connection -> Rewards.money(connection, player.hero, 9));
            var humanStay = game.sessions.getWorlds().stay(player.hero);
            game.move(player, HUMAN_GATE);
            game.await(() -> game.location(player).level().equals(orc));
            var orcStay = game.sessions.getWorlds().stay(player.hero);
            assertNotEquals(humanStay, orcStay);
            assertEquals(new Party.Location(orc, ORC_ARRIVAL), game.location(player));
            assertEquals(135d, game.heading(player), 0.0001);
            var enteredOrc = game.sessions.relocationDetail(player.token);
            assertEquals(orc, enteredOrc.roster().level());
            assertEquals("Orklager", enteredOrc.notice());
            assertEquals(Roster.EMPTY, game.sessions.relocation(player.token));
            assertTrue(game.quiet(player));
            game.sessions.play(player.token, AccountPacket.command(1, "frame", "", "", "", ""), new Updates());
            game.sessions.arrivalReady(player.token);
            game.advance(59);
            assertTrue(game.quiet(player));
            game.advance(1);
            assertFalse(game.quiet(player));
            assertEquals(new Party.Location(orc, ORC_ARRIVAL), game.location(player));
            assertEquals(orcStay, game.sessions.getWorlds().stay(player.hero));
            var first = trips(game.database, player.hero);
            assertEquals(List.of(new Trip(human, orc, ORC_ARRIVAL, 0, 135d, 1000, 3000)), first);

            game.move(player, ORC_APPROACH);
            game.await(() -> game.near(player, ORC_APPROACH));
            assertEquals(first, trips(game.database, player.hero));
            game.command(player, new Command("run", UUID.randomUUID().toString(), "", 0, 0));
            game.move(player, ORC_GATE);
            game.await(() -> game.location(player).level().equals(human));
            assertNotEquals(orcStay, game.sessions.getWorlds().stay(player.hero));
            assertEquals(new Party.Location(human, HUMAN_ARRIVAL), game.location(player));
            assertEquals(270d, game.heading(player), 0.0001);
            var enteredHuman = game.sessions.relocationDetail(player.token);
            assertEquals(human, enteredHuman.roster().level());
            assertEquals("Menschendorf", enteredHuman.notice());
            assertFalse(game.quiet(player));
            assertEquals(Roster.EMPTY, game.sessions.relocation(player.token));
            assertEquals(List.of(new Trip(human, orc, ORC_ARRIVAL, 0, 135d, 1000, 3000), new Trip(orc, human, HUMAN_ARRIVAL, 0, 270d, 0, 0)),
                    trips(game.database, player.hero));
            long remainingBalance = game.database.transaction(connection -> Rewards.money(connection, player.hero, 0));
            assertEquals(startingBalance, remainingBalance);
        }
    }

    /**
     * Landing or login inside a gate, and an ordinary follow path through it, grant no travel receipt.
     * A leader who enters it under their own input travels alone while retaining the group.
     * @throws Exception on preparation, session or storage failure
     */
    @Test
    void loginTeleportAndFollowingDoNotUseTheExitAndGroupSurvivesOwnEntry() throws Exception {
        try (var game = start()) {
            var follower = game.enter("follower", "Lia");
            var leader = game.enter("leader", "Tia");
            String human = game.startup.start("human").key();
            String orc = game.startup.start("orc").key();
            var firstVisit = game.sessions.getWorlds().stay(follower.hero);
            game.teleport(follower, HUMAN_GATE);
            game.advance(15);
            assertEquals(new Party.Location(human, HUMAN_GATE), game.location(follower));
            assertEquals(firstVisit, game.sessions.getWorlds().stay(follower.hero));
            assertEquals(Roster.EMPTY, game.sessions.relocation(follower.token));
            game.sessions.logout(follower.token);
            var reentered = game.reenter(follower);
            game.advance(12);
            assertEquals(new Party.Location(human, HUMAN_GATE), game.location(reentered));
            assertTrue(trips(game.database, reentered.hero).isEmpty());
            game.teleport(reentered, HUMAN_APPROACH);
            game.teleport(leader, new Point(20.5, 14));

            var offer = game.sessions.getGroups().propose(leader.hero, reentered.hero, false);
            game.sessions.getGroups().decide(reentered.hero, offer.id(), true);
            UUID group = game.sessions.getGroups().view(leader.hero).id();
            var following = game.sessions.social(reentered.token, Wizard.data("action", "follow", "name", "Tia"));
            assertEquals("Folgen aktiv", following.getFieldsOrThrow("following").getStringValue());
            game.await(() -> game.location(reentered).point().x() >= 14.25);
            assertEquals(human, game.location(reentered).level());
            assertTrue(trips(game.database, reentered.hero).isEmpty());

            game.move(leader, HUMAN_GATE);
            game.await(() -> game.location(leader).level().equals(orc));
            assertEquals(orc, game.sessions.relocation(leader.token).level());
            assertEquals(human, game.location(reentered).level());
            assertEquals(group, game.sessions.getGroups().view(leader.hero).id());
            assertEquals(group, game.sessions.getGroups().view(reentered.hero).id());
            var after = game.sessions.social(reentered.token, Wizard.data("action", "read"));
            assertEquals("", after.getFieldsOrThrow("following").getStringValue());
            assertTrue(trips(game.database, reentered.hero).isEmpty());
            assertEquals(List.of(new Trip(human, orc, ORC_ARRIVAL, 0, 135d, 1000, 3000)), trips(game.database, leader.hero));
        }
    }

    /**
     * A closed destination leaves the actor and durable receipt unchanged. Unlocking alone does not retry.
     * @throws Exception on preparation, session or storage failure
     */
    @Test
    void closedDestinationNeedsANewOwnEntryAfterUnlocking() throws Exception {
        try (var game = start()) {
            var player = game.enter("blocked", "Mia");
            String human = game.startup.start("human").key();
            String orc = game.startup.start("orc").key();
            var stay = game.sessions.getWorlds().stay(player.hero);
            game.sessions.getWorlds().lock(orc, true);
            game.move(player, HUMAN_GATE);
            game.advance(85);
            assertEquals(human, game.location(player).level());
            assertEquals(stay, game.sessions.getWorlds().stay(player.hero));
            assertTrue(trips(game.database, player.hero).isEmpty());
            assertEquals(Roster.EMPTY, game.sessions.relocation(player.token));
            var notice = game.sessions.getWorlds().party(player.hero).view(player.hero).notice();
            assertTrue(notice.contains("gesperrt"), notice);

            game.sessions.getWorlds().lock(orc, false);
            game.advance(30);
            assertEquals(stay, game.sessions.getWorlds().stay(player.hero));
            assertTrue(trips(game.database, player.hero).isEmpty());
            game.move(player, HUMAN_APPROACH);
            game.await(() -> game.near(player, HUMAN_APPROACH));
            game.move(player, HUMAN_GATE);
            game.await(() -> game.location(player).level().equals(orc));
            assertEquals(orc, game.sessions.relocation(player.token).level());
            assertEquals(List.of(new Trip(human, orc, ORC_ARRIVAL, 0, 135d, 1000, 3000)), trips(game.database, player.hero));
        }
    }

    /** A failed booking keeps live source combat. The accepted retry carries its combat aftermath.
     * @throws Exception on preparation, session or storage failure */
    @Test @Tag("JADV-190")
    void fleesAnAlphaOnlyAfterTheDestinationAcceptsTheOwnEntry() throws Exception {
        try (var game = start(false,true)) {
            var player=game.enter("fleealpha", "Elin");
            String human=game.startup.start("human").key();
            String orc=game.startup.start("orc").key();
            var source=game.sessions.getWorlds().party(player.hero);
            var origin=game.sessions.getWorlds().stay(player.hero);
            var wolf=game.armAlpha(player);
            game.await(()->source.retained(player.hero));
            assertTrue(source.living(player.hero));
            assertTrue(wolfTargets(wolf,player.hero));

            game.sessions.getWorlds().lock(orc,true);
            game.move(player,HUMAN_GATE);
            game.await(()->source.view(player.hero).notice().contains("gesperrt"));
            assertEquals(origin,game.sessions.getWorlds().stay(player.hero));
            assertTrue(trips(game.database,player.hero).isEmpty());
            assertTrue(source.retained(player.hero));
            assertTrue(wolfTargets(wolf,player.hero));

            game.sessions.getWorlds().lock(orc,false);
            game.move(player,HUMAN_APPROACH);
            game.await(()->game.near(player,HUMAN_APPROACH));
            applyPoison(source,wolf,player.hero);
            game.move(player,HUMAN_GATE);
            game.await(()->game.location(player).level().equals(orc));
            var arrival=game.sessions.getWorlds().party(player.hero);
            assertNotEquals(source,arrival);
            assertEquals(new Party.Location(orc,ORC_ARRIVAL),game.location(player));
            assertFalse(source.present(player.hero));
            assertFalse(wolfTargets(wolf,player.hero));
            assertTrue(arrival.retained(player.hero),"The confirmed crossing must carry the active combat status");
            assertTrue(game.startup.start("orc").protectedAt(ORC_ARRIVAL));
            assertEquals(List.of(new Trip(human,orc,ORC_ARRIVAL,0,135d,1000,3000)),trips(game.database,player.hero));
            var life=arrival.abilities(player.hero);
            int beforePulse=life.amount("Leben");
            game.await(()->life.amount("Leben")<beforePulse);
            assertEquals(beforePulse-1000,life.amount("Leben"));
            game.advance(99);
            assertTrue(arrival.retained(player.hero));
            game.advance(1);
            assertFalse(arrival.retained(player.hero));
        }
    }

    /** An alpha strike due on the actual crossing step settles death before any receipt or new visit.
     * @throws Exception on preparation, session or storage failure */
    @Test @Tag("JADV-190")
    void settlesALethalStrikeBeforeTheAcceptedRoadStep() throws Exception {
        try (var game = start(false,true)) {
            var player=game.enter("crossdeath", "Nora");
            String human=game.startup.start("human").key();
            var source=game.sessions.getWorlds().party(player.hero);
            var origin=game.sessions.getWorlds().stay(player.hero);
            var wolf=game.armAlpha(player);
            var actions=member(wolf,"actions");
            var remaining=actions.getClass().getDeclaredMethod("remaining",long.class);
            remaining.setAccessible(true);
            var phase=actions.getClass().getDeclaredMethod("phase");
            phase.setAccessible(true);
            for (int step=0;step<80 && !strikeDue(actions,phase,remaining,source.step());step++) game.advance(1);
            assertTrue(strikeDue(actions,phase,remaining,source.step()));
            var life=source.abilities(player.hero);
            life.adjust("Leben",1-life.amount("Leben"),game.clock.millis());

            game.move(player,HUMAN_GATE);
            game.advance(1);
            assertFalse(source.living(player.hero));
            assertTrue(game.location(player).point().x()>=14,"The accepted own step reached the exit before effects");
            assertEquals(human,game.location(player).level());
            assertEquals(origin,game.sessions.getWorlds().stay(player.hero));
            assertTrue(trips(game.database,player.hero).isEmpty());
        }
    }

    /** @param actor active resident in a controlled H2 fixture
     * @param hero player's permanent identity
     * @return whether the resident's threat list contains that precise player body
     * @throws ReflectiveOperationException if test-only internals are unavailable */
    private static boolean wolfTargets(Object actor,UUID hero) throws ReflectiveOperationException {
        var enemies=(Map<?,?>)member(member(actor,"threat"),"enemies");
        for (var enemy:enemies.keySet()) if (hero.equals(member(enemy,"hero"))) return true;
        return false;
    }

    /** @param party source simulation @param source original ordinary NPC @param hero exposed traveller
     * @throws ReflectiveOperationException if test-only application is unavailable */
    private static void applyPoison(Party party,Object source,UUID hero) throws ReflectiveOperationException {
        var target=((Map<?,?>)member(party,"walkers")).get(hero);
        fixturePoison(party,source,target,10_000,80);
    }

    /** Schedule a controlled pulse through the actual damage settlement. */
    private static void fixturePoison(Party party,Object source,Object target,long power,int delay)
            throws ReflectiveOperationException {
        var body=Class.forName("de.jadventure.world.combat.Body");
        var wound=Party.class.getDeclaredMethod("wound",body,body,String.class,long.class,int.class,int.class);
        wound.setAccessible(true);
        wound.invoke(party,source,target,"poison",power,1,delay);
    }

    /** @param actions resident's live weapon channel @param phase current phase reader
     * @param remaining remaining-step reader @param tick current source time
     * @return whether the actual windup is due to release on the next step
     * @throws ReflectiveOperationException if test-only internals are unavailable */
    private static boolean strikeDue(Object actions,java.lang.reflect.Method phase,java.lang.reflect.Method remaining,long tick)
            throws ReflectiveOperationException {
        return phase.invoke(actions).toString().equals("WINDUP") && (long)remaining.invoke(actions,tick)==1;
    }

    /** @param object existing simulation object in the test @param name member to inspect
     * @return current field value without widening the simulation's API
     * @throws ReflectiveOperationException if the fixture field no longer exists */
    private static Object member(Object object,String name) throws ReflectiveOperationException {
        for (Class<?> type=object.getClass();type!=null;type=type.getSuperclass()) {
            try {
                var member=type.getDeclaredField(name);
                member.setAccessible(true);
                return member.get(object);
            } catch (NoSuchFieldException absent) { /* Continue with the owning base class. */ }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * A lost connection before publication resumes at the committed arrival after restarting the server.
     * @throws Exception on preparation, session or storage failure
     */
    @Test
    void reconnectAfterTheUnpublishedArrivalKeepsOneReceiptAndTheConfirmedPlace() throws Exception {
        var first = start();
        Player traveller;
        String human = first.startup.start("human").key();
        String orc = first.startup.start("orc").key();
        try (first) {
            traveller = first.enter("reconnect", "Nia");
            first.move(traveller, HUMAN_GATE);
            first.await(() -> first.location(traveller).level().equals(orc));
            assertEquals(new Party.Location(orc, ORC_ARRIVAL), first.accounts.getPositions().load(traveller.hero));
            assertTrue(first.quiet(traveller));
            first.advance(79);
            assertTrue(first.quiet(traveller));
            first.advance(1);
            assertFalse(first.quiet(traveller));
            first.sessions.lost(traveller.token);
        }
        try (var restarted = start(first.database, first.clock.millis())) {
            var player = restarted.reenter(traveller);
            assertEquals(new Party.Location(orc, ORC_ARRIVAL), restarted.location(player));
            assertEquals(135d, restarted.heading(player), 0.0001);
            assertFalse(restarted.quiet(player));
            assertEquals(Roster.EMPTY, restarted.sessions.relocation(player.token));
            restarted.advance(45);
            assertEquals(new Party.Location(orc, ORC_ARRIVAL), restarted.location(player));
            var arrival = new Trip(human, orc, ORC_ARRIVAL, 0, 135d, 1000, 3000);
            assertEquals(List.of(arrival), trips(restarted.database, player.hero));

            restarted.move(player, ORC_APPROACH);
            restarted.await(() -> restarted.near(player, ORC_APPROACH));
            restarted.move(player, ORC_GATE);
            restarted.await(() -> restarted.location(player).level().equals(human));
            assertFalse(restarted.quiet(player));
            assertEquals(List.of(arrival, new Trip(orc, human, HUMAN_ARRIVAL, 0, 270d, 0, 0)),
                    trips(restarted.database, player.hero));
        }
    }

    /**
     * A public destination can open from its valid named landing alone and later reopen from that checkpoint.
     * @throws Exception on preparation, session or storage failure
     */
    @Test
    void landsAndResumesInAPublicLevelWithOnlyTheNamedPortalPoint() throws Exception {
        var first = start(true);
        Player traveller;
        String target;
        var human = first.startup.start("human").key();
        var point = new Point(19.25, 9.75);
        try (first) {
            traveller = first.enter("crossroads", "Mira");
            first.move(traveller, HUMAN_GATE);
            first.await(() -> !first.location(traveller).level().equals(human));
            target = first.location(traveller).level();
            assertNotEquals(first.startup.start("orc").key(), target);
            assertNull(first.startup.level(target).start());
            var relocation = first.sessions.relocationDetail(traveller.token);
            assertEquals(target, relocation.roster().level());
            assertEquals("Wegkreuz", relocation.notice());
            assertEquals(new Party.Location(target, point), first.accounts.getPositions().load(traveller.hero));
            assertEquals(45d, first.heading(traveller), 0.0001);
        }
        try (var restarted = start(first.database, first.clock.millis())) {
            assertNull(restarted.startup.level(target).start());
            var player = restarted.reenter(traveller);
            assertEquals(new Party.Location(target, point), restarted.location(player));
            assertEquals(45d, restarted.heading(player), 0.0001);
            assertEquals(List.of(new Trip(human, target, point, 0, 45d, 1000, 3000)), trips(restarted.database, player.hero));
        }
    }

    /**
     * @return prepared accounts and new Sessions using the stored authored definitions
     * @throws SQLException on storage failure
     * @throws IOException on invalid fixture
     */
    private Game start() throws SQLException, IOException { return start(false); }

    /**
     * @param portalOnly whether the Human exit leads to the separate public portal-only level
     * @return prepared accounts and new Sessions using the stored authored definitions
     * @throws SQLException on storage failure
     * @throws IOException on invalid fixture
     */
    private Game start(boolean portalOnly) throws SQLException, IOException { return start(portalOnly,false); }

    /** @param portalOnly route to the public level with only a landing
     * @param combat adds one locally pursuing alpha to the source road
     * @return active H2 game with checked authored definitions
     * @throws SQLException on storage failure @throws IOException on invalid fixture */
    private Game start(boolean portalOnly,boolean combat) throws SQLException, IOException {
        return start(snapshot(source(portalOnly,combat)));
    }

    /** @param snapshot independently checked world fixture @return current controlled H2 game
     * @throws SQLException on storage failure @throws IOException on invalid fixture */
    private Game start(Snapshot snapshot) throws SQLException, IOException {
        WorldContentImport.checkPlayable(WorldProject.fromDefinitions(snapshot.edition().definitions()));
        var database=fixtureDatabase();
        database.migrate();
        boolean inserted = database.transaction(connection -> WorldContentStore.initialize(connection, snapshot));
        assertTrue(inserted);
        return start(database, 500000);
    }

    /** @return an unopened H2 authority for the same isolated test path */
    private Database fixtureDatabase() {
        return new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",directory.resolve("world").toString()));
    }

    /**
     * @param database stored authored level and ordinary accounts from the earlier server
     * @param millis current controlled wall time for travel receipt and arrival deadlines
     * @return new Sessions with a fresh world and monotonic control clock
     * @throws SQLException on storage failure
     * @throws IOException on invalid authored projection
     */
    private static Game start(Database database, long millis) throws SQLException, IOException {
        var accounts = new Accounts(database);
        var clock = new VisitClock(millis);
        var sessions = new Sessions(accounts, clock, accounts.getPossessions()::receipt, () -> clock.millis() * 1000000L);
        sessions.getWorlds().restartAuthored();
        sessions.getWorlds().start(null);
        return new Game(database, accounts, AuthoredStartup.load(database.transaction(WorldContentStore::load)), clock, sessions);
    }

    /**
     * @param database account world with the confirmed journey ledger
     * @param hero verified character
     * @return chronological receipts as actually stored
     * @throws SQLException on storage failure
     */
    private static List<Trip> trips(Database database, UUID hero) throws SQLException {
        return database.transaction(connection -> {
            var results = new ArrayList<Trip>();
            try (var sql = connection.prepareStatement("""
                    SELECT trip.source_level,trip.target_level,trip.x,trip.y,trip.fare,entry.facing,entry.wait_ms,entry.duration_ms
                    FROM game_world.journey AS trip
                    LEFT JOIN game_world.own_entry AS entry ON trip.hero_id=entry.hero_id AND trip.request_id=entry.request_id
                    WHERE trip.hero_id=? ORDER BY trip.at_ms,trip.request_id
                    """)) {
                sql.setObject(1, hero);
                try (var row = sql.executeQuery()) {
                    while (row.next()) results.add(new Trip(row.getString(1), row.getString(2),
                            new Point(row.getDouble(3), row.getDouble(4)), row.getLong(5),
                            row.getObject(6, Double.class), row.getLong(7), row.getLong(8)));
                }
            }
            return List.copyOf(results);
        });
    }

    /**
     * @param portalOnly whether the Human exit leads to the separate public portal-only level
     * @param combat whether the source road has a lone ordinary alpha
     * @return original fixture directory with ordinary exit triggers and independently named exact landings
     * @throws IOException on invalid fixture or write failure
     */
    private Path source(boolean portalOnly,boolean combat) throws IOException {
        var source = directory.resolve("source");
        write(source, "World.json", 1, object("""
                {"name":{"de":"Wiesenland"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"}
                """));
        write(source, "Balancing/Start.json", 2, object("{\"partyRadius\":30}"));
        write(source, "Terrain/Path.json", 3, object("""
                {"walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"}
                """));
        write(source, "Maps/Shared.json", 4, object("""
                {"size":[32,32],"cellMeters":1,"terrain":"terrain:Path"}
                """));
        String destination = portalOnly ? "Crossroads" : "OrcCamp";
        var human=object("""
                {"name":{"de":"Menschendorf"},"map":"map:Shared","visibility":"PUBLIC",
                 "safeArea":{"rect":[4,8,11,24]},"reviveAt":"Revival",
                 "points":{"Arrival":{"position":[8.5,14.5]},"Revival":{"position":[8.5,17.5]},
                           "FromOrc":{"position":[12.25,14.75],"facing":270}},
                 "exits":[{"rect":[14,12,16,16],"to":"level:%s#FromHuman","trigger":"OWN_ENTRY"}]}
                """.formatted(destination));
        if (combat) {
            human.put("arrivalClearance",0.3);
            human.putArray("areas").add(object("""
                    {"key":"AlphaRoad","npc":"npc:Alpha","center":[11.85,18.5],"radius":0.55,"count":1,
                     "spacing":1,"levels":[5],"respawn":{"seconds":300,"dynamic":false}}
                    """));
            write(source,"NPCs/Alpha.json",10,object("""
                    {"name":{"de":"Alphawolf"},"role":"ALPHA","behavior":"ROAM_MELEE","aggro":"PROXIMITY",
                     "radius":2.3,"roam":0,"chase":20,"range":1.5}
                    """));
        }
        write(source,"Levels/HumanVillage.json",5,human);
        var orc=object("""
                {"name":{"de":"Orklager"},"map":"map:Shared","visibility":"PUBLIC",
                 "safeArea":{"rect":[4,8,11,24]},"reviveAt":"Revival",
                 "points":{"Arrival":{"position":[8.5,14.5]},"Revival":{"position":[8.5,17.5]},
                           "FromHuman":{"position":[23.5,14.5],"facing":135}},
                 "exits":[{"rect":[23,12,25,16],"to":"level:HumanVillage#FromOrc","trigger":"OWN_ENTRY"}]}
                """);
        if (combat) ((ObjectNode)orc.get("safeArea")).putArray("rect").add(4).add(8).add(26).add(24);
        write(source,"Levels/OrcCamp.json",6,orc);
        write(source, "Races/Human.json", 7, object("""
                {"name":{"de":"Mensch"},"start":{"default":"level:HumanVillage#Arrival"}}
                """));
        write(source, "Races/Orc.json", 8, object("""
                {"name":{"de":"Ork"},"start":{"default":"level:OrcCamp#Arrival"}}
                """));
        if (portalOnly) write(source, "Levels/Crossroads.json", 9, object("""
                {"name":{"de":"Wegkreuz"},"map":"map:Shared","visibility":"PUBLIC",
                 "points":{"FromHuman":{"position":[19.25,9.75],"facing":45}}}
                """));
        return source;
    }

    /** @param source original authored fixture @return proven package @throws IOException on invalid definitions */
    private Snapshot snapshot(Path source) throws IOException {
        var output=directory.resolve("package");
        ContentPackage.export(source, output, null, Set.of(), Map.of());
        return ContentPackage.snapshot(output, Map.of());
    }

    /** @param scope lock selected for a private authored boss @return package with the same public births
     * @throws IOException on invalid fixture definitions */
    private Snapshot privateSnapshot(String scope) throws IOException {
        return snapshot(privateSource(scope));
    }

    /** @param scope lock selected for a private authored boss @return temporary original project */
    private Path privateSource(String scope) throws IOException {
        var source=source(false,false);
        var human=source.resolve("Levels/HumanVillage.json");
        var root=object(Files.readString(human));
        ((ObjectNode)root.path("exits").get(0)).put("to","level:Trial#FromHuman");
        JSON.writeValue(human.toFile(),root);
        write(source,"NPCs/Keeper.json",11,object("""
                {"name":{"de":"Wächter"},"role":"BOSS","behavior":"ROAM_MELEE","aggro":"RETALIATE",
                 "roam":0,"chase":7,"range":1.4}
                """));
        var encounter=object("""
                {"lock":"%s","anchor":{"placement":"KeeperStand","slot":0},"reset":"RESET_STATE",
                 "rescueSeconds":15,"preparationSeconds":10}
                """.formatted(scope));
        if (scope.equals("AREA_WHILE_ACTIVE")) encounter.set("area",object("{\"rect\":[14,9,22,19]}"));
        write(source,"Encounters/Keeper.json",12,encounter);
        write(source,"Levels/Trial.json",13,object("""
                {"name":{"de":"Wächterhof"},"map":"map:Shared","visibility":"PRIVATE","arrivalClearance":0.3,
                 "points":{"FromHuman":{"position":[23.5,14.5],"facing":135}},
                 "exits":[{"rect":[23,12,25,16],"to":"level:HumanVillage#FromOrc","trigger":"OWN_ENTRY"}],
                 "areas":[{"key":"KeeperStand","npc":"npc:Keeper","center":[18.5,14.5],"radius":0.55,
                           "count":1,"spacing":1,"levels":[4,5,6],"respawn":{"seconds":300,"dynamic":false}}],
                 "encounters":["encounter:Keeper"]}
                """));
        return source;
    }

    /** @return original package with a two-way link between two genuinely private levels */
    private Snapshot nestedSnapshot() throws IOException {
        var source=privateSource("OPEN");
        var trial=source.resolve("Levels/Trial.json");
        var data=object(Files.readString(trial));
        ((ObjectNode)data.get("points")).putArray("FromAnnex").add(24.5).add(20.5);
        data.withArray("exits").add(object("""
                {"rect":[25,19,28,21],"to":"level:Annex#FromTrial","trigger":"OWN_ENTRY"}
                """));
        JSON.writeValue(trial.toFile(),data);
        write(source,"Levels/Annex.json",14,object("""
                {"name":{"de":"Nebenhof"},"map":"map:Shared","visibility":"PRIVATE",
                 "points":{"FromTrial":[20.5,20.5]},
                 "exit":{"rect":[16,20,18,22],"to":"level:Trial#FromAnnex","trigger":"OWN_ENTRY"}}
                """));
        return snapshot(source);
    }

    /** @param budgeted explicit exception within the boss budget @return package with five generated opponents */
    private Snapshot summonSnapshot(boolean budgeted) throws IOException {
        var source=privateSource("OPEN");
        var keeper=source.resolve("NPCs/Keeper.json");
        var boss=object(Files.readString(keeper)).put("loot","loot:Keeper");
        JSON.writeValue(keeper.toFile(),boss);
        write(source,"LootTables/Keeper.json",14,object("""
                {"per":"CHARACTER","eligibility":"CONTRIBUTION","copper":7}
                """));
        write(source,"LootTables/Wolf.json",15,object("""
                {"per":"CHARACTER","eligibility":"CONTRIBUTION","copper":2}
                """));
        write(source,"NPCs/Assistant.json",16,object("""
                {"name":{"de":"Rufwolf"},"role":"WOLF","behavior":"ROAM_MELEE","aggro":"RETALIATE",
                 "roam":0,"chase":7,"range":1.25,"loot":"loot:Wolf"}
                """));
        write(source,"Encounters/Keeper.json",12,object("""
                {"lock":"OPEN","anchor":{"placement":"KeeperStand","slot":0},"reset":"RECREATE",
                 "rescueSeconds":15,"preparationSeconds":0.25,"summonReward":"%s","summons":[
                  {"key":"First","npc":"npc:Assistant","position":[21,17],"level":1,"delaySeconds":0.05,
                   "obstacles":[{"position":[15.5,10.5],"radius":0.35}]},
                  {"key":"Second","npc":"npc:Assistant","position":[16,13],"level":1,"delaySeconds":0.1},
                  {"key":"Third","parent":"First","npc":"npc:Assistant","position":[19,18.75],"level":1,"delaySeconds":0.2,
                   "pulses":[{"position":[15.5,11.5],"radius":0.75,"periodSeconds":2,"count":4}]},
                  {"key":"Fourth","parent":"First","npc":"npc:Assistant","position":[17,18],"level":1,"delaySeconds":0.25},
                  {"key":"Fifth","parent":"Second","npc":"npc:Assistant","position":[15,16.5],"level":1,"delaySeconds":0.35} ]}
                """.formatted(budgeted?"BUDGETED":"NONE")));
        var trial=source.resolve("Levels/Trial.json");
        var level=object(Files.readString(trial));
        level.withArray("areas").add(object("""
                {"key":"ExistingWolf","npc":"npc:Assistant","center":[9.5,8.5],"radius":0.55,
                 "count":1,"spacing":1,"levels":[1],"respawn":{"seconds":300,"dynamic":false}}
                """));
        JSON.writeValue(trial.toFile(),level);
        return snapshot(source);
    }

    /**
     * @param data metadata-free fixture fields
     * @return parsed JSON object
     * @throws IOException on invalid fixture JSON
     */
    private static ObjectNode object(String data) throws IOException {
        return (ObjectNode) JSON.readTree(data);
    }

    /**
     * @param source fixture root
     * @param relative definition path
     * @param key stable UUID suffix
     * @param data definition fields
     * @throws IOException on write failure
     */
    private static void write(Path source, String relative, long key, ObjectNode data) throws IOException {
        var file = source.resolve(relative);
        Files.createDirectories(file.getParent());
        data.put("format", 1).put("id", new UUID(0xa119500000004000L, Long.MIN_VALUE | key).toString()).put("revision", 1);
        JSON.writeValue(file.toFile(), data);
    }

    /**
     * @param from durable prior level
     * @param to durable target level
     * @param point exact stored landing
     * @param fare copper charged
     * @param facing durable arrival heading
     * @param waitMillis maximum wait before the first usable view
     * @param durationMillis granted protection duration
     */
    private record Trip(String from, String to, Point point, long fare, Double facing, long waitMillis, long durationMillis) {}

    /**
     * @param login ordinary account name
     * @param password generated credential inside this temporary store
     * @param token current control permit
     * @param hero durable character identity
     */
    private record Player(String login, String password, String token, UUID hero) {}

    /**
     * @param database isolated store
     * @param accounts migrated role and account services
     * @param startup authored levels available in this fixture
     * @param clock controlled real and monotonic time
     * @param sessions active ordinary account endpoint
     */
    private record Game(Database database, Accounts accounts, AuthoredStartup startup, VisitClock clock, Sessions sessions)
            implements AutoCloseable {
        /**
         * @param login ordinary account login
         * @param name displayed character name
         * @return newly created and admitted character
         */
        Player enter(String login, String name) {
            String password = Passwords.token();
            accounts.create(login, password, false, false, false);
            String token = sessions.login(login, password, false).token();
            var hero = sessions.roster(token, "create", Roster.command(name, "human", null).choose("warrior")).heroes().getFirst();
            sessions.roster(token, "enter", Roster.command("", "", hero.id()));
            return new Player(login, password, token, hero.id());
        }

        /**
         * @param player previous authenticated visit
         * @return same character after ordinary login and entry with a fresh token
         */
        Player reenter(Player player) {
            String token = sessions.login(player.login, player.password, false).token();
            sessions.roster(token, "enter", Roster.command("", "", player.hero));
            return new Player(player.login, player.password, token, player.hero);
        }

        /**
         * @param player current character
         * @return current authoritative location and level
         */
        Party.Location location(Player player) { return sessions.getWorlds().location(player.hero); }

        /**
         * @param player current character
         * @return currently active arrival grace in that character’s real simulation
         */
        boolean quiet(Player player) { return sessions.getWorlds().party(player.hero).arrivalQuiet(player.hero); }

        /**
         * @param player current character
         * @return heading disclosed to that character in the ordinary projection
         */
        double heading(Player player) {
            return sessions.getWorlds().party(player.hero).view(player.hero).actors().stream()
                    .filter(actor -> actor.observation() == 0).findFirst().orElseThrow().heading();
        }

        /**
         * @param player current character
         * @param point expected point
         * @return whether the movement controller has reached its practical stopping distance
         */
        boolean near(Player player, Point point) {
            var current = location(player).point();
            return Math.hypot(current.x() - point.x(), current.y() - point.y()) < .07;
        }

        /**
         * @param player authenticated controlling account
         * @param point ordinary click destination
         */
        void move(Player player, Point point) {
            command(player, new Command("move", UUID.randomUUID().toString(), "", point.x(), point.y()));
        }

        /** @param player authenticated visitor @param gate point inside the active source exit
         * @return level confirmed by the ordinary relocation dialog */
        String walkToOtherLevel(Player player,Point gate) {
            String before=location(player).level();
            move(player,gate);
            await(()->!before.equals(location(player).level()));
            String confirmed=sessions.relocation(player.token).level();
            assertEquals(location(player).level(),confirmed);
            return confirmed;
        }

        /** Release an ordinary confirmed attack at the personally identified authored anchor.
         * @param player authenticated controlling account */
        void strikeKeeper(Player player) {
            move(player,KEEPER_APPROACH);
            await(()->near(player,KEEPER_APPROACH));
            advance(startup.homeRecovery().restSteps());
            var view=sessions.getWorlds().party(player.hero).view(player.hero);
            var keeper=view.actors().stream().filter(actor->actor.name().equals("Wächter") && actor.harmfulTarget())
                    .findFirst().orElseThrow();
            command(player,new Command("once",UUID.randomUUID().toString(),Long.toString(keeper.reference()),0,0));
        }

        /** Confirm an actual weapon hit on a personally observed summoned wolf before a controlled final pulse. */
        void fightSummon(Player player,Party party) throws ReflectiveOperationException {
            var origin=location(player).point();
            var enemy=party.summons().stream().min(java.util.Comparator.comparingDouble(npc->
                    Math.hypot(npc.position().x()-origin.x(),npc.position().y()-origin.y()))).orElseThrow();
            var visible=party.view(player.hero).actors().stream().filter(actor->actor.harmfulTarget()
                    && actor.name().equals(enemy.name()) && actor.x()==enemy.position().x() && actor.y()==enemy.position().y())
                    .findFirst().orElseThrow();
            command(player,new Command("attack",UUID.randomUUID().toString(),Long.toString(visible.reference()),0,0));
            await(()->party.summons().stream().noneMatch(npc->npc.incarnation().equals(enemy.incarnation()) && npc.life()>=enemy.life()));
            var remaining=party.summons().stream().filter(npc->npc.incarnation().equals(enemy.incarnation()) && npc.alive())
                    .findFirst();
            if (remaining.isPresent()) finishFixtureEnemy(player,party,remaining.get());
            advance(12);
            party.stop(player.hero);
        }

        /** @param player source body @param party actual instance @param target checked live position before a final pulse */
        void finishFixtureEnemy(Player player,Party party,Population.Resident target) throws ReflectiveOperationException {
            var attacker=((Map<?,?>)member(party,"walkers")).get(player.hero);
            for (var body:(List<?>)member(party,"residents")) {
                if (target.name().equals(member(body,"name")) && target.position().equals(member(body,"position"))) {
                    fixturePoison(party,attacker,body,2_000_000,1);
                    return;
                }
            }
            throw new AssertionError("Controlled pulse target is missing");
        }

        /**
         * @param player authenticated controlling account
         * @param command ordinary gameplay input
         */
        void command(Player player, Command command) {
            var packet = AccountPacket.command(1, "play", "", "", "", "").withPlay(Play.request(command, 0));
            sessions.play(player.token, packet, new Updates());
        }

        /**
         * @param player current character
         * @param point fixture teleport destination
         */
        void teleport(Player player, Point point) {
            sessions.getWorlds().party(player.hero).intervene("teleport", player.hero.toString(), point, "", change -> {});
        }

        /** @param player travelling ordinary account
         * @return the active alpha in its isolated fixture
         * @throws ReflectiveOperationException when the test cannot bind the deterministic damage rolls */
        Object armAlpha(Player player) throws ReflectiveOperationException {
            var party=sessions.getWorlds().party(player.hero);
            var rolls=Party.class.getDeclaredField("rolls");
            rolls.setAccessible(true);
            rolls.set(party,new java.util.Random(4099));
            advance(startup.homeRecovery().restSteps());
            teleport(player,ALPHA_APPROACH);
            var residents=(List<?>)member(party,"residents");
            assertEquals(1,residents.size());
            var alpha=residents.getFirst();
            for (int step=0;step<40 && !wolfTargets(alpha,player.hero);step++) advance(1);
            assertTrue(wolfTargets(alpha,player.hero));
            move(player,HUMAN_THRESHOLD);
            await(()->near(player,HUMAN_THRESHOLD));
            return alpha;
        }

        /** @param turns active simulation turns */
        void advance(int turns) {
            for (int step = 0; step < turns; step++) {
                clock.advance(Party.STEP_MILLIS);
                sessions.tick();
            }
        }

        /** @param reached expected change under normal server coordination */
        void await(BooleanSupplier reached) {
            for (int step = 0; step < TURN_LIMIT && !reached.getAsBoolean(); step++) advance(1);
            assertTrue(reached.getAsBoolean(), "Movement did not reach its expected location within " + TURN_LIMIT + " turns");
        }

        @Override public void close() { sessions.stop(); }
    }
}
