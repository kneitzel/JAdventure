package de.jadventure.world;

import java.util.List;
import java.util.UUID;
import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Individual combat lifetimes and permission changes at effect time. */
@Tag("JADV-94")
final class CombatTest {
    /** Created by JUnit. */
    CombatTest() {}

    /** Test geometry. */
    private final ChunkMap map=new ChunkMap(32,32,(x,y)->'g');
    /** Acting body. */
    private final Body a=new Body(map,"A",new Point(7,7),.3);
    /** Overlapping enemy. */
    private final Body b=new Body(map,"B",new Point(7,7),.3);
    /** Second opponent. */
    private final Body c=new Body(map,"C",new Point(8,7),.3);

    /** One link ending cannot unlock the ongoing fight. */
    @Test void overlap() {
        a.combat.engage(0,b);
        var lock=a.combat.session();
        a.combat.engage(50,c);
        a.combat.end(55,b);
        a.combat.step(100);
        assertEquals(lock,a.combat.session());
        a.combat.end(105,c);
        a.combat.step(204);
        assertEquals(lock,a.combat.session());
        a.combat.engage(204,b);
        assertEquals(lock,a.combat.session());
        a.combat.end(304,b);
        a.combat.step(403);
        assertFalse(a.combat.canLeave(403));
        a.combat.step(404);
        assertNull(a.combat.session());
        assertTrue(a.combat.canLeave(404));
    }

    /** New allies and both endpoints of a protected crossing are checked at application. */
    @Test void protection() {
        a.hero=UUID.randomUUID();
        b.hero=UUID.randomUUID();
        boolean[] allied={false};
        var policy=new Combat.Policy(p->p.x()<5,(x,y)->allied[0],true);
        assertFalse(new Combat.Policy(p->false,(x,y)->false,false).allows(a,b));
        assertTrue(policy.allows(a,b));
        var pending=new Settlement();
        var hit=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("fire",10000,0,10000)),10000);
        pending.hit(a,b,hit,0);
        allied[0]=true;
        assertTrue(pending.finish(0,0,policy).isEmpty());
        assertFalse(policy.allows(new Spells.Spirit(a,"Geist",10),b));
        c.position=new Point(4,7);
        assertFalse(policy.allows(c,b));
        assertFalse(policy.allows(b,c));
        assertEquals(150000,b.book.amount("Leben"));
    }

    /** No new damage or recovery is granted by a stance change. */
    @Test void stance() {
        assertFalse(a.combat.defensive());
        a.book.adjust("Leben",-1000,0);
        a.combat.engage(0,b);
        a.combat.stance(0,Combat.Stance.DEFENSIVE);
        assertTrue(a.combat.defensive());
        assertThrows(IllegalArgumentException.class,()->a.combat.stance(19,Combat.Stance.PASSIVE));
        a.combat.stance(20,Combat.Stance.PASSIVE);
        assertEquals(149000,a.book.amount("Leben"));
        assertFalse(a.actions.busy());
        c.combat.assist(20,a.combat);
        assertNotNull(c.combat.session());
    }
}
