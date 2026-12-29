package org.jadv.server.account;

import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.content.WorldProject;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the released ordinary experience coefficients and the durable zero-share recipient list. */
@Tag("JADV-193")
final class AuthoredExperienceTest {
    /** The published curve applies signed level factors and the independent allied level gap.
     * @throws Exception if the checked authored content cannot be read */
    @Test
    void sharesUseThePublishedLevelAndGapFactors() throws Exception {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var experience=AuthoredStartup.check(world).loot().experience();
        assertEquals(18,experience.share(BigDecimal.valueOf(25),2,5,3,7));
        assertEquals(12,experience.share(BigDecimal.valueOf(25),2,5,7,7));
        assertEquals(400,experience.share(BigDecimal.valueOf(1000),4,5,5,10));
        assertEquals(360,experience.share(BigDecimal.valueOf(1000),4,5,5,11));
        assertEquals(0,experience.share(BigDecimal.valueOf(1000),4,5,5,20));
        assertEquals(2,experience.share(BigDecimal.valueOf(5),5,1,1,1));
    }

    /** @param directory isolated H2 file location @throws Exception when a booking or its receipt cannot be read */
    @Test
    void zeroSharesRemainInTheDividerAndThePrivateReceipt(@TempDir Path directory) throws Exception {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var source=world.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Hare").definition();
        var table=AuthoredStartup.check(world).loot().tables().get(source.id());
        var database=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("shares").toString()));
        database.initialize();
        try {
            var accounts=new Accounts(database);
            UUID close=hero(accounts,"Eryk",14),far=hero(accounts,"Finnan",5),highest=hero(accounts,"Garren",20);
            var group=UUID.randomUUID();
            var attempt=UUID.randomUUID();
            var levels=Map.of(close,14,far,5,highest,20);
            var defeat=new Participation.ResidentDefeat(UUID.randomUUID(),UUID.randomUUID(),source.id(),"practice",
                    new Point(40,40),25,15,BigDecimal.valueOf(75),levels);
            var victory=new Participation.Victory(attempt,"hare",Map.of(
                    close,new Participation.Record(close,group,0,1,1,Map.of("damage",10L),false,false),
                    far,new Participation.Record(far,group,25,-1,-1,Map.of(),false,false,true),
                    highest,new Participation.Record(highest,group,25,-1,-1,Map.of(),false,false,true)),defeat);
            accounts.getRewards().authoredDraws(ignored->new NoOrdinaryLoot());
            var first=accounts.getRewards().bookAuthored(victory,100,table);
            assertTrue(first.fresh());
            var own=first.result().shares().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Rewards.Share::hero,Rewards.Share::xp));
            assertEquals(Map.of(close,35L,far,0L,highest,18L),own);
            assertEquals(35,database.transaction(c->Progress.read(c,close)).rest());
            assertEquals(0,database.transaction(c->Progress.read(c,far)).rest());
            assertEquals(18,database.transaction(c->Progress.read(c,highest)).rest());
            var replay=accounts.getRewards().bookAuthored(victory,101,table);
            assertFalse(replay.fresh());
            assertEquals(first.result(),replay.result());
            assertEquals(35,database.transaction(c->Progress.read(c,close)).rest());
        } finally { database.release(); }
    }

    /** @param accounts isolated owner of persistent heroes @param name display name @param level test starting level
     * @return the ordinary account's real hero id @throws Exception on unconfirmed fixture setup */
    private static UUID hero(Accounts accounts,String name,int level) throws Exception {
        var owner=accounts.create("xp-"+name.toLowerCase(java.util.Locale.ROOT),Passwords.token(),false,false,false);
        var id=accounts.getHeroes().create(owner.id(),name,"human","warrior").id();
        accounts.getDatabase().transaction(c->{
            var initial=Progress.read(c,id);
            Progress.store(c,id,new Progress.State(initial.job(),level,0,0,0,initial.stats(),initial.practice()));
            return null;
        });
        return id;
    }

    /** Suppresses ordinary equipment and materials without controlling the experience computation. */
    private static final class NoOrdinaryLoot implements RandomGenerator {
        /** @return an unused deterministic stream word */
        @Override public long nextLong() { return -1L; }

        /** @param bound actual draw domain @return the last possible band */
        @Override public int nextInt(int bound) { return bound-1; }
    }
}
