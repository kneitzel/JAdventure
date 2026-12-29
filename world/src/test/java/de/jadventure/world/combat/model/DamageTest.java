package de.jadventure.world.combat.model;

import de.jadventure.world.combat.model.Damage.*;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Reference inputs for the private damage phases. */
@Tag("JADV-91")
final class DamageTest {
    /** Created by JUnit. */
    DamageTest() {}
    /** Deterministic two draws. */
    private static final class Rolls implements RandomGenerator {
        /** Next index. */
        int calls;
        /** Default test generator. */
        Rolls() {}
        @Override public long nextLong() { throw new AssertionError("Unexpected draw"); }
        @Override public int nextInt(int bound) { return calls++==0?0:499; }
        @Override public long nextLong(long origin,long bound) {
            assertEquals(18,origin);
            assertEquals(27,bound);
            return 22;
        }
    }
    /** Fixed sword hit. */
    private final Part slash=new Part("slash",100,100,0,true,true,true);
    /** Fixed unarmoured component. */
    private final Part fire=new Part("fire",20,20,0,false,true,false);
    /** Neutral target. */
    private final Defence neutral=new Defence(new Chances(0,0,0),0,0,0,Set.of(),List.of(),0,0);

    /** Verify all discontinuities and exclusive intervals. */
    @Test void chances() {
        assertEquals(2500,Damage.chance(5000,100,50,50));
        var table=new Chances(3000,2500,3500);
        assertEquals(new Chances(2500,2083,2917),table);
        assertEquals(Reaction.DODGE,table.choose(2499));
        assertEquals(Reaction.PARRY,table.choose(2500));
        assertEquals(Reaction.BLOCK,table.choose(4583));
        assertEquals(Reaction.HIT,table.choose(7500));
        assertEquals(2499,Damage.chance(5000,Integer.MAX_VALUE,Integer.MAX_VALUE,50));
        var rolls=new Rolls();
        var result=Damage.resolve(Damage.melee("",10,10,false),
                new Defence(table,0,0,0,Set.of(),List.of(),0,0),rolls,(k,v)->v);
        assertEquals(0,result.total());
        assertEquals(1,rolls.calls);
    }

    /** Immunity precedes the shared block, and critical is drawn only once. */
    @Test void mixed() {
        var attack=new Attack(List.of(fire,slash),0,false,0,15000,0,0,false);
        var target=new Defence(new Chances(0,0,5000),0,4000,20,Set.of("fire"),List.of(),0,0);
        var rolls=new Rolls();
        var hit=Damage.resolve(attack,target,rolls,(k,v)->v);
        assertEquals(2,rolls.calls);
        assertEquals(0,hit.parts().getFirst().remaining());
        assertEquals(600000,hit.parts().getLast().blocked());
        assertEquals(40,hit.rounded());
        var rear=new Attack(List.of(slash,fire),0,true,500,15000,0,0,true);
        assertEquals(75,Damage.resolve(rear,target,new Rolls(),(k,v)->v).rounded());
        var halves=new Attack(List.of(slash),0,true,0,15000,0,0,false);
        assertEquals(50,Damage.resolve(halves,neutral,new Rolls(),(k,v)->v).rounded());
        var sword=Damage.resolve(Damage.melee("sword",30,20,false),neutral,new Rolls(),(k,v)->v);
        assertEquals(57,sword.rounded());
        assertTrue(sword.critical());
    }

    /** Percentage before absolute penetration, source deduplication and caps. */
    @Test void reduction() {
        var attack=new Attack(List.of(slash,fire),0,false,0,15000,2500,30,false);
        var a=new Resistance("a",Set.of("fire"),1000);
        var b=new Resistance("b",Set.of("fire"),2000);
        var target=new Defence(neutral.chances(),200,0,0,Set.of(),List.of(a,a,b),0,0);
        var result=Damage.resolve(attack,target,new Rolls(),(k,v)->v);
        assertEquals(454545,result.parts().getFirst().remaining());
        assertEquals(140000,result.parts().getLast().remaining());
        assertEquals(59,result.rounded());
        var extreme=new Defence(neutral.chances(),Integer.MAX_VALUE,0,0,Set.of(),
                List.of(new Resistance("x",Set.of("slash"),-20000),new Resistance("y",Set.of("fire"),10000)),0,0);
        assertEquals(25,Damage.resolve(attack,extreme,new Rolls(),(k,v)->v).rounded());
    }

    /** Overflow never wraps to a heal and zero remains possible. */
    @Test void bounds() {
        var attack=new Attack(List.of(slash),0,false,0,15000,0,0,false);
        assertEquals(0,Damage.resolve(attack,neutral,new Rolls(),(k,v)->-1).rounded());
        assertThrows(ArithmeticException.class,()->Damage.resolve(attack,neutral,new Rolls(),(k,v)->Long.MAX_VALUE).rounded());
        var large=new Part("slash",Integer.MAX_VALUE,Integer.MAX_VALUE,Damage.ONE,false,false,false);
        var fixed=new Attack(List.of(large),0,false,0,15000,0,0,false);
        assertEquals(1L+Integer.MAX_VALUE,Damage.resolve(fixed,neutral,new Rolls(),(k,v)->v).rounded());
        var invalid=new Attack(List.of(new Part("x",1,1,Long.MAX_VALUE,true,true,true)),0,false,0,15000,0,0,false);
        assertThrows(ArithmeticException.class,()->Damage.resolve(invalid,neutral,new Rolls(),(k,v)->v));
        assertThrows(IllegalArgumentException.class,()->Damage.chance(5000,1,0,0));
    }

    /** The scaled result fits even when the intermediate product does not. */
    @Test void largeFactor() {
        long value=(long)Integer.MAX_VALUE*Damage.ONE;
        assertEquals((long)Integer.MAX_VALUE*Integer.MAX_VALUE,Damage.scale(value,Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class,()->Damage.scale(Long.MAX_VALUE,Damage.ONE+1));
        for (boolean armoured:new boolean[]{false,true}) {
            int max=Integer.MAX_VALUE;
            var part=new Part("slash",max,max,0,armoured,true,true);
            var attack=new Attack(List.of(part),0,false,Damage.ONE,max,0,0,false);
            var hit=Damage.resolve(attack,neutral,new java.util.Random(0),(type,amount)->amount);
            assertEquals((long)max*max,hit.total());
        }
    }
}
