package org.jadv.server.social;

import de.jadventure.world.combat.model.Participation;
import java.time.Clock;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;

import static org.junit.jupiter.api.Assertions.*;

/** The groups consist of actual, separately persisted heroes. */
public final class ParticipationProbe {
    /** Test utility. */
    private ParticipationProbe() {}

    /** @param db disposable profile */
    public static void run(Database db) {
        var accounts=new Accounts(db);
        var groups=new Groups(Clock.systemUTC(),6);
        var actors=new java.util.ArrayList<Hero>();
        for (String name:new String[]{"Mona","Erik","Edna","Fred","Viktor","Hanna","Viola"}) {
            var owner=accounts.create("loot"+name,"test-loot-only",false,false,false);
            var hero=accounts.getHeroes().create(owner.id(),name,"human");
            groups.enter(hero);
            actors.add(hero);
        }
        var a=actors.get(0).id();
        var healer=actors.get(1).id();
        var b=actors.get(2).id();
        var dismissed=actors.get(3).id();
        var late=actors.get(4).id();
        var fled=actors.get(5).id();
        var spectator=actors.get(6).id();
        join(groups,a,healer);
        join(groups,b,dismissed);
        join(groups,a,fled);
        join(groups,a,spectator);
        var ledger=new Participation(UUID.randomUUID(),false);
        for (var member:actors) ledger.member(0,member.id(),groups.identity(member.id()));
        groups.admitted=(actor,circle)->ledger.member(33,actor,circle);
        ledger.credit(0,late,null,"damage",0,true);
        ledger.credit(10,a,groups.identity(a),"damage",1,true);
        assertFalse(ledger.locked(29,late));
        ledger.credit(29,b,groups.identity(b),"damage",2,true);
        ledger.credit(30,late,null,"damage",200,true);
        assertTrue(ledger.locked(30,late));
        assertFalse(ledger.locked(30,b));
        ledger.credit(31,healer,groups.identity(healer),"heal",1,false);
        ledger.death(healer);
        var original=groups.identity(dismissed);
        ledger.credit(32,dismissed,original,"absorb",10,false);
        groups.lead(b,"remove",dismissed);
        join(groups,a,dismissed);
        ledger.credit(34,dismissed,groups.identity(a),"control",1,true);
        groups.leave(dismissed);
        ledger.credit(35,fled,groups.identity(fled),"damage",2,true);
        ledger.abandon(fled);
        groups.lost(healer);
        var result=ledger.finish("dragon");
        assertEquals(4,result.records().values().stream().filter(Participation.Record::eligible).count());
        assertTrue(result.records().get(healer).died());
        assertTrue(result.records().get(healer).eligible());
        assertTrue(result.records().get(dismissed).eligible());
        assertEquals(original,result.records().get(dismissed).circle());
        assertFalse(result.records().get(fled).eligible());
        assertFalse(result.records().get(spectator).eligible());
        assertFalse(result.records().get(late).eligible());
        var open=new Participation(UUID.randomUUID(),true);
        open.credit(0,a,groups.identity(a),"damage",1,true);
        open.credit(1000,late,null,"damage",1,true);
        assertTrue(open.finish("dragon").records().get(late).eligible());
        var reset=new Participation(UUID.randomUUID(),false);
        assertTrue(reset.finish("dragon").records().isEmpty());
        assertNotEquals(result.attempt(),reset.finish("dragon").attempt());
    }

    /** @param groups live authority
     * @param sponsor group leader
     * @param hero applicant */
    private static void join(Groups groups,UUID sponsor,UUID hero) {
        var invitation=groups.propose(sponsor,hero,false);
        groups.decide(hero,invitation.id(),true);
    }
}
