package org.jadv.server.preview;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.inventory.ItemLedger;

/** Prepares the single real playable character in an independently imported local editor test. */
public final class PreviewCharacter {
    static final String NAME="Weltprobe";
    private static final int REQUEST_LIMIT=8*1024;
    private static final Set<String> HANDS=Set.of("main","off");

    /** Initial equipment profiles for the temporary visit. */
    enum Loadout { STARTER, UNARMED, EMPTY }

    /** @param level stable authored level @param x exact horizontal coordinate @param y exact depth
     * @param race playable race @param vocation released class @param rank requested development level
     * @param gear initial equipment profile */
    record Choice(UUID level,double x,double y,String race,String vocation,int rank,Loadout gear) {
        Choice {
            Objects.requireNonNull(level,"Level");
            Objects.requireNonNull(gear,"Ausrüstung");
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException("Ungültige Koordinaten.");
            if (!Set.of("human","orc").contains(race)) throw new IllegalArgumentException("Spielbare Rasse auswählen.");
            Vocation.require(vocation);
            if (rank<1 || rank>Progress.DEFAULT.cap()) throw new IllegalArgumentException("Stufe außerhalb der Fortschrittstabelle.");
        }

        Point point() { return new Point(x,y); }
        String levelKey() { return "authored-"+level; }
    }

    private PreviewCharacter() {}

    /** @param database explicitly prepared local test store @param request complete preview scene selection */
    public static void run(Database database,Path request) {
        try {
            LocalTestSetup.requirePrepared(database);
            byte[] bytes;
            try (var source=Files.newInputStream(request,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                bytes=source.readNBytes(REQUEST_LIMIT+1);
            }
            if (bytes.length>REQUEST_LIMIT) throw new IOException("Spielprobe enthält zu viele Auswahldaten.");
            var choice=Game.JSON.readerFor(Choice.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                    .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).<Choice>readValue(bytes);
            if (choice==null) throw new IllegalArgumentException("Spielprobe benötigt eine Figur und einen Ort.");
            prepare(database,choice);
        } catch (IOException | SQLException failure) {
            throw new IllegalStateException("Spielprobe konnte nicht vorbereitet werden: "+failure.getMessage(),failure);
        }
    }

    /** @param database local test store @param choice checked parameters @return the newly attached account character
     * @throws IOException if the test account or imported content is unavailable
     * @throws SQLException if an edition cannot be read */
    static Hero prepare(Database database,Choice choice) throws IOException,SQLException {
        var login=LocalTestSetup.player(database);
        var startup=AuthoredStartup.load(database.transaction(WorldContentStore::load));
        var target=startup.level(choice.levelKey());
        if (target==null) throw new IllegalArgumentException("Die Spielprobe braucht einen öffentlichen Autorenlevel.");
        var accounts=new Accounts(database);
        var race=accounts.getHeroes().races().stream().filter(entry->entry.playable() && entry.id().equals(choice.race()))
                .findFirst().orElseThrow(()->new IllegalArgumentException("Rasse nicht spielbar."));
        double radius=race.radiusCm()/100.0;
        var point=choice.point();
        if (!Navigation.supportsPlacement(target.newTerrain(),point,radius))
            throw new IllegalArgumentException("Spielprobe: gewählter Punkt ist blockiert oder außerhalb der Karte.");
        if (target.population().stream().anyMatch(slot->Math.hypot(slot.home().x()-point.x(),slot.home().y()-point.y())<radius+slot.kind().footprint()))
            throw new Party.StartOccupied();
        var owner=accounts.authenticate(login.name(),login.password());
        if (!accounts.getHeroes().list(owner.id()).isEmpty()) throw new IllegalStateException("Frischen Spielprobebestand vorbereiten.");
        return accounts.getHeroes().create(owner.id(),NAME,choice.race(),choice.vocation(),null,startup,
                (connection,hero)->initialise(connection,hero,choice));
    }

    private static void initialise(Connection connection,Hero hero,Choice choice) throws SQLException {
        try (var sql=connection.prepareStatement("""
                UPDATE game_world.hero_start SET level_id=?,x=?,y=?,facing=NULL WHERE hero_id=?
                """)) {
            sql.setString(1,choice.levelKey());
            sql.setDouble(2,choice.x());
            sql.setDouble(3,choice.y());
            sql.setObject(4,hero.id());
            if (sql.executeUpdate()!=1) throw new SQLException("Der gewählte Startpunkt konnte nicht zugeordnet werden.");
        }
        var state=Progress.read(connection,hero.id());
        long xp=(long)Progress.DEFAULT.unit()*(choice.rank()-1)*choice.rank()/2;
        Progress.store(connection,hero.id(),state.advance(xp,Progress.DEFAULT));
        if (choice.gear()==Loadout.STARTER) return;
        var previous=ItemLedger.load(connection);
        var all=new HashMap<>(previous.stock().pieces());
        String owner=hero.id().toString();
        all.values().removeIf(item->owner.equals(item.owner()) && (choice.gear()==Loadout.EMPTY
                || item.equipped() && Gear.slots(item).stream().anyMatch(HANDS::contains)));
        ItemLedger.update(connection,previous,new ItemStock(previous.stock().spawns(),all,previous.stock().vacant()));
    }
}
