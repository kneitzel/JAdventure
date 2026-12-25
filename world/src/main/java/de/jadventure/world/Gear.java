package de.jadventure.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.Game;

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
        selected.replaceAll((id,choices)->choices.stream().filter(s->s.stream()
                .noneMatch(slot->fixed.contains(occupied.get(slot)))).toList());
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
