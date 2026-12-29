package org.jadv.server.travel;

import de.jadventure.world.simulation.facade.Party.Location;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Covers the durable latest landing even when two receipts share their timestamp. */
final class OwnEntriesTest {
    /** Independent store retained across a simulated restart. */
    @TempDir Path temp;

    /** @throws Exception on account or journey setup failure */
    @Test @Tag("JADV-185") @Tag("JADV-186")
    void followsTheActualLatestJourneyRatherThanTheUuidOrder() throws Exception {
        var settings=Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("world").toString());
        var database=new Database(settings);
        database.migrate();
        var accounts=new Accounts(database);
        var owner=accounts.create("traveller",Passwords.token(),false,false,false);
        UUID hero=accounts.getHeroes().create(owner.id(),"Lea","human","warrior").id();
        var firstPlace=new Location("first",new Point(22.5,35.25));
        var secondPlace=new Location("second",new Point(19.25,8.5));
        database.transaction(connection->{
            try (var row=connection.prepareStatement("INSERT INTO game_world.location VALUES(?,?,?,?)")) {
                row.setObject(1,hero);
                row.setString(2,"origin");
                row.setDouble(3,10);
                row.setDouble(4,10);
                row.executeUpdate();
            }
            return null;
        });
        var journeys=new Journeys(database);
        var quiet=new AuthoredStartup.Quiet(1000,3000,30000);
        var first=journeys.bookOwnEntry(hero,new UUID(0,2),"origin",firstPlace,100_000,null,null,
                new Journeys.OwnEntry(90d,quiet));
        var second=journeys.bookOwnEntry(hero,new UUID(0,1),"first",secondPlace,100_000,null,null,
                new Journeys.OwnEntry(270d,quiet));
        assertEquals(3000,first.ownEntry().durationMillis());
        assertEquals(0,second.ownEntry().durationMillis());
        var restarted=new OwnEntries(new Database(settings));
        assertEquals(270d,restarted.heading(hero,secondPlace));
        assertNull(restarted.heading(hero,firstPlace));

        assertEquals(firstPlace,journeys.book(hero,new UUID(0,3),"second",firstPlace,0,100_000).to());
        assertNull(restarted.heading(hero,firstPlace));
        assertEquals(3000,journeys.bookOwnEntry(hero,new UUID(0,4),"first",secondPlace,130_000,null,null,
                new Journeys.OwnEntry(270d,quiet)).ownEntry().durationMillis());
    }
}
