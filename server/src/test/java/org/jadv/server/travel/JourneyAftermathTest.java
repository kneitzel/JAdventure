package org.jadv.server.travel;

import de.jadventure.world.combat.model.CombatAftermath;
import de.jadventure.world.simulation.facade.Party.Location;
import de.jadventure.world.simulation.facade.Party.PersonalEffects;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Durable bounded personal timers are decoded only with their exact journey receipt. */
@Tag("JADV-190")
final class JourneyAftermathTest {
    /** @param temp isolated H2 database
     * @throws SQLException on failed setup or receipt storage */
    @Test void receiptWithoutTimerAndBoundedTimerAfterRestart(@TempDir Path temp) throws SQLException {
        var settings=Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("aftermath").toString());
        var database=new Database(settings);
        database.initialize();
        var accounts=new Accounts(database);
        var user=accounts.create("flight-receipt","fixture-receipt-password",false,false,false);
        UUID actor=accounts.getHeroes().create(user.id(),"Mira","human").id();
        var source=new Location("drachenwiese",Frontier.ROAD);
        var positions=new Positions(database);
        positions.save(Map.of(actor,source));
        var departedVisit=positions.claim(actor,accounts.getPossessions(),1000);
        var ordinary=UUID.randomUUID();
        var carrying=UUID.randomUUID();
        var session=UUID.randomUUID();
        var effects=new PersonalEffects(Map.of("Zeitgewinn",20L),List.of(),List.of(),List.of(),0,0);
        var journeys=new Journeys(database);
        journeys.book(actor,ordinary,"drachenwiese",new Location(Frontier.ID,Frontier.ROAD),0,1000);
        journeys.book(actor,carrying,Frontier.ID,source,0,2000);
        assertNull(journeys.prior(actor,ordinary).aftermathAt(1000));
        assertThrows(SQLException.class,()->store(database,actor,carrying,session,5001,effects));
        assertNull(journeys.prior(actor,carrying).aftermathAt(2000));
        store(database,actor,carrying,session,5000,effects);
        var reserved=UUID.randomUUID();
        database.transaction(c->{
            Positions.cross(c,actor,departedVisit,reserved);
            Journeys.rememberArrival(c,actor,carrying,reserved,source.level());
            return null;
        });
        database.release();

        var reopened=new Database(settings,false);
        try {
            var receipts=new Journeys(reopened);
            assertNull(receipts.prior(actor,ordinary).aftermathAt(2500));
            var receipt=receipts.prior(actor,carrying);
            assertEquals(new CombatAftermath(session,5000,9700),receipt.aftermathAt(1900));
            assertEquals(new CombatAftermath(session,4500,9200),receipt.aftermathAt(2500));
            assertEquals(new CombatAftermath(session,1,4701),receipt.aftermathAt(6999));
            assertNull(receipt.aftermathAt(7000));
            assertEquals(effects,PersonalEffects.decode(receipt.personalEffects()));

            var resumed=new Accounts(reopened);
            var checkpoints=new Positions(reopened);
            var first=checkpoints.claim(actor,resumed.getPossessions(),7500,null,source.level());
            assertEquals(receipt,first.arrival());
            var second=checkpoints.claim(actor,resumed.getPossessions(),8000,null,source.level());
            assertEquals(receipt,second.arrival());
            var life=resumed.getSkills().load(actor,8000).save(8000,false);
            assertFalse(checkpoints.persist(new Positions.Snapshot(actor,first.visit(),0,1,source,Map.of(),null,life)).applied());
            var current=checkpoints.claim(actor,resumed.getPossessions(),8500,null,source.level());
            assertEquals(receipt,current.arrival());
            assertTrue(checkpoints.persist(new Positions.Snapshot(actor,current.visit(),0,1,source,Map.of(),null,life)).applied());
            assertNull(checkpoints.claim(actor,resumed.getPossessions(),9000,null,source.level()).arrival());
            assertEquals(effects,PersonalEffects.decode(receipts.prior(actor,carrying).personalEffects()));
        } finally { reopened.release(); }
    }

    /** Create exact paid receipt evidence in the shared H2 schema without requiring a second game node.
     * @param database disposable account store
     * @param actor original traveller
     * @param request exact journey
     * @param session original combat identity
     * @param release remaining milliseconds on departure
     * @param effects actor-bound effect state with independent simulation clocks
     * @throws SQLException if the relation rejects the row */
    private static void store(Database database,UUID actor,UUID request,UUID session,long release,PersonalEffects effects)
            throws SQLException {
        database.transaction(c->{
            try (var row=c.prepareStatement("""
                    INSERT INTO game_world.journey_aftermath(hero_id,request_id,session_id,release_ms,logout_ms,personal_effects)
                    VALUES(?,?,?,?,?,?)
                    """)) {
                row.setObject(1,actor);
                row.setObject(2,request);
                row.setObject(3,session);
                row.setLong(4,release);
                row.setLong(5,9700);
                row.setString(6,effects.encode());
                row.executeUpdate();
            }
            return null;
        });
    }
}
