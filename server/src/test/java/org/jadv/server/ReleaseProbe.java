package org.jadv.server;

import java.util.UUID;
import java.util.TreeMap;
import static org.junit.jupiter.api.Assertions.*;
import static org.jadv.server.Releases.*;

/** Competing authors and personal binding across revisions. */
final class ReleaseProbe {
    /** Utility operations. */
    private ReleaseProbe() {}

    /** @param base immutable starting point
     * @param field field to change
     * @param value new data
     * @return valid candidate */
    private static Sandbox.Bundle edit(Sandbox.Bundle base,String field,String value) {
        var config=new TreeMap<>(base.scenario().values());
        config.put(field,value);
        return new Sandbox.Bundle(base.origin(),base.revision(),base.definitions(),new Scenarios(config));
    }

    /** @param db isolated server
     * @throws Exception on storage failure */
    static void run(Database db) throws Exception {
        var a=new Accounts(db);
        var left=a.create("leftauthor","release-test-only",false,true,true).id();
        var right=a.create("rightauthor","release-test-only",false,false,true).id();
        var one=a.heroes.create(left,"Alva","human").id();
        var two=a.heroes.create(right,"Bruno","human").id();
        var base=db.transaction(c->get(c,0));
        var story=Conversations.FARM;
        var old=db.transaction(c->Quests.accept(c,one,story,UUID.randomUUID(),Conditions.Status.PASSED,0));
        var first=db.transaction(c->publish(c,left,edit(base,"quest.copper","82"),10));
        assertEquals(1,first.revision());
        var combined=db.transaction(c->publish(c,right,edit(base,"trade.price","30"),11));
        assertEquals(2,combined.revision());
        assertEquals("82",combined.scenario().values().get("quest.copper"));
        assertEquals(combined,db.transaction(c->publish(c,right,edit(base,"trade.price","30"),12)));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(base,"quest.copper","96"),13)));
        assertEquals(75,old.definition().copper());
        var recent=db.transaction(c->Quests.accept(c,two,story,UUID.randomUUID(),Conditions.Status.PASSED,0));
        assertEquals(82,recent.definition().copper());
        for (String id:java.util.List.of("occupiedBridge","floorLocation","dialogue.speaker"))
            assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(combined,id,"missing"),14)));
        a.flags(right,true,false,false);
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(combined,"trade.price","40"),15)));
        assertEquals(combined,db.transaction(c->get(c,-1)));
        var restore=new Sandbox.Bundle(base.origin(),2,base.definitions(),base.scenario());
        var restored=db.transaction(c->publish(c,left,restore,16));
        assertEquals(3,restored.revision());
        db.transaction(c->{
            assertEquals(75,Quests.find(c,story,0).copper());
            assertEquals(old,Quests.open(c,one,story));
            assertEquals(recent,Quests.open(c,two,story));
            assertEquals(first,get(c,1));
            return null;
        });
    }
}
