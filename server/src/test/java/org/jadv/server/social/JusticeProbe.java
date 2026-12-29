package org.jadv.server.social;

import de.jadventure.world.simulation.facade.Party;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.quest.Delivery;
import org.jadv.server.quest.QuestProbe;
import org.jadv.server.reward.Rewards;

import static org.jadv.server.social.Justice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Witness deduplication and concurrent remedies at the exclusive time boundary. */
public final class JusticeProbe {
    /** Test functions. */
    private JusticeProbe() {}

    /** @param db server
     * @param pair verified characters
     * @throws Exception on storage failure */
    public static void run(Database db,QuestProbe pair) throws Exception {
        var a=pair.robin();
        var b=pair.mira();
        var encounter=UUID.randomUUID();
        long time=Delivery.DAY+20000;
        var attack=new Party.Offence(a,"smith","attack",encounter,time,2,true,false);
        var second=new Party.Offence(a,"smith","attack",UUID.randomUUID(),time,1,true,false);
        var third=new Party.Offence(a,"smith","theft",encounter,time,1,true,false);
        long balance=db.transaction(c->Rewards.money(c,a,100));
        var last=db.transaction(c->{
            var old=Factions.read(c,a).get("dorf").points();
            assertNull(report(c,new Party.Offence(a,"smith","attack",encounter,time,0,true,false)));
            assertNull(report(c,new Party.Offence(a,"smith","attack",encounter,time,2,false,false)));
            assertNull(report(c,new Party.Offence(a,"smith","attack",encounter,time,2,true,true)));
            var first=report(c,attack);
            assertEquals(first,report(c,attack));
            assertEquals(old-100,Factions.read(c,a).get("dorf").points());
            assertEquals(1,active(c,a,time).size());
            assertTrue(active(c,b,time).isEmpty());
            var another=report(c,second);
            assertThrows(IllegalArgumentException.class,()->settle(c,b,first,"coins",time+1));
            settle(c,a,first,"deed",time+60000);
            assertThrows(IllegalArgumentException.class,()->settle(c,a,another,"deed",time+60100));
            assertEquals(1,active(c,a,time+60100).size());
            assertEquals(old-200,Factions.read(c,a).get("dorf").points());
            return another;
        });
        var gate=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var f=pool.submit(()->{ gate.await(); return db.transaction(c->settle(c,a,last,"coins",time+PERIOD-1)); });
            var g=pool.submit(()->{ gate.await(); return db.transaction(c->settle(c,a,last,"coins",time+PERIOD)); });
            gate.countDown();
            assertEquals("Fahndung beendet. Ruf bleibt unverändert.",pool.read(f));
            assertTrue(java.util.Set.of("Bereits ausgeglichen","Abgelaufen").contains(pool.read(g)));
        }
        db.transaction(c->{
            assertEquals(balance-FEE,Rewards.money(c,a,0));
            assertTrue(receipt(c,a,last,"coins"));
            assertFalse(receipt(c,a,last,"deed"));
            assertFalse(receipt(c,b,last,"coins"));
            var id=report(c,third);
            assertEquals("Abgelaufen",settle(c,a,id,"coins",time+PERIOD));
            assertTrue(active(c,a,time+PERIOD).isEmpty());
            assertEquals(balance-FEE,Rewards.money(c,a,0));
            return null;
        });
    }
}
