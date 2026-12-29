package de.jadventure.world.encounter;

import de.jadventure.world.combat.model.Participation;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Boss encounter with deliberately skipped thresholds. */
@Tag("JADV-96")
final class EncounterTest {
    /** Created by JUnit. */
    EncounterTest() {}
    /** Public records must not retain an alias to mutable contribution totals. */
    @Test void frozenAmounts() {
        var input=new java.util.HashMap<String,Long>();
        input.put("damage",5L);
        var record=new Participation.Record(first,first,1,1,1,input,false,false);
        input.clear();
        assertEquals(5L,record.amounts().get("damage"));
    }

    /** First attacker. */
    private final UUID first=UUID.randomUUID();
    /** Uninvolved resident. */
    private final UUID guest=UUID.randomUUID();
    /** Level occupancy. */
    private final Set<UUID> all=Set.of(first,guest);
    /** Locked trial with one optional transition. */
    private final Encounter.Definition definition=new Encounter.Definition(true,300,List.of(
            new Encounter.Gate(75,true),new Encounter.Gate(50,false),new Encounter.Gate(25,true)));
    /** In-memory attempt. */
    private final Encounter fight=new Encounter(definition);

    /** Lock only after release, and never accept new residents while locked. */
    @Test void phases() {
        assertFalse(fight.attack(UUID.randomUUID(),all));
        assertTrue(fight.attack(first,all));
        var id=fight.id();
        assertTrue(fight.locked());
        assertEquals(all,fight.members());
        var late=UUID.randomUUID();
        assertFalse(fight.attack(late,Set.of(late)));
        assertFalse(fight.members().contains(late));
        assertEquals(List.of(1,3),fight.decide(1,20,100,all));
        assertTrue(fight.decide(2,90,100,all).isEmpty());
        assertTrue(fight.decide(3,10,100,all).isEmpty());
        assertFalse(fight.attack(guest,all));
        assertEquals(id,fight.id());
        fight.decide(4,0,100,Set.of());
        assertEquals(Encounter.Status.WON,fight.status());
        assertFalse(fight.locked());
    }

    /** Rescue restarts the grace interval. A fresh process has no invented victory. */
    @Test void reset() {
        fight.attack(first,all);
        var original=fight.id();
        fight.decide(10,30,100,Set.of());
        fight.decide(309,30,100,Set.of(first));
        fight.decide(310,30,100,Set.of());
        fight.decide(609,30,100,Set.of());
        assertTrue(fight.locked());
        var restarted=new Encounter(definition);
        assertEquals(Encounter.Status.READY,restarted.status());
        assertNull(restarted.id());
        fight.decide(610,30,100,Set.of());
        assertFalse(fight.locked());
        assertTrue(fight.members().isEmpty());
        assertTrue(fight.attack(first,all));
        assertNotEquals(original,fight.id());
    }

    /** No implicit participation from presence on the open map. */
    @Test void open() {
        var open=new Encounter(new Encounter.Definition(false,300,List.of()));
        open.attack(first,all);
        assertFalse(open.locked());
        assertEquals(Set.of(first),open.members());
        open.attack(guest,all);
        assertEquals(all,open.members());
    }

    /** Crossing all gates with the final hit still executes the required actions. */
    @Test void lethal() {
        fight.attack(first,all);
        assertEquals(List.of(1,3),fight.decide(1,0,100,Set.of()));
        assertEquals(Encounter.Status.WON,fight.status());
        assertTrue(fight.decide(2,0,100,all).isEmpty());
    }

    /** An earlier membership without overlap confers no right. */
    @Test void overlap() {
        var history=new Participation(UUID.randomUUID(),false);
        history.member(1,first,guest);
        history.member(2,first,null);
        history.credit(3,guest,guest,"damage",1,true);
        history.credit(4,first,null,"heal",1,false);
        assertFalse(history.finish("smith").records().get(first).eligible());
        history.member(5,first,guest);
        history.member(6,first,null);
        assertTrue(history.finish("smith").records().get(first).eligible());
    }

    /** A killing hit on the exact reset deadline wins even when nobody survives. */
    @Test void deadlineVictory() {
        fight.attack(first,all);
        fight.decide(1,10,100,Set.of());
        fight.decide(301,0,100,Set.of());
        assertEquals(Encounter.Status.WON,fight.status());
    }

    /** Departure before first contact is final. A last-instant contribution still has a circle. */
    @Test @Tag("JADV-99") void earlyFlight() {
        var history=new Participation(UUID.randomUUID(),false);
        var gone=UUID.randomUUID();
        var last=UUID.randomUUID();
        history.abandon(gone);
        history.credit(1,gone,null,"damage",1,true);
        history.credit(Long.MAX_VALUE,last,null,"damage",1,true);
        var records=history.finish("dragon").records();
        assertFalse(records.get(gone).eligible());
        assertTrue(records.get(last).eligible());
    }
}
