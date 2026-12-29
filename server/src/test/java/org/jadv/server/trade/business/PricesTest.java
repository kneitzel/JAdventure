package org.jadv.server.trade.business;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.model.Conditions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.trade.business.Prices.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exact prices and deterministic selection of conflicting categories. */
@Tag("JADV-110")
final class PricesTest {
    /** Created by JUnit. */
    PricesTest() {}

    /** @param side merchant side
     * @param base unit copper
     * @param rates multipliers
     * @return default price */
    private long cost(Side side,long base,Integer... rates) {
        return STANDARD.unit(new Quote(side,base,0,0,List.of(rates),1,Long.MAX_VALUE));
    }

    /** Three denominations and a single rounding after all factors. */
    @Test void amounts() {
        assertEquals("12 Gold 34 Silber 56 Kupfer",COIN.format(123456));
        assertEquals(520,STANDARD.unit(new Quote(Side.SELL,1000,40,100,List.of(),1,Long.MAX_VALUE)));
        assertEquals(726750,cost(Side.SELL,1000000,9000,8500,9500));
        assertEquals(1125,cost(Side.SELL,1250,9000));
        assertEquals(500,cost(Side.BUY,1000,5000));
        assertEquals(0,cost(Side.BUY,0,5000));
        assertEquals(-1,cost(Side.SELL,-1,9000));
        assertEquals(1,cost(Side.BUY,1,1));
        assertEquals(Long.MAX_VALUE,cost(Side.SELL,Long.MAX_VALUE,10001));
        assertEquals(123,STANDARD.unit(new Quote(Side.SELL,Long.MAX_VALUE,0,0,List.of(10001),1,123)));
        assertThrows(ArithmeticException.class,()->total(Long.MAX_VALUE,2));
        assertThrows(IllegalArgumentException.class,()->total(-1,1));
        assertThrows(IllegalArgumentException.class,()->total(1,-1));
        for (var side:Side.values()) {
            long unit=cost(side,13,5000);
            assertEquals(side==Side.BUY?6:7,unit);
            for (int i=1;i<200;i++) assertEquals(total(unit,200),total(unit,i)+total(unit,200-i));
        }
    }

    /** Highest eligible rule, exclusion, conflicting ties and a shared-stock cycle. */
    @Test void categories() {
        var smith=UUID.randomUUID();
        var hero=UUID.randomUUID();
        var context=new Conditions.Context(Map.of(Conditions.Role.SELF,smith,Conditions.Role.ACTOR,hero),Map.of(),Map.of(),
                List.of(new Conditions.Attitude(new Conditions.Direction(smith,hero),Conditions.Grade.FRIENDLY_III,1,2000)),0);
        var tags=Set.of("weapon","metal","magic");
        var low=new Rule("weapon",0,5000,c->Conditions.Status.PASSED);
        var high=new Rule("metal",1,6000,c->Conditions.Status.PASSED);
        var deny=new Rule("magic",1,-1,c->Conditions.Status.PASSED);
        var tie=new Rule("magic",1,7000,c->Conditions.Status.PASSED);
        assertEquals(6000,choose(tags,List.of(low,high),context));
        assertEquals(-1,choose(tags,List.of(tie,high,deny),context));
        assertThrows(IllegalArgumentException.class,()->choose(tags,List.of(low,high,tie),context));
        assertEquals(950,unit("sword",null,Side.SELL,context));
        assertEquals(600,unit("sword",null,Side.BUY,context));
        assertEquals(-1,unit("unknown",null,Side.SELL,context));
        validate(List.of(500L,950L),List.of(950L,1000L));
        assertThrows(IllegalArgumentException.class,()->validate(List.of(951L),List.of(1000L,950L)));
    }
}
