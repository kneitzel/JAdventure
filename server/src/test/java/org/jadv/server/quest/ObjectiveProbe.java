package org.jadv.server.quest;

import de.jadventure.world.combat.model.Participation;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;

import static org.jadv.server.quest.Objectives.*;
import static org.jadv.server.quest.Quests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Shared credit, no cascading counts, and a late helper outside the loot window. */
final class ObjectiveProbe {
    /** Test functions. */
    private ObjectiveProbe() {}

    /** @param db server
     * @param pair characters
     * @return original evidence
     * @throws SQLException on write failure */
    static Event write(Database db,QuestProbe pair) throws SQLException {
        var origin=new Point(10,10);
        assertTrue(within(origin,new Point(22,10)));
        assertTrue(within(origin,new Point(40,10)));
        assertFalse(within(origin,new Point(40.01,10)));
        var both=Set.of(pair.robin(),pair.mira());
        var event=new Event(UUID.randomUUID(),Kind.VISIT,"mill",1,1000);
        return db.transaction(c->{
            var first=new Phase("Ort",Map.of("VISIT:mill",1,"VISIT:mill#also",1),2,Map.of("next","second"));
            var second=new Phase("Zurück",Map.of("VISIT:mill",1,"VICTORY:dragon",1,"ESCORT:guide",1),3,Map.of());
            publish(c,new Definition("shared",1,"Weg","first",Map.of("first",first,"second",second),0,false));
            for (var hero:both) accept(c,hero,"shared",UUID.randomUUID(),Conditions.Status.PASSED,0);
            apply(c,both,event);
            apply(c,both,event);
            for (var hero:both) {
                var run=open(c,hero,"shared");
                assertEquals("second",run.phase());
                assertEquals(2,run.counts().size());
                assertEquals(0,run.count("VISIT:mill"));
            }
            var trial=new Participation(UUID.randomUUID(),false);
            trial.credit(1,pair.robin(),null,"hit",12,true);
            trial.credit(22,pair.mira(),null,"heal",2,false);
            var outcome=trial.finish("dragon");
            assertFalse(outcome.records().get(pair.mira()).eligible());
            victory(c,outcome,1200);
            var escort=new Escort(UUID.randomUUID(),"guide",origin,2);
            assertFalse(escort.arrive(c,pair.mira(),escort.attempt(),"guide",origin,false,1300));
            assertFalse(escort.arrive(c,pair.mira(),escort.attempt(),"guide",new Point(13,10),true,1300));
            assertTrue(escort.arrive(c,pair.robin(),escort.attempt(),"guide",origin,true,1300));
            return event;
        });
    }

    /** @param db reopened storage
     * @param pair disconnected group
     * @param event repeated evidence
     * @throws SQLException on read failure */
    static void read(Database db,QuestProbe pair,Event event) throws SQLException {
        db.transaction(c->{
            for (var hero:Set.of(pair.robin(),pair.mira())) {
                apply(c,Set.of(hero),event);
                var run=open(c,hero,"shared");
                assertEquals(0,run.count("VISIT:mill"));
                assertEquals(1,run.count("VICTORY:dragon"));
                assertEquals(hero.equals(pair.robin())?1:0,run.count("ESCORT:guide"));
                assertEquals(1,open(c,hero,Conversations.FARM).counts().get("clue/VISIT:clue"));
            }
            return null;
        });
    }
}
