package org.jadv.server.character;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.VisitClock;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.reward.Rewards;
import org.jadv.server.trade.Buyback;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** A permanent addon and a separately paid socket through the ordinary workshop and personal market. */
@Tag("JADV-195")
final class AuthoredItemImprovementH2Test {
    private static final UUID DAGGER=UUID.fromString("a1320000-0000-4000-8000-000000000001");
    private static final UUID GEM=UUID.fromString("a1320000-0000-4000-8000-000000000002");
    private static final UUID ADDON=UUID.fromString("a1320000-0000-4000-8000-000000000003");
    private static final UUID REPLACEMENT=UUID.fromString("a1320000-0000-4000-8000-000000000004");
    private static final UUID ITEM_LIMIT=UUID.fromString("a1320000-0000-4000-8000-000000000005");
    private static final UUID TRAINING_LIMIT=UUID.fromString("a1320000-0000-4000-8000-000000000006");

    /** Ordinary workshop acceptance, temporary poison, direct sale of the filled socket and cold buyback. */
    @Test @Tag("JADV-194") @Tag("JADV-177")
    void preservesTheImprovedBladeAndItsExactStoneAcrossPersonalBuyback(@TempDir Path temp) throws Exception {
        var snapshot=fixture(temp);
        var clock=new VisitClock(800_000);
        var profile=temp.resolve("improvements-world");
        AuthoredLootH2Test.Player owner;
        ItemInstance soldBlade;
        ItemInstance soldGem;
        CatalogStore.Binding bladeBinding;
        CatalogStore.Binding gemBinding;
        String saleKey;
        Operation replacement;
        Struct replacementReceipt;
        long balanceBeforeSale;
        long saleAmount;
        try (var world=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(profile,snapshot),clock)) {
            owner=trainedRogue(world);
            world.database.transaction(c->Rewards.money(c,owner.hero().id(),500));
            var oldMain=world.accounts.getPossessions().load().pieces().values().stream()
                    .filter(item->owner.hero().id().toString().equals(item.owner()) && item.equipped() && "main".equals(item.place()))
                    .findFirst().orElseThrow();
            wear(world,owner,oldMain.id(),false);
            var counter=world.counter(owner);
            var dagger=buy(world,owner,counter,DAGGER,"Prüfdolch");
            var gem=buy(world,owner,counter,GEM,"Prüfstein");
            assertEquals(Craft.Quality.POOR,dagger.craft().quality());
            assertEquals(10,dagger.craft().itemLevel());
            assertEquals(BigDecimal.ONE,dagger.craft().origin().points().get("socket"));
            var welcome=world.sessions.belongings(owner.token(),data("action","workshop","mode","menu","reference",counter.reference()));
            String station=text(welcome,"station");
            assertEquals(counter.body().toString(),station);
            assertTrue(rows(welcome,"enchantments").stream().anyMatch(row->text(row,"id").equals(ADDON.toString())));

            var invalidItem=operation(dagger,"applyAddon","enchantment",ITEM_LIMIT);
            var itemTerms=preview(world,owner,counter,station,invalidItem);
            assertEligibility(itemTerms,false,true,true);
            assertThrows(IllegalArgumentException.class,()->workshop(world,owner,counter,station,invalidItem,
                    "start",text(itemTerms,"revision")));
            var invalidArtisan=operation(dagger,"applyAddon","enchantment",TRAINING_LIMIT);
            var artisanTerms=preview(world,owner,counter,station,invalidArtisan);
            assertEligibility(artisanTerms,true,false,true);
            assertThrows(IllegalArgumentException.class,()->workshop(world,owner,counter,station,invalidArtisan,
                    "start",text(artisanTerms,"revision")));
            assertEquals(dagger,piece(world,dagger.id()));

            var first=operation(dagger,"applyAddon","enchantment",ADDON);
            var firstTerms=preview(world,owner,counter,station,first);
            assertEligibility(firstTerms,true,true,true);
            assertEquals(12,index(firstTerms,"itemLevel"));
            assertEquals(12,index(firstTerms,"usableItemLevel"));
            assertEquals(dagger,piece(world,dagger.id()));
            finish(world,owner,counter,station,first,firstTerms);
            assertValuesWhenWorn(world,owner,dagger.id(),20,0);

            var socket=new Operation(UUID.randomUUID(),dagger.id(),"insertGem","gem",gem.id());
            var socketTerms=preview(world,owner,counter,station,socket);
            assertEquals(14,index(socketTerms,"itemLevel"));
            finish(world,owner,counter,station,socket,socketTerms);
            assertEquals("gem:"+dagger.id(),piece(world,gem.id()).place());

            replacement=operation(dagger,"applyAddon","enchantment",REPLACEMENT);
            var beforeReplace=piece(world,dagger.id());
            assertEquals(ADDON,beforeReplace.craft().additional().id());
            var replaceTerms=preview(world,owner,counter,station,replacement);
            assertEligibility(replaceTerms,true,true,false);
            assertTrue(text(replaceTerms,"oldAddon").contains("Zäher Griff"),replaceTerms::toString);
            assertTrue(text(replaceTerms,"newAddon").contains("Ruhiger Griff"),replaceTerms::toString);
            assertEquals(List.of(data("key","strength","amount","20")),rows(replaceTerms,"oldEffects"));
            assertEquals(List.of(data("key","strength","amount","30")),rows(replaceTerms,"newEffects"));
            assertEquals(15,index(replaceTerms,"itemLevel"));
            assertEquals(12,index(replaceTerms,"usableItemLevel"));
            assertEquals(beforeReplace,piece(world,dagger.id()));
            assertEquals("absent",text(receipt(world,owner,replacement),"state"));
            replacementReceipt=finish(world,owner,counter,station,replacement,replaceTerms);
            assertEquals("paid",text(replacementReceipt,"state"));
            assertEquals(REPLACEMENT,piece(world,dagger.id()).craft().additional().id());
            assertValuesWhenWorn(world,owner,dagger.id(),0,20);

            var remove=new Operation(UUID.randomUUID(),dagger.id(),"removeGem","gem",gem.id());
            var beforeCoat=preview(world,owner,counter,station,remove);
            assertEquals(13,index(beforeCoat,"itemLevel"));
            assertEquals(10,index(beforeCoat,"usableItemLevel"));
            wear(world,owner,dagger.id(),true);
            var worn=piece(world,dagger.id());
            assertEquals("main",worn.place());
            var dose=world.sessions.belongings(owner.token(),data("action","cast","request",UUID.randomUUID().toString(),
                    "selection","Technik/Giftauftrag","target","","ally",""));
            assertNotNull(piece(world,dagger.id()).craft().coating(),dose::toString);
            assertEquals(worn.craft().origin(),piece(world,dagger.id()).craft().origin());
            assertEquals(worn.craft().itemLevel(),piece(world,dagger.id()).craft().itemLevel());
            assertEquals(15,ItemUpgrades.totalLevel(piece(world,dagger.id()).craft(),piece(world,gem.id())));
            wear(world,owner,dagger.id(),false);
            var afterCoat=preview(world,owner,counter,station,new Operation(UUID.randomUUID(),dagger.id(),"removeGem","gem",gem.id()));
            assertEquals(index(beforeCoat,"itemLevel"),index(afterCoat,"itemLevel"));
            assertEquals(index(beforeCoat,"usableItemLevel"),index(afterCoat,"usableItemLevel"));

            soldBlade=piece(world,dagger.id());
            soldGem=piece(world,gem.id());
            assertEquals(10,soldBlade.craft().upgradeBase().minimumLevel());
            assertEquals(Craft.Quality.POOR,soldBlade.craft().quality());
            bladeBinding=binding(world,dagger.id());
            gemBinding=binding(world,gem.id());
            balanceBeforeSale=balance(world,owner);
            var sale=world.marketPreview(owner,counter,dagger.id());
            assertTrue(text(sale,"message").contains("Edelstein"),sale::toString);
            assertEquals(soldBlade,piece(world,dagger.id()));
            assertEquals(soldGem,piece(world,gem.id()));
            saleKey=text(sale,"key");
            assertEquals("paid",text(world.marketAnswer(owner,"confirm",saleKey),"state"));
            saleAmount=balance(world,owner)-balanceBeforeSale;
            assertTrue(saleAmount>0);
            assertNull(piece(world,dagger.id()));
            assertNull(piece(world,gem.id()));
            var escrow=world.escrow(owner,counter);
            assertEquals(1,escrow.size());
            assertEscrow(escrow.getFirst(),soldBlade,soldGem,bladeBinding,gemBinding);
            assertEquals(saleAmount,escrow.getFirst().copper());
        }
        try (var world=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(profile,null),clock)) {
            var reconnect=world.connect(owner);
            var counter=world.counter(reconnect);
            assertEquals("paid",text(world.marketAnswer(reconnect,"receipt",saleKey),"state"));
            assertEquals(replacementReceipt,receipt(world,reconnect,replacement));
            assertEquals(balanceBeforeSale+saleAmount,balance(world,reconnect));
            assertNull(piece(world,soldBlade.id()));
            assertNull(piece(world,soldGem.id()));
            var escrow=world.escrow(reconnect,counter);
            assertEquals(1,escrow.size());
            assertEscrow(escrow.getFirst(),soldBlade,soldGem,bladeBinding,gemBinding);
            var quote=world.marketPreview(reconnect,counter,"back/"+soldBlade.id());
            String key=text(quote,"key");
            assertEquals("paid",text(world.marketAnswer(reconnect,"confirm",key),"state"));
            assertEquals("paid",text(world.marketAnswer(reconnect,"confirm",key),"state"));
            assertEquals(balanceBeforeSale,balance(world,reconnect));
            assertEquals(soldBlade,piece(world,soldBlade.id()));
            assertEquals(soldGem,piece(world,soldGem.id()));
            assertSameBinding(bladeBinding,binding(world,soldBlade.id()));
            assertSameBinding(gemBinding,binding(world,soldGem.id()));
            assertTrue(world.escrow(reconnect,counter).isEmpty());
            assertValuesWhenWorn(world,reconnect,soldBlade.id(),0,20);
            var qualified=advanceAndReconnect(world,reconnect,2100,12);
            assertValuesWhenWorn(world,qualified,soldBlade.id(),30,20);
        }
        System.out.println("AUTHORED_ITEM_IMPROVEMENT tier=gray base=10 total=15 usable=12 add-on=one dormant=at-10 active=at-12 poison=temporary buyback=two-original-ids");
    }

    private static AuthoredLootH2Test.Player trainedRogue(AuthoredLootH2Test.World world) throws SQLException {
        return advanceAndReconnect(world,world.create("Rika","rogue"),4500,10);
    }

    private static AuthoredLootH2Test.Player advanceAndReconnect(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,
                                                               long experience,int level) throws SQLException {
        world.sessions.logout(player.token());
        var advanced=world.database.transaction(c->Progress.award(c,player.hero().id(),UUID.randomUUID(),
                new Progress.Grant(experience,Progress.DEFAULT,"",0)));
        assertEquals(level,advanced.state().level());
        var current=world.connect(player);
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
        var items=profile.withObjectProperty("items");
        items.withObjectProperty("effects").put("damagePerSecond",1).put("socket",1).put("strength",1).put("constitution",1);
        items.withObjectProperty("pricePerPoint").put("dagger",1).put("ring",1);
        replace(definitions,balancing,profile);
        var dagger=named(DAGGER,"Prüfdolch").put("type","dagger").put("slot","ONE_HAND").put("quality","GRAY")
                .put("itemLevel",10).put("sockets",1).put("tradable",true).put("sellCopper",10);
        dagger.putObject("directValues").put("damagePerSecond",99).put("socket",1);
        var gem=named(GEM,"Prüfstein").put("type","ring").put("slot","RING").put("quality","GREEN")
                .put("itemLevel",5).put("tradable",true);
        gem.putObject("directValues").put("constitution",20);
        definitions.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,DAGGER,1,"Items/Market/ImprovementDagger.json",dagger));
        definitions.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,GEM,1,"Items/Market/ImprovementGem.json",gem));
        definitions.add(addon(ADDON,"Basic","Zäher Griff",20,10,0,10));
        definitions.add(addon(REPLACEMENT,"Replacement","Ruhiger Griff",30,10,0,12));
        definitions.add(addon(ITEM_LIMIT,"ItemLimit","Starkes Heft",15,11,0,10));
        definitions.add(addon(TRAINING_LIMIT,"TrainingLimit","Geübtes Heft",15,10,1,10));
        var merchant=project.resolve(WorldProject.Kind.VENDORS,"vendor:Settlements/Village").definition();
        var shop=merchant.data();
        var orders=shop.withArrayProperty("orders");
        orders.addObject().put("item","item:Market/ImprovementDagger").put("pricing","BUDGET");
        orders.addObject().put("item","item:Market/ImprovementGem").put("pricing","BUDGET");
        shop.withArrayProperty("enchantments").add("enchantment:Basic").add("enchantment:Replacement")
                .add("enchantment:ItemLimit").add("enchantment:TrainingLimit");
        replace(definitions,merchant,shop);
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,base);
    }

    private static ObjectNode named(UUID id,String name) {
        var data=Game.JSON.createObjectNode().put("format",1).put("id",id.toString()).put("revision",1);
        data.putObject("name").put("de",name);
        return data;
    }

    private static WorldProject.Definition addon(UUID id,String path,String name,int points,int level,int training,int wearer) {
        var data=named(id,name).put("additional",true);
        data.putObject("points").put("strength",points);
        data.putObject("requires").put("itemLevel",level).put("artisanLevel",10).put("training",training).put("wearerLevel",wearer);
        return new WorldProject.Definition(WorldProject.Kind.ENCHANTMENTS,id,1,"Enchantments/"+path+".json",data);
    }

    private static void replace(List<WorldProject.Definition> definitions,WorldProject.Definition old,ObjectNode fields) {
        long revision=old.revision()+1;
        definitions.remove(old);
        definitions.add(new WorldProject.Definition(old.kind(),old.id(),revision,old.path(),fields.put("revision",revision)));
    }

    private static ItemInstance buy(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,
                                    AuthoredLootH2Test.Counter counter,UUID template,String name) {
        var quote=world.marketPreview(player,counter,"offer/"+template);
        assertEquals("paid",text(world.marketAnswer(player,"confirm",text(quote,"key")),"state"));
        return world.accounts.getPossessions().load().pieces().values().stream()
                .filter(item->player.hero().id().toString().equals(item.owner()) && item.craft()!=null && name.equals(item.craft().name()))
                .findFirst().orElseThrow();
    }

    private record Operation(UUID key,String item,String recipe,String field,String value) {}

    private static Operation operation(ItemInstance item,String recipe,String field,UUID value) {
        return new Operation(UUID.randomUUID(),item.id(),recipe,field,value.toString());
    }

    private static Struct preview(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,
                                  AuthoredLootH2Test.Counter counter,String station,Operation operation) {
        return workshop(world,owner,counter,station,operation,"preview","");
    }

    private static Struct workshop(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,
                                   AuthoredLootH2Test.Counter counter,String station,Operation operation,String mode,String revision) {
        return world.sessions.belongings(owner.token(),data("action","workshop","mode",mode,"reference",counter.reference(),
                "station",station,"recipe",operation.recipe(),"item",operation.item(),"key",operation.key().toString(),"unit",1,
                operation.field(),operation.value(),"revision",revision));
    }

    private static Struct finish(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,
                                 AuthoredLootH2Test.Counter counter,String station,Operation operation,Struct terms) {
        String revision=text(terms,"revision");
        assertTrue(flag(workshop(world,owner,counter,station,operation,"start",revision),"running"));
        world.clock.advance(2000);
        world.sessions.tick();
        var finished=workshop(world,owner,counter,station,operation,"finish",revision);
        var receipt=receipt(world,owner,operation);
        assertEquals("paid",text(receipt,"state"));
        assertEquals(text(finished,"message"),text(receipt,"message"));
        return receipt;
    }

    private static Struct receipt(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player,Operation original) {
        return world.sessions.belongings(player.token(),data("action","workshop","mode","receipt","key",original.key().toString(),"unit",1));
    }

    private static void assertEligibility(Struct terms,boolean item,boolean artisan,boolean wearer) {
        assertEquals(item,flag(terms,"itemEligible"),terms::toString);
        assertEquals(artisan,flag(terms,"enchanterEligible"),terms::toString);
        assertEquals(wearer,flag(terms,"wearerEligible"),terms::toString);
    }

    private static boolean flag(Struct value,String field) { return value.getFieldsOrThrow(field).getBoolValue(); }

    private static void assertValuesWhenWorn(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,String item,
                                             int strength,int constitution) throws Exception {
        wear(world,owner,item,true);
        var values=world.party(owner).equipmentValues(owner.hero().id(),piece(world,item));
        assertEquals(0,values.value("strength").compareTo(BigDecimal.valueOf(strength)),values::toString);
        assertEquals(0,values.value("constitution").compareTo(BigDecimal.valueOf(constitution)),values::toString);
        wear(world,owner,item,false);
    }

    private static void wear(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player owner,String item,boolean equip) throws Exception {
        var bag=world.sessions.belongings(owner.token(),data("action","read"));
        var command=new Command(equip?"equip":"unequip",UUID.randomUUID().toString(),item,0,0);
        var play=Play.request(command,0).inventory(Long.parseLong(text(bag,"version")),null,null);
        var packet=AccountPacket.command(1,"play","","","","").withPlay(play);
        var response=world.sessions.play(owner.token(),packet,new Updates());
        var frame=new Updates().apply(AccountPacket.decode(packet.withPlay(response).encode(),true).play());
        var self=frame.actors().stream().filter(actor->actor.observation()==0).findFirst().orElseThrow();
        assertEquals(equip,self.slots().containsValue(item),frame.notice());
        assertEquals(equip,piece(world,item).equipped());
    }

    private static ItemInstance piece(AuthoredLootH2Test.World world,String id) {
        return world.accounts.getPossessions().load().pieces().get(id);
    }

    private static long balance(AuthoredLootH2Test.World world,AuthoredLootH2Test.Player player) throws SQLException {
        return world.database.transaction(c->Rewards.money(c,player.hero().id(),0));
    }

    private static CatalogStore.Binding binding(AuthoredLootH2Test.World world,String id) throws SQLException {
        return world.database.transaction(c->CatalogStore.binding(c,UUID.fromString(id)));
    }

    private static void assertEscrow(Buyback.Entry entry,ItemInstance blade,ItemInstance gem,
                                     CatalogStore.Binding bladeBinding,CatalogStore.Binding gemBinding) {
        assertEquals(blade,entry.piece());
        assertSameBinding(bladeBinding,entry.binding());
        assertEquals(1,entry.attachments().size());
        var attached=entry.attachments().getFirst();
        assertEquals(gem,attached.piece());
        assertSameBinding(gemBinding,attached.binding());
    }

    private static void assertSameBinding(CatalogStore.Binding expected,CatalogStore.Binding actual) {
        assertEquals(expected.edition(),actual.edition());
        assertEquals(expected.template(),actual.template());
        assertEquals(expected.patch(),actual.patch());
    }
}
