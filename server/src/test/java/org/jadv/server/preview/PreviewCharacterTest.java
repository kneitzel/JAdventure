package org.jadv.server.preview;

import de.jadventure.world.inventory.Gear;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.HeroStarts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A real account joins the isolated imported project at the selected preview place and development. */
@Tag("JADV-201")
final class PreviewCharacterTest {
    @TempDir Path temp;

    @Test void entersRealAuthoredMapWithRequestedLocationRankAndEquipment() throws Exception {
        var path=Files.createDirectory(temp.resolve("probe"));
        var settings=Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_LOCAL_TEST","1","JADV_DB_PATH",path.resolve("world").toString());
        var database=new Database(settings);
        LocalTestSetup.prepare(database,path);
        var original=BundledWorldFixture.snapshot(temp.resolve("fixture"));
        database.transaction(connection->WorldContentStore.initialize(connection,original));
        var level=UUID.fromString("0ae55775-95a5-5730-93e8-abb1c10b09ef");
        var login=LocalTestSetup.player(database);
        var accounts=new Accounts(database);
        var owner=accounts.authenticate(login.name(),login.password());
        var outside=new PreviewCharacter.Choice(level,-1,62.5,"orc","paladin",3,PreviewCharacter.Loadout.UNARMED);
        var invalid=assertThrows(IllegalArgumentException.class,()->PreviewCharacter.prepare(database,outside));
        assertTrue(invalid.getMessage().contains("außerhalb der Karte"));
        assertTrue(accounts.getHeroes().list(owner.id()).isEmpty());

        var intended=new PreviewCharacter.Choice(level,120.5,62.5,"orc","paladin",3,PreviewCharacter.Loadout.UNARMED);
        var request=path.resolve("probe.json");
        org.jadv.protocol.message.Game.JSON.writeValue(request.toFile(),intended);
        PreviewCharacter.run(database,request);
        assertThrows(IllegalStateException.class,()->PreviewCharacter.prepare(database,intended));
        var hero=accounts.getHeroes().list(owner.id()).getFirst();
        assertEquals(PreviewCharacter.NAME,hero.name());
        assertEquals("orc",hero.race());
        assertEquals("paladin",hero.vocation());
        assertEquals(3,accounts.getClasses().read(hero.id()).level());
        var assigned=new HeroStarts(database).load(hero.id());
        assertEquals("authored-"+level,assigned.level());
        assertEquals(new Point(120.5,62.5),assigned.point());
        var gear=database.transaction(ItemLedger::load).stock().pieces().values().stream()
                .filter(item->hero.id().toString().equals(item.owner()) && item.equipped()).toList();
        assertFalse(gear.isEmpty());
        assertTrue(gear.stream().flatMap(item->Gear.slots(item).stream()).noneMatch(slot->slot.equals("main") || slot.equals("off")));

        var sessions=new Sessions(new Accounts(database));
        database.retain();
        try {
            sessions.start();
            var token=sessions.login(login.name(),login.password(),false).token();
            sessions.roster(token,"enter",Roster.command("","",hero.id()).choose(hero.vocation()));
            var party=sessions.getWorlds().party(hero.id());
            assertEquals(assigned.level(),party.level());
            assertEquals(assigned.point(),party.point(hero.id()));
            var progress=accounts.getClasses().read(hero.id());
            assertEquals(3,progress.level());
            assertEquals(1000*(50+10*progress.stats().get(2)),party.abilities(hero.id()).maximum("Leben"));
            sessions.logout(token);
        } finally {
            sessions.stop();
            database.release();
        }
        var reopened=new Database(settings);
        assertEquals(original.edition().fingerprint(),reopened.transaction(WorldContentStore::load).edition().fingerprint());
    }
}
