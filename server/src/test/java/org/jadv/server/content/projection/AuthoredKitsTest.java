package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.character.Classes;
import org.jadv.server.content.CatalogStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checked authored class equipment, legacy compatibility and durable item levels. */
@Tag("JADV-187")
final class AuthoredKitsTest {
    /** A disposable release and preflight workspace. */
    @TempDir Path temp;

    /** Resolve growth via the same release path as the starter equipment.
     * @throws IOException if the sample cannot be packaged */
    @Test @Tag("JADV-103") void classGrowth() throws IOException {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("growth"));
        var definitions=new ArrayList<>(bundled.edition().definitions());
        var priest=definitions.stream().filter(d->d.path().equals("Classes/Priest.json")).findFirst().orElseThrow();
        var changed=(ObjectNode)priest.data().deepCopy();
        var profile=de.jadventure.world.content.ClassGrowth.original(Gear.Profession.MAGE);
        ObjectNode growth=Game.JSON.valueToTree(profile);
        changed.set("growth",growth);
        replace(definitions,priest,priest.path(),changed);
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(definitions));
        assertEquals(profile,startup.kit("priest").growth());
        assertNull(startup.kit("rogue").growth());
        ((ObjectNode)growth.path("base")).put("STRENGTH",55);
        var altered=definitions.stream().filter(d->d.id().equals(priest.id())).findFirst().orElseThrow();
        replace(definitions,altered,altered.path(),changed);
        assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(definitions)));
    }

    /** Confirm exact placement and condition after issuing the bundled starter revisions.
     * @throws IOException if the sample cannot be packaged or projected */
    @Test @Tag("JADV-194") void releasesAllFiveKits() throws IOException {
        var startup=AuthoredStartup.load(BundledWorldFixture.snapshot(temp.resolve("sample")));
        var owner=UUID.randomUUID();
        verify(startup.kit("warrior").issue(owner,1),owner,List.of("boots","chest","legs","shield","sword"),3,0);
        verify(startup.kit("paladin").issue(owner,1),owner,List.of("boots","chest","legs","mace","shield"),2,2);
        verify(startup.kit("mage").issue(owner,1),owner,List.of("boots","legs","robe","wand"),1,3);
        verify(startup.kit("priest").issue(owner,1),owner,List.of("boots","legs","robe","staff"),1,3);
        var rogue=startup.kit("rogue").issue(owner,1);
        verify(rogue,owner,List.of("arrow","boots","chest","dagger","dagger","legs"),3,0);
        assertEquals(40,units(rogue,"arrow"));
        assertEquals(1,units(rogue,"poison"));
        var bow=rogue.stream().filter(item->item.typeId().equals("bow")).findFirst().orElseThrow();
        assertFalse(bow.equipped());
        var bowOrigin=bow.craft().origin();
        assertEquals(ItemBudget.Slot.TWO_HAND,bowOrigin.slot());
        assertEquals(20,bowOrigin.points().get("damagePerSecond").intValueExact());
        for (var dagger:rogue.stream().filter(item->item.typeId().equals("dagger")).toList()) {
            assertEquals(ItemBudget.Slot.ONE_HAND,dagger.craft().origin().slot());
            assertEquals(10,dagger.craft().origin().points().get("damagePerSecond").intValueExact());
        }
        assertEquals(List.of("main","off"),rogue.stream().filter(item->item.typeId().equals("dagger"))
                .flatMap(item->Gear.slots(item).stream()).sorted().toList());
        var arrows=rogue.stream().filter(item->item.typeId().equals("arrow")).findFirst().orElseThrow();
        assertEquals(List.of("ammo"),Gear.slots(arrows));
        assertEquals(20,startup.itemBudget().points(1,ItemBudget.Slot.TWO_HAND).intValueExact());
    }

    /** A zero factor is a valid balance choice for these ordinary weapons.
     * @throws IOException if the sample cannot be packaged or projected */
    @Test @Tag("JADV-194") void keepsKitsForAZeroWeaponFactor() throws IOException {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("zero"));
        var definitions=new ArrayList<>(bundled.edition().definitions());
        var profile=definitions.stream().filter(definition->definition.path().equals("Balancing/Start.json"))
                .findFirst().orElseThrow();
        var changed=(ObjectNode)profile.data().deepCopy();
        ((ObjectNode)changed.path("items").path("slotFactor")).put("ONE_HAND",0);
        replace(definitions,profile,profile.path(),changed);
        var vendor=definitions.stream().filter(definition->definition.path().equals("Vendors/Settlements/Village.json"))
                .findFirst().orElseThrow();
        var counter=vendor.data();
        var offers=counter.path("orders").valueStream().filter(
                row->!row.path("item").asText().equals("item:Market/SocketedSword")).toList();
        counter.putArray("orders").addAll(offers);
        replace(definitions,vendor,vendor.path(),counter);
        definitions.removeIf(definition->definition.path().equals("Items/Market/SocketedSword.json"));
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(definitions));
        assertEquals(0,startup.itemBudget().points(1,ItemBudget.Slot.ONE_HAND).signum());
        assertNotNull(startup.kit("warrior"));
    }

    /** A formerly descriptive inventory stays inert even when it would fail playable kit rules.
     * @throws IOException if the sample cannot be packaged or projected */
    @Test void leavesLegacyClassDefinitionsInert() throws IOException {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("legacy"));
        var definitions=new ArrayList<>(bundled.edition().definitions());
        var rogue=definitions.stream().filter(definition->definition.path().equals("Classes/Rogue.json")).findFirst().orElseThrow();
        var old=(ObjectNode)rogue.data().deepCopy();
        old.remove("vocation");
        ((ObjectNode)old.path("start")).put("level",10).put("bound",false).put("copper",50);
        replace(definitions,rogue,"Classes/Visitor.json",old);
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(definitions));
        assertNotNull(startup.kit("mage"));
        assertNull(startup.kit("rogue"));
        assertTrue(Classes.kit(UUID.randomUUID(),Gear.Profession.ROGUE,1).stream()
                .filter(piece->piece.typeId().equals("arrow")).noneMatch(ItemInstance::equipped));
    }

    /** Refuse an explicitly playable starter that cannot fill the requested equipment slots.
     * @throws IOException if the sample cannot be packaged */
    @Test void rejectsAnInvalidPlayableLayout() throws IOException {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("invalid"));
        var definitions=new ArrayList<>(bundled.edition().definitions());
        var rogue=definitions.stream().filter(definition->definition.path().equals("Classes/Rogue.json")).findFirst().orElseThrow();
        var changed=(ObjectNode)rogue.data().deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode)changed.path("start").path("gear")).add("item:Starting/Bow");
        replace(definitions,rogue,rogue.path(),changed);
        var invalid=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(definitions)));
        assertTrue(invalid.getMessage().contains("Classes/Rogue.json start: Doppelter Ausrüstungsplatz"),invalid::getMessage);
    }

    /** Preserve old JSON and carry the new ItemLevel through the ordinary durable gear edits.
     * @throws Exception if a fixture cannot be packaged or round-tripped */
    @Test @Tag("JADV-194") void preservesItemLevelThroughGearChanges() throws Exception {
        var owner=UUID.randomUUID();
        var legacy=Classes.kit(owner,Gear.Profession.WARRIOR,1).getFirst().craft();
        var before=CatalogStore.encode(legacy);
        assertFalse(Game.JSON.readTree(before).has("itemLevel"));
        assertNull(CatalogStore.decode(before,Craft.State.class).itemLevel());

        var startup=AuthoredStartup.load(BundledWorldFixture.snapshot(temp.resolve("craft")));
        var worn=startup.kit("warrior").issue(owner,1).getFirst().craft();
        var enchanted=worn.enchant(UUID.randomUUID(),new Craft.Enchantment("fixture",1,2,0));
        var used=enchanted.spend(2,0).repair().coat(new Craft.Coating(2,1000));
        var after=CatalogStore.decode(CatalogStore.encode(used),Craft.State.class);
        assertEquals(used,after);
        assertEquals(1,after.itemLevel());
        assertEquals(worn.rating(),after.rating());
        assertEquals(worn.binding(),after.binding());
    }

    /** @param definitions candidate inventory @param original replaced record
     * @param path effective fixture path @param data changed checked definition fields */
    private static void replace(List<WorldProject.Definition> definitions,WorldProject.Definition original,
                                String path,ObjectNode data) {
        definitions.set(definitions.indexOf(original),new WorldProject.Definition(original.kind(),original.id(),
                original.revision(),path,data));
    }

    /** @param items starting possessions @param type tested supply @return total units of that supply */
    private static int units(List<ItemInstance> items,String type) {
        return items.stream().filter(item->item.typeId().equals(type)).mapToInt(ItemInstance::units).sum();
    }

    /** @param items starting possessions @param owner controlling character
     * @param worn expected occupied gear types @param heal healing potions @param mana mana potions */
    private static void verify(List<ItemInstance> items,UUID owner,List<String> worn,int heal,int mana) {
        assertEquals(worn,items.stream().filter(ItemInstance::equipped).map(ItemInstance::typeId).sorted().toList());
        assertEquals(5,units(items,"bread"));
        assertEquals(heal,units(items,"potion"));
        assertEquals(mana,units(items,"mana"));
        for (var item:items) {
            assertEquals(owner.toString(),item.owner());
            if (item.lot()!=null) assertEquals("start",item.lot().properties());
            else {
                assertEquals(ItemGrade.POOR,item.grade());
                assertEquals(1,item.craft().itemLevel());
                assertEquals(new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,owner),item.craft().binding());
            }
        }
    }
}
