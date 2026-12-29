package org.jadv.server.account;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.nio.file.Path;
import java.time.Clock;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Belongings;
import org.jadv.server.trade.ExchangeProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** The same six committed item grades appear on each authorized projection. */
@Tag("JADV-169")
final class ItemGradeTest {
    /** Created by JUnit. */
    ItemGradeTest() {}

    /** @param reply one released server projection
     * @param collection list in the projection
     * @param item stable identity
     * @return the corresponding item row */
    private static Struct row(Struct reply,String collection,String item) {
        return rows(reply,collection).stream()
                .filter(row->text(row,"id").equals(item)).findFirst().orElseThrow();
    }

    /** @param directory isolated database home
     * @throws Exception if a fixture cannot be written */
    @Test void identifiedAcrossSurfaces(@TempDir Path directory) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("grades").toString()));
        try {
            db.initialize();
            var accounts=new Accounts(db);
            var user=accounts.create("grades","grades-test-only",false,false,false);
            var owner=accounts.getHeroes().create(user.id(),"Mira","human");
            var visitor=accounts.getHeroes().create(user.id(),"Anton","human");
            var stock=accounts.getPossessions().load();
            var pieces=new HashMap<>(stock.pieces());
            var ids=new EnumMap<ItemGrade,String>(ItemGrade.class);
            var site=new Point(25,15.5);
            for (var quality:Craft.Quality.values()) {
                var state=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(quality,"Prüfschwert"),quality,4,
                        new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null));
                state=state.enchant(UUID.randomUUID(),new Craft.Enchantment("probe",1,5,0)).spend(1,0);
                String id=UUID.randomUUID().toString();
                var piece=new ItemInstance(id,"sword",site,null,null,false,null,null,state);
                ids.put(ItemGrade.values()[quality.ordinal()],id);
                pieces.put(id,piece);
            }
            assertTrue(accounts.getPossessions().commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
            var distant=new Point(15.5,15.5);
            var world=new Party(Clock.systemUTC(),accounts.getPossessions(),"grenzland",
                    new ChunkMap(256,20,(x,y)->'g'),distant,new Point(85.5,15.5),new Point(160.5,15.5));
            var race=new Race("human","Mensch","",180,43,100,100,"human",true);
            world.enter(visitor,race,new Party.Location("grenzland",distant));
            world.enter(owner,race,new Party.Location("grenzland",new Point(24.5,15.5)));
            var hidden=world.view(visitor.id());
            assertTrue(hidden.types().containsValue("outline"));
            assertTrue(ids.values().stream().noneMatch(hidden.groundGrades()::containsKey));
            assertTrue(ids.values().stream().noneMatch(hidden.ground()::containsKey));
            world.command(visitor.id(),new Command("move",UUID.randomUUID().toString(),"",23.5,15.5));
            for (int step=0;step<100;step++) world.tick(false);
            var identified=world.view(visitor.id());
            for (var entry:ids.entrySet())
                assertEquals(entry.getKey(),identified.groundGrades().get(entry.getValue()));

            for (var entry:ids.entrySet()) {
                var frame=world.view(owner.id());
                assertEquals(entry.getKey(),frame.groundGrades().get(entry.getValue()));
                world.command(owner.id(),new Command("take",UUID.randomUUID().toString(),entry.getValue(),0,0));
                assertFalse(world.view(owner.id()).groundGrades().containsKey(entry.getValue()));
            }
            var bag=Belongings.respond(world,accounts.getPossessions(),owner.id(),data("action","read"),false);
            var privateBag=Belongings.respond(world,accounts.getPossessions(),visitor.id(),data("action","read"),false);
            var menu=accounts.getMarket().respond(owner.id(),"smith",data("mode","menu"),1000);
            assertEquals(ItemGrade.COMMON.number(),index(row(menu,"offers","sword"),"grade"));
            var trade=accounts.getExchange();
            var deal=ExchangeProbe.send(trade,owner.id(),visitor.id(),"invite",null,0,null,0);
            for (var entry:ids.entrySet()) {
                var grade=entry.getKey();
                var id=entry.getValue();
                assertEquals(grade.display(),text(row(bag,"items",id),"grade"));
                assertEquals(grade.colour(),text(row(bag,"items",id),"colour"));
                assertEquals(grade.number()-1,index(row(bag,"items",id),"rank"));
                assertTrue(rows(privateBag,"items").stream().noneMatch(piece->text(piece,"id").equals(id)));
                var sale=row(menu,"offers",id);
                assertEquals(grade.number(),index(sale,"grade"));
                assertTrue(text(sale,"label").contains(grade.display()));
                assertEquals(grade.number(),index(row(deal,"items",id),"grade"));
                deal=ExchangeProbe.send(trade,owner.id(),null,"edit",deal,0,id,1);
                var other=ExchangeProbe.send(trade,visitor.id(),null,"view",null,0,null,0);
                var term=rows(other,"terms").stream().filter(line->text(line,"label").contains(id)).findFirst().orElseThrow();
                assertEquals(grade.number(),index(term,"grade"));
                assertTrue(text(term,"label").contains(grade.display()));
            }
        } finally {
            db.release();
        }
    }
}
