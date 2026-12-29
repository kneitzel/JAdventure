package org.jadv.server.content.release;

import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.AuthoredStartKitTest.Player;
import org.jadv.server.account.AuthoredStartKitTest.StartGame;
import org.jadv.server.account.Passwords;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises the authored eligibility release while two ordinary accounts occupy the same live simulation. */
@Tag("JADV-192")
final class AuthoredGroupReleaseTest {
    /** @param incarnation exact living selected hare @param reference personally authorized action reference */
    private record Target(UUID incarnation,long reference) {}

    /** @param directory isolated output and persistence location
     * @throws Exception if a package, ordinary command or committed result cannot be read */
    @Test
    void liveLootPolicyUsesTheRadiusOfTheActiveProfile(@TempDir Path directory) throws Exception {
        var bundled=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        try (var game=new StartGame(directory,bundled,92L)) {
            var hunter=game.enter("warrior","Silas");
            var peer=game.enter("warrior","Ravin");
            game.sessions.arrivalReady(hunter.token());
            game.sessions.arrivalReady(peer.token());
            game.sessions.social(hunter.token(),data("action","invite","name",peer.hero().name()));
            var offer=rows(game.sessions.social(peer.token(),data("action","read")),"offers").getFirst();
            game.sessions.social(peer.token(),data("action","accept","key",text(offer,"key")));
            var party=game.party(hunter);
            assertSame(party,game.party(peer));
            var originals=party.inhabitants().stream().map(Population.Resident::incarnation)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            var author=game.accounts.create("loot-author",Passwords.token(),false,false,true).id();
            var won=new AtomicReference<Participation.Victory>();
            game.sessions.getWorlds().onReward((id,summary)->won.set(party.victory()));

            long off=publish(game,author,"CONTRIBUTION",false);
            assertEquals("ACTIVE",releaseState(game,off,"IMMEDIATE"));
            var first=target(game,hunter,peer,originals);
            var solo=defeat(game,hunter,first,won);
            assertEquals(Set.of(hunter.hero().id()),solo.resident().participantLevels().keySet());
            assertFalse(solo.records().get(peer.hero().id()).eligible());
            var soloBooking=game.database.transaction(c->Rewards.prior(c,solo.attempt()));
            assertEquals(5,soloBooking.result().shares().getFirst().xp());

            var start=game.sessions.getWorlds().area(hunter.hero().id()).content().start();
            party.land(hunter.hero().id(),start);
            var life=party.abilities(hunter.hero().id());
            for (int step=0;step<2200 && (party.retained(hunter.hero().id()) || life.amount("Leben")<life.maximum("Leben"));step++) {
                game.clock.advance(Party.STEP_MILLIS);
                game.sessions.getWorlds().tick(false);
            }
            assertFalse(party.retained(hunter.hero().id()));
            assertEquals(life.maximum("Leben"),life.amount("Leben"));

            long on=publish(game,author,"GROUP_PROXIMITY",true);
            assertEquals("ACTIVE",releaseState(game,on,"IMMEDIATE"));
            assertEquals("WAITING",releaseState(game,on,"RESTART"));
            assertSame(party,game.party(hunter));
            var second=target(game,hunter,peer,originals);
            var joint=defeat(game,hunter,second,won);
            assertEquals(Set.of(hunter.hero().id(),peer.hero().id()),joint.resident().participantLevels().keySet());
            var proximity=joint.records().get(peer.hero().id());
            assertTrue(proximity.proximity());
            assertEquals(-1,proximity.first());
            var jointBooking=game.database.transaction(c->Rewards.prior(c,joint.attempt()));
            assertEquals(Set.of(hunter.hero().id(),peer.hero().id()),jointBooking.result().shares().stream()
                    .map(Rewards.Share::hero).collect(java.util.stream.Collectors.toUnmodifiableSet()));
            assertTrue(jointBooking.result().shares().stream().allMatch(row->row.xp()==3));
        }
    }

    /** @param game current authoritative runtime @param author verified publishing account
     * @param eligibility ordinary eligibility key @param decreaseRadius also request a profile radius of one metre
     * @return confirmed release number @throws Exception on missing or rejected package definitions */
    private static long publish(StartGame game,UUID author,String eligibility,boolean decreaseRadius) throws Exception {
        var base=game.database.transaction(WorldContentStore::load);
        var edited=base.edition().definitions().stream().map(entry->{
            boolean table=entry.path().equals("LootTables/Settlements/Hare.json");
            if (!table && !(decreaseRadius && entry.path().equals("Balancing/Start.json"))) return entry;
            long revision=entry.revision()+1;
            var values=entry.data().deepCopy().put("revision",revision);
            if (table) values.put("eligibility",eligibility);
            else values.put("partyRadius",1);
            return new WorldProject.Definition(entry.kind(),entry.id(),revision,entry.path(),values);
        }).toList();
        var candidate=ContentPackage.compose(WorldProject.fromDefinitions(edited),base.edition().fingerprint(),base);
        long release=game.database.transaction(c->WorldReleases.confirm(c,author,WorldReleases.preview(c,candidate)));
        assertEquals("WAITING",releaseState(game,release,"IMMEDIATE"));
        game.sessions.getWorlds().releasesConfirmed();
        game.sessions.tick();
        return release;
    }

    /** @param game current store @param release publication ordinal @param point effective lifecycle boundary
     * @return status of the release group @throws Exception if the ledger cannot confirm the group */
    private static String releaseState(StartGame game,long release,String point) throws Exception {
        return game.database.transaction(WorldReleases::status).stream()
                .filter(row->row.release()==release && row.point().equals(point)).findFirst().orElseThrow().status();
    }

    /** @param game current authority @param hunter ordinary attacker @param peer noncontributing member of the same group
     * @param originals exact bodies present before any publication
     * @return a personally visible level-one hare with both actors physically placed outside protection
     * @throws IOException on an invalid ordinary frame */
    private static Target target(StartGame game,Player hunter,Player peer,Set<UUID> originals) throws IOException {
        var party=game.party(hunter);
        var animals=party.inhabitants();
        Predicate<Point> safe=point->!party.protectedAt(point) && Navigation.supportsPlacement(party.terrain(),point,Game.PLAYER_RADIUS)
                && animals.stream().noneMatch(npc->npc.alive() && switch (npc.role()) {
                    case "WOLF", "ALPHA" -> distance(point,npc.position())<=10.5;
                    default -> distance(point,npc.position())<1.05;
                });
        for (var hare:animals) {
            if (!hare.alive() || !originals.contains(hare.incarnation()) || !hare.role().equals("HARE") || hare.level()!=1) continue;
            for (int direction=0;direction<16;direction++) {
                double angle=direction*Math.PI/8;
                double dx=Math.cos(angle),dy=Math.sin(angle);
                var strike=new Point(hare.position().x()+1.2*dx,hare.position().y()+1.2*dy);
                var watch=new Point(hare.position().x()+4*dx,hare.position().y()+4*dy);
                if (!safe.test(strike) || !safe.test(watch)) continue;
                party.land(hunter.hero().id(),strike);
                party.land(peer.hero().id(),watch);
                var actor=game.frame(hunter,null).actors().stream().filter(row->row.animal()==AnimalAppearance.HARE
                        && row.harmfulTarget() && row.inspection().lifePercent()==100
                        && distance(hare.position(),new Point(row.x(),row.y()))<.05).findFirst().orElse(null);
                if (actor!=null) return new Target(hare.incarnation(),actor.reference());
            }
        }
        throw new AssertionError("No originally spawned level-one hare admits both fixture positions.");
    }

    /** @param first authoritative centre @param second authoritative centre @return direct distance in metres */
    private static double distance(Point first,Point second) { return Math.hypot(first.x()-second.x(),first.y()-second.y()); }

    /** @param game active authority @param hunter ordinary attacker @param target personally identified hare
     * @param won sanitized capture of the ordinary settlement callback @return exact committed victory
     * @throws IOException on an invalid ordinary action frame */
    private static Participation.Victory defeat(StartGame game,Player hunter,Target target,
                                                 AtomicReference<Participation.Victory> won) throws IOException {
        won.set(null);
        var started=game.frame(hunter,new Command("attack",UUID.randomUUID().toString(),Long.toString(target.reference()),0,0));
        assertEquals("attack",started.actors().stream().filter(actor->actor.observation()==0).findFirst().orElseThrow().action());
        for (int step=0;step<800 && won.get()==null;step++) {
            game.clock.advance(Party.STEP_MILLIS);
            game.sessions.tick();
            assertTrue(game.party(hunter).living(hunter.hero().id()));
        }
        var outcome=won.get();
        assertNotNull(outcome);
        assertEquals(target.incarnation(),outcome.resident().incarnation());
        return outcome;
    }
}
