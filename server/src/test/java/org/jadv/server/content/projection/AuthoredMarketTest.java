package org.jadv.server.content.projection;

import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.trade.Buyback;
import org.jadv.server.trade.Merchandise;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Ordinary account market entry, personal quotes, exact wallet and durable receipts on real H2. */
@Tag("JADV-177")
final class AuthoredMarketTest {
    /** Both authored settlements publish proper improvements and protect restricted stock. */
    @Test @Tag("JADV-196") void bothSettlementsOfferPersonalImprovements(@TempDir Path temp) throws Exception {
        try (var game=new Game(temp)) {
            var roles=Map.of("warrior","Kurzschwert","mage","Zauberstab","priest","Stab","rogue","Dolch","paladin","Streitkolben");
            for (var entry:roles.entrySet()) {
                String job=entry.getKey();
                var buyer=game.player(job,job.equals("rogue")?"orc":"human",job,2);
                var menu=game.menu(buyer);
                var suitable=offers(menu,entry.getValue(),2).stream().filter(row->row.getFieldsOrThrow("usable").getBoolValue()).findFirst().orElseThrow();
                assertEquals(2,index(suitable,"minimumLevel"));
                assertEquals(1,index(suitable,"improvement"));
                var quote=game.preview(buyer,text(suitable,"id"),1);
                String terms=text(quote,"message");
                assertTrue(terms.contains("10 → "),terms);
                assertFalse(terms.contains("Erz"),terms);
                assertTrue(rows(menu,"offers").stream().noneMatch(row->text(row,"label").contains("Erz")));
                assertTrue(rows(menu,"offers").stream().noneMatch(row->text(row,"label").contains("Trank der")));
                assertEquals("paid",text(game.confirm(buyer,text(quote,"key")),"state"));
                var improvement=game.accounts.getPossessions().load().pieces().values().stream().filter(item->
                        buyer.hero().toString().equals(item.owner()) && item.craft()!=null && Integer.valueOf(2).equals(item.craft().itemLevel()))
                        .findFirst().orElseThrow();
                assertTrue(game.equip(buyer,improvement).contains(improvement.id()),job);
            }

            var mage=game.player("unfit","human","mage",1);
            var menu=game.menu(mage);
            var dagger=offers(menu,"Dolch",2).getFirst();
            assertFalse(dagger.getFieldsOrThrow("usable").getBoolValue());
            assertFalse(dagger.containsFields("improvement"));
            assertTrue(text(dagger,"reason").contains("Stufe 2"));
            var unfit=offers(menu,"Zweihänder",1).getFirst();
            assertFalse(unfit.getFieldsOrThrow("usable").getBoolValue());
            var warning=game.preview(mage,text(unfit,"id"),1);
            assertTrue(text(warning,"message").contains("Achtung"));
            assertEquals("paid",text(game.confirm(mage,text(warning,"key")),"state"));
            assertEquals(0,game.wallet(mage));
            var rogue=game.player("new-owner","orc","rogue",2);
            assertTrue(offers(game.menu(rogue),"Dolch",2).getFirst().getFieldsOrThrow("usable").getBoolValue());
        }
    }

    /** Exact bundles, old quotes, protected inventory and concurrent/lost receipts through the ordinary entry point. */
    @Test void chargesOnceAndRefusesRestrictedResale(@TempDir Path temp) throws Exception {
        try (var game=new Game(temp)) {
            var buyer=game.player("settlement-sale","human","rogue",2);
            var menu=game.menu(buyer);
            var arrow=rows(menu,"offers").stream().filter(row->text(row,"label").contains("20 × Standardpfeile"))
                    .findFirst().orElseThrow();
            var quote=game.preview(buyer,text(arrow,"id"),1);
            var key=text(quote,"key");
            new LostReply(game.database,"item_action",0);
            try (var threads=Executors.newVirtualThreadPerTaskExecutor()) {
                var start=new CountDownLatch(1);
                java.util.concurrent.Callable<Struct> confirmation=()->{
                    assertTrue(start.await(3,TimeUnit.SECONDS));
                    try { return game.confirm(buyer,key); }
                    catch (IllegalArgumentException | IllegalStateException unavailable) { return Struct.getDefaultInstance(); }
                };
                var first=threads.submit(confirmation);
                var second=threads.submit(confirmation);
                start.countDown();
                first.get(10,TimeUnit.SECONDS);
                second.get(10,TimeUnit.SECONDS);
            }
            assertEquals("paid",text(game.receipt(buyer,key),"state"));
            assertEquals(9,game.wallet(buyer));
            var arrows=game.items(buyer,"arrow").stream().filter(item->item.units()==20).toList();
            assertEquals(1,arrows.size());
            assertThrows(IllegalArgumentException.class,()->game.preview(buyer,arrows.getFirst().id(),1));
            assertEquals(9,game.wallet(buyer));
            var dagger=game.items(buyer,"dagger").getFirst();
            assertThrows(IllegalArgumentException.class,()->game.preview(buyer,dagger.id(),1));

            var fur=game.claim(buyer,false);
            var quest=game.claim(buyer,true);
            assertThrows(IllegalArgumentException.class,()->game.preview(buyer,quest,1));
            var sale=game.preview(buyer,fur,1);
            assertTrue(text(sale,"message").contains("1 Kupfer"));
            var saleKey=text(sale,"key");
            game.database.transaction(c->Rewards.money(c,buyer.hero(),1));
            var stale=game.confirm(buyer,saleKey);
            assertEquals("preview",text(stale,"state"));
            assertNotEquals(saleKey,text(stale,"key"));
            assertEquals(10,game.wallet(buyer));
            assertEquals("paid",text(game.confirm(buyer,text(stale,"key")),"state"));
            assertEquals(11,game.wallet(buyer));
            assertEquals(1,game.items(buyer,"hare-fur").size());

            var interrupted=game.preview(buyer,text(arrow,"id"),1);
            var party=game.sessions.getWorlds().party(buyer.hero());
            var current=party.point(buyer.hero());
            party.land(buyer.hero(),new Point(current.x()-3.5,current.y()));
            assertNull(party.serviceContact(buyer.hero(),buyer.reference(),"MERCHANT"));
            assertThrows(IllegalArgumentException.class,()->game.confirm(buyer,text(interrupted,"key")));
            assertEquals(11,game.wallet(buyer));
        }
    }

    /** A released price change, two live merchants and a fresh H2 service cannot retarget or extend personal escrow. */
    @Test @Tag("JADV-112") @Tag("JADV-199")
    void restoresTheOriginalSaleAtItsOriginalPriceAndDeadline(@TempDir Path temp) throws Exception {
        var initial=Game.snapshot(temp);
        var clock=new VisitClock(500_000);
        var credentials=new Account("seller");
        var witness=new Account("witness");
        Sale sale;
        UUID witnessHero;
        String otherShop;
        try (var game=new Game(temp,clock,initial)) {
            var buyer=game.player(credentials,"human","warrior",2);
            sale=sellFixtures(game,buyer);
            assertNotNull(backOffer(game.menu(buyer),sale.split.piece()));
            var other=game.player(witness,"human","mage",1);
            witnessHero=other.hero;
            assertEquals(sale.shop,game.shop(other));
            assertNull(backOffer(game.menu(other),sale.blade.piece()));
            assertThrows(IllegalArgumentException.class,()->game.preview(other,back(sale.blade.piece()),1));
            assertEquals("absent",text(game.receipt(other,sale.receipt.toString()),"state"));
            var across=game.cross(buyer,false);
            otherShop=game.shop(across);
            assertNotEquals(sale.shop,otherShop);
            assertNull(backOffer(game.menu(across),sale.split.piece()));
            assertThrows(IllegalArgumentException.class,()->game.preview(across,back(sale.split.piece()),1));
            game.publishFurPrice(initial,3);
        }

        try (var game=new Game(temp,clock,null)) {
            var across=game.reconnect(credentials,sale.hero);
            assertEquals(otherShop,game.shop(across));
            assertNull(backOffer(game.menu(across),sale.split.piece()));
            assertThrows(IllegalArgumentException.class,()->game.preview(across,back(sale.split.piece()),1));
            var buyer=game.cross(across,true);
            assertEquals(sale.shop,game.shop(buyer));
            assertEquals("paid",text(game.receipt(buyer,sale.receipt.toString()),"state"));
            assertEquals("paid",text(game.confirm(buyer,sale.receipt.toString()),"state"));
            var other=game.reconnect(witness,witnessHero);
            assertEquals(sale.shop,game.shop(other));
            assertNull(backOffer(game.menu(other),sale.blade.piece()));
            assertEquals("absent",text(game.receipt(other,sale.receipt.toString()),"state"));

            clock.advance(sale.soldAt+59*60_000-clock.millis());
            var menu=game.menu(buyer);
            assertEquals(60_000,index(menu,"validFor"));
            assertTrue(text(offer(menu,sale.stack.id()),"label").contains("3 Kupfer"),"The newer sale price must already be live");
            assertTrue(text(backOffer(menu,sale.split.piece()),"label").contains("2 Kupfer"));
            assertNotNull(backOffer(menu,sale.expiring.piece()));
            assertEquals(Set.of(sale.blade,sale.split,sale.expiring),Set.copyOf(game.escrow(buyer)));
            assertThrows(IllegalArgumentException.class,()->game.preview(buyer,back(sale.split.piece()),2));

            var approval=game.preview(buyer,List.of(data("id",back(sale.blade.piece()),"count",1),
                    data("id",back(sale.split.piece()),"count",1)));
            var key=text(approval,"key");
            long before=game.wallet(buyer);
            assertEquals("paid",text(game.confirm(buyer,key),"state"));
            assertEquals("paid",text(game.confirm(buyer,key),"state"));
            assertEquals("paid",text(game.receipt(buyer,key),"state"));
            assertEquals(before-sale.blade.copper()-sale.split.copper(),game.wallet(buyer));
            assertEquals(sale.blade.piece(),game.item(sale.blade.piece().id()));
            assertEquals(sale.split.piece(),game.item(sale.split.piece().id()));
            assertEquals(3,game.item(sale.stack.id()).units());
            var binding=game.database.transaction(c->CatalogStore.binding(c,UUID.fromString(sale.blade.piece().id())));
            assertEquals(sale.blade.binding().edition(),binding.edition());
            assertEquals(sale.blade.binding().patch(),binding.patch());
            assertThrows(IllegalArgumentException.class,()->game.preview(buyer,back(sale.split.piece()),1));

            clock.advance(59_999);
            var expires=game.preview(buyer,back(sale.expiring.piece()),1);
            assertEquals(1,index(expires,"validFor"));
            clock.advance(1);
            assertThrows(IllegalArgumentException.class,()->game.confirm(buyer,text(expires,"key")));
            assertNull(backOffer(game.menu(buyer),sale.expiring.piece()));
            assertNull(game.item(sale.expiring.piece().id()));
            assertEquals(2,game.item(sale.expiringStack.id()).units());
            assertTrue(game.escrow(buyer).isEmpty());
        }
    }

    /** @param game running isolated service @param buyer original seller @return exact sale evidence independent of the live session
     * @throws Exception on failed inventory or market operations */
    private static Sale sellFixtures(Game game,Buyer buyer) throws Exception {
        var original=game.seed(buyer);
        var warning=offer(game.menu(buyer),original.socketed.id());
        assertTrue(text(warning,"label").contains("Entnehmbaren Edelstein zuerst entfernen."));
        var refused=assertThrows(IllegalArgumentException.class,()->game.preview(buyer,original.socketed.id(),1));
        assertTrue(refused.getMessage().contains("Entnehmbaren Edelstein zuerst entfernen."));
        var approval=game.preview(buyer,List.of(data("id",original.blade.id(),"count",1),
                data("id",original.stack.id(),"count",2),data("id",original.expiringStack.id(),"count",1)));
        var key=UUID.fromString(text(approval,"key"));
        long accepted=game.clock.millis();
        assertEquals("paid",text(game.confirm(buyer,key.toString()),"state"));
        assertEquals(15,game.wallet(buyer));
        var entries=game.escrow(buyer);
        assertEquals(3,entries.size());
        assertTrue(entries.stream().allMatch(entry->key.equals(entry.saleReceipt()) && entry.until()==accepted+3_600_000));
        var blade=entries.stream().filter(entry->entry.piece().id().equals(original.blade.id())).findFirst().orElseThrow();
        var split=entries.stream().filter(entry->entry.piece().units()==2).findFirst().orElseThrow();
        var expiring=entries.stream().filter(entry->entry.piece().lot()!=null && entry.piece().units()==1).findFirst().orElseThrow();
        assertEquals(original.blade,blade.piece());
        assertEquals(2,blade.copper());
        assertNotEquals(original.stack.id(),split.piece().id());
        assertEquals(3,game.item(original.stack.id()).units());
        assertEquals(2,game.item(original.expiringStack.id()).units());
        assertNull(game.item(split.piece().id()));
        var oldRow=org.jadv.protocol.message.Game.JSON.readTree(CatalogStore.encode(blade));
        ((com.fasterxml.jackson.databind.node.ObjectNode)oldRow).remove("saleReceipt");
        assertNull(CatalogStore.decode(oldRow.toString(),Buyback.Entry.class).saleReceipt());
        return new Sale(buyer.hero,key,game.shop(buyer),accepted,original.stack,original.expiringStack,blade,split,expiring);
    }

    /** @param piece detached individual @return existing market selector for its exact escrow row */
    private static String back(ItemInstance piece) { return "back/"+piece.id(); }

    /** @param menu regular market reply @param piece escrow asset @return offered original or null */
    private static Struct backOffer(Struct menu,ItemInstance piece) { return offer(menu,back(piece)); }

    /** @param menu regular market reply @param id exact offer selector @return matching row or null */
    private static Struct offer(Struct menu,String id) {
        return rows(menu,"offers").stream().filter(row->text(row,"id").equals(id)).findFirst().orElse(null);
    }

    private static List<Struct> offers(Struct menu,String label,int level) {
        return rows(menu,"offers").stream().filter(row->row.containsFields("itemLevel")
                && index(row,"itemLevel")==level && text(row,"label").contains(label)).toList();
    }

    /** Comparison uses the affected equipment slots without applying a second slot multiplier. */
    @Test @Tag("JADV-196") void comparesOneHandTwoHandsAndAlternativeRingSlots() {
        var wearer=new Gear.Wearer(Gear.Profession.WARRIOR,220);
        var right=gear("sword",210,null);
        var left=gear("dagger",170,"off");
        var candidate=gear("greatsword",200,null);
        assertEquals(1,Gear.assess(wearer,candidate,List.of(right,left)).improvement());
        assertEquals(-1,Gear.assess(wearer,candidate,List.of(right)).improvement());
        assertEquals(1,Gear.assess(wearer,gear("sword",201,null),List.of(candidate)).improvement());
        assertEquals(1,Gear.assess(wearer,gear("ring",3,"left"),List.of(gear("ring",2,"left"),gear("ring",5,"right"))).improvement());
        assertEquals(0,Gear.assess(wearer,gear("shield",170,null),List.of(right,left)).improvement());
    }

    private static ItemInstance gear(String type,int level,String place) {
        var craft=new Craft.State(type,Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,level);
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,UUID.randomUUID().toString(),false)
                .crafted(craft).placed(true,place);
    }

    private record Buyer(UUID hero,String token,long reference) {}

    /** @param login test account name @param password disposable credentials */
    private record Account(String login,String password) {
        /** @param login generated fixture name */
        Account(String login) { this(login,Passwords.token()); }
    }

    /** @param stack original stack sold in part @param expiringStack original stack backing the expiry check
     * @param blade improved sword eligible for sale @param socketed sword with a removable gem */
    private record Fixtures(ItemInstance stack,ItemInstance expiringStack,ItemInstance blade,ItemInstance socketed) {}

    /** @param hero original seller @param receipt original committed cart @param shop original stable counter
     * @param soldAt accepted real clock time @param stack original divisible stack @param expiringStack other original stack
     * @param blade exact escrowed equipment @param split exact detached quantity to restore @param expiring claim to let expire */
    private record Sale(UUID hero,UUID receipt,String shop,long soldAt,ItemInstance stack,ItemInstance expiringStack,
                        Buyback.Entry blade,Buyback.Entry split,Buyback.Entry expiring) {}

    /** Actual bundled edition in the same H2/session paths used by a running settlement. */
    private static final class Game implements AutoCloseable {
        private final Database database;
        private final Accounts accounts;
        private final Sessions sessions;
        /** Controlled wall clock shared with the real account service. */
        private final VisitClock clock;

        /** @param root isolated test directory @return the checked bundled edition @throws Exception on failed authoring validation */
        private static ContentPackage.Snapshot snapshot(Path root) throws Exception {
            var output=root.resolve("bundle");
            ContentPackage.export(Path.of("..","content","JAdventure"),output,null,Set.of(),Map.of());
            var snapshot=ContentPackage.snapshot(output,Map.of());
            WorldContentImport.checkPlayable(WorldProject.fromDefinitions(snapshot.edition().definitions()));
            return snapshot;
        }

        Game(Path root) throws Exception { this(root,new VisitClock(500_000),snapshot(root)); }

        /** @param root isolated test directory @param clock controlled wall time
         * @param initial initial edition or null to reopen the same database @throws Exception on unavailable durable state */
        Game(Path root,VisitClock clock,ContentPackage.Snapshot initial) throws Exception {
            this.clock=clock;
            database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_ACCOUNT_LEVEL","jadventure",
                    "JADV_DB_PATH",root.resolve("world").toString()));
            database.migrate();
            if (initial!=null) assertTrue((boolean)database.transaction(c->WorldContentStore.initialize(c,initial)));
            database.retain();
            try {
                accounts=new Accounts(database);
                sessions=new Sessions(accounts,clock);
                sessions.getWorlds().restartAuthored();
                sessions.getWorlds().start(null);
            } catch (RuntimeException | Error failure) {
                database.release();
                throw failure;
            }
        }

        Buyer player(String login,String race,String job,int level) throws Exception {
            return player(new Account(login),race,job,level);
        }

        /** @param account disposable ordinary player @param race playable race @param job class @param level entry level
         * @return ordinary visitor at a live counter @throws Exception on failed enrollment */
        Buyer player(Account account,String race,String job,int level) throws Exception {
            accounts.create(account.login,account.password,false,false,false);
            String token=sessions.login(account.login,account.password,false).token();
            UUID hero=sessions.roster(token,"create",Roster.command("Mira-"+account.login,race,null).choose(job)).heroes().getFirst().id();
            database.transaction(c->{
                Rewards.money(c,hero,10);
                if (level>1) Progress.award(c,hero,UUID.randomUUID(),new Progress.Grant(100,Progress.DEFAULT,"",0));
                return null;
            });
            return enter(hero,token);
        }

        /** @param account original credentials @param hero existing character @return visitor after a fresh login */
        Buyer reconnect(Account account,UUID hero) {
            return enter(hero,sessions.login(account.login,account.password,false).token());
        }

        /** @param hero existing character @param token authenticated session @return current local merchant contact */
        private Buyer enter(UUID hero,String token) {
            assertEquals(hero,sessions.roster(token,"enter",Roster.command("","",hero)).selected());
            return atMerchant(new Buyer(hero,token,0));
        }

        /** @param visitor active ordinary account @return personally observed and reachable local merchant */
        private Buyer atMerchant(Buyer visitor) {
            var party=sessions.getWorlds().party(visitor.hero);
            var merchant=party.inhabitants().stream().filter(actor->"MERCHANT".equals(actor.role())).findFirst().orElseThrow();
            var centre=merchant.position();
            party.land(visitor.hero,new Point(centre.x()-1.6,centre.y()));
            sessions.tick();
            var observer=party.view(visitor.hero).actors().stream().filter(actor->actor.name().equals(merchant.name()) && actor.reference()>0)
                    .findFirst().orElseThrow();
            assertNotNull(party.serviceContact(visitor.hero,observer.reference(),"MERCHANT"));
            return new Buyer(visitor.hero,visitor.token,observer.reference());
        }

        /** @param visitor ordinary traveller @param toHuman travel west if true, east otherwise
         * @return personally observed merchant after the actual zero-fare road crossing @throws Exception on failed movement */
        Buyer cross(Buyer visitor,boolean toHuman) throws Exception {
            var before=sessions.getWorlds().party(visitor.hero);
            var approach=toHuman?new Point(2.6,63.5):new Point(125.0,63.5);
            var gate=toHuman?new Point(.8,63.5):new Point(126.9,63.5);
            before.intervene("teleport",visitor.hero.toString(),approach,"",change->{});
            var command=new Command("move",UUID.randomUUID().toString(),"",gate.x(),gate.y());
            var packet=AccountPacket.command(1,"play","","","","").withPlay(Play.request(command,0));
            sessions.play(visitor.token,packet,new Updates());
            for (int step=0;step<30 && before==sessions.getWorlds().party(visitor.hero);step++) {
                clock.advance(Party.STEP_MILLIS);
                sessions.tick();
            }
            assertNotSame(before,sessions.getWorlds().party(visitor.hero));
            assertNotNull(sessions.relocationDetail(visitor.token));
            var frame=AccountPacket.command(2,"frame","","","","").withPlay(Play.request(null,0));
            sessions.play(visitor.token,frame,new Updates());
            sessions.arrivalReady(visitor.token);
            return atMerchant(visitor);
        }

        /** @param buyer current visitor @return stable identity of the actual authored counter */
        String shop(Buyer buyer) {
            return sessions.getWorlds().merchant(buyer.hero,sessions.getWorlds().stay(buyer.hero),buyer.reference).authored().merchant().key();
        }

        /** @param buyer current seller @return personal rows for this exact merchant in H2
         * @throws Exception on failed durable lookup */
        List<Buyback.Entry> escrow(Buyer buyer) throws Exception {
            var shop=shop(buyer);
            return database.transaction(c->List.copyOf(new Buyback(c,buyer.hero,shop,clock.millis()).getActive()));
        }

        /** @param id original or detached piece identity @return its confirmed owned instance or null */
        ItemInstance item(String id) { return accounts.getPossessions().load().pieces().get(id); }

        /** @param buyer verified fixture owner @return original stock, including an independently socketed sword
         * @throws Exception on failed fixture provisioning */
        Fixtures seed(Buyer buyer) throws Exception {
            var result=database.transaction(c->{
                var previous=ItemLedger.load(c);
                var goods=new Merchandise(previous.stock(),buyer.hero,CatalogStore.current(c));
                var owner=buyer.hero.toString();
                var first=new ItemInstance(UUID.randomUUID().toString(),"hare-fur",null,null,owner,false,
                        new Packing.Lot(goods.getEdition(),5,"standard"));
                var second=new ItemInstance(UUID.randomUUID().toString(),"hare-fur",null,null,owner,false,
                        new Packing.Lot(goods.getEdition(),3,"standard"));
                var smith=new Craft.State("Kurzschwert",Craft.Quality.POOR,2,0,100,83,-1,Craft.Clock.REAL,0,
                        new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),Craft.Extraction.FREE,Map.of(),null,2);
                var sword=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,owner,false)
                        .crafted(smith.enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0)));
                var socketed=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,owner,false).crafted(smith);
                var stone=new ItemInstance(UUID.randomUUID().toString(),"ring",null,null,owner,false);
                for (var item:List.of(first,second,sword,socketed,stone)) goods.add(item);
                var next=Craft.socket(goods.result(),owner,socketed.id(),stone.id(),false,false,Packing.DEFAULT);
                ItemLedger.update(c,previous,next);
                return new Fixtures(first,second,sword,socketed);
            });
            accounts.getPossessions().load();
            return result;
        }

        /** @param base current approved edition @param price new bid for subsequent pelt sales
         * @throws Exception on failed validation or release */
        void publishFurPrice(ContentPackage.Snapshot base,int price) throws Exception {
            var source=WorldProject.fromDefinitions(base.edition().definitions());
            var fur=source.resolve(WorldProject.Kind.ITEMS,"item:Loot/HareFur").definition();
            var update=fur.data().put("revision",fur.revision()+1).put("sellCopper",price);
            var definitions=new ArrayList<>(source.definitions());
            definitions.removeIf(definition->definition.id().equals(fur.id()));
            definitions.add(new WorldProject.Definition(fur.kind(),fur.id(),fur.revision()+1,fur.path(),update));
            var candidate=ContentPackage.compose(WorldProject.fromDefinitions(definitions),base.edition().fingerprint(),base);
            var author=accounts.create("market-author",Passwords.token(),false,false,true);
            long release=database.transaction(c->WorldReleases.confirm(c,author.id(),WorldReleases.preview(c,candidate)));
            sessions.getWorlds().releasesConfirmed();
            sessions.tick();
            assertEquals("ACTIVE",database.transaction(WorldReleases::status).stream().filter(row->row.release()==release)
                    .findFirst().orElseThrow().status());
        }

        Struct menu(Buyer buyer) {
            return sessions.belongings(buyer.token(),data("action","market","mode","menu","reference",Long.toString(buyer.reference())));
        }

        Struct preview(Buyer buyer,String item,int count) {
            return preview(buyer,List.of(data("id",item,"count",count)));
        }

        /** @param buyer current authorized visitor @param cart exact lines @return executable quote */
        Struct preview(Buyer buyer,List<Struct> cart) {
            return sessions.belongings(buyer.token(),data("action","market","mode","preview","reference",Long.toString(buyer.reference()),
                    "cart",cart));
        }

        Struct confirm(Buyer buyer,String key) {
            return sessions.belongings(buyer.token(),data("action","market","mode","confirm","key",key));
        }

        Struct receipt(Buyer buyer,String key) {
            return sessions.belongings(buyer.token(),data("action","market","mode","receipt","key",key));
        }

        java.util.Collection<String> equip(Buyer buyer,ItemInstance item) throws Exception {
            var bag=sessions.belongings(buyer.token(),data("action","read"));
            var command=new Command("equip",UUID.randomUUID().toString(),item.id(),0,0);
            var play=Play.request(command,0).inventory(Long.parseLong(text(bag,"version")),null,null);
            var packet=AccountPacket.command(1,"play","","","","").withPlay(play);
            var response=sessions.play(buyer.token(),packet,new Updates());
            var frame=new Updates().apply(AccountPacket.decode(packet.withPlay(response).encode(),true).play());
            return frame.actors().stream().filter(actor->actor.observation()==0).findFirst().orElseThrow().slots().values();
        }

        String claim(Buyer buyer,boolean quest) throws Exception {
            var id=UUID.randomUUID().toString();
            database.transaction(c->{
                var item=new ItemInstance(id,"hare-fur",null,null,buyer.hero().toString(),false,
                        new Packing.Lot(CatalogStore.current(c),1,"standard"));
                if (quest) item=item.guarded(new Custody.Guard(false,true,false,null));
                Rewards.reserve(c,buyer.hero(),new Rewards.Claim(item,0));
                return null;
            });
            assertTrue(sessions.belongings(buyer.token(),data("action","collect","item",id,"request",UUID.randomUUID().toString()))
                    .getFieldsOrThrow("confirmed").getBoolValue());
            return id;
        }

        long wallet(Buyer buyer) throws Exception { return database.transaction(c->Rewards.money(c,buyer.hero(),0)); }

        List<ItemInstance> items(Buyer buyer,String type) {
            return accounts.getPossessions().load().pieces().values().stream().filter(item->
                    buyer.hero().toString().equals(item.owner()) && item.typeId().equals(type)).toList();
        }

        @Override public void close() {
            try { sessions.stop(); }
            finally { database.release(); }
        }
    }
}
