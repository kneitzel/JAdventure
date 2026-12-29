package org.jadv.server.quest;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;

import static org.jadv.server.quest.Quests.*;
import static org.junit.jupiter.api.Assertions.*;

/** @param robin first choice
 * @param mira alternate choice */
public record QuestProbe(UUID robin,UUID mira) {
    /** @param edition test edition
     * @return branching example with two reachable exits */
    public static Definition story(int edition) {
        var end=new Phase("Ziel",Map.of(),0,Map.of());
        return new Definition("branches",edition,"Wege","farmer",Map.of(
                "farmer",new Phase("Antwort",Map.of(),0,Map.of("help","mill","letter","smith")),
                "smith",end,"mill",end),0,true);
    }

    /** @param db server
     * @return verified owners
     * @throws Exception on storage failure */
    static QuestProbe write(Database db) throws Exception {
        var a=new Accounts(db);
        var account=a.create("stories","stories-test-only",false,false,false);
        var one=a.getHeroes().create(account.id(),"Robin","human").id();
        var two=a.getHeroes().create(account.id(),"Mira","human").id();
        var loop=new Phase("Kreis",Map.of(),0,Map.of("go","start"));
        var end=new Phase("Ende",Map.of(),0,Map.of());
        assertThrows(IllegalArgumentException.class,()->new Definition("bad",1,"A","start",Map.of("start",loop),0,true));
        assertThrows(IllegalArgumentException.class,()->new Definition("bad",1,"A","start",Map.of("start",end,"hidden",end),0,true));
        assertThrows(IllegalArgumentException.class,()->new Phase("Fehler",Map.of("a",1),2,Map.of()));
        db.transaction(c->{ publish(c,story(1)); return null; });
        var gate=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            java.util.concurrent.Callable<Boolean> attempt=()->{
                gate.await();
                try {
                    db.transaction(c->accept(c,one,"branches",UUID.randomUUID(),Conditions.Status.PASSED,0));
                    return true;
                } catch (IllegalArgumentException denied) { return false; }
            };
            var f=pool.submit(attempt);
            var g=pool.submit(attempt);
            gate.countDown();
            assertNotEquals(pool.read(f),pool.read(g));
        }
        db.transaction(c->{
            var active=open(c,one,"branches");
            assertEquals(active,accept(c,one,"branches",active.id(),Conditions.Status.PASSED,0));
            publish(c,story(2));
            assertThrows(IllegalArgumentException.class,()->accept(c,two,"branches",UUID.randomUUID(),Conditions.Status.ERROR,0));
            var later=accept(c,two,"branches",UUID.randomUUID(),Conditions.Status.PASSED,0);
            save(c,later.choose("help"));
            return null;
        });
        return new QuestProbe(one,two);
    }

    /** @param db reopened profiles
     * @throws SQLException on read failure */
    void read(Database db) throws SQLException {
        db.transaction(c->{
            var old=open(c,robin,"branches");
            var newer=open(c,mira,"branches");
            assertEquals(1,old.definition().edition());
            assertEquals(2,newer.definition().edition());
            assertEquals("mill",newer.phase());
            var selected=save(c,old.choose("letter"));
            assertEquals("smith",selected.phase());
            assertThrows(IllegalArgumentException.class,()->save(c,old.choose("help")));
            save(c,selected.end(Status.DONE));
            assertFalse(completed(c,mira,"branches"));
            var repeat=accept(c,robin,"branches",UUID.randomUUID(),Conditions.Status.PASSED,0);
            assertEquals(2,repeat.definition().edition());
            save(c,repeat.end(Status.ABANDONED));
            assertTrue(completed(c,robin,"branches"));
            assertNull(open(c,robin,"branches"));
            return null;
        });
    }
}
