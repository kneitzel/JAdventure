package org.jadv.server.inventory;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.quest.Quests;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.content.projection.AuthoredLootH2Test.marketOffer;
import static org.junit.jupiter.api.Assertions.*;

/** Personal equipment comparisons from the ordinary account protocol and real H2 storage. */
@Tag("JADV-196")
final class AuthoredEquipmentComparisonH2Test {
    private static final UUID TROUSERS=UUID.fromString("a1330000-0000-4000-8000-000000000001");
    private static final String TROUSER_REF="item:Market/ComparisonTrousers";
    private static final String TROUSER_NAME="Prüfbeinlinge";

    /** Ordinary purchase, recoverable sale, exchange preview and distinct ordinary rewards. */
    @Test void personalComparisonFollowsTwoRealPlayersAcrossAuthoredViews(@TempDir Path temp) throws Exception {
        var snapshot=fixture(temp);
        try (var world=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(temp.resolve("views"),snapshot),new VisitClock(900_000))) {
            var warrior=world.create("Warin","warrior");
            var mage=world.create("Merle","mage");
            world.database.transaction(c->{
                Rewards.money(c,warrior.hero().id(),50);
                Rewards.money(c,mage.hero().id(),50);
                return null;
            });
            var warriorCounter=world.counter(warrior);
            var warriorShop=world.marketMenu(warrior,warriorCounter);
            var legsOffer=marketOffer(warriorShop,"offer/"+TROUSERS);
            assertEqualLegs(legsOffer);
            var swordOffer=shortsword(warriorShop);
            assertEquals(0,index(comparison(swordOffer),"improvement"));
            assertManaUse(warriorShop,false);

            var mageCounter=world.counter(mage);
            var mageShop=world.marketMenu(mage,mageCounter);
            assertEqualLegs(marketOffer(mageShop,"offer/"+TROUSERS));
            var denied=shortsword(mageShop);
            assertClassRefusal(denied);
            assertManaUse(mageShop,true);
            assertEquals(index(swordOffer,"grade"),index(denied,"grade"));
            var mageLegs=buy(world,mage,mageCounter,"offer/"+TROUSERS,TROUSER_NAME);

            warriorCounter=world.counter(warrior);
            var legs=buy(world,warrior,warriorCounter,"offer/"+TROUSERS,TROUSER_NAME);
            var sword=buy(world,warrior,warriorCounter,text(swordOffer,"id"),labelProduct(swordOffer));
            var carried=item(read(world.sessions,warrior),legs.id());
            assertEqualLegs(carried);
            assertTrue(carried.containsFields("colour"));
            assertLegChanges(world,warrior,carried);
            assertDamagedComparison(world,warrior,legs);
            assertNull(itemOrNull(read(world.sessions,mage),legs.id()));

            buyback(world,warrior,mage,legs);
            buyback(world,mage,warrior,mageLegs);

            meet(world,warrior,mage);
            var invite=world.sessions.belongings(warrior.token(),data("action","exchange","mode","invite","name",mage.hero().name()));
            assertEqualLegs(item(invite,legs.id()));
            var offered=exchange(world,warrior,"edit",invite,List.of(data("id",legs.id(),"count",1),data("id",sword.id(),"count",1)));
            var received=world.sessions.belongings(mage.token(),data("action","exchange","mode","view"));
            var receivedLegs=terms(received,TROUSER_NAME);
            assertEqualLegs(receivedLegs);
            assertLegChanges(world,mage,receivedLegs);
            assertClassRefusal(terms(received,sword.craft().name()));
            assertNull(itemOrNull(received,legs.id()));
            assertEqualLegs(item(received,mageLegs.id()));
            exchange(world,warrior,"cancel",offered,List.of());

            ground(world,warrior,mage,legs.id());
            var marks=new AuthoredLootH2Test.Marks(0,0,0,0);
            world.draws(marks);
            var warriorRun=world.acceptSoup(warrior);
            var mageRun=world.acceptSoup(mage);
            world.defeatHare(warrior);
            var warriorClaim=ordinaryClaim(world,warrior);
            assertEqualLegs(warriorClaim);
            assertTrue(rows(world.loot(mage),"items").isEmpty());
            world.defeatHare(mage);
            var mageClaim=ordinaryClaim(world,mage);
            assertEqualLegs(mageClaim);
            assertNotEquals(text(warriorClaim,"key"),text(mageClaim,"key"));
            assertTrue(marks.remaining.isEmpty());
            assertEquals(Quests.Status.READY,world.soup(warrior).status());
            assertEquals(Quests.Status.READY,world.soup(mage).status());
            assertNotEquals(warriorRun.id(),mageRun.id());
            var warriorReward=deliver(world,warrior,warriorClaim);
            var mageReward=deliver(world,mage,mageClaim);
            assertNotEquals(text(warriorReward,"key"),text(mageReward,"key"));
            assertTrue(rows(world.loot(mage),"items").stream().noneMatch(row->text(row,"key").equals(text(warriorReward,"key"))));
            assertTrue(rows(world.loot(mage),"history").stream().noneMatch(row->row.containsFields("comparison")));
        }
        System.out.println("AUTHORED_COMPARISON_VIEWS classes=warrior/mage ledger=inventory/merchant/buyback/exchange/loot/quest floor=identified-only");
    }

    /** Both visitors use the live storekeeper and see only their own possessions in reach. */
    @Test void bothClassesSeeOnlyTheirOwnAuthorizedStorageComparisons(@TempDir Path temp) throws Exception {
        var snapshot=fixture(temp);
        try (var world=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(temp.resolve("bank"),snapshot),new VisitClock(900_000))) {
            var warrior=world.create("Bankar","warrior");
            var mage=world.create("Meral","mage");
            world.database.transaction(c->{
                Rewards.money(c,warrior.hero().id(),50);
                Rewards.money(c,mage.hero().id(),50);
                return null;
            });
            var first=buy(world,warrior,world.counter(warrior),"offer/"+TROUSERS,TROUSER_NAME);
            var second=buy(world,mage,world.counter(mage),"offer/"+TROUSERS,TROUSER_NAME);
            nearStorekeeper(world,warrior);
            nearStorekeeper(world,mage);
            assertEqualLegs(item(read(world.sessions,warrior),first.id()));
            assertEqualLegs(item(read(world.sessions,mage),second.id()));
            assertTrue(Custody.stored(store(world,warrior,first)));
            assertTrue(Custody.stored(store(world,mage,second)));
            var firstRead=read(world.sessions,warrior);
            var secondRead=read(world.sessions,mage);
            assertEqualLegs(item(firstRead,first.id()));
            assertEqualLegs(item(secondRead,second.id()));
            assertEquals("Lager",text(item(firstRead,first.id()),"place"));
            assertEquals("Lager",text(item(secondRead,second.id()),"place"));
            assertNull(itemOrNull(firstRead,second.id()));
            assertNull(itemOrNull(secondRead,first.id()));
            land(world,warrior,new Point(24.5,60.5));
            world.sessions.tick();
            assertNull(itemOrNull(read(world.sessions,warrior),first.id()));
            assertEqualLegs(item(read(world.sessions,mage),second.id()));
            nearStorekeeper(world,warrior);
            var retrieved=manage(world,warrior,"fetch",first.id(),"NONE");
            assertEqualLegs(item(retrieved,first.id()));
            assertEquals("Inventar",text(item(retrieved,first.id()),"place"));
        }
        System.out.println("AUTHORED_COMPARISON_BANK classes=warrior/mage stored=2 owner-near=2 outsider=hidden out-of-contact=hidden fetched=1");
    }

    private static ContentPackage.Snapshot fixture(Path temp) throws Exception {
        var bundle=temp.resolve("sample-package");
        ContentPackage.export(Path.of("..","content","JAdventure"),bundle,null,Set.of(),Map.of());
        var base=ContentPackage.snapshot(bundle,Map.of());
        var project=WorldProject.fromDefinitions(base.edition().definitions());
        var definitions=new ArrayList<>(project.definitions());
        var profile=project.resolve(WorldProject.Kind.BALANCING,"balancing:Start").definition();
        var settings=profile.data();
        settings.withObjectProperty("items").withObjectProperty("effects").put("armor",1);
        settings.withObjectProperty("items").withObjectProperty("pricePerPoint").put("legs",2);
        replace(definitions,profile,settings);
        var legs=Game.JSON.createObjectNode().put("format",1).put("id",TROUSERS.toString()).put("revision",1)
                .put("type","legs").put("slot","LEGS").put("quality","GRAY").put("itemLevel",1).put("requirement","cloth")
                .put("tradable",true).put("sellCopper",1);
        legs.putObject("name").put("de",TROUSER_NAME);
        legs.putObject("directValues").put("armor",8);
        definitions.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,TROUSERS,1,"Items/Market/ComparisonTrousers.json",legs));
        var merchant=project.resolve(WorldProject.Kind.VENDORS,"vendor:Settlements/Village").definition();
        var goods=merchant.data();
        goods.withArrayProperty("orders").addObject().put("item",TROUSER_REF).put("pricing","BUDGET");
        replace(definitions,merchant,goods);
        var hare=project.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Hare").definition();
        var drops=hare.data();
        var arm=(ObjectNode)drops.path("alternatives").get(0);
        arm.put("item",TROUSER_REF).remove("byClass");
        replace(definitions,hare,drops);
        var soup=project.resolve(WorldProject.Kind.QUESTS,"quest:Kitchen/Soup").definition();
        var quest=soup.data();
        var objective=quest.putArray("objectives").addObject().put("key","hareVictory").put("kind","VICTORY")
                .put("source","npc:Settlements/Hare").put("required",1);
        objective.putObject("name").put("de","Hasen bezwingen");
        quest.withObjectProperty("reward").putArray("items").addObject().put("item",TROUSER_REF).put("quantity",1);
        replace(definitions,soup,quest);
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,base);
    }

    private static void replace(List<WorldProject.Definition> definitions,WorldProject.Definition old,ObjectNode fields) {
        long revision=old.revision()+1;
        definitions.remove(old);
        definitions.add(new WorldProject.Definition(old.kind(),old.id(),revision,old.path(),fields.put("revision",revision)));
    }

    private static void nearStorekeeper(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player) {
        var keeper=world.party(player).inhabitants().stream().filter(npc->npc.role().equals("STOREKEEPER")).findFirst().orElseThrow();
        world.landNear(player,keeper.position());
        world.sessions.tick();
        assertEquals("Lager zugänglich",text(read(world.sessions,player),"bank"));
    }

    private static ItemInstance store(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,ItemInstance candidate) {
        manage(world,owner,"store",candidate.id(),"NONE");
        return world.accounts.getPossessions().load().pieces().get(candidate.id());
    }

    private static Struct read(Sessions sessions,AuthoredLootH2Test.Player player) {
        return sessions.belongings(player.token(),data("action","read"));
    }

    private static Struct item(Struct window,String id) {
        var row=itemOrNull(window,id);
        assertNotNull(row,id);
        return row;
    }

    private static Struct itemOrNull(Struct window,String id) {
        return rows(window,"items").stream().filter(row->row.containsFields("id") && text(row,"id").equals(id)).findFirst().orElse(null);
    }

    private static Struct terms(Struct exchange,String name) {
        return rows(exchange,"terms").stream().filter(row->text(row,"label").contains(name)).findFirst().orElseThrow();
    }

    private static Struct shortsword(Struct market) {
        return rows(market,"offers").stream().filter(row->text(row,"label").contains("Kurzschwert")
                && row.containsFields("itemLevel") && index(row,"itemLevel")==1).findFirst().orElseThrow();
    }

    private static String labelProduct(Struct offer) { return text(offer,"label").split(" · ")[1]; }

    private static ItemInstance buy(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,
                                    AuthoredLootH2Test.Counter counter,String offer,String name) {
        var quote=world.marketPreview(player,counter,offer);
        assertEquals("paid",text(world.marketAnswer(player,"confirm",text(quote,"key")),"state"));
        return world.accounts.getPossessions().load().pieces().values().stream().filter(piece->player.hero().id().toString().equals(piece.owner())
                && piece.craft()!=null && name.equals(piece.craft().name()) && !piece.equipped()).findFirst().orElseThrow();
    }

    private static void buyback(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player seller,
                                AuthoredLootH2Test.Player witness,ItemInstance item) throws Exception {
        var counter=world.counter(seller);
        var sale=world.marketPreview(seller,counter,item.id());
        assertEquals("paid",text(world.marketAnswer(seller,"confirm",text(sale,"key")),"state"));
        String backKey="back/"+item.id();
        assertEqualLegs(marketOffer(world.marketMenu(seller,counter),backKey));
        assertNull(marketOffer(world.marketMenu(witness,world.counter(witness)),backKey));
        counter=world.counter(seller);
        var buyback=world.marketPreview(seller,counter,backKey);
        assertEquals("paid",text(world.marketAnswer(seller,"confirm",text(buyback,"key")),"state"));
        assertEqualLegs(item(read(world.sessions,seller),item.id()));
    }

    private static Struct comparison(Struct row) {
        assertNotNull(row);
        assertTrue(row.containsFields("comparison"),row::toString);
        return row.getFieldsOrThrow("comparison").getStructValue();
    }

    private static void assertEqualLegs(Struct row) {
        var compare=comparison(row);
        assertEquals("EQUIPMENT",text(compare,"category"));
        assertEquals(1,index(compare,"baseLevel"));
        assertEquals(1,index(compare,"itemLevel"));
        assertEquals(1,index(compare,"usableLevel"));
        assertTrue(compare.containsFields("improvement"),compare::toString);
        assertEquals(0,index(compare,"improvement"));
        assertEquals("legs",text(compare,"preferredSlot"));
        var level=rows(compare,"requirements").getFirst();
        assertEquals("Mindeststufe",text(level,"label"));
        assertEquals(1,index(level,"needed"));
        assertTrue(index(level,"current")>=index(level,"needed"));
    }

    private static void assertLegChanges(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,Struct row) {
        var ownLegs=world.accounts.getPossessions().load().pieces().values().stream().filter(piece->owner.hero().id().toString().equals(piece.owner())
                && piece.equipped() && "legs".equals(piece.typeId())).findFirst().orElseThrow();
        var change=rows(comparison(row),"changes").getFirst();
        assertEquals("legs",text(change,"slot"));
        assertEquals(List.of(ownLegs.id()),change.getFieldsOrThrow("displaced").getListValue().getValuesList().stream()
                .map(com.google.protobuf.Value::getStringValue).toList());
        assertEquals("8",text(change.getFieldsOrThrow("delta").getStructValue(),"armor"));
    }

    private static void assertDamagedComparison(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,ItemInstance source)
            throws Exception {
        var state=source.craft();
        var damaged=new ItemInstance(UUID.randomUUID().toString(),source.typeId(),null,null,source.owner(),false)
                .crafted(state.spend(state.maximum(),0));
        world.database.transaction(c->{
            var old=ItemLedger.load(c);
            var stock=old.stock();
            var pieces=new HashMap<>(stock.pieces());
            pieces.put(damaged.id(),damaged);
            ItemLedger.update(c,old,new ItemStock(stock.spawns(),pieces,stock.vacant()));
            return null;
        });
        world.accounts.getPossessions().invalidate();
        world.sessions.tick();
        var broken=item(read(world.sessions,owner),damaged.id());
        var intact=item(read(world.sessions,owner),source.id());
        assertEquals(text(intact,"colour"),text(broken,"colour"));
        assertEquals(text(intact,"grade"),text(broken,"grade"));
        var compare=comparison(broken);
        assertEquals(1,index(compare,"baseLevel"));
        assertEquals(1,index(compare,"itemLevel"));
        assertEquals(0,index(compare,"usableLevel"));
        assertEquals(0,index(compare,"durability"));
        assertEquals(state.maximum(),index(compare,"maximumDurability"));
        assertFalse(compare.containsFields("improvement"));
        assertTrue(text(compare,"reason").contains("Reparatur"),compare::toString);
        var change=rows(compare,"changes").getFirst();
        var fixed=change.getFieldsOrThrow("repaired").getStructValue();
        assertEquals("8",text(fixed,"armor"));
        assertFalse(change.getFieldsOrThrow("after").getStructValue().containsFields("armor"));
    }

    private static void assertManaUse(Struct market,boolean allowed) {
        var potion=rows(market,"offers").stream().filter(row->text(row,"label").contains("Manatrank")).findFirst().orElseThrow();
        var compare=comparison(potion);
        assertEquals("CONSUMABLE",text(compare,"category"));
        assertFalse(compare.containsFields("improvement"));
        assertEquals(allowed,text(compare,"reason").isEmpty());
    }

    private static void assertClassRefusal(Struct row) {
        var compare=comparison(row);
        assertEquals("EQUIPMENT",text(compare,"category"));
        assertFalse(compare.containsFields("improvement"),compare::toString);
        assertTrue(text(compare,"reason").contains("Klasse"),compare::toString);
    }

    private static Struct exchange(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,String mode,
                                   Struct terms,List<Struct> pieces) {
        return world.sessions.belongings(player.token(),data("action","exchange","mode",mode,"key",text(terms,"key"),
                "revision",index(terms,"revision"),"copper","0","pieces",pieces));
    }

    private static void meet(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player a,AuthoredLootH2Test.Player b) {
        assertSame(world.party(a),world.party(b));
        land(world,a,new Point(24.5,60.5));
        land(world,b,new Point(25.7,60.5));
        world.sessions.tick();
        assertTrue(world.sessions.getWorlds().partners(a.hero().id(),b.hero().id()));
    }

    private static void land(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,Point point) {
        world.party(owner).intervene("teleport",owner.hero().id().toString(),point,"",change->{});
    }

    private static Struct manage(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,String action,String item,String consent) {
        var before=read(world.sessions,owner);
        return world.sessions.belongings(owner.token(),data("action",action,"id",item,"target","","units",1,"consent",consent,
                "request",UUID.randomUUID().toString(),"version",text(before,"version")));
    }

    private static void ground(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,AuthoredLootH2Test.Player observer,String id)
            throws Exception {
        assertThrows(IllegalArgumentException.class,()->manage(world,owner,"drop",id,"CONFIRMED"));
        manage(world,owner,"drop",id,"VALUABLE");
        var loose=world.accounts.getPossessions().load().pieces().get(id);
        assertNull(loose.owner());
        assertEquals(loose.position(),world.frame(owner,null).ground().get(id));
        assertGroundComparison(world,owner,id);
        var seen=world.frame(observer,null);
        assertEquals(loose.position(),seen.ground().get(id));
        assertEquals("legs",seen.types().get(id));
        assertEquals(loose.grade(),seen.groundGrades().get(id));
        assertGroundComparison(world,observer,id);
        var distant=observeOutline(world,observer,loose.position());
        assertFalse(distant.ground().containsKey(id));
        assertFalse(distant.groundGrades().containsKey(id));
        String alias=distant.ground().entrySet().stream().filter(row->row.getValue().equals(loose.position())
                && "outline".equals(distant.types().get(row.getKey()))).map(Map.Entry::getKey).findFirst().orElseThrow();
        assertNoGroundComparison(world,observer,id);
        assertNoGroundComparison(world,observer,alias);
    }

    private static Frame observeOutline(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,Point item) throws Exception {
        for (int step=0;step<12;step++) {
            double direction=step*Math.PI/6;
            try {
                land(world,player,new Point(item.x()+15*Math.cos(direction),item.y()+15*Math.sin(direction)));
            } catch (IllegalArgumentException blocked) { continue; }
            var frame=world.frame(player,null);
            if (frame.ground().entrySet().stream().anyMatch(row->row.getValue().equals(item) && "outline".equals(frame.types().get(row.getKey()))))
                return frame;
        }
        throw new AssertionError("Expected a real outline at "+item);
    }

    private static Struct ordinaryClaim(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player) {
        var rewards=rows(world.loot(player),"items");
        var material=rewards.stream().filter(row->text(row,"name").contains("Hasenfell")).findFirst().orElseThrow();
        assertEquals("MATERIAL",text(comparison(material),"category"));
        assertFalse(comparison(material).containsFields("improvement"));
        return rewards.stream().filter(row->text(row,"name").contains(TROUSER_NAME)).findFirst().orElseThrow();
    }

    private static Struct deliver(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,Struct ordinary) throws Exception {
        String reference=world.service(player,"COOK");
        var menu=world.sessions.belongings(player.token(),data("action","cook","mode","menu","reference",reference));
        var terms=world.sessions.belongings(player.token(),data("action","cook","mode","preview","reference",reference,
                "id","deliver","key",text(menu,"key")));
        var paidItems=rows(terms,"rewardItems");
        assertEquals(1,paidItems.size());
        assertEquals(TROUSER_NAME,text(paidItems.getFirst(),"label"));
        assertEqualLegs(paidItems.getFirst());
        String key=text(terms,"key");
        var reply=world.sessions.belongings(player.token(),data("action","cook","mode","confirm","reference",reference,"key",key));
        assertEquals("DONE",text(reply,"status"));
        assertEquals("DONE",text(world.sessions.belongings(player.token(),data("action","cook","mode","receipt","key",key)),"status"));
        var reward=rows(world.loot(player),"items").stream().filter(row->text(row,"name").contains(TROUSER_NAME)
                && !text(row,"key").equals(text(ordinary,"key"))).findFirst().orElseThrow();
        assertEqualLegs(reward);
        return reward;
    }

    private static void assertGroundComparison(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player observer,String id) {
        var reply=world.sessions.belongings(observer.token(),data("action","groundComparison","item",id));
        assertEquals(id,text(reply,"item"));
        assertEqualLegs(reply);
    }

    private static void assertNoGroundComparison(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player observer,String id) {
        var request=data("action","groundComparison","item",id);
        var unavailable=assertThrows(IllegalArgumentException.class,()->world.sessions.belongings(observer.token(),request));
        assertEquals("Bodenfund nicht erkennbar.",unavailable.getMessage());
    }
}
