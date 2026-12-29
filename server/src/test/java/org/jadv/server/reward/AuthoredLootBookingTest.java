package org.jadv.server.reward;

import org.jadv.server.reward.model.Loot;

import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Gear.Profession;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the authored catalogue, exact draw boundaries and the ordinary victory transaction. */
@Tag("JADV-176")
final class AuthoredLootBookingTest {
    /** Strictly ordered independent millionths from a private fixture. */
    private static final class Draws implements RandomGenerator {
        private final ArrayDeque<Integer> pending=new ArrayDeque<>();
        Draws(Integer... rolls) { pending.addAll(List.of(rolls)); }
        @Override public int nextInt(int bound) { assertEquals(Loot.ALL,bound); return pending.removeFirst(); }
        @Override public long nextLong() { throw new AssertionError("Unexpected weighted draw"); }
        void consumed() { assertTrue(pending.isEmpty()); }
    }

    /** @param temp disposable database location @throws Exception on invalid catalogue or storage failure */
    @Test @Tag("JADV-193")
    void sealsWinningLevelsAndPrivateClaimsOnce(@TempDir Path temp) throws Exception {
        var source=WorldProject.read(Path.of("..","content","JAdventure"));
        var loot=AuthoredStartup.check(source).loot();
        var tableId=source.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Hare").definition().id();
        var table=loot.tables().get(tableId);
        assertNotNull(table);
        var database=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("settled").toString()));
        database.initialize();
        try {
            var accounts=new Accounts(database);
            var first=accounts.create("hare-hunt-a","hare-fixture-one",false,false,false);
            var second=accounts.create("hare-hunt-b","hare-fixture-two",false,false,false);
            UUID mage=accounts.getHeroes().create(first.id(),"Mira","human","mage").id();
            UUID warrior=accounts.getHeroes().create(second.id(),"Anton","human","warrior").id();
            UUID circle=UUID.randomUUID();
            UUID attempt=UUID.randomUUID();
            var defeat=new Participation.ResidentDefeat(UUID.randomUUID(),UUID.randomUUID(),tableId,"authored-site",new Point(3,5),
                    30,5,new BigDecimal("25"),Map.of(mage,3,warrior,7));
            var victory=new Participation.Victory(attempt,"hare",Map.of(mage,record(mage,circle),warrior,record(warrior,circle)),defeat);
            var draws=new Draws(329999,9999,330000,10000);
            accounts.getRewards().authoredDraws(ignored->draws);
            var saved=accounts.getRewards().bookAuthored(victory,100,table);
            draws.consumed();
            assertTrue(saved.fresh());
            assertEquals(defeat,saved.result().resident());
            assertEquals(18,share(saved,mage).xp());
            assertEquals(12,share(saved,warrior).xp());
            assertTrue(saved.result().shares().stream().allMatch(row->row.copper()==0));
            var winner=saved.result().shares().getFirst();
            var other=saved.result().shares().getLast();
            assertTrue(other.claims().isEmpty());
            assertEquals(List.of("hare-fur",winner.hero().equals(mage)?"robe":"chest"),
                    winner.claims().stream().map(claim->claim.piece().typeId()).toList());
            assertTrue(winner.claims().stream().allMatch(claim->claim.until()==100+Rewards.WEEK));

            var replay=accounts.getRewards().bookAuthored(victory,200,table);
            assertFalse(replay.fresh());
            assertEquals(saved.result(),replay.result());
            var scoped=accounts.getRewards().respond(winner.hero(),data("action","loot","attempt",attempt.toString()),201,true,null);
            assertTrue(scoped.getFieldsOrThrow("automatic").getBoolValue());
            assertEquals(2,rows(scoped,"items").size());
            String collect=UUID.randomUUID().toString();
            var request=data("action","collect","attempt",attempt.toString(),"item","all","request",collect);
            assertTrue(accounts.getRewards().respond(winner.hero(),request,202,true,null).getFieldsOrThrow("confirmed").getBoolValue());
            assertTrue(accounts.getRewards().respond(winner.hero(),request,203,true,null).getFieldsOrThrow("confirmed").getBoolValue());
            var pending=accounts.getRewards().respond(winner.hero(),data("action","loot"),204,true,null);
            assertTrue(rows(pending,"items").isEmpty());
            assertEquals(1,rows(pending,"history").size());
            var history=text(rows(pending,"history").getFirst(),"line");
            assertTrue(history.contains("Stufe 5") && history.contains("Hasenfell"));
        } finally { database.release(); }
    }

    /** All five released class alternatives use the same material/gear decisions. */
    @Test
    void defaultAndAuthoredClassVariantsAreUsable() throws Exception {
        var source=WorldProject.read(Path.of("..","content","JAdventure"));
        var profile=AuthoredStartup.check(source).loot();
        var id=source.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Alpha").definition().id();
        var table=profile.tables().get(id);
        var owner=UUID.randomUUID();
        for (var job:Profession.values()) {
            var selected=Rewards.draw(table,owner,job,Map.of(owner,0),new Draws(749999,70000),1,1000);
            assertEquals("wolf-fur",selected.getFirst().piece().typeId());
            var armour=selected.getLast().piece();
            assertEquals(job==Profession.MAGE || job==Profession.PRIEST?"robe":"chest",armour.typeId());
            assertEquals(de.jadventure.world.inventory.Craft.Quality.UNCOMMON,armour.craft().quality());
            assertEquals(3,armour.craft().itemLevel());
        }
        var decline=Rewards.draw(table,owner,Profession.MAGE,Map.of(owner,Loot.NONE),new Draws(749999,0),1,1000);
        assertEquals(List.of("wolf-fur"),decline.stream().map(claim->claim.piece().typeId()).toList());
    }

    /** A class-specific definition is a typed dependency, and stricter limits fail before activation. */
    @Test @Tag("JADV-197")
    void checksPublishedItemReferencesAndExpectedValue() throws Exception {
        var source=WorldProject.read(Path.of("..","content","JAdventure"));
        var hare=source.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Hare").definition();
        var mail=source.resolve(WorldProject.Kind.ITEMS,"item:Loot/GrayMail").definition();
        assertTrue(ContentGraph.check(source).directDependencies(hare.id()).contains(mail.id()));

        var balance=source.resolve(WorldProject.Kind.BALANCING,"balancing:Start").definition();
        var body=balance.data().deepCopy();
        body.withObject("/npcLevels/1").put("expectedCopper",new BigDecimal("0.35"));
        var tighter=new WorldProject.Definition(balance.kind(),balance.id(),balance.revision(),balance.path(),body);
        var candidate=WorldProject.fromDefinitions(source.definitions().stream().map(definition->
                definition.id().equals(balance.id())?tighter:definition).toList());
        var rejected=assertThrows(IOException.class,()->AuthoredStartup.check(candidate));
        assertTrue(rejected.getMessage().contains("Erwarteter Beutewert"),rejected.getMessage());
    }

    private static Participation.Record record(UUID hero,UUID circle) {
        return new Participation.Record(hero,circle,1,1,1,Map.of("damage",1L),false,false);
    }

    private static Rewards.Share share(Rewards.Booking booking,UUID hero) {
        return booking.result().shares().stream().filter(row->row.hero().equals(hero)).findFirst().orElseThrow();
    }
}
