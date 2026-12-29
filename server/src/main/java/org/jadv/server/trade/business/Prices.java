package org.jadv.server.trade.business;

import de.jadventure.world.inventory.ItemInstance;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.server.content.model.Conditions;

/** Immutable unit prices. SELL means that the merchant sells to the visitor. */
public final class Prices {
    /** Direction at the merchant. */
    public enum Side {
        /** Merchant buys from visitor. */
        BUY,
        /** Merchant sells to visitor. */
        SELL
    }

    /** @param key stable currency
     * @param names low to high
     * @param factors minor units per next denomination */
    public record Currency(String key,List<String> names,List<Integer> factors) {
        /** Freeze a valid decomposition. */
        public Currency {
            names=List.copyOf(names);
            factors=List.copyOf(factors);
            if (key.isBlank() || names.size()!=factors.size()+1 || names.stream().anyMatch(String::isBlank)
                    || factors.stream().anyMatch(i->i<2)) throw new IllegalArgumentException("Stückelung");
        }

        /** @param amount smallest units
         * @return all denominations, high first */
        public String format(long amount) {
            if (amount<0) throw new IllegalArgumentException("Guthaben");
            String result="";
            for (int i=0;i<names.size();i++) {
                long part=amount;
                if (i<factors.size()) { part=amount%factors.get(i); amount/=factors.get(i); }
                result=part+" "+names.get(i)+(i==0?"":" ")+result;
            }
            return result;
        }
    }

    /** First active currency. */
    public static final Currency COIN=new Currency("copper",List.of("Kupfer","Silber","Gold"),List.of(100,100));

    /** @param category required tag
     * @param priority largest wins
     * @param factor basis points or minus one for exclusion
     * @param eligible additional pure prerequisite */
    record Rule(String category,int priority,int factor,Conditions.Condition eligible) {
        /** Validate before exposing an offer. */
        Rule {
            if (category.isBlank() || factor< -1 || factor==0 || factor>100000 || eligible==null)
                throw new IllegalArgumentException("Ankaufskategorie");
        }
    }

    /** @param side merchant direction
     * @param base immutable value or minus one
     * @param current remaining durability
     * @param maximum original durability or zero when absent
     * @param factors ordered basis points
     * @param min lower positive price
     * @param max upper positive price */
    public record Quote(Side side,long base,int current,int maximum,List<Integer> factors,long min,long max) {
        /** Bound precision and work before multiplication. */
        public Quote {
            factors=List.copyOf(factors);
            if (side==null || base< -1 || current<0 || maximum<current || factors.size()>32
                    || factors.stream().anyMatch(n->n<=0 || n>100000) || min<1 || max<min)
                throw new IllegalArgumentException("Preisvorgabe");
        }
    }

    /** Java pricing strategy. */
    public interface Formula {
        /** @param quote validated terms
         * @return price per unit */
        long unit(Quote quote);
    }

    /** Exact intermediate ratio with one final rounding. */
    public static final Formula STANDARD=q->{
        if (q.base<=0) return q.base;
        var top=BigInteger.valueOf(q.base);
        var bottom=BigInteger.ONE;
        if (q.maximum>0) {
            top=top.multiply(BigInteger.valueOf(q.maximum+4L*q.current));
            bottom=BigInteger.valueOf(5L*q.maximum);
        }
        for (int factor:q.factors) {
            top=top.multiply(BigInteger.valueOf(factor));
            bottom=bottom.multiply(BigInteger.valueOf(10000));
        }
        var result=top.divideAndRemainder(bottom);
        var amount=q.side==Side.SELL && result[1].signum()>0?result[0].add(BigInteger.ONE):result[0];
        return amount.max(BigInteger.valueOf(q.min)).min(BigInteger.valueOf(q.max)).longValueExact();
    };

    /** Initial prices in copper. Omitted entries are unavailable. */
    private static final Map<String,Long> VALUES=Map.of("sword",1000L,"arrow",2L,"ore",30L,
            "bread",4L,"potion",20L,"mana",24L,"poison",24L,"shield",500L,"dagger",400L,"mace",800L);
    /** Standard smith categories. */
    static final List<Rule> SMITH=List.of(new Rule("standard",0,5000,c->Conditions.Status.PASSED),
            new Rule("weapon",1,6000,c->Conditions.Status.PASSED),new Rule("ore",2,8000,c->Conditions.Status.PASSED));

    /** No state. */
    private Prices() {}

    /** @param tags membership of one commodity
     * @param rules merchant definitions
     * @param context current actors and relationships
     * @return factor or exclusion */
    static int choose(Set<String> tags,List<Rule> rules,Conditions.Context context) {
        int priority=Integer.MIN_VALUE;
        var selected=new java.util.HashSet<Integer>();
        for (var rule:rules) if (tags.contains(rule.category)) {
            var verdict=rule.eligible.evaluate(context);
            if (verdict==Conditions.Status.FAILED) continue;
            if (verdict!=Conditions.Status.PASSED) throw new IllegalArgumentException("Bedingung fehlerhaft");
            if (rule.priority>priority) { selected.clear(); priority=rule.priority; }
            if (rule.priority==priority) selected.add(rule.factor);
        }
        if (selected.isEmpty() || selected.contains(-1)) return -1;
        if (selected.size()!=1) throw new IllegalArgumentException("Mehrdeutige Ankaufspreise");
        return selected.iterator().next();
    }

    /** @param id template
     * @param item existing piece or null for a new one
     * @param side merchant direction
     * @param context server conditions
     * @return price of an individual unit or minus one */
    public static long unit(String id,ItemInstance item,Side side,Conditions.Context context) {
        if (item!=null && (!id.equals(item.typeId()) || item.lot()!=null && item.lot().properties().equals("start")
                || item.craft()!=null && item.craft().binding().key()!=null)) return -1;
        if (!VALUES.containsKey(id)) return -1;
        var tags=Set.of("standard",Set.of("sword","dagger","mace").contains(id)?"weapon":id);
        int rate=side==Side.BUY?choose(tags,SMITH,context):10000;
        if (rate<0) return -1;
        int discount=side==Side.SELL && new Smith(Map.of()).permits("discount",context)?9500:10000;
        var state=item==null?null:item.craft();
        return STANDARD.unit(new Quote(side,VALUES.getOrDefault(id,-1L),state==null?0:state.durability(),
                state==null?0:state.maximum(),List.of(rate,discount),1,Long.MAX_VALUE));
    }

    /** @param unit confirmed amount
     * @param quantity positive stack size
     * @return exact extended price */
    public static long total(long unit,int quantity) {
        if (unit<0 || quantity<1) throw new IllegalArgumentException("Kein Angebot");
        return Math.multiplyExact(unit,quantity);
    }

    /** @param bids all eligible merchant bids
     * @param asks all reachable purchase prices for the same commodity */
    public static void validate(List<Long> bids,List<Long> asks) {
        if (bids.stream().anyMatch(v->v<0) || asks.stream().anyMatch(v->v<0)
                || bids.stream().mapToLong(Long::longValue).max().orElse(0)>asks.stream().mapToLong(Long::longValue).min().orElse(Long.MAX_VALUE))
            throw new IllegalArgumentException("Gewinnkreislauf");
    }
}
