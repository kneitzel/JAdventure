package de.jadventure.world.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Game;

/** Validates the final layout, including containers and all displaced pieces. */
public final class Gear {
    /** Ordered alternatives for one bag. */
    public static final List<String> BAGS=List.of("bag1","bag2","bag3","bag4");
    /** Human equipment slots. */
    public static final Set<String> HUMAN=Set.of("head","chest","back","hands","wrists","legs","feet","neck",
            "left","right","main","off","belt","ammo","bag1","bag2","bag3","bag4");

    /** Pure proposals only. */
    private Gear() {}

    /** Stable training categories. */
    public enum Profession {
        /** Krieger. */ WARRIOR,
        /** Magier. */ MAGE,
        /** Priester. */ PRIEST,
        /** Schurke. */ ROGUE,
        /** Paladin. */ PALADIN
    }

    /** @param profession fixed character class
     * @param category required proficiency
     * @return basic eligibility before training and item checks */
    public static boolean permits(Profession profession,String category) {
        return switch (category) {
            case "cloth" -> true;
            case "leather" -> profession!=Profession.MAGE;
            case "dagger" -> profession==Profession.WARRIOR || profession==Profession.MAGE || profession==Profession.ROGUE;
            case "sword" -> profession==Profession.WARRIOR || profession==Profession.ROGUE || profession==Profession.PALADIN;
            case "greatsword","axe","hammer","spear","shield","mail","plate" ->
                    profession==Profession.WARRIOR || profession==Profession.PALADIN;
            case "mace" -> profession==Profession.WARRIOR || profession==Profession.PRIEST || profession==Profession.PALADIN;
            case "staff" -> profession==Profession.WARRIOR || profession==Profession.PRIEST || profession==Profession.MAGE;
            case "wand" -> profession==Profession.PRIEST || profession==Profession.MAGE;
            case "bow","crossbow","dual","arrow" -> profession==Profession.WARRIOR || profession==Profession.ROGUE;
            default -> false;
        };
    }

    /** @param profession permanent vocation, if already adopted
     * @param type runtime equipment type
     * @return basic equipment training */
    public static boolean trained(Profession profession,String type) {
        return profession==null || Set.of("chest","robe","legs","boots","ring").contains(type) || bag(type)
                || permits(profession,type);
    }

    /** @param item individual gear @return wearer level, with the original legacy requirement */
    public static int minimumLevel(ItemInstance item) {
        return item.craft()!=null && item.craft().upgradeBase()!=null?item.craft().upgradeBase().minimumLevel():itemLevel(item);
    }

    /** @param item individual gear @return global item level at creation, with the original legacy floor */
    public static int itemLevel(ItemInstance item) { return item.craft()==null || item.craft().itemLevel()==null?1:item.craft().itemLevel(); }

    /** @param profession permanent character class
     * @param level current character level
     * @param primary independently earned value of the class's primary attribute
     * @param attributes independently earned base attributes for the two layouts */
    public record Wearer(Profession profession,int level,int primary,Map<String,BigDecimal> attributes) {
        /** Freeze the attribute values for the same visit as the equipment snapshot. */
        public Wearer { attributes=Map.copyOf(attributes); }
        /** @param profession permanent character class @param level current level */
        public Wearer(Profession profession,int level) { this(profession,level,0); }
        /** @param profession permanent character class @param level current level @param primary confirmed base primary */
        public Wearer(Profession profession,int level,int primary) { this(profession,level,primary,Map.of()); }
    }

    /** @param wearer current wearer @param item exact equipment
     * @return unmet matching prerequisites, or an empty string */
    public static String requirements(Wearer wearer,ItemInstance item) {
        int level=minimumLevel(item);
        if (wearer.level()<level) return "Stufe "+level+" erforderlich (aktuell "+wearer.level()+").";
        var base=item.craft()==null?null:item.craft().upgradeBase();
        if (base!=null && wearer.primary()<base.primary())
            return "Hauptattribut "+base.primary()+" erforderlich (aktuell "+wearer.primary()+").";
        return "";
    }

    /** @param minimumLevel standard wearer level
     * @param improvement signed comparison when usable
     * @param reason specific refusal when unusable */
    public record Assessment(int minimumLevel,Integer improvement,String reason) {
        /** @return whether the character can wear this equipment */
        public boolean usable() { return improvement!=null; }
    }

    /** Compare permanent item levels for the actual eligible slots without assuming a future purchase.
     * @param wearer personal class and level snapshot
     * @param item quoted equipment
     * @param worn current worn equipment
     * @return consistent eligibility, signed comparison and reason */
    public static Assessment assess(Wearer wearer,ItemInstance item,java.util.Collection<ItemInstance> worn) {
        int level=minimumLevel(item);
        var choices=options(item);
        if (choices.isEmpty() || !trained(wearer.profession(),item.typeId()))
            return new Assessment(level,null,"Für diese Klasse nicht tragbar.");
        String refusal=requirements(wearer,item);
        if (!refusal.isEmpty()) return new Assessment(level,null,refusal);
        var current=new HashMap<String,ItemInstance>();
        for (var piece:worn) if (piece!=item) for (var slot:slots(piece)) current.put(slot,piece);
        if (choices.stream().anyMatch(choice->choice.stream().noneMatch(current::containsKey))) return new Assessment(level,1,"");
        double reference=choices.stream().map(choice->choice.stream().map(current::get).filter(java.util.Objects::nonNull).distinct().toList())
                .mapToDouble(pieces->pieces.stream().mapToInt(Gear::itemLevel).average().orElse(0)).min().orElse(0);
        return new Assessment(level,Double.compare(itemLevel(item),reference),"");
    }

    /** @param category visible type of evaluation
     * @param baseLevel original item level
     * @param itemLevel current global item level including any dormant addition
     * @param usableLevel item level with currently available effects
     * @param improvement signed comparison, null when no comparison is applicable
     * @param reason specific independent prerequisite or other status
     * @param dormant whether a permanent addition requires a different wearer
     * @param changes results of each legal equipment slot choice
     * @param preferredSlot first vacant or currently weakest allowed replacement */
    public record Comparison(String category,int baseLevel,int itemLevel,int usableLevel,Integer improvement,
                             String reason,boolean dormant,List<Change> changes,String preferredSlot) {
        /** Own the ordered slot preview. */
        public Comparison { changes=List.copyOf(changes); }
    }

    /** @param slot alternative at which this switch is made
     * @param displaced all pieces removed by that switch, from the same authorized personal stock
     * @param before independently earned and active equipment values before the switch
     * @param after expected values with the selected piece
     * @param delta change to each different value
     * @param repaired after-values if the proposed piece has been repaired
     * @param potential after-values once a dormant addition can be used */
    public record Change(String slot,List<String> displaced,Map<String,BigDecimal> before,Map<String,BigDecimal> after,
                         Map<String,BigDecimal> delta,Map<String,BigDecimal> repaired,Map<String,BigDecimal> potential) {
        /** Own the exact fields sent to the wearer. */
        public Change {
            displaced=List.copyOf(displaced);
            before=Map.copyOf(before);
            after=Map.copyOf(after);
            delta=Map.copyOf(delta);
            repaired=Map.copyOf(repaired);
            potential=Map.copyOf(potential);
        }
    }

    /** @param wearer detached active character
     * @param item item whose identity the character is already allowed to see
     * @param jewel independent established attachment, if any
     * @param possessions viewer's own equipment and its attachments
     * @param budget currently active item factors
     * @return one comparison shared by the private game surfaces */
    public static Comparison compare(Wearer wearer,ItemInstance item,ItemInstance jewel,
                                     java.util.Collection<ItemInstance> possessions,ItemBudget budget) {
        var choices=options(item);
        if (item.guard()!=null && item.guard().quest()) return category("QUEST","");
        if (Set.of("bread","potion","mana","poison","arrow").contains(item.typeId()))
            return category("CONSUMABLE",consumable(wearer.profession(),item.typeId())?"":"Für diese Klasse nicht verwendbar.");
        if (choices.isEmpty() || choices.getFirst().isEmpty()) return category("MATERIAL","");
        var present=possessions.stream().filter(ItemInstance::equipped).toList();
        var base=item.craft();
        int original=itemLevel(item);
        int global=base==null?original:ItemUpgrades.totalLevel(base,jewel);
        boolean dormant=base!=null && base.additional()!=null && !base.additional().activeFor(wearer.level(),wearer.primary());
        var reason=trained(wearer.profession(),item.typeId())?requirements(wearer,item):"Für diese Klasse nicht tragbar.";
        boolean eligible=reason.isEmpty();
        boolean intact=base==null || base.intact();
        if (reason.isEmpty() && !intact) reason="Beschädigt. Reparatur erforderlich.";
        int usable=reason.isEmpty()?usable(wearer,item,jewel):0;
        var current=new HashMap<String,ItemInstance>();
        for (var piece:present) for (String location:slots(piece)) current.put(location,piece);
        var before=values(wearer,present,possessions,budget);
        var result=new ArrayList<Change>();
        String preferred="";
        double weakest=Double.POSITIVE_INFINITY;
        boolean free=false;
        boolean currentPlace=false;
        for (var choice:choices) {
            var occupants=choice.stream().map(current::get).filter(java.util.Objects::nonNull).distinct().toList();
            var displaced=occupants.stream().filter(piece->!piece.id().equals(item.id())).toList();
            double reference=occupants.stream().mapToInt(piece->usable(wearer,piece,gem(piece,possessions)))
                    .average().orElse(0);
            boolean presentHere=occupants.stream().anyMatch(piece->piece.id().equals(item.id()));
            boolean empty=occupants.isEmpty();
            if (presentHere && !currentPlace || !currentPlace && (empty && !free || empty==free && reference<weakest)) {
                preferred=choice.getFirst();
                weakest=reference;
                free=empty;
                currentPlace=presentHere;
            }
            if (!eligible) continue;
            var remaining=present.stream().filter(piece->!piece.id().equals(item.id()) && !displaced.contains(piece)).toList();
            var after=values(wearer,remaining,possessions,budget);
            merge(after,effects(wearer,item,jewel,budget,false,false));
            var fixed=new LinkedHashMap<String,BigDecimal>();
            if (base!=null && base.durability()<base.maximum()) {
                fixed.putAll(values(wearer,remaining,possessions,budget));
                merge(fixed,effects(wearer,item,jewel,budget,true,false));
            }
            var potential=new LinkedHashMap<String,BigDecimal>();
            if (dormant) {
                potential.putAll(values(wearer,remaining,possessions,budget));
                merge(potential,effects(wearer,item,jewel,budget,true,true));
            }
            var delta=new LinkedHashMap<String,BigDecimal>();
            var keys=new java.util.TreeSet<>(before.keySet());
            keys.addAll(after.keySet());
            for (String key:keys) {
                var difference=after.getOrDefault(key,BigDecimal.ZERO).subtract(before.getOrDefault(key,BigDecimal.ZERO));
                if (difference.signum()!=0) delta.put(key,difference.stripTrailingZeros());
            }
            result.add(new Change(choice.getFirst(),displaced.stream().map(ItemInstance::id).toList(),before,after,delta,fixed,potential));
        }
        Integer comparison=reason.isEmpty()?Double.compare(usable,weakest):null;
        return new Comparison("EQUIPMENT",original,global,usable,comparison,reason,dormant,result,preferred);
    }

    /** @param category visible item family @param reason any class requirement
     * @return simple marker for a non-comparable item */
    public static Comparison category(String category,String reason) {
        return new Comparison(category,0,0,0,null,reason,false,List.of(),"");
    }

    /** @param profession known class @param type visible supply @return basic permission to use this supply */
    private static boolean consumable(Profession profession,String type) {
        return profession==null || switch (type) {
            case "arrow" -> permits(profession,type);
            case "poison" -> profession==Profession.ROGUE;
            case "mana" -> profession!=Profession.WARRIOR && profession!=Profession.ROGUE;
            default -> true;
        };
    }

    /** @param piece selected parent @param possessions only the viewer's authorized stock
     * @return the existing socket piece when one is present */
    private static ItemInstance gem(ItemInstance piece,java.util.Collection<ItemInstance> possessions) {
        String key="gem:"+piece.id();
        return possessions.stream().filter(part->key.equals(part.place())).findFirst().orElse(null);
    }

    /** @param wearer recipient @param item individual equipment @param socket actual attachment
     * @return level of usable permanent effects or zero for an inactive piece */
    private static int usable(Wearer wearer,ItemInstance item,ItemInstance socket) {
        var craft=item.craft();
        if (!trained(wearer.profession(),item.typeId()) || !requirements(wearer,item).isEmpty()
                || craft!=null && !craft.intact()) return 0;
        return craft==null?itemLevel(item):ItemUpgrades.usableLevel(craft,socket,wearer.level(),wearer.primary());
    }

    /** @param wearer current character @param worn equipment in the proposed layout @param stock its known items
     * @param budget active profile @return effective direct values before unexplored external effects */
    private static Map<String,BigDecimal> values(Wearer wearer,List<ItemInstance> worn,
                                                java.util.Collection<ItemInstance> stock,ItemBudget budget) {
        var totals=new LinkedHashMap<>(wearer.attributes());
        for (var piece:worn) merge(totals,effects(wearer,piece,gem(piece,stock),budget,false,false));
        return totals;
    }

    /** @param wearer class and qualifying base @param item authorized equipment @param socket actual attachment
     * @param budget current profile @param repaired whether to evaluate restored condition
     * @param includeDormant whether to show the additional permanent effect under its own requirements
     * @return only effective permanent additions */
    private static Map<String,BigDecimal> effects(Wearer wearer,ItemInstance item,ItemInstance socket,
                                                  ItemBudget budget,boolean repaired,boolean includeDormant) {
        var craft=item.craft();
        if (craft==null || !trained(wearer.profession(),item.typeId()) || !requirements(wearer,item).isEmpty()
                || !repaired && !craft.intact()) return Map.of();
        if (budget!=null && wearer.profession()!=null && craft.origin()!=null) {
            var addition=craft.additional();
            return ItemUpgrades.values(budget,craft,socket,wearer.profession(),
                    addition!=null && (includeDormant || addition.activeFor(wearer.level(),wearer.primary()))).values();
        }
        var strength=BigDecimal.valueOf(craft.innate());
        for (var upgrade:craft.enhancements().values()) if (upgrade.expires()==0)
            strength=strength.add(BigDecimal.valueOf(upgrade.strength()));
        return strength.signum()==0?Map.of():Map.of("strength",strength);
    }

    /** @param totals target layout values @param bonuses summed known values of one piece */
    private static void merge(Map<String,BigDecimal> totals,Map<String,BigDecimal> bonuses) {
        bonuses.forEach((key,value)->totals.merge(key,value,BigDecimal::add));
    }

    /** @param type template
     * @return whether the piece is a container */
    public static boolean bag(String type) { return Set.of("bag","quiver","pack").contains(type); }

    /** @param item any carried piece
     * @return whether a bag contains it */
    public static boolean inside(ItemInstance item) { return !item.equipped() && item.place()!=null && !Craft.inserted(item) && !Custody.stored(item); }

    /** @param item proposed gear
     * @return choices in stable preference order */
    private static List<List<String>> options(ItemInstance item) {
        if (bag(item.typeId())) return BAGS.stream().map(List::of).toList();
        if (item.typeId().equals("dagger")) return List.of(List.of("main"),List.of("off"));
        if (item.typeId().equals("ring")) return List.of(List.of("left"),List.of("right"));
        if (item.typeId().equals("arrow")) return List.of(List.of("ammo"));
        if (item.lot()!=null) return List.of();
        return List.of(Game.ACCOUNT_TYPES.get(item.typeId()).slots());
    }

    /** @param item one worn piece
     * @return its complete combination */
    public static List<String> slots(ItemInstance item) {
        var choices=options(item);
        return choices.stream().filter(s->item.place()==null ? choices.size()==1 : s.contains(item.place()))
                .findFirst().orElseThrow(()->new IllegalArgumentException("Unzulässiger Platz"));
    }

    /** @param all proposed complete stock */
    static void validate(Map<String,ItemInstance> all) {
        var sizes=new HashMap<String,Integer>();
        for (var item:all.values()) if (inside(item)) {
            var bag=all.get(item.place());
            if (bag==null || !bag.equipped() || !bag(bag.typeId()) || !bag.owner().equals(item.owner())
                    || bag(item.typeId()) || (bag.typeId().equals("quiver") && !item.typeId().equals("arrow"))
                    || sizes.merge(bag.id(),1,Integer::sum)>8)
                throw new IllegalArgumentException("Tascheninhalt unzulässig");
        }
    }

    /** @param stock source
     * @param owner controlling character
     * @param id carried UUID
     * @return checked instance */
    private static ItemInstance require(ItemStock stock,String owner,String id) {
        var item=stock.pieces().get(id);
        if (owner==null || item==null || Custody.trading(item) || Custody.stored(item) || !owner.equals(item.owner())) throw new IllegalArgumentException("Stück fehlt");
        return item;
    }

    /** @param stock source
     * @param owner controlling character
     * @param bagId equipped container
     * @return its contents in stable order */
    public static List<ItemInstance> open(ItemStock stock,String owner,String bagId) {
        var bag=require(stock,owner,bagId);
        if (!bag.equipped() || !bag(bag.typeId())) throw new IllegalArgumentException("Tasche nicht angelegt");
        return stock.pieces().values().stream().filter(i->bagId.equals(i.place()))
                .sorted(java.util.Comparator.comparing(ItemInstance::id)).toList();
    }

    /** @param stock current stock
     * @param owner controlling character
     * @param id inventory entry
     * @param bagId worn container or null for a direct place
     * @param limits final capacity
     * @return validated inventory proposal */
    public static ItemStock move(ItemStock stock,String owner,String id,String bagId,Packing.Limits limits) {
        var item=require(stock,owner,id);
        if (item.equipped() || Craft.inserted(item)) throw new IllegalArgumentException("Zuerst ablegen");
        if (bagId!=null) open(stock,owner,bagId);
        var next=new HashMap<>(stock.pieces());
        next.put(id,item.placed(false,bagId));
        return checked(stock,next,owner,limits);
    }

    /** @param id exact piece
     * @param slot preferred slot or empty for automatic placement */
    public record Selection(String id,String slot) {
        /** Require stable, non-null identifiers. */
        public Selection {
            if (id==null || slot==null || id.isBlank()) throw new IllegalArgumentException("Auswahl fehlt");
        }
    }

    /** @param min minimum strength before the piece contributes
     * @param bonus strength from the active item
     * @param allowed independent class and training check */
    public record Requirement(int min,int bonus,boolean allowed) {
        /** Default for ordinary gear. */
        static final Requirement FREE=new Requirement(0,0,true);
        /** Only positive enabling contributions participate in the fixed point. */
        public Requirement {
            if (min<0 || bonus<0) throw new IllegalArgumentException("Voraussetzung");
        }
    }

    /** @param stock target state
     * @param owner actor
     * @param base strength excluding equipment
     * @param rules requirements by piece
     * @return active pieces reached from independent prerequisites */
    public static Set<String> active(ItemStock stock,String owner,int base,Map<String,Requirement> rules) {
        var active=new HashSet<String>();
        int previous;
        do {
            previous=active.size();
            for (var piece:stock.pieces().values()) {
                if (!piece.equipped() || !owner.equals(piece.owner()) || active.contains(piece.id())) continue;
                var rule=rules.getOrDefault(piece.id(),Requirement.FREE);
                if (rule.allowed && base>=rule.min) {
                    active.add(piece.id());
                    base=Math.addExact(base,rule.bonus);
                }
            }
        } while (previous!=active.size());
        return Set.copyOf(active);
    }

    /** @param stock source
     * @param owner controlling player or NPC
     * @param equipment ordered set of requested combinations
     * @param limits final ordinary capacity and independent strength
     * @param rules current requirements
     * @param combat whether only hand and ammunition changes are permitted
     * @return one complete transition, including all displaced pieces */
    public static ItemStock equip(ItemStock stock,String owner,List<Selection> equipment,Packing.Limits limits,
                                  Map<String,Requirement> rules,boolean combat) {
        return equip(stock,owner,equipment,limits,rules,combat,null);
    }

    /** @param stock source @param owner controlling actor @param equipment ordered selections
     * @param limits final capacity @param rules independently earned requirements @param combat hand changes only
     * @param wearer optional personal evaluation of interchangeable slots
     * @return the complete checked equipment transition */
    public static ItemStock equip(ItemStock stock,String owner,List<Selection> equipment,Packing.Limits limits,
                                  Map<String,Requirement> rules,boolean combat,Wearer wearer) {
        if (equipment.isEmpty() || equipment.size()>HUMAN.size()) throw new IllegalArgumentException("Ausrüstungssatz");
        var selected=new LinkedHashMap<String,List<List<String>>>();
        var occupied=new HashMap<String,String>();
        for (var item:stock.pieces().values()) if (item.equipped() && owner.equals(item.owner()))
            for (String slot:slots(item)) occupied.put(slot,item.id());
        for (var request:equipment) {
            var item=require(stock,owner,request.id);
            if (Craft.inserted(item)) throw new IllegalArgumentException("Im Sockel");
            var choices=options(item).stream()
                    .filter(s->request.slot.isEmpty() || s.contains(request.slot))
                    .filter(s->!combat || Set.of("main","off","ammo").containsAll(s)).toList();
            if (choices.isEmpty() || selected.putIfAbsent(item.id(),choices)!=null)
                throw new IllegalArgumentException("Platz oder Kampfstatus unzulässig");
            occupied.values().removeIf(item.id()::equals);
        }
        // Keep filled bags and reserved equipment in their slots.
        var fixed=new HashSet<String>();
        for (var item:stock.pieces().values()) {
            if (inside(item) && !selected.containsKey(item.id())) fixed.add(item.place());
            if (item.equipped() && Custody.trading(item)) fixed.add(item.id());
        }
        var owned=stock.loadout(owner).carried();
        selected.replaceAll((id,choices)->{
            var usable=choices.stream().filter(s->s.stream().noneMatch(slot->fixed.contains(occupied.get(slot))));
            if (wearer!=null && choices.size()>1) usable=usable.sorted(java.util.Comparator
                    .<List<String>,Boolean>comparing(choice->choice.stream().anyMatch(occupied::containsKey))
                    .thenComparingDouble(choice->choice.stream().map(occupied::get).filter(java.util.Objects::nonNull)
                            .distinct().map(stock.pieces()::get)
                            .mapToInt(piece->usable(wearer,piece,gem(piece,owned))).average().orElse(0)));
            return usable.toList();
        });
        var best=new Plan((layout,displaced)->{
            var next=new HashMap<>(stock.pieces());
            for (String id:displaced) next.put(id,next.get(id).placed(false,null));
            layout.forEach((id,combination)->{
                var item=next.get(id);
                next.put(id,item.placed(true,options(item).size()==1 ? null : combination.getFirst()));
            });
            var result=checked(stock,next,owner,limits);
            return active(result,owner,limits.strength(),rules).containsAll(selected.keySet()) ? result : null;
        });
        best.search(new ArrayList<>(selected.entrySet()),0,occupied,new LinkedHashMap<>(),Set.of());
        if (best.result==null) throw new IllegalArgumentException("Platzkonflikt oder Voraussetzung fehlt");
        return best.result;
    }

    /** Bounded by four bags and two rings. Resolve whole sets before displacing anything. */
    private static final class Plan {
        /** First minimal combination. */
        ItemStock result;
        /** Distinct displaced UUIDs, including multi-slot items once. */
        Set<String> displaced;
        /** Evaluates one complete layout against the original holdings. */
        final java.util.function.BiFunction<Map<String,List<String>>,Set<String>,ItemStock> evaluate;
        /** @param evaluate final capacity and activation check */
        Plan(java.util.function.BiFunction<Map<String,List<String>>,Set<String>,ItemStock> evaluate) {
            this.evaluate=evaluate;
        }

        /** @param requests remaining choices
         * @param index next entry
         * @param occupied previous equipment
         * @param chosen current path
         * @param removed displaced IDs */
        void search(List<Map.Entry<String,List<List<String>>>> requests,int index,Map<String,String> occupied,
                    Map<String,List<String>> chosen,Set<String> removed) {
            if (displaced!=null && removed.size()>=displaced.size()) return;
            if (index==requests.size()) {
                try {
                    var candidate=evaluate.apply(chosen,removed);
                    if (candidate!=null) {
                        result=candidate;
                        displaced=removed;
                    }
                } catch (IllegalArgumentException invalid) {
                    // A different displaced bag or ring may still satisfy the limits.
                }
                return;
            }
            var item=requests.get(index);
            for (var option:item.getValue()) {
                if (chosen.values().stream().anyMatch(slots->!java.util.Collections.disjoint(slots,option))) continue;
                var extra=new HashSet<>(removed);
                for (String key:option) if (occupied.containsKey(key)) extra.add(occupied.get(key));
                chosen.put(item.getKey(),option);
                search(requests,index+1,occupied,chosen,extra);
                chosen.remove(item.getKey());
            }
        }
    }

    /** @param before prior snapshot
     * @param items proposed complete contents
     * @param owner character
     * @param limits effective capacity
     * @return structurally valid new state */
    private static ItemStock checked(ItemStock before,Map<String,ItemInstance> items,String owner,Packing.Limits limits) {
        var after=new ItemStock(before.spawns(),items,before.vacant());
        Packing.verify(before,after,owner,limits);
        return after;
    }
}
