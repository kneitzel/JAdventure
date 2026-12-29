package org.jadv.server.content.projection;

import de.jadventure.world.content.ClassGrowth;
import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.level.AuthoredPosition;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;

/** Projects the starter equipment and supplies from an effective authored edition. */
public final class AuthoredKits {
    /** @param type stable issued catalogue key
     * @param name displayed equipment name
     * @param level global item level
     * @param worn equipped upon receipt
     * @param place explicit choice of interchangeable hand
     * @param origin validated permanent distribution, absent for legacy definitions
     * @param base checked original requirements and upgrade structure */
    private record Equipment(String type,String name,int level,boolean worn,String place,ItemBudget.Origin origin,
                             ItemUpgrades.Base base) {
        /** @param owner controlling character @param id new instance key @return bound gray equipment */
        ItemInstance issue(UUID owner,UUID id) {
            var state=new Craft.State(name,Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                    new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,owner),
                    Craft.Extraction.FREE,Map.of(),null,level,origin).withUpgradeBase(base);
            return new ItemInstance(id.toString(),type,null,null,owner.toString(),worn,null,place,state);
        }
    }

    /** @param type stable issued catalogue key
     * @param units quantity in one issued entry
     * @param ammo equipped as the usable ammunition */
    private record Supply(String type,int units,boolean ammo) {
        /** @param owner controlling character @param edition stack compatibility revision
         * @param id new instance key @return a starter-only lot */
        ItemInstance issue(UUID owner,long edition,UUID id) {
            return new ItemInstance(id.toString(),type,null,null,owner.toString(),ammo,
                    new Packing.Lot(edition,units,"start"),ammo?"ammo":null);
        }
    }

    /** @param equipment ordered equipment, including stowed pieces
     * @param supplies independently issued starting stock
     * @param growth class-specific override for new characters */
    public record Kit(List<Equipment> equipment,List<Supply> supplies,ClassGrowth growth) {
        /** Take ownership of the effective layout. */
        public Kit { equipment=List.copyOf(equipment); supplies=List.copyOf(supplies); }

        /** @param owner beneficiary @param edition current catalogue revision @return exact starting possessions */
        public List<ItemInstance> issue(UUID owner,long edition) { return issue(owner,edition,UUID::randomUUID); }

        /** @param owner beneficiary @param edition catalogue revision
         * @param ids unique issued identities @return complete starting possessions */
        public List<ItemInstance> issue(UUID owner,long edition,Supplier<UUID> ids) {
            var result=new ArrayList<ItemInstance>();
            for (var item:equipment) result.add(item.issue(owner,ids.get()));
            for (var supply:supplies) result.add(supply.issue(owner,edition,ids.get()));
            return List.copyOf(result);
        }

        /** Generate an ordinary full-budget reference in the class's actual equipped slots.
         * Carried alternatives and supplies start in the same positions as a normal starter kit.
         * @param owner trial character @param level fixed reference item level
         * @param budget currently reviewed equipment profile @param ids stable specimen identities
         * @return a separately owned reference loadout with rated normal damage and armour
         * @throws IllegalArgumentException if the effective profile lacks a necessary valuation */
        public List<ItemInstance> reference(UUID owner,int level,ItemBudget budget,Supplier<UUID> ids) {
            var result=new ArrayList<ItemInstance>();
            for (var item:equipment) {
                var id=ids.get();
                if (!item.worn()) {
                    result.add(item.issue(owner,id));
                    continue;
                }
                var category=slot(item.type());
                String effect=switch (category) {
                    case ONE_HAND,TWO_HAND -> "damagePerSecond";
                    default -> "armor";
                };
                var template=UUID.nameUUIDFromBytes(("combat-reference/"+item.type()).getBytes(StandardCharsets.UTF_8));
                var appraised=budget.appraisal(template,1,category,level,Map.of(effect,BigDecimal.valueOf(100)),Map.of());
                var structure=new ItemUpgrades.Base(level,0,0,List.of());
                var reference=new Equipment(item.type(),item.name(),level,true,item.place(),appraised.origin(),structure);
                result.add(reference.issue(owner,id));
            }
            for (var supply:supplies) result.add(supply.issue(owner,1,ids.get()));
            return List.copyOf(result);
        }

        /** Check the real equipped slots, stack capacities and owner loadout before accepting publication. */
        private void validate() {
            var identities=java.util.stream.LongStream.iterate(1,next->next+1).iterator();
            var items=new LinkedHashMap<String,ItemInstance>();
            for (var item:issue(new UUID(0,0),1,()->new UUID(0,identities.nextLong()))) items.put(item.id(),item);
            new ItemStock(Map.of(),items,Map.of());
        }
    }

    /** @param budget currently released shared balancing data, or null for a legacy edition
     * @param kits checked starting layouts indexed by permanent vocation key */
    record Projection(ItemBudget budget,Map<String,Kit> kits) {
        /** Preserve the independently validated layouts. */
        Projection { kits=Map.copyOf(kits); }
    }

    /** Effective definition data and reference resolver. */
    private final WorldProject project;
    /** Inheritance and overlays of the same checked package. */
    private final ContentGraph graph;
    /** Default locale for displayed names. */
    private final String language;

    /** @param project checked authoring package @param graph resolved definitions */
    private AuthoredKits(WorldProject project,ContentGraph graph) {
        this.project=project;
        this.graph=graph;
        language=project.definitions().getFirst().data().path("defaultLocale").asText();
    }

    /** @param project checked authoring package @param graph resolved definitions @param problems review diagnostics
     * @return released budget and all successfully resolved layouts */
    static Projection read(WorldProject project,ContentGraph graph,Set<String> problems) {
        return new AuthoredKits(project,graph).read(problems);
    }


    /** @param problems review diagnostics @return released budget and all successfully resolved layouts */
    private Projection read(Set<String> problems) {
        var kits=new LinkedHashMap<String,Kit>();
        for (var definition:project.definitions()) {
            if (definition.kind()!=WorldProject.Kind.CLASSES) continue;
            var fields=graph.effective(definition.id()).values();
            var start=fields.path("start");
            if (start.isMissingNode() || !fields.has("vocation")) continue;
            try {
                String key=AuthoredPosition.vocation(definition,fields);
                var kit=kit(start,Gear.Profession.valueOf(Vocation.require(key).family()),
                        fields.has("growth")?Game.JSON.convertValue(fields.get("growth"),ClassGrowth.class):null);
                if (kits.putIfAbsent(key,kit)!=null) throw new IllegalArgumentException("Mehrere Startpakete für "+key);
            } catch (IllegalArgumentException invalid) {
                problems.add(definition.path()+" start: "+invalid.getMessage());
            }
        }
        return new Projection(graph.itemBudget(),kits);
    }

    /** @param start effective starter declaration
     * @param family selected vocation
     * @param growth optional released character progression
     * @return complete validated starting inventory */
    private Kit kit(JsonNode start,Gear.Profession family,ClassGrowth growth) {
        if (!start.path("level").isIntegralNumber() || !start.path("level").bigIntegerValue().equals(java.math.BigInteger.ONE)
                || !start.path("copper").isIntegralNumber() || start.path("copper").bigIntegerValue().signum()!=0
                || !start.path("bound").asBoolean()) {
            throw new IllegalArgumentException("Stufe 1, null Kupfer und gebundene Ausrüstung erforderlich.");
        }
        var equipment=new ArrayList<Equipment>();
        for (var link:start.path("gear")) equipment.add(gear(link,family,true,equipment));
        for (var link:start.path("carriedGear")) equipment.add(gear(link,family,false,equipment));
        var supplies=new LinkedHashMap<String,Supply>();
        for (var link:start.path("supplies")) addSupply(supplies,link,family,false);
        if (start.has("ammo")) addSupply(supplies,start.get("ammo"),family,true);
        var kit=new Kit(equipment,List.copyOf(supplies.values()),growth);
        kit.validate();
        return kit;
    }

    /** @param link typed item reference @param family selected vocation
     * @param worn whether the equipment begins worn @param previous already resolved pieces
     * @return the checked starting piece with its intended placement */
    private Equipment gear(JsonNode link,Gear.Profession family,boolean worn,List<Equipment> previous) {
        var item=item(link);
        var fields=item.fields();
        String type=fields.path("type").asText();
        var slot=slot(type);
        var appraisal=item.appraisal();
        if (!slot.name().equals(fields.path("slot").asText()) || !"GRAY".equals(fields.path("quality").asText())
                || AuthoredStartup.itemLevel(fields,appraisal)!=1) {
            throw new IllegalArgumentException(link.asText()+": Graues Itemlevel 1 für den registrierten Platz erforderlich.");
        }
        String proficiency=switch (slot) {
            case CHEST,LEGS,BOOTS,HEAD,RING -> "cloth";
            default -> type;
        };
        if (!Gear.permits(family,proficiency))
            throw new IllegalArgumentException(link.asText()+": Für diese Klasse ungeeignet.");
        String place=worn && type.equals("dagger")
                ?previous.stream().anyMatch(other->other.worn && "main".equals(other.place))?"off":"main":null;
        String name=fields.path("name").path(language).asText(Game.ACCOUNT_TYPES.get(type).name());
        return new Equipment(type,name,1,worn,place,appraisal==null?null:appraisal.origin(),item.base());
    }

    /** @param supplies already resolved entries @param definition definition and exact quantity
     * @param family selected vocation @param ammo whether this is starting equipped ammunition */
    private void addSupply(Map<String,Supply> supplies,JsonNode definition,Gear.Profession family,boolean ammo) {
        var link=definition.path("item");
        String type=item(link).fields().path("type").asText();
        var units=definition.path("quantity");
        if (!Packing.stackable(type) || !units.isIntegralNumber() || !units.canConvertToInt() || units.intValue()<1
                || ammo && (!type.equals("arrow") || !Gear.permits(family,type))) {
            throw new IllegalArgumentException(link.asText()+": Ungültiger Startvorrat.");
        }
        if (supplies.putIfAbsent(type,new Supply(type,units.intValue(),ammo))!=null)
            throw new IllegalArgumentException(link.asText()+": Doppelter Startvorrat.");
    }

    /** @param fields effective item definition @param appraisal checked distribution, if authored */
    private record CatalogItem(JsonNode fields,ItemBudget.Appraisal appraisal,ItemUpgrades.Base base) {}

    /** @param link typed item reference @return effective, registered item definition */
    private CatalogItem item(JsonNode link) {
        var item=project.resolve(WorldProject.Kind.ITEMS,link.asText()).definition();
        if (item==null) throw new IllegalArgumentException(link.asText()+": Gegenstand fehlt.");
        var fields=graph.effective(item.id()).values();
        if (!Game.ACCOUNT_TYPES.containsKey(fields.path("type").asText()))
            throw new IllegalArgumentException(link.asText()+": Unbekannter Gegenstandstyp.");
        return new CatalogItem(fields,graph.itemAppraisal(item.id()),graph.itemUpgradeBase(item.id()));
    }

    /** @param type registered item type @return equipment budget category */
    private static ItemBudget.Slot slot(String type) {
        return switch (type) {
            case "sword","dagger","mace","wand" -> ItemBudget.Slot.ONE_HAND;
            case "staff","bow","greatsword" -> ItemBudget.Slot.TWO_HAND;
            case "shield" -> ItemBudget.Slot.SHIELD;
            case "chest","robe" -> ItemBudget.Slot.CHEST;
            case "legs" -> ItemBudget.Slot.LEGS;
            case "boots" -> ItemBudget.Slot.BOOTS;
            case "ring" -> ItemBudget.Slot.RING;
            default -> throw new IllegalArgumentException(type+": Keine unterstützte Startausrüstung.");
        };
    }
}
