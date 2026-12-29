package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.ItemInstance;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Authored budget provenance through a live purchase, an actual custody change and a cold H2 load. */
@Tag("JADV-194")
final class AuthoredItemBudgetH2Test {
    private static final UUID TROUSERS=UUID.fromString("a1310000-0000-4000-8000-000000000001");
    private static final String TROUSER_REF="item:Market/BudgetTrousers";

    /** Ordinary participants equip the same paid-for item with different class attribute mappings. */
    @Test @Tag("JADV-177")
    void purchaseAndExchangePreserveTheOriginAcrossColdLoad(@TempDir Path temp) throws Exception {
        var snapshot=fixture(temp);
        var clock=new VisitClock(600_000);
        var profile=temp.resolve("origin-world");
        AuthoredLootH2Test.Player mage;
        AuthoredLootH2Test.Player priest;
        ItemInstance original;
        CatalogStore.Binding binding;
        Struct terms;
        Struct signed;
        try (var world=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(profile,snapshot),clock)) {
            mage=atLevelTen(world,world.create("Marga","mage"));
            priest=atLevelTen(world,world.create("Pere","priest"));
            world.database.transaction(c->Rewards.money(c,mage.hero().id(),300));
            var counter=world.counter(mage);
            var offer=rows(world.marketMenu(mage,counter),"offers").stream()
                    .filter(row->text(row,"label").contains("Prüfhose")).findFirst().orElseThrow();
            assertTrue(text(offer,"label").contains("240 Kupfer"),()->text(offer,"label"));
            var quote=world.marketPreview(mage,counter,text(offer,"id"));
            String key=text(quote,"key");
            assertEquals("paid",text(world.marketAnswer(mage,"confirm",key),"state"));
            assertEquals("paid",text(world.marketAnswer(mage,"receipt",key),"state"));
            long copper=world.database.transaction(c->Rewards.money(c,mage.hero().id(),0));
            assertEquals(60,copper);

            original=world.accounts.getPossessions().load().pieces().values().stream()
                    .filter(item->mage.hero().id().toString().equals(item.owner()) && item.craft()!=null
                            && "Prüfhose".equals(item.craft().name())).findFirst().orElseThrow();
            assertEquals(10,original.craft().itemLevel());
            var origin=original.craft().origin();
            assertNotNull(origin);
            assertEquals(TROUSERS,origin.templateId());
            assertEquals(1,origin.revision());
            assertEquals(0,origin.totalBudget().compareTo(BigDecimal.valueOf(80)));
            assertEquals(Map.of("primaryAttribute",BigDecimal.valueOf(4),"secondaryAttribute1",BigDecimal.valueOf(3),
                    "constitution",BigDecimal.ONE),origin.points());
            binding=binding(world,original.id());
            assertValues(world,mage,original.id(),0,0,0);
            assertValues(world,priest,original.id(),0,0,0);
            assertWorn(world,mage,original.id(),true);
            assertValues(world,mage,original.id(),4,3,1);
            assertValues(world,priest,original.id(),0,0,0);
            assertWorn(world,mage,original.id(),false);
            assertValues(world,mage,original.id(),0,0,0);

            meet(world,mage,priest);
            var invitation=world.sessions.belongings(mage.token(),data("action","exchange","mode","invite","name",priest.hero().name()));
            var proposal=exchange(world,mage,"edit",invitation,original.id());
            terms=exchange(world,mage,"sign",proposal,null);
            signed=exchange(world,priest,"sign",terms,null);
            assertEquals("paid",text(signed,"result"));
            assertEquals(signed,exchange(world,priest,"receipt",terms,null));
            var received=piece(world,original.id());
            assertEquals(priest.hero().id().toString(),received.owner());
            assertFalse(received.equipped());
            assertEquals(original.craft().origin(),received.craft().origin());
            assertSameBinding(binding,binding(world,original.id()));
            assertWorn(world,priest,original.id(),true);
            assertValues(world,priest,original.id(),3,4,1);
            assertValues(world,mage,original.id(),0,0,0);
        }
        try (var reopened=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(profile,null),clock)) {
            var currentMage=reopened.connect(mage);
            var currentPriest=reopened.connect(priest);
            var restored=piece(reopened,original.id());
            assertEquals(priest.hero().id().toString(),restored.owner());
            assertEquals(original.id(),restored.id());
            assertEquals(original.craft().itemLevel(),restored.craft().itemLevel());
            assertEquals(original.craft().origin(),restored.craft().origin());
            assertTrue(restored.equipped());
            assertSameBinding(binding,binding(reopened,restored.id()));
            assertEquals(signed,exchange(reopened,currentPriest,"receipt",terms,null));
            assertValues(reopened,currentPriest,restored.id(),3,4,1);
            assertValues(reopened,currentMage,restored.id(),0,0,0);
        }
        System.out.println("AUTHORED_ITEM_ORIGIN paid=240 budget=80 allocated=8 classes=4/3/1:3/4/1 identity=preserved reopened=preserved");
    }

    /** Missing effect costs and trader rates each stop a release at their production validation boundary. */
    @Test @Tag("JADV-187")
    void missingEffectCostAndBudgetPricePreventRelease(@TempDir Path temp) throws Exception {
        var initial=fixture(temp);
        var database=AuthoredLootH2Test.database(temp.resolve("preview-world"),initial);
        database.retain();
        try {
            var active=database.transaction(WorldContentStore::load);
            var project=WorldProject.fromDefinitions(active.edition().definitions());
            var balancing=project.resolve(WorldProject.Kind.BALANCING,"balancing:Start").definition();
            var withoutEffect=balancing.data();
            ((ObjectNode)withoutEffect.path("items").path("effects")).remove("constitution");
            var graphInput=new ArrayList<>(project.definitions());
            replace(graphInput,balancing,withoutEffect);
            var missingCost=assertThrows(IOException.class,()->ContentPackage.compose(WorldProject.fromDefinitions(graphInput),
                    active.edition().fingerprint(),active));
            assertTrue(missingCost.getMessage().toLowerCase(Locale.ROOT).contains("constitution"),missingCost.getMessage());

            var withoutPrice=balancing.data();
            ((ObjectNode)withoutPrice.path("items").path("pricePerPoint")).remove("legs");
            var proposalInput=new ArrayList<>(project.definitions());
            replace(proposalInput,balancing,withoutPrice);
            var proposal=ContentPackage.compose(WorldProject.fromDefinitions(proposalInput),active.edition().fingerprint(),active);
            var failure=assertThrows(SQLException.class,()->database.transaction(c->WorldReleases.preview(c,proposal)));
            assertEquals(WorldContentStore.INVALID,failure.getSQLState());
            assertTrue(failure.getMessage().contains("Budgetpreis fehlt: legs"),failure.getMessage());
            assertEquals(active.edition().fingerprint(),database.transaction(WorldContentStore::load).edition().fingerprint());
            assertTrue(database.transaction(WorldReleases::status).isEmpty());
        } finally {
            database.release();
        }
        System.out.println("AUTHORED_ITEM_COST_PREVIEW missing=constitution/legs active=unchanged releases=0");
    }

    private static AuthoredLootH2Test.Player atLevelTen(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player saved)
            throws SQLException {
        world.sessions.logout(saved.token());
        var advanced=world.database.transaction(c->Progress.award(c,saved.hero().id(),UUID.randomUUID(),
                new Progress.Grant(4500,Progress.DEFAULT,"",0)));
        assertEquals(10,advanced.state().level());
        var current=world.connect(saved);
        world.sessions.arrivalReady(current.token());
        return current;
    }

    private static ContentPackage.Snapshot fixture(Path directory) throws Exception {
        var bundle=directory.resolve("base-package");
        ContentPackage.export(Path.of("..","content","JAdventure"),bundle,null,Set.of(),Map.of());
        var base=ContentPackage.snapshot(bundle,Map.of());
        var project=WorldProject.fromDefinitions(base.edition().definitions());
        var definitions=new ArrayList<>(project.definitions());
        var balancing=project.resolve(WorldProject.Kind.BALANCING,"balancing:Start").definition();
        var profile=balancing.data();
        var items=(ObjectNode)profile.path("items");
        var effects=items.withObjectProperty("effects");
        effects.put("primaryAttribute",1).put("secondaryAttribute1",1).put("constitution",1);
        items.withObjectProperty("pricePerPoint").put("legs",3);
        replace(definitions,balancing,profile);
        var trousers=Game.JSON.createObjectNode().put("format",1).put("id",TROUSERS.toString()).put("revision",1)
                .put("type","legs").put("slot","LEGS").put("quality","SILVER").put("itemLevel",10).put("tradable",true);
        trousers.putObject("name").put("de","Prüfhose");
        trousers.putObject("directValues").put("primaryAttribute",4).put("secondaryAttribute1",3).put("constitution",1);
        definitions.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,TROUSERS,1,"Items/Market/BudgetTrousers.json",trousers));
        var merchant=project.resolve(WorldProject.Kind.VENDORS,"vendor:Settlements/Village").definition();
        var shop=merchant.data();
        shop.withArrayProperty("orders").addObject().put("item",TROUSER_REF).put("pricing","BUDGET");
        replace(definitions,merchant,shop);
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,base);
    }

    private static void replace(List<WorldProject.Definition> definitions,WorldProject.Definition old,ObjectNode fields) {
        long revision=old.revision()+1;
        definitions.remove(old);
        definitions.add(new WorldProject.Definition(old.kind(),old.id(),revision,old.path(),fields.put("revision",revision)));
    }

    private static Struct exchange(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,String mode,
                                   Struct terms,String item) {
        return world.sessions.belongings(player.token(),data("action","exchange","mode",mode,"key",text(terms,"key"),
                "revision",index(terms,"revision"),"copper","0","pieces",item==null?List.of():List.of(data("id",item,"count",1))));
    }

    private static void meet(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player a,AuthoredLootH2Test.Player b) {
        var party=world.party(a);
        assertSame(party,world.party(b));
        party.intervene("teleport",a.hero().id().toString(),new Point(24.5,60.5),"",change->{});
        party.intervene("teleport",b.hero().id().toString(),new Point(25.7,60.5),"",change->{});
        world.sessions.tick();
        assertTrue(world.sessions.getWorlds().partners(a.hero().id(),b.hero().id()));
    }

    private static void assertWorn(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,String item,boolean equip)
            throws Exception {
        var bag=world.sessions.belongings(player.token(),data("action","read"));
        var command=new Command(equip?"equip":"unequip",UUID.randomUUID().toString(),item,0,0);
        var play=Play.request(command,0).inventory(Long.parseLong(text(bag,"version")),null,null);
        var packet=AccountPacket.command(1,"play","","","","").withPlay(play);
        var response=world.sessions.play(player.token(),packet,new Updates());
        var frame=new Updates().apply(AccountPacket.decode(packet.withPlay(response).encode(),true).play());
        var own=frame.actors().stream().filter(actor->actor.observation()==0).findFirst().orElseThrow();
        assertEquals(equip,item.equals(own.slots().get("legs")),frame.notice());
        assertEquals(equip,piece(world,item).equipped());
    }

    private static void assertValues(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,String item,
                                     int intellect,int wisdom,int constitution) {
        var values=world.party(player).equipmentValues(player.hero().id(),piece(world,item));
        assertEquals(0,values.value("intellect").compareTo(BigDecimal.valueOf(intellect)),values::toString);
        assertEquals(0,values.value("wisdom").compareTo(BigDecimal.valueOf(wisdom)),values::toString);
        assertEquals(0,values.value("constitution").compareTo(BigDecimal.valueOf(constitution)),values::toString);
    }

    private static ItemInstance piece(AuthoredLootH2Test.World world,String id) {
        return world.accounts.getPossessions().load().pieces().get(id);
    }

    private static CatalogStore.Binding binding(AuthoredLootH2Test.World world,String id) throws SQLException {
        return world.database.transaction(c->CatalogStore.binding(c,UUID.fromString(id)));
    }

    private static void assertSameBinding(CatalogStore.Binding expected,CatalogStore.Binding actual) {
        assertEquals(expected.edition(),actual.edition());
        assertEquals(expected.template(),actual.template());
        assertEquals(expected.patch(),actual.patch());
    }
}
