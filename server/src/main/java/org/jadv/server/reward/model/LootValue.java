package org.jadv.server.reward.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Values an ordinary personal reward before merchant or character price modifiers. */
public final class LootValue {
    /** @param marks chance mass available to move @param value reference copper per equipment result */
    private record Band(int marks,long value) {}

    /** No state outside the effective authored reward table. */
    private LootValue() {}

    /** @param chances exact millionths by quality @param values matching reference values
     * @return the exact solo equipment expectation in copper-millionths */
    public static BigDecimal standard(List<Integer> chances,long[] values) {
        BigDecimal value=BigDecimal.ZERO;
        for (int i=0;i<values.length;i++) value=value.add(weighted(chances.get(i),values[i]));
        return value;
    }

    /** @param chances exact millionths by quality @param values matching reference values
     * @return an upper bound covering every legal personal floor and all group preferences */
    public static BigDecimal withWaivers(List<Integer> chances,long[] values) {
        BigDecimal maximum=standard(chances,values);
        for (int floor=0;floor<Loot.NONE;floor++) {
            var target=new ArrayList<Band>();
            var donor=new ArrayList<Band>();
            BigDecimal base=BigDecimal.ZERO;
            int high=0;
            for (int grade=0;grade<Loot.NONE;grade++) {
                int chance=chances.get(grade);
                if (chance==0) continue;
                if (grade<floor) {
                    donor.add(new Band(chance,0));
                    continue;
                }
                long value=values[grade];
                base=base.add(weighted(chance,value));
                if (grade<2) donor.add(new Band(chance,value));
                else {
                    high+=chance;
                    // Each grade gains at most 10% before rounding. Global rounding can add half a mark.
                    // A difference of two cumulatively rounded quotas is at most the ceiling of its quota.
                    target.add(new Band(Math.ceilDiv(chance+5,10),value));
                }
            }
            // Greedily use the cheapest transferable mass for the highest gain. Actual grey/white debit
            // is proportional, so this also bounds that distribution for any accepted circle size.
            donor.sort(Comparator.comparingLong(Band::value));
            target.sort(Comparator.comparingLong(Band::value).reversed());
            int remaining=(high+5)/10;
            for (var receiver:target) {
                int room=Math.min(remaining,receiver.marks());
                for (int i=0;i<donor.size() && room>0;i++) {
                    var source=donor.get(i);
                    if (source.value()>=receiver.value()) break;
                    int moved=Math.min(room,source.marks());
                    donor.set(i,new Band(source.marks()-moved,source.value()));
                    base=base.add(weighted(moved,receiver.value()-source.value()));
                    room-=moved;
                    remaining-=moved;
                }
            }
            maximum=maximum.max(base);
        }
        return maximum;
    }

    /** @param marks exact millionths @param copper reference value of the result
     * @return its contribution in copper-millionths */
    public static BigDecimal weighted(int marks,long copper) {
        return BigDecimal.valueOf(copper).multiply(BigDecimal.valueOf(marks));
    }

    /** @param amount expected copper per eligible defeat @param waitMillis configured wait
     * @return nominal copper per hour at that wait, or null without an ordinary scheduled return */
    public static BigDecimal perHour(BigDecimal amount,long waitMillis) {
        if (waitMillis==0) return null;
        return amount.multiply(BigDecimal.valueOf(3_600_000)).divide(BigDecimal.valueOf(waitMillis),6,RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }
}
