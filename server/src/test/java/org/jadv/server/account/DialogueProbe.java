package org.jadv.server.account;

import com.google.protobuf.Struct;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.server.ProbeTasks;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.trade.Dialogue;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Private dialogue coverage shared by the isolated database profiles. */
public final class DialogueProbe {
    /** Test utility. */
    private DialogueProbe() {}

    /** @param menu current private offer
     * @return request for the introduction */
    private static Struct talk(Struct menu) {
        return data("action","talk","ticket",text(menu,"ticket"));
    }

    /** @param db disposable character store */
    public static void exercise(Database db) {
        var accounts=new Accounts(db);
        var owner=accounts.create("smithguest","only-for-local-tests",false,false,false);
        var hero=accounts.getHeroes().create(owner.id(),"Besuch","human").id();
        var smith=accounts.getDialogue();
        var query=data("action","menu");
        var first=smith.interact(hero,null,query,0);
        assertThrows(IllegalArgumentException.class,()->smith.interact(hero,first.menu(),talk(first.body()),30000));
        smith.attitude(hero,Conditions.Grade.HOSTILE_I);
        assertThrows(IllegalArgumentException.class,()->smith.interact(hero,first.menu(),talk(first.body()),1));
        assertTrue(rows(smith.interact(hero,null,query,2).body(),"offers").isEmpty());
        smith.respawn();
        assertThrows(IllegalArgumentException.class,()->smith.interact(hero,first.menu(),talk(first.body()),3));
        var repeat=smith.interact(hero,null,query,4);
        assertFalse(repeat.menu().known());
        assertTrue(smith.interact(hero,repeat.menu(),talk(repeat.body()),5).menu().known());
        assertThrows(IllegalArgumentException.class,()->smith.interact(hero,repeat.menu(),talk(repeat.body()),6));
        smith.respawn();
        assertTrue(smith.interact(hero,null,query,7).menu().known());
        assertTrue(new Dialogue(db).interact(hero,null,query,8).menu().known());
    }

    /** @param a first active visitor
     * @param b independent visitor
     * @throws Exception on protocol failure */
    public static void clients(AccountConnection a, AccountConnection b) throws Exception {
        var query=data("action","menu");
        var first=a.dialogue(query).special();
        assertEquals(1,rows(first,"offers").size());
        var other=b.dialogue(query).special();
        assertEquals("error",b.dialogue(talk(first)).operation());
        assertEquals("error",b.dialogue(talk(other)).operation());
        var confirmed=a.dialogue(talk(first)).special();
        assertEquals(2,rows(confirmed,"offers").size());
        assertEquals("error",a.dialogue(talk(first)).operation());
        try (var pool=new ProbeTasks(a,b)) {
            var left=pool.submit(()->a.dialogue(query).special());
            var right=pool.submit(()->b.dialogue(query).special());
            assertEquals(2,rows(pool.read(left),"offers").size());
            assertEquals(1,rows(pool.read(right),"offers").size());
        }
    }
}
