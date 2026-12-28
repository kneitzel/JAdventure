package org.jadv.server;

import de.jadventure.world.Craft;
import de.jadventure.world.Craft.Quality;
import de.jadventure.world.Gear;
import de.jadventure.world.Gear.Profession;
import de.jadventure.world.Packing;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.Game;

/** Each independent source owns its quality budget. The private filter is never part of a drop. */
final class Loot {
    /** One million equally likely marks, including empty rolls. */
    static final int ALL=1_000_000;
    /** Zero accepts everything. Six declines optional gear. */
    static final int NONE=6;

    /** @param category required training category
     * @param type actual item definition
     * @param variants names by supported grade
     * @param weight relative selection within a grade */
    record Option(String category,String type,Map<Quality,String> variants,int weight) {
        /** Freeze before publication. */
        Option {
            variants=Map.copyOf(variants);
            boolean armour=(type.equals("chest") || type.equals("legs"))
                    && List.of("cloth","leather","mail","plate").contains(category)
                    || List.of("robe","travel-coat","boots").contains(type) && category.equals("cloth");
            if (!armour && !type.equals(category) || weight<=0 || !org.jadv.protocol.Game.ACCOUNT_TYPES.containsKey(type)
                    || variants.values().stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("Beutevariante");
        }

        /** @param job permanent class
         * @param quality selected tier
         * @return class compatibility independent of current skill */
        boolean matches(Profession job,Quality quality) {
            return Gear.permits(job,category) && variants.containsKey(quality);
        }
    }

    /** @param type approved type
     * @param craft generated appearance and power */
    record Drop(String type,Craft.State craft) {}

    /** @param chances millionths by tier
     * @param options published alternatives */
    record Table(List<Integer> chances,List<Option> options) {
        /** Validate every reachable pair at publication, before issuing any roll. */
        Table {
            chances=List.copyOf(chances);
            options=List.copyOf(options);
            if (chances.size()!=6 || chances.stream().anyMatch(v->v<0)
                    || chances.stream().mapToLong(Integer::longValue).sum()>ALL)
                throw new IllegalArgumentException("Beutechancen");
            for (var job:Profession.values()) for (var q:Quality.values()) {
                if (chances.get(q.ordinal())>0 && options.stream().noneMatch(o->o.matches(job,q)))
                    throw new IllegalArgumentException("Variante fehlt für "+job+" · "+q);
            }
        }

        /** @param hero verified beneficiary
         * @param circle eligible members of the original reward circle and their final choices
         * @return personal quality weights, remainder means no item */
        int[] distribution(UUID hero,Map<UUID,Integer> circle) {
            if (!circle.containsKey(hero) || circle.size()>1000 || circle.values().stream().anyMatch(i->i<0 || i>NONE))
                throw new IllegalArgumentException("Beutekreis");
            int floor=circle.get(hero);
            int[] accepted=chances.stream().mapToInt(Integer::intValue).toArray();
            int excluded=0;
            for (int i=0;i<floor;i++) {
                excluded+=accepted[i];
                accepted[i]=0;
            }
            int others=circle.size()-1;
            if (others==0 || floor==NONE) return accepted;
            long[] wanted=new long[6];
            long divisor=100L*others;
            int common=0;
            for (int i=0;i<6;i++) {
                if (chances.get(i)==0) continue;
                int rejected=0;
                for (int choice:circle.values()) if (choice>i) rejected++;
                if (i>=2 && i>=floor) wanted[i]=(long)accepted[i]*Math.min(10*others,10*rejected+common*others);
                if (rejected==circle.size()) common++;
            }
            long desired=Arrays.stream(wanted).sum();
            if (desired==0) return accepted;
            int low=accepted[0]+accepted[1];
            int budget=(int)Math.min(excluded+low,(desired+divisor/2)/divisor);
            int debit=Math.max(0,budget-excluded);
            if (debit>0) {
                int grey=(int)(((long)accepted[0]*debit+low/2)/low);
                accepted[0]-=grey;
                accepted[1]-=debit-grey;
            }
            // Round cumulative quotas so proportional cuts sum to the exact available budget.
            long cumulative=0;
            int applied=0;
            for (int i=2;i<6;i++) {
                cumulative+=wanted[i];
                int total=(int)((cumulative*budget+desired/2)/desired);
                accepted[i]+=total-applied;
                applied=total;
            }
            return accepted;
        }

        /** @param hero beneficiary
         * @param job permanent class
         * @param circle private preferences of eligible peers
         * @param rng server random stream
         * @return one compatible item or null after an empty roll */
        Drop roll(UUID hero,Profession job,Map<UUID,Integer> circle,RandomGenerator rng) {
            return roll(hero,job,circle,rng,options);
        }

        /** @param hero beneficiary
         * @param job permanent class
         * @param circle private preferences of eligible peers
         * @param rng server random stream
         * @param choices variants permitted by this source
         * @return one compatible item or null after an empty roll or an incompatible tier */
        Drop roll(UUID hero,Profession job,Map<UUID,Integer> circle,RandomGenerator rng,List<Option> choices) {
            int[] weights=distribution(hero,circle);
            int choice=rng.nextInt(ALL);
            for (var q:Quality.values()) {
                choice-=weights[q.ordinal()];
                if (choice>=0) continue;
                var available=choices.stream().filter(o->o.matches(job,q)).toList();
                if (available.isEmpty()) return null;
                long ticket=rng.nextLong(available.stream().mapToLong(Option::weight).sum());
                for (var option:available) {
                    ticket-=option.weight;
                    if (ticket<0) return new Drop(option.type,Craft.create(option.category,job,option.variants,q,10,
                            new Craft.Binding(Craft.Trigger.EQUIP,Craft.Target.CHARACTER,null)));
                }
                throw new IllegalStateException("Gewicht");
            }
            return null;
        }
    }

    /** @param category equipment class
     * @param type actual instance
     * @param label base name
     * @return initial equipment series */
    static Option series(String category,String type,String label) {
        var variants=new java.util.EnumMap<Quality,String>(Quality.class);
        for (var q:Quality.values()) variants.put(q,label+" · "+q.label);
        return new Option(category,type,variants,1);
    }

    /** @param type authorised stage reward
     * @return the type's class-compatible equipment series, or null for a fixed catalogue piece */
    static Option milestone(String type) {
        var template=Game.ACCOUNT_TYPES.get(type);
        if (template.slots().isEmpty() || Packing.stackable(type)) return null;
        String category=switch (type) {
            case "chest", "legs", "robe", "travel-coat", "boots" -> "cloth";
            default -> type;
        };
        return Arrays.stream(Profession.values()).anyMatch(job->Gear.permits(job,category))
                ?series(category,type,template.name()):null;
    }

    /** Release families. Cloth is suitable for every class. */
    private static final List<Option> OPTIONS=List.of(series("cloth","chest","Reisegewand"),series("sword","sword","Wegklinge"));
    /** Normal optional equipment. */
    static final Table ORDINARY=new Table(List.of(200000,300000,100000,40000,9000,1000),OPTIONS);
    /** Final boss roll before filtering. */
    static final Table BOSS=new Table(List.of(0,0,500000,350000,140000,10000),OPTIONS);

    /** Static tables only. */
    private Loot() {}
}
