package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft.Quality;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.Packing;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.reward.model.Loot;
import org.jadv.server.reward.model.LootValue;

import static org.jadv.protocol.extension.Wizard.data;

/** Projects the released ordinary, personal loot tables and experience profile. */
public final class AuthoredLoot {
    /** Geometry prototypes whose armour material is selected by the authored requirement. */
    private static final Set<String> ARMOUR=Set.of("chest","robe","legs","boots","travel-coat");
    private static final Set<String> MATERIALS=Set.of("cloth","leather","mail","plate");
    private static final BigDecimal ALL=BigDecimal.valueOf(Loot.ALL);

    /** @param perLevel ordinary base experience per opponent level
     * @param partyBonus added group pool fraction per additional eligible visitor
     * @param step personal factor per level of opponent advantage
     * @param cap greatest personal level factor
     * @param gapFree level difference to the highest ally before the gap reduction
     * @param gapStep personal reduction for each level beyond the free difference */
    public record Experience(BigDecimal perLevel,BigDecimal partyBonus,BigDecimal step,BigDecimal cap,int gapFree,BigDecimal gapStep) {
        /** @param values effective Balancing.experience properties @return checked arithmetic inputs */
        static Experience read(JsonNode values) {
            int gap=values.has("gapFree")?whole(values,"gapFree",Integer.MAX_VALUE):5;
            return new Experience(decimal(values,"perLevel","5"),decimal(values,"partyBonus","0.2"),
                    decimal(values,"step","0.1"),decimal(values,"cap","1.5"),gap,decimal(values,"gapStep","0.1"));
        }

        /** @param base experience sealed at defeat
         * @param eligible total number of different entitled visitors
         * @param opponent NPC level
         * @param own personal level at defeat
         * @param highest greatest participating level in this character's reward circle
         * @return one final rounded personal award */
        public long share(BigDecimal base,int eligible,int opponent,int own,int highest) {
            var common=BigDecimal.ONE.add(partyBonus.multiply(BigDecimal.valueOf(eligible-1L)));
            var personal=BigDecimal.ONE.add(step.multiply(BigDecimal.valueOf((long)opponent-own))).max(BigDecimal.ZERO).min(cap);
            var gap=BigDecimal.ONE.subtract(gapStep.multiply(BigDecimal.valueOf(Math.max(0L,(long)highest-own-gapFree))))
                    .max(BigDecimal.ZERO);
            return base.multiply(common).multiply(personal).multiply(gap)
                    .divide(BigDecimal.valueOf(eligible),0,RoundingMode.HALF_UP).longValueExact();
        }
    }

    /** Immutable checked item choice for one grade and class, or a stackable find. */
    private record Piece(String type,String name,Quality quality,int level,String category,long sell,boolean tradable,
                         ItemBudget.Origin origin,ItemUpgrades.Base base) {
        ItemInstance reserve(UUID owner,int count,long edition) {
            var id=UUID.randomUUID().toString();
            if (category==null) return new ItemInstance(id,type,null,null,owner.toString(),false,
                    new Packing.Lot(edition,count,"standard"));
            var binding=tradable?new Craft.Binding(Craft.Trigger.EQUIP,Craft.Target.CHARACTER,null)
                    :new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,owner);
            int innate=origin==null?Math.max(0,quality.ordinal()-1):0;
            var state=new Craft.State(name,quality,quality.ordinal()+1,innate,100,100,-1,
                    Craft.Clock.REAL,0,binding,null,Map.of(),null,level,origin).withUpgradeBase(base);
            return new ItemInstance(id,type,null,null,owner.toString(),false).crafted(state);
        }
    }

    /** Independent material draw in exact millionths, fixed quantity and released kind. */
    private record Material(int chance,int count,Piece item) {}

    /** @param experience effective world experience curve
     * @param copper direct amount per entitled visitor
     * @param materials independent stack draws
     * @param equipment mutually exclusive quality selection using existing private preferences
     * @param variants actual item by quality and permanent vocation
     * @param groupProximity whether an ordinary enemy using this table can award by group proximity */
    public record Table(Experience experience,int copper,List<Material> materials,Loot.Table equipment,
                 Map<Quality,Map<Profession,Piece>> variants,boolean groupProximity) {
        /** @param owner entitled recipient
         * @param catalogue active item edition
         * @param rng attempt-local stream
         * @return material instances before ledger expiry is applied */
        public List<ItemInstance> materials(UUID owner,long catalogue,java.util.random.RandomGenerator rng) {
            var result=new ArrayList<ItemInstance>();
            for (var material:materials) if (rng.nextInt(Loot.ALL)<material.chance)
                result.add(material.item.reserve(owner,material.count,catalogue));
            return List.copyOf(result);
        }

        /** @param owner entitled recipient
         * @param job permanent profession
         * @param catalogue active item edition
         * @param quality awarded tier
         * @return the corresponding item variant */
        public ItemInstance equipment(UUID owner,Profession job,long catalogue,Quality quality) {
            return variants.get(quality).get(job).reserve(owner,1,catalogue);
        }

        /** Validate the maximum possible value where the balancing profile declares reward limits. */
        public void check(String role,int level,JsonNode limit) {
            if (role.equals("HARE") && (copper!=0 || materials.stream().anyMatch(roll->roll.item.type.equals("ore"))))
                throw new IllegalArgumentException("Hasen geben weder Kupfer noch Erz.");
            if (limit.isMissingNode()) return;
            long itemLimit=limit.has("maxItemCopper")?whole(limit,"maxItemCopper",Integer.MAX_VALUE):Long.MAX_VALUE;
            boolean excess=copper>itemLimit || materials.stream().anyMatch(roll->Math.multiplyExact(roll.item.sell,roll.count)>itemLimit);
            for (var choices:variants.values()) for (var item:choices.values()) {
                excess|=item.sell>itemLimit || limit.has("maxItemLevel") && item.level>whole(limit,"maxItemLevel",Integer.MAX_VALUE)
                        || limit.has("maxItemQuality") && item.quality.compareTo(AuthoredStartup.itemQuality(limit.path("maxItemQuality").asText()))>0;
            }
            if (excess) throw new IllegalArgumentException("Einzelfund überschreitet die Beutegrenze auf Stufe "+level+".");
            if (!limit.has("expectedCopper")) return;
            var ceiling=decimal(limit,"expectedCopper","0");
            for (var job:Profession.values()) {
                var value=valuation(job);
                if (value.ceiling().compareTo(ceiling)>0)
                    throw new IllegalArgumentException("Erwarteter Beutewert überschreitet die Grenze auf Stufe "+level+" für "+job+".");
            }
        }

        /** @param job class whose published variants are evaluated
         * @return ordinary solo value and a bound including all reward-circle preferences */
        public Valuation valuation(Profession job) {
            var base=LootValue.weighted(Loot.ALL,copper);
            for (var roll:materials) base=base.add(LootValue.weighted(roll.chance,Math.multiplyExact(roll.item.sell,roll.count)));
            // Quest finds are reserved independently and have no ordinary merchant value.
            var values=new long[Quality.values().length];
            variants.forEach((grade,choices)->values[grade.ordinal()]=choices.get(job).sell);
            var standard=base.add(LootValue.standard(equipment.chances(),values)).divide(ALL).stripTrailingZeros();
            var ceiling=base.add(LootValue.withWaivers(equipment.chances(),values)).divide(ALL).stripTrailingZeros();
            return new Valuation(standard,ceiling);
        }
    }

    /** @param standard expected copper for one ordinary participant
     * @param ceiling value bound including possible quality waivers */
    public record Valuation(BigDecimal standard,BigDecimal ceiling) {}

    /** Effective tables can be selected by the stable NPC reference of a checked placement.
     * @param tables checked ordinary tables by stable id
     * @param experience effective experience profile
     * @param limits optional value limits by NPC level
     * @param partyRadius effective proximity radius in metres, null for older profiles without a radius */
    public record Projection(Map<UUID,Table> tables,Experience experience,JsonNode limits,Double partyRadius) {
        Population.Reward reward(UUID table,String role,boolean protectedBody,List<Population.LevelWeight> levels) {
            var source=tables.get(table);
            if (source==null) return null;
            if (protectedBody) throw new IllegalArgumentException("Geschützte NPCs können keine gewöhnliche Kampfbeute haben.");
            for (var level:levels) source.check(role,level.level(),limits.path(Integer.toString(level.level())));
            return new Population.Reward(table,experience.perLevel(),source.groupProximity()?partyRadius:null);
        }

        /** @param levels checked public levels @return actual applied encounter budgets and loot limits by placement and NPC level */
        public List<Struct> npcBudgets(List<AuthoredStartup.Level> levels) {
            var result=new ArrayList<Struct>();
            for (var level:levels) {
                var placed=new java.util.HashSet<String>();
                for (var slot:level.population()) {
                    var kind=slot.kind();
                    if (kind.protectedBody() || !placed.add(slot.placement())) continue;
                    for (var candidate:slot.levels()) {
                        int npcLevel=candidate.level();
                        var assessment=kind.budget().get(npcLevel);
                        var limit=limits.path(Integer.toString(npcLevel));
                        boolean rewards=kind.reward()!=null && tables.containsKey(kind.reward().lootTable());
                        var rolls=rewards?tables.get(kind.reward().lootTable()).variants():Map.<Quality,Map<Profession,Piece>>of();
                        var levelsFound=rolls.values().stream().flatMap(choices->choices.values().stream())
                                .mapToInt(Piece::level).summaryStatistics();
                        result.add(data("kind","npc-budget","level",level.title(),"placement",slot.placement(),
                                "blueprint",kind.blueprint().toString(),"role",kind.role(),"npcLevel",npcLevel,
                                "strength",assessment==null?"":assessment.strength().toPlainString(),
                                "assignedPercent",assessment==null?"":"100",
                                "behaviorPoints",assessment==null?"":assessment.behaviorPoints().toPlainString(),
                                "offence",assessment==null?"":assessment.offence().stripTrailingZeros().toPlainString(),
                                "defence",assessment==null?"":assessment.defence().stripTrailingZeros().toPlainString(),
                                "engagement",assessment==null?"":assessment.engagement().stripTrailingZeros().toPlainString(),
                                "maxItemLevel",limit.has("maxItemLevel")?limit.path("maxItemLevel").asText():"",
                                "minLootItemLevel",levelsFound.getCount()==0?"":Integer.toString(levelsFound.getMin()),
                                "maxLootItemLevel",levelsFound.getCount()==0?"":Integer.toString(levelsFound.getMax()),
                                "experience",rewards?kind.reward().experience(npcLevel).toPlainString():""));
                    }
                }
            }
            return List.copyOf(result);
        }

        /** @param levels candidate's checked public levels
         * @return reproducible per-class estimates at the base and minimum wait of each distinct placement */
        public List<Struct> huntingYields(List<AuthoredStartup.Level> levels) {
            var result=new ArrayList<Struct>();
            for (var level:levels) {
                var placed=new java.util.HashSet<String>();
                for (var slot:level.population()) {
                    if (slot.kind().reward()==null || !placed.add(slot.placement())) continue;
                    var table=tables.get(slot.kind().reward().lootTable());
                    if (table==null) continue;
                    long base=slot.respawnMillis();
                    long minimum=slot.dynamicRespawn()?slot.minRespawnMillis():base;
                    for (var job:Profession.values()) {
                        var value=table.valuation(job);
                        var normal=LootValue.perHour(value.standard(),base);
                        var rapid=LootValue.perHour(value.standard(),minimum);
                        result.add(data("level",level.title(),"placement",slot.placement(),"class",job.name(),
                                "levels",slot.levels().stream().map(chance->data("level",chance.level())).toList(),
                                "expected",value.standard().toPlainString(),"ceiling",value.ceiling().toPlainString(),
                                "baseMillis",Long.toString(base),"minMillis",Long.toString(minimum),
                                "baseCopperPerHour",normal==null?"":normal.toPlainString(),
                                "minCopperPerHour",rapid==null?"":rapid.toPlainString()));
                    }
                }
            }
            return List.copyOf(result);
        }
    }

    /** @param project checked authoring input
     * @param graph ordered inherited values
     * @param balance effective world profile
     * @param locale authored default locale
     * @param problems activation diagnostics
     * @return usable personal table projection */
    static Projection read(WorldProject project,ContentGraph graph,JsonNode balance,String locale,Set<String> problems) {
        Experience experience;
        try { experience=Experience.read(balance.path("experience")); }
        catch (IllegalArgumentException invalid) {
            problems.add("World.json balance.experience: "+invalid.getMessage());
            experience=Experience.read(com.fasterxml.jackson.databind.node.MissingNode.getInstance());
        }
        Double radius=null;
        if (balance.has("partyRadius")) {
            var value=balance.get("partyRadius");
            if (!value.isNumber() || !Double.isFinite(value.doubleValue()) || value.doubleValue()<0)
                problems.add("World.json balance.partyRadius: Ungültige Gruppenreichweite für Beute.");
            else radius=value.doubleValue();
        }
        var result=new HashMap<UUID,Table>();
        for (var definition:project.definitions()) if (definition.kind()==WorldProject.Kind.LOOT_TABLES) {
            var values=graph.effective(definition.id()).values();
            if (!"CHARACTER".equals(values.path("per").asText())) continue;
            try { result.put(definition.id(),table(project,graph,values,experience,locale)); }
            catch (IllegalArgumentException invalid) { problems.add(definition.path()+": "+invalid.getMessage()); }
        }
        return new Projection(Map.copyOf(result),experience,balance.path("npcLevels"),radius);
    }

    private static Table table(WorldProject project,ContentGraph graph,JsonNode values,Experience experience,String locale) {
        boolean groupProximity=switch (values.path("eligibility").asText("CONTRIBUTION")) {
            case "CONTRIBUTION" -> false;
            case "GROUP_PROXIMITY" -> true;
            default -> throw new IllegalArgumentException("Unbekannte Berechtigung für gewöhnliche persönliche Beute.");
        };
        var materials=new ArrayList<Material>();
        var chances=new ArrayList<>(java.util.Collections.nCopies(Quality.values().length,0));
        var choices=new ArrayList<Loot.Option>();
        var variants=new EnumMap<Quality,Map<Profession,Piece>>(Quality.class);
        for (var roll:values.path("independentRolls")) {
            var item=piece(project,graph,roll.path("item").asText(),locale);
            int count=whole(roll,"count",Packing.stackLimit(item.type));
            if (count==0 || item.category!=null || !item.tradable || !Packing.stackable(item.type) || roll.has("byClass"))
                throw new IllegalArgumentException("Unabhängige Beute benötigt ein handelbares stapelbares Material.");
            materials.add(new Material(whole(roll,"chanceBp",10000)*100,count,item));
        }
        for (var roll:values.path("alternatives")) {
            var defaultItem=piece(project,graph,roll.path("item").asText(),locale);
            if (whole(roll,"count",1000)!=1 || variants.containsKey(defaultItem.quality))
                throw new IllegalArgumentException("Je Ausrüstungsqualität ist genau eine Alternative mit Menge eins zulässig.");
            var jobs=new EnumMap<Profession,Piece>(Profession.class);
            for (var job:Profession.values()) {
                var override=roll.path("byClass").path(job.name().toLowerCase(Locale.ROOT));
                var item=override.isTextual()?piece(project,graph,override.asText(),locale):defaultItem;
                if (item.quality!=defaultItem.quality || item.category==null || !Gear.permits(job,item.category))
                    throw new IllegalArgumentException("Unpassende Ausrüstungsvariante für "+job+".");
                jobs.put(job,item);
                choices.add(new Loot.Option(item.category,item.type,Map.of(item.quality,item.name),1));
            }
            variants.put(defaultItem.quality,Map.copyOf(jobs));
            chances.set(defaultItem.quality.ordinal(),whole(roll,"chanceBp",10000)*100);
        }
        return new Table(experience,values.has("copper")?whole(values,"copper",Integer.MAX_VALUE):0,List.copyOf(materials),
                new Loot.Table(chances,choices),Map.copyOf(variants),groupProximity);
    }

    private static Piece piece(WorldProject project,ContentGraph graph,String reference,String locale) {
        var item=project.resolve(WorldProject.Kind.ITEMS,reference).definition();
        if (item==null) throw new IllegalArgumentException("Gegenstand fehlt: "+reference);
        var fields=graph.effective(item.id()).values();
        String type=fields.path("type").asText();
        String name=fields.path("name").path(locale).asText();
        String category=ARMOUR.contains(type)?fields.path("requirement").asText():null;
        var appraisal=graph.itemAppraisal(item.id());
        int level=AuthoredStartup.itemLevel(fields,appraisal);
        if (!Game.ACCOUNT_TYPES.containsKey(type) || name.isBlank() || name.length()>128 || level<1
                || category!=null && !MATERIALS.contains(category))
            throw new IllegalArgumentException("Unvollständige Beutevorlage: "+item.path());
        return new Piece(type,name,AuthoredStartup.itemQuality(fields.path("quality").asText()),level,category,
                whole(fields,"sellCopper",Integer.MAX_VALUE),fields.path("tradable").asBoolean(true),
                appraisal==null?null:appraisal.origin(),graph.itemUpgradeBase(item.id()));
    }

    private static int whole(JsonNode fields,String key,int maximum) {
        var value=fields.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<0 || value.intValue()>maximum)
            throw new IllegalArgumentException("Ungültiger Beutewert: "+key);
        return value.intValue();
    }

    private static BigDecimal decimal(JsonNode fields,String key,String fallback) {
        var value=fields.get(key);
        if (value==null) return new BigDecimal(fallback);
        if (!value.isNumber()) throw new IllegalArgumentException("Ungültiger Balancingwert: "+key);
        var number=value.decimalValue();
        if (number.signum()<0) throw new IllegalArgumentException("Ungültiger Balancingwert: "+key);
        return number;
    }
}
