package org.jadv.server.session.facade;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.M2DatabaseFixtures;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.jadv.server.reward.Rewards;
import org.jadv.server.trade.Buyback;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.Merchandise;
import org.jadv.server.wizard.WorldReleaseChannelTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies durable equipment allocation across the shared authored restart boundary. */
final class AuthoredItemRevaluationTest {
    /** Approved profile selection in the bundled world. */
    private static final String BALANCE="balancing:Start";
    /** Existing item path chosen for a checked socketed test blueprint. */
    private static final String SHIELD="item:Market/Shield3";
    /** Published socket component adjusted to add armour so its impact remains independent of the block example. */
    private static final String GEM="item:Market/GuardGem";
    /** Replaces this checked counter's fixed offer only in the test world. */
    private static final String VENDOR="vendor:Settlements/Village";
    /** Disposable owner and wizard login. */
    private static final String LOGIN="valuation-owner";
    /** Independent wizard unable to retrieve another visit's aggregate. */
    private static final String PEER="valuation-peer";
    /** Uses one deterministic login secret only in the isolated database. */
    private static final String PASSWORD=Passwords.token();

    /** @param hero existing account-world character @param token current visit @param merchant personally observed counter */
    private record Viewer(UUID hero,String token,long merchant) {}

    /** @param worn original worn ID @param bank original warehouse ID @param claim opened claim ID
     * @param buyback exact original escrow ID @param craft common original allocation and structure
     * @param expiry original open-claim deadline @param sale original confirmed sale key
     * @param gem original occupied socket association and individually booked stone
     * @param purchase originally confirmed budget-price purchase receipt */
    private record Stock(String worn,String bank,String claim,String buyback,Craft.State craft,long expiry,String sale,
                         ItemInstance gem,Struct purchase) {}

    /**
     * @param blocks actual block values for the equipped and four stored routes
     * @param nextOffer label showing the then-current ordinary price
     * @param originalBuyback original paid-offer price kept across new valuations
     * @param wallet actual balance preserved across the checkpoint
     * @param level persisted character level @param experience persisted remaining experience
     */
    private record StockValues(List<BigDecimal> blocks,String nextOffer,long originalBuyback,long wallet,int level,long experience) {}

    /** Opens the same durable store at each cold service boundary in a given scenario. */
    @FunctionalInterface
    private interface TrialStore {
        /** @param initial supplied only before the first lifecycle @return verified runtime
         * @throws Exception on failed storage preparation or runtime startup */
        Game open(ContentPackage.Snapshot initial) throws Exception;
    }

    /** @param directory disposable database and checked world staging area
     * @throws Exception on malformed content, failed confirmation or unavailable durable data */
    @Test @Tag("JADV-181") @Tag("JADV-194") @Tag("JADV-199")
    void evaluatesSameDurableStockAtRestartAndReissuedRollback(@TempDir Path directory) throws Exception {
        var bundled=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var initial=initialShield(bundled);
        var embedded=evaluate(initial,edition->new Game(directory,edition));
        if (M2DatabaseFixtures.enabled()) {
            M2DatabaseFixtures.initialize("valuation",initial,Files.createDirectory(directory.resolve("valuation-pg")));
            var postgres=evaluate(initial,edition->new Game(M2DatabaseFixtures.catalog("valuation"),true));
            assertEquals(embedded,postgres);
            System.out.printf("M2_REVALUATION_PARITY edition=%s checkpoints=%s sources=worn,warehouse,claim,buyback%n",
                    initial.edition().fingerprint(),postgres.stream().map(row->row.blocks().getFirst()).toList());
        }
    }

    /**
     * @param initial exact first edition shared by both stores @param store same database across cold starts
     * @return comparable actual values after checking original item, custody, receipts and release relationships
     * @throws Exception on failed settlement or release confirmation
     */
    private static List<StockValues> evaluate(ContentPackage.Snapshot initial,TrialStore store) throws Exception {
        long original=initial.edition().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD)
                .findFirst().orElseThrow().revision();
        var values=new ArrayList<StockValues>();
        UUID hero;
        long release;
        long rollback;
        Stock stock;
        Buyback.Entry originalEscrow;
        Progress.State originalProgress;
        long originalWallet;

        try (var game=store.open(initial)) {
            var owner=game.create(LOGIN,"Mira",true);
            var peer=game.create(PEER,"Runa",true);
            hero=owner.hero();
            stock=game.provision(owner,initial);
            originalEscrow=game.escrow(owner,stock.buyback());
            assertTrue(originalEscrow.copper()>0);
            originalProgress=game.progress(hero);
            originalWallet=game.wallet(hero);
            values.add(game.assertStock(owner,stock,originalEscrow,originalProgress,originalWallet,5));

            var candidate=changedFactorsAndTemplate(initial);
            var preview=game.upload(owner,candidate);
            assertEquals("preview",text(preview,"mode"),preview::toString);
            game.assertPreview(owner,preview,5,6,stock);
            assertEquals("error",text(WorldReleaseChannelTest.action(game.sessions,peer.token(),"preview-items",
                    "preview",text(preview,"preview"),"offset",0),"mode"));
            release=game.confirm(owner,preview);
            game.sessions.tick();
            game.assertBoundary(owner,release,"WAITING");
            values.add(game.assertStock(owner,stock,originalEscrow,originalProgress,originalWallet,5));
        }

        try (var game=store.open(null)) {
            var owner=game.enter(LOGIN,hero,true);
            long effective=game.assertBoundary(owner,release,"ACTIVE");
            assertTrue(effective>release);
            values.add(game.assertStock(owner,stock,originalEscrow,originalProgress,originalWallet,6));
            var current=game.active();
            var template=WorldProject.fromDefinitions(current.edition().definitions())
                    .resolve(WorldProject.Kind.ITEMS,SHIELD).definition();
            assertEquals(0,template.data().path("sockets").intValue());
            assertTrue(template.revision()>stock.craft().origin().revision());
            assertEquals(1,stock.craft().upgradeBase().sockets());
            var preview=WorldReleaseChannelTest.action(game.sessions,owner.token(),"rollback",
                    "revision",Long.toString(original),"base",current.edition().fingerprint());
            assertEquals("preview",text(preview,"mode"),preview::toString);
            game.assertPreview(owner,preview,6,5,stock);
            rollback=game.confirm(owner,preview);
            assertTrue(rollback>effective);
            game.sessions.tick();
            game.assertBoundary(owner,rollback,"WAITING");
            values.add(game.assertStock(owner,stock,originalEscrow,originalProgress,originalWallet,6));
        }

        try (var game=store.open(null)) {
            var owner=game.enter(LOGIN,hero,true);
            assertTrue(game.assertBoundary(owner,rollback,"ACTIVE")>rollback);
            values.add(game.assertStock(owner,stock,originalEscrow,originalProgress,originalWallet,5));
            var returned=game.cart(owner,"back/"+stock.buyback());
            assertEquals("paid",text(returned,"state"),returned::toString);
            assertEquals(originalWallet-originalEscrow.copper(),game.wallet(hero));
            assertEquals(stock.craft(),game.inventory(owner).get(stock.buyback()).craft());
            var collected=game.sessions.belongings(owner.token(),data("action","collect","item",stock.claim(),
                    "request",UUID.randomUUID().toString()));
            assertTrue(collected.getFieldsOrThrow("confirmed").getBoolValue());
            assertEquals(stock.craft(),game.inventory(owner).get(stock.claim()).craft());
        }
        return List.copyOf(values);
    }

    /** @param directory isolated H2 world with a late-arriving incompatible allocation
     * @throws Exception on failed storage or release confirmation */
    @Test @Tag("JADV-181") @Tag("JADV-199")
    void keepsPreviousProfileWhenNewStockCannotBeValued(@TempDir Path directory) throws Exception {
        var initial=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        UUID hero;
        long release;
        try (var game=new Game(directory,initial)) {
            var owner=game.create(LOGIN,"Mira",true);
            hero=owner.hero();
            var candidate=AuthoredCookH2Test.changed(initial,WorldProject.Kind.BALANCING,BALANCE,balance->{
                var items=(ObjectNode)balance.path("items");
                ((ObjectNode)items.path("effects")).remove("regeneration");
                return balance;
            });
            var preview=game.upload(owner,candidate);
            assertEquals("preview",text(preview,"mode"),preview::toString);
            release=game.confirm(owner,preview);
            var point=BigDecimal.TEN;
            var origin=new ItemBudget.Origin(UUID.randomUUID(),1,ItemBudget.Slot.SHIELD,point,Map.of("regeneration",point));
            var late=Game.piece(hero,origin,new ItemUpgrades.Base(1,0,0,List.of("regeneration")));
            game.db.transaction(c->{
                Rewards.reserve(c,hero,new Rewards.Claim(late,System.currentTimeMillis()+Rewards.WEEK));
                return null;
            });
            var blocked=game.upload(owner,candidate);
            assertEquals("error",text(blocked,"mode"));
            assertTrue(text(blocked,"message").contains("CLAIM"),blocked::toString);
        }
        try (var game=new Game(directory,null)) {
            var owner=game.enter(LOGIN,hero,true);
            game.assertBoundary(owner,release,"FAILED");
            assertEquals(initial.edition().fingerprint(),game.active().edition().fingerprint());
        }
    }

    /** @param bundled real base with a fixed stock shield
     * @return checked test variant with one budgeted, socketed shield and an ordinary budgeted vendor draft
     * @throws Exception on unrecognized content */
    private static ContentPackage.Snapshot initialShield(ContentPackage.Snapshot bundled) throws Exception {
        var project=WorldProject.fromDefinitions(bundled.edition().definitions());
        var shield=project.resolve(WorldProject.Kind.ITEMS,SHIELD).definition();
        var vendor=project.resolve(WorldProject.Kind.VENDORS,VENDOR).definition();
        var gem=project.resolve(WorldProject.Kind.ITEMS,GEM).definition();
        var stone=gem.data().put("quality","WHITE");
        stone.putObject("allocationPercent").put("armor",100);
        var item=shield.data().put("quality","GREEN").put("sockets",1);
        item.putObject("directValues").put("blockChance",5).put("socket",1);
        var shop=vendor.data();
        var offer=(ObjectNode)shop.path("orders").valueStream().filter(row->row.path("item").asText().equals(SHIELD))
                .findFirst().orElseThrow();
        offer.put("pricing","BUDGET").remove("copper");
        var definitions=new ArrayList<>(project.definitions());
        definitions.removeIf(definition->definition.id().equals(shield.id()) || definition.id().equals(vendor.id())
                || definition.id().equals(gem.id()));
        definitions.add(version(shield,item));
        definitions.add(version(vendor,shop));
        definitions.add(version(gem,stone));
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),bundled.edition().fingerprint(),bundled);
    }

    /** @param initial exact currently effective fixture release
     * @return checked proposal changing a factor and the next blueprint without regenerating existing pieces
     * @throws Exception if a definition or its references are invalid */
    private static ContentPackage.Snapshot changedFactorsAndTemplate(ContentPackage.Snapshot initial) throws Exception {
        var project=WorldProject.fromDefinitions(initial.edition().definitions());
        var balance=project.resolve(WorldProject.Kind.BALANCING,BALANCE).definition();
        var shield=project.resolve(WorldProject.Kind.ITEMS,SHIELD).definition();
        var changedBalance=balance.data();
        var items=(ObjectNode)changedBalance.path("items");
        items.put("blockPointsPerBudgetUnit",new BigDecimal("0.30"));
        ((ObjectNode)items.path("pricePerPoint")).put("shield",new BigDecimal("0.75"));
        var changedShield=shield.data().put("sockets",0);
        ((ObjectNode)changedShield.path("directValues")).remove("socket");
        var definitions=new ArrayList<>(project.definitions());
        definitions.removeIf(definition->definition.id().equals(balance.id()) || definition.id().equals(shield.id()));
        definitions.add(version(balance,changedBalance));
        definitions.add(version(shield,changedShield));
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),initial.edition().fingerprint(),initial);
    }

    /** @param previous prior immutable definition @param body reviewed changed body
     * @return its next revision */
    private static WorldProject.Definition version(WorldProject.Definition previous,ObjectNode body) {
        long revision=previous.revision()+1;
        return new WorldProject.Definition(previous.kind(),previous.id(),revision,previous.path(),body.put("revision",revision));
    }

    /** One fresh service lifecycle over the same files, with no background timing in the fixture. */
    private static final class Game implements AutoCloseable {
        /** Real account database with the selected production schema. */
        final Database db;
        /** Authoritative authenticated endpoint used for all commands. */
        final Sessions sessions;
        /** Account enrollment and ordinary storage. */
        private final Accounts accounts;
        /** Same real-time epoch as the durable claim checks, advanced only explicitly in this fixture. */
        private final VisitClock clock=new VisitClock(System.currentTimeMillis());

        /** @param directory durable H2 directory @param initial official base only on first initialization
         * @throws Exception on database or runtime start failure */
        Game(Path directory,ContentPackage.Snapshot initial) throws Exception {
            this(embedded(directory,initial),false);
        }

        /** @param database deployed world @param postgres claim the PostgreSQL standalone fence
         * @throws IllegalStateException on inconsistent readiness or failed runtime startup */
        Game(Database database,boolean postgres) {
            db=database;
            try {
                if (postgres) {
                    db.verify(true,true);
                    TestStore.verifyMode(db);
                }
                db.retain();
                if (postgres) db.allowStart();
                accounts=new Accounts(db);
                sessions=new Sessions(accounts,clock);
                sessions.getWorlds().restartAuthored();
                sessions.getWorlds().start(null);
            } catch (RuntimeException | Error failure) {
                db.release();
                throw failure;
            }
        }

        /**
         * @param directory isolated H2 directory @param initial optional approved first edition
         * @return existing or freshly installed embedded fixture
         * @throws Exception if the inspected world cannot be opened
         */
        private static Database embedded(Path directory,ContentPackage.Snapshot initial) throws Exception {
            var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_ACCOUNT_LEVEL","jadventure",
                    "JADV_DB_PATH",directory.resolve("world").toString()));
            database.migrate();
            if (initial!=null) assertTrue((boolean)database.transaction(c->WorldContentStore.initialize(c,initial)));
            return database;
        }

        /** @param login new private user @param name displayed name @param wizard whether the user may publish
         * @return authenticated visitor at an authored merchant @throws Exception on failed enrollment */
        Viewer create(String login,String name,boolean wizard) throws Exception {
            accounts.create(login,PASSWORD,false,false,wizard);
            String token=sessions.login(login,PASSWORD,false).token();
            UUID hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("warrior")).heroes().getFirst().id();
            db.transaction(c->{
                Rewards.money(c,hero,25);
                Progress.award(c,hero,UUID.randomUUID(),new Progress.Grant(400,Progress.DEFAULT,"",0));
                return null;
            });
            sessions.logout(token);
            return enter(login,hero,wizard);
        }

        /** @param login private account @param hero existing character @param wizard enable authoring authority
         * @return registered visit with a fresh visible merchant reference */
        Viewer enter(String login,UUID hero,boolean wizard) {
            String token=sessions.login(login,PASSWORD,false).token();
            assertEquals(hero,sessions.roster(token,"enter",Roster.command("","",hero)).selected());
            sessions.arrivalReady(token);
            if (wizard) sessions.wizard(token,data("action","enable"));
            var party=sessions.getWorlds().party(hero);
            var merchant=party.inhabitants().stream().filter(npc->"MERCHANT".equals(npc.role())).findFirst().orElseThrow();
            party.land(hero,new Point(merchant.position().x()-1.6,merchant.position().y()));
            sessions.tick();
            long reference=party.view(hero).actors().stream().filter(actor->actor.reference()>0 && merchant.name().equals(actor.name()))
                    .findFirst().orElseThrow().reference();
            assertNotNull(party.serviceContact(hero,reference,"MERCHANT"));
            return new Viewer(hero,token,reference);
        }

        /** @param owner authorized visitor @param initial checked source of the test blueprint
         * @return four individual specimens stored by the relevant producer contracts @throws Exception on failed provisioning */
        Stock provision(Viewer owner,ContentPackage.Snapshot initial) throws Exception {
            var project=WorldProject.fromDefinitions(initial.edition().definitions());
            var id=project.resolve(WorldProject.Kind.ITEMS,SHIELD).definition().id();
            var graph=ContentGraph.check(project);
            var origin=graph.itemAppraisal(id).origin();
            assertEquals(0,origin.points().get("blockChance").compareTo(BigDecimal.valueOf(20)));
            assertEquals(3,graph.itemAppraisal(id).level());
            var base=graph.itemUpgradeBase(id);
            var worn=piece(owner.hero(),origin,base);
            var bank=piece(owner.hero(),origin,base);
            var claim=piece(owner.hero(),origin,base);
            var sold=piece(owner.hero(),origin,base);
            var gemId=project.resolve(WorldProject.Kind.ITEMS,GEM).definition().id();
            var gem=new ItemInstance(UUID.randomUUID().toString(),"ring",null,null,owner.hero().toString(),false)
                    .crafted(new Craft.State("Schildstein",Craft.Quality.COMMON,3,0,100,100,-1,Craft.Clock.REAL,0,
                            new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,3,
                            graph.itemAppraisal(gemId).origin()).withUpgradeBase(graph.itemUpgradeBase(gemId)));
            var legacy=new ItemInstance(UUID.randomUUID().toString(),"shield",null,null,owner.hero().toString(),false)
                    .crafted(new Craft.State("Altbestand",Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                            new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of()));
            long deadline=clock.millis()+Rewards.WEEK;
            db.transaction(c->{
                var previous=ItemLedger.load(c);
                var additions=new Merchandise(previous.stock(),owner.hero(),CatalogStore.current(c));
                for (var item:List.of(worn,bank,sold,legacy,gem)) additions.add(item);
                var next=Custody.bank(additions.result(),owner.hero(),bank.id(),true,true,false,Custody.PLACES,Packing.DEFAULT);
                next=Craft.socket(next,owner.hero().toString(),worn.id(),gem.id(),false,false,Packing.DEFAULT);
                ItemLedger.update(c,previous,next);
                Rewards.reserve(c,owner.hero(),new Rewards.Claim(claim,deadline));
                return null;
            });
            accounts.getPossessions().load();
            sessions.tick();
            equip(owner,worn.id());
            var sale=cart(owner,sold.id());
            assertEquals("paid",text(sale,"state"),sale::toString);
            long beforePurchase=wallet(owner.hero());
            var purchase=cart(owner,"offer/"+id);
            assertEquals("paid",text(purchase,"state"),purchase::toString);
            assertEquals(beforePurchase-15,wallet(owner.hero()));
            return new Stock(worn.id(),bank.id(),claim.id(),sold.id(),worn.craft(),deadline,text(sale,"key"),
                    inventory(owner).get(gem.id()),purchase);
        }

        /** @param owner verified owner @param origin exact authored points @param structure original slots and requirements
         * @return one privately owned item with a fresh identity */
        static ItemInstance piece(UUID owner,ItemBudget.Origin origin,ItemUpgrades.Base structure) {
            return new ItemInstance(UUID.randomUUID().toString(),"shield",null,null,owner.toString(),false)
                    .crafted(new Craft.State("Schild",Craft.Quality.UNCOMMON,3,0,100,83,-1,Craft.Clock.REAL,0,
                            new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),Craft.Extraction.FREE,
                            Map.of(),null,3,origin).withUpgradeBase(structure));
        }

        /** @param owner authorized visit @param item exact individual
         * @throws Exception if the ordinary command is rejected or cannot be read */
        private void equip(Viewer owner,String item) throws Exception {
            var bag=sessions.belongings(owner.token(),data("action","read"));
            var play=Play.request(new Command("equip",UUID.randomUUID().toString(),item,0,0),0)
                    .inventory(Long.parseLong(text(bag,"version")),null,null);
            var packet=AccountPacket.command(1,"play","","","","").withPlay(play);
            sessions.play(owner.token(),packet,new Updates());
            assertTrue(inventory(owner).get(item).equipped());
        }

        /** @param visitor authenticated customer @param item exact offer or original sold piece
         * @return ordinary durable receipt after market confirmation */
        Struct cart(Viewer visitor,String item) {
            var quote=sessions.belongings(visitor.token(),data("action","market","mode","preview","reference",
                    Long.toString(visitor.merchant()),"cart",List.of(data("id",item,"count",1))));
            assertEquals("preview",text(quote,"state"),quote::toString);
            return sessions.belongings(visitor.token(),data("action","market","mode","confirm","key",text(quote,"key")));
        }

        /** @param owner authenticated owner @return exact loaded active inventory */
        Map<String,ItemInstance> inventory(Viewer owner) {
            return sessions.getWorlds().party(owner.hero()).inventoryState(owner.hero()).pieces();
        }

        /** @param owner authenticated merchant contact @param piece expected escrow ID
         * @return original booked price, time and content @throws Exception if escrow is absent */
        Buyback.Entry escrow(Viewer owner,String piece) throws Exception {
            var visit=sessions.getWorlds().merchant(owner.hero(),sessions.getWorlds().stay(owner.hero()),owner.merchant());
            var key=visit.authored().merchant().key();
            return db.transaction(c->new Buyback(c,owner.hero(),key,clock.millis()).getActive().stream()
                    .filter(entry->entry.piece().id().equals(piece)).findFirst().orElseThrow());
        }

        /** @param hero exact account figure @return booked balance @throws Exception on unavailable wallet */
        long wallet(UUID hero) throws Exception { return db.transaction(c->Rewards.money(c,hero,0)); }

        /** @param hero exact account figure @return booked advancement @throws Exception on unavailable experience */
        Progress.State progress(UUID hero) throws Exception { return db.transaction(c->Progress.read(c,hero)); }

        /** @return exact currently selected package @throws Exception on unavailable authoring database */
        ContentPackage.Snapshot active() throws Exception { return db.transaction(WorldContentStore::load); }

        /** @param owner currently authorized wizard @param candidate checked proposed package
         * @return ordinary private release preview @throws Exception on encoding or transfer failure */
        Struct upload(Viewer owner,ContentPackage.Snapshot candidate) throws Exception {
            return WorldReleaseChannelTest.upload(sessions,owner.token(),candidate,active().edition().fingerprint());
        }

        /** @param owner currently authorized wizard @param preview exact prior reply @return newly confirmed revision */
        long confirm(Viewer owner,Struct preview) throws InterruptedException {
            String key=text(preview,"preview");
            if ("PENDING".equals(text(preview,"fightState"))) {
                long until=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(2);
                Struct fights;
                do {
                    Thread.sleep(100);
                    fights=WorldReleaseChannelTest.action(sessions,owner.token(),"preview-fights","preview",key,"offset",0);
                } while ("PENDING".equals(text(fights,"fightState")) && System.nanoTime()<until);
                assertEquals("READY",text(fights,"fightState"),fights::toString);
            }
            var result=WorldReleaseChannelTest.action(sessions,owner.token(),"confirm","preview",key,"base",text(preview,"base"));
            assertEquals("confirmed",text(result,"mode"),result::toString);
            return Long.parseLong(text(result,"release"));
        }

        /** @param owner wizard @param release confirmed candidate @param expected current group state
         * @return effective world revision or zero for an awaiting or failed group */
        long assertBoundary(Viewer owner,long release,String expected) {
            var status=WorldReleaseChannelTest.action(sessions,owner.token(),"status","offset",0);
            var group=rows(status,"rows").stream().filter(row->text(row,"release").equals(Long.toString(release))
                    && text(row,"point").equals("RESTART")).findFirst().orElseThrow();
            assertEquals(expected,text(group,"status"),group::toString);
            var effective=text(group,"effectiveRevision");
            return effective.isEmpty()?0L:Long.parseLong(effective);
        }

        /** @param owner wizard @param preview checked reply @param old prior percentage points @param next future percentage points
         * @param stock private data that the aggregate must not transmit */
        void assertPreview(Viewer owner,Struct preview,int old,int next,Stock stock) {
            assertTrue(index(preview,"itemTotal")>0);
            var impacts=WorldReleaseChannelTest.action(sessions,owner.token(),"preview-items","preview",text(preview,"preview"),"offset",0);
            var observations=rows(impacts,"rows");
            for (var place:List.of("WORN","STORAGE","CLAIM","BUYBACK")) {
                var counts=observations.stream().filter(row->row.containsFields("place") && text(row,"place").equals(place)).findFirst().orElseThrow();
                assertEquals("1",text(counts,"changed"),counts::toString);
            }
            var retained=observations.stream().filter(row->row.containsFields("place") && text(row,"place").equals("CARRIED")).findFirst().orElseThrow();
            assertTrue(Long.parseLong(text(retained,"missing"))>=1,retained::toString);
            assertEquals(5,observations.stream().filter(row->text(row,"kind").equals("class")).count());
            var sample=observations.stream().filter(row->row.containsFields("effect") && text(row,"effect").equals("blockChance")).findFirst().orElseThrow();
            assertEquals("20",text(sample,"points"));
            assertEquals(Integer.toString(old),text(sample,"before"));
            assertEquals(Integer.toString(next),text(sample,"after"));
            for (var privateValue:List.of(owner.hero().toString(),stock.worn(),stock.bank(),stock.claim(),stock.buyback(),
                    stock.sale(),text(stock.purchase(),"key")))
                assertFalse(impacts.toString().contains(privateValue));
        }

        /** @param owner authenticated owner @param stock original specimens @param escrow original sale terms
         * @param progress original XP receipt state @param wallet original copper balance @param value expected block points
         * @return actual normalized valuation without generated identifiers
         * @throws Exception when a durable path, private reply or live equipment differs */
        StockValues assertStock(Viewer owner,Stock stock,Buyback.Entry escrow,Progress.State progress,long wallet,int value) throws Exception {
            var party=sessions.getWorlds().party(owner.hero());
            var worn=inventory(owner).get(stock.worn());
            assertTrue(worn.equipped());
            var equipped=party.equipmentValues(owner.hero(),worn).value("blockChance");
            assertBlock(value,equipped);
            assertEquals(stock.gem(),party.socketGem(owner.hero(),worn));
            assertEquals("gem:"+worn.id(),stock.gem().place());
            var bank=inventory(owner).get(stock.bank());
            assertTrue(Custody.stored(bank));
            var pending=sessions.belongings(owner.token(),data("action","loot"));
            assertTrue(rows(pending,"items").stream().anyMatch(row->text(row,"key").equals(stock.claim())),pending::toString);
            var claim=db.transaction(c->{
                try (var sql=c.prepareStatement("SELECT body,expires FROM game_world.claim WHERE piece=?")) {
                    sql.setObject(1,UUID.fromString(stock.claim()));
                    try (var row=sql.executeQuery()) {
                        assertTrue(row.next());
                        assertEquals(stock.expiry(),row.getLong(2));
                        return CatalogStore.decode(row.getString(1),ItemInstance.class);
                    }
                }
            });
            var buyback=escrow(owner,stock.buyback());
            assertEquals(escrow,buyback);
            var menu=sessions.belongings(owner.token(),data("action","market","mode","menu","reference",Long.toString(owner.merchant())));
            var future=rows(menu,"offers").stream().filter(row->text(row,"id").equals("offer/"+stock.craft().origin().templateId()))
                    .findFirst().orElseThrow();
            assertTrue(text(future,"label").contains((value==5?15:23)+" Kupfer"),future::toString);
            var oldOffer=rows(menu,"offers").stream().filter(row->text(row,"id").equals("back/"+stock.buyback())).findFirst().orElseThrow();
            assertTrue(text(oldOffer,"label").contains(buyback.copper()+" Kupfer"),oldOffer::toString);
            var receipt=sessions.belongings(owner.token(),data("action","market","mode","receipt","key",stock.sale()));
            assertEquals("paid",text(receipt,"state"),receipt::toString);
            var purchase=sessions.belongings(owner.token(),data("action","market","mode","receipt","key",text(stock.purchase(),"key")));
            assertEquals(stock.purchase(),purchase);
            var budget=sessions.getWorlds().authoredStartup().itemBudget();
            var blocks=new ArrayList<BigDecimal>();
            blocks.add(equipped.stripTrailingZeros());
            for (var piece:List.of(worn,bank,claim,buyback.piece())) {
                assertEquals(stock.craft(),piece.craft());
                var block=ItemUpgrades.values(budget,piece.craft(),null,Gear.Profession.WARRIOR,true).value("blockChance");
                assertBlock(value,block);
                blocks.add(block.stripTrailingZeros());
            }
            var growth=progress(owner.hero());
            long balance=wallet(owner.hero());
            assertEquals(progress,growth);
            assertEquals(wallet,balance);
            return new StockValues(List.copyOf(blocks),text(future,"label"),buyback.copper(),balance,growth.level(),growth.rest());
        }

        /** @param expected exact whole percentage points @param actual unrounded effective value */
        private static void assertBlock(int expected,BigDecimal actual) {
            assertEquals(0,BigDecimal.valueOf(expected).compareTo(actual),actual::toPlainString);
        }

        @Override public void close() {
            try { sessions.stop(); }
            finally { db.release(); }
        }
    }
}
