package org.jadv.server.social;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.content.model.Conditions.Grade.*;
import static org.jadv.server.social.Factions.*;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Boundaries, atomic consequences, service changes and retried causes. */
public final class FactionsProbe {
    /** Test functions. */
    private FactionsProbe() {}

    /** @param db server
     * @param hero visitor
     * @throws SQLException on test failure */
    public static void run(Database db,UUID hero) throws SQLException {
        for (int[] pair:new int[][]{{-500,-2},{-100,-1},{99,0},{499,1}}) {
            var initial=new State(Map.of("dorf",new Standing(pair[0],0,0,null)));
            assertEquals(pair[1]+3,initial.resolve("dorf",0).ordinal());
            var up=propose(initial,new Action("test",Map.of("dorf",1),"",""),100);
            assertEquals(pair[1]+4,up.resolve("dorf",0).ordinal());
            var down=propose(up,new Action("test",Map.of("dorf",-1),"",""),101);
            assertEquals(initial,down);
            assertEquals(pair[1]+3,down.resolve("dorf",0).ordinal());
        }
        var a=new Accounts(db);
        var join=new Action("invitation",Map.of("dorf",490),"","dorf");
        var first=db.transaction(c->apply(c,hero,UUID.randomUUID(),join,100));
        assertEquals(FRIENDLY_II,first.after().resolve("dorf",0));
        assertEquals(HOSTILE_III,first.after().resolve("räuber",0));
        var market=a.getMarket();
        db.transaction(c->Rewards.money(c,hero,500));
        var quote=market.respond(hero,"smith",preview(line("mana",1)),200);
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->apply(c,hero,UUID.randomUUID(),
                new Action("join",Map.of("dorf",200),"","räuber"),220)));
        var help=new Action("help",Map.of("dorf",20),"","");
        var event=UUID.randomUUID();
        var second=db.transaction(c->apply(c,hero,event,help,300));
        assertEquals(FRIENDLY_III,second.after().resolve("dorf",0));
        var updated=market.respond(hero,"smith",pay(quote),310);
        assertEquals("preview",text(updated,"state"));
        assertTrue(text(updated,"message").contains("23 Kupfer"));
        var leave=new Action("leave",Map.of(),"dorf","");
        var third=db.transaction(c->apply(c,hero,UUID.randomUUID(),leave,400));
        assertEquals(FRIENDLY_II,third.after().resolve("dorf",0));
        assertEquals(second,db.transaction(c->apply(c,hero,event,help,500)));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->apply(c,hero,event,join,500)));
        assertThrows(IllegalArgumentException.class,()->new Action("help",Map.of("dorf",Integer.MAX_VALUE),"",""));
        for (int i=0;i<5;i++) db.transaction(c->apply(c,hero,UUID.randomUUID(),help,600));
        var rescue=new Action("rescue",Map.of("dorf",40,"räuber",-10),"","");
        var last=db.transaction(c->apply(c,hero,UUID.randomUUID(),rescue,700));
        assertEquals(550,last.before().get("dorf").points());
        assertEquals(590,last.after().get("dorf").points());
        assertEquals(-10,last.after().get("räuber").points());
        assertEquals(2,last.after().entries().size());
        var tomorrow=db.transaction(c->apply(c,hero,UUID.randomUUID(),help,86400000));
        assertEquals(610,tomorrow.after().get("dorf").points());
        var almost=propose(tomorrow.after(),new Action("quest",Map.of("dorf",380),"",""),86400001);
        assertEquals(1000,propose(almost,help,86400002).get("dorf").points());
    }
}
