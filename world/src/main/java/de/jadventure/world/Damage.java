package de.jadventure.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Single attack against a single target. Amounts retain four fractional digits through mitigation. */
final class Damage {
    /** One whole unit of health or probability. */
    static final int ONE=10000;
    /** Reaction is chosen once per contact. */
    enum Reaction {
        /** Evade the blow. */
        DODGE,
        /** Deflect the attack. */
        PARRY,
        /** Absorb damage by blocking. */
        BLOCK,
        /** Direct hit. */
        HIT
    }
    /** @param dodge first interval
     * @param parry second interval
     * @param block third interval */
    record Chances(int dodge,int parry,int block) {
        /** Validate and proportionally cap passive probabilities. */
        Chances {
            check(dodge);
            check(parry);
            check(block);
            int sum=dodge+parry+block;
            if (sum>7500) {
                dodge=(dodge*7500+sum/2)/sum;
                parry=(parry*7500+sum/2)/sum;
                block=7500-dodge-parry;
                if (block<0) { parry+=block; block=0; }
            }
        }

        /** @param roll single uniform draw
         * @return disjoint interval */
        Reaction choose(int roll) {
            if (roll<0 || roll>=ONE) throw new IllegalArgumentException("Ungültiger Wurf");
            return roll<dodge?Reaction.DODGE:roll<dodge+parry?Reaction.PARRY:
                    roll<dodge+parry+block?Reaction.BLOCK:Reaction.HIT;
        }
    }

    /** @param source identity counted once for each component
     * @param types affected types
     * @param points signed basis points */
    record Resistance(String source,Set<String> types,int points) {
        /** Immutable applicability. */
        Resistance { types=Set.copyOf(types); }
    }

    /** @param chances passive reaction intervals
     * @param armour physical rating
     * @param percent proportional block
     * @param flat absolute block shared across components
     * @param immune type immunities
     * @param resistance general and specific resistances
     * @param protection critical chance suppression
     * @param reduction suppression of bonus critical damage */
    record Defence(Chances chances,int armour,int percent,int flat,Set<String> immune,List<Resistance> resistance,
                   int protection,int reduction) {
        /** Validate before any draw. */
        Defence {
            check(percent);
            check(protection);
            check(reduction);
            if (armour<0 || flat<0) throw new IllegalArgumentException("Ungültige Abwehr");
            immune=Set.copyOf(immune);
            resistance=List.copyOf(resistance);
        }

        /** @param type damage type
         * @return bounded total resistance */
        int resist(String type) {
            long sum=0;
            var seen=new HashSet<String>();
            for (var entry:resistance) if (entry.types.contains(type) && seen.add(entry.source))
                sum=Math.addExact(sum,entry.points);
            return Math.clamp(sum,-ONE,7500);
        }
    }

    /** @param type stable identifier
     * @param min lower inclusive roll
     * @param max upper inclusive roll
     * @param bonus additive attribute contribution in fixed units
     * @param armoured use physical mitigation
     * @param blockable apply shared block
     * @param critical eligible for critical bonus */
    record Part(String type,int min,int max,long bonus,boolean armoured,boolean blockable,boolean critical) {
        /** Validate inclusive bounds. */
        Part {
            if (min<0 || min>max || type.isBlank()) throw new IllegalArgumentException("Ungültiger Anteil");
        }
    }

    /** @param parts typed components in stable order
     * @param mastery weapon proficiency bonus
     * @param offhand halve secondary weapon contribution
     * @param critical chance in basis points
     * @param factor critical multiplier
     * @param penetration proportional penetration
     * @param pierce absolute penetration
     * @param rear target cannot parry or block */
    record Attack(List<Part> parts,int mastery,boolean offhand,int critical,int factor,int penetration,int pierce,boolean rear) {
        /** Require valid modifiers. */
        Attack {
            parts=List.copyOf(parts);
            check(critical);
            check(penetration);
            if (parts.isEmpty() || mastery<0 || mastery>2500 || factor<ONE || pierce<0)
                throw new IllegalArgumentException("Ungültiger Angriff");
        }
    }

    /** @param type component identifier
     * @param raw offensive amount before immunity
     * @param blocked prevented by block
     * @param remaining after personal protection */
    record Portion(String type,long raw,long blocked,long remaining) {}
    /** @param reaction only reaction
     * @param critical shared critical decision
     * @param parts private diagnostic breakdown
     * @param total fixed amount before redirection or absorption */
    record Hit(Reaction reaction,boolean critical,List<Portion> parts,long total) {
        /** @return final nearest health units if no further actions are needed */
        int rounded() { return Math.toIntExact(Math.addExact(total,ONE/2)/ONE); }
    }

    /** Trusted incoming phase. */
    @FunctionalInterface interface Incoming {
        /** @param type damage component
         * @param amount amount after resistance
         * @return adjusted amount */
        long apply(String type,long amount);
    }

    /** @param type equipped type or empty for an unarmed strike
     * @param strength effective strength
     * @param dexterity effective dexterity
     * @param rear target facing away
     * @return ordinary weapon definition */
    static Attack melee(String type,int strength,int dexterity,boolean rear) {
        var physical=switch (type) {
            case "mace" -> new Part("blunt",17,25,strength*5000L,true,true,true);
            case "dagger" -> new Part("slash",6,10,strength*1000L+dexterity*3000L,true,true,true);
            case "sword" -> new Part("slash",18,26,strength*4000L+dexterity*2000L,true,true,true);
            case "greatsword" -> new Part("slash",24,34,strength*8000L+dexterity*1000L,true,true,true);
            default -> new Part("blunt",1,3,strength*2000L,true,true,true);
        };
        return new Attack(List.of(physical),0,false,500,15000,0,0,rear);
    }

    /** No state shared across attacks. */
    private Damage() {}

    /** @param value bounded chance */
    private static void check(int value) {
        if (value<0 || value>ONE) throw new IllegalArgumentException("Ungültige Basispunkte");
    }

    /** @param max maximum
     * @param value defence rating
     * @param precision attacker precision
     * @param k positive calibration
     * @return basis points */
    static int chance(int max,int value,int precision,int k) {
        check(max);
        if (value<0 || precision<0 || k<=0) throw new IllegalArgumentException("Ungültige Präzision");
        return (int)((long)max*value/((long)value+precision+k));
    }

    /** @param value fixed amount
     * @param points multiplier in basis points
     * @return scaled amount */
    static long scale(long value,int points) {
        return Math.addExact(Math.multiplyExact(value/ONE,points),value%ONE*points/ONE);
    }

    /** @param attack approved attack
     * @param defence validated defence
     * @param rng server generator, replaceable for replay
     * @param modifier trusted incoming phase
     * @return contact before shields, including zero */
    static Hit resolve(Attack attack,Defence defence,RandomGenerator rng,Incoming modifier) {
        var table=defence.chances;
        if (attack.rear) table=new Chances(table.dodge/2,0,0);
        var reaction=table.choose(rng.nextInt(ONE));
        if (reaction==Reaction.DODGE || reaction==Reaction.PARRY) return new Hit(reaction,false,List.of(),0);
        var raw=new long[attack.parts.size()];
        for (int i=0;i<raw.length;i++) {
            var p=attack.parts.get(i);
            long roll=p.min==p.max?p.min:rng.nextLong(p.min,(long)p.max+1);
            long value=Math.max(0,Math.addExact(roll*ONE,p.bonus));
            raw[i]=scale(value,ONE+attack.mastery)/(attack.offhand?2:1);
        }
        boolean crit=rng.nextInt(ONE)<attack.critical-defence.protection;
        int critical=Math.toIntExact(ONE+scale(attack.factor-ONE,ONE-defence.reduction));
        long flat=(long)defence.flat*ONE;
        long armour=Math.max(0,scale(defence.armour,ONE-attack.penetration)-attack.pierce);
        var parts=new ArrayList<Portion>();
        long total=0;
        for (int i=0;i<raw.length;i++) {
            var part=attack.parts.get(i);
            long base=crit && part.critical?scale(raw[i],critical):raw[i];
            long value=defence.immune.contains(part.type)?0:base;
            long blocked=0;
            if (reaction==Reaction.BLOCK && part.blockable) {
                long after=scale(value,ONE-defence.percent);
                long spend=Math.min(flat,after);
                flat-=spend;
                blocked=value-after+spend;
                value=after-spend;
            }
            if (part.armoured) {
                long divisor=100+armour;
                value=Math.max(value/10,value/divisor*100+value%divisor*100/divisor);
            }
            value=scale(value,ONE-defence.resist(part.type));
            if (value>0) value=Math.max(0,modifier.apply(part.type,value));
            parts.add(new Portion(part.type,base,blocked,value));
            total=Math.addExact(total,value);
        }
        return new Hit(reaction,crit,List.copyOf(parts),total);
    }
}
