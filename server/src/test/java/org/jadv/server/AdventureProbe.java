package org.jadv.server;

import de.jadventure.world.Participation;
import java.util.List;
import java.util.UUID;
import static org.jadv.protocol.Wizard.*;
import static org.jadv.server.Quests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Ordinary characters complete both branches in the same store. */
final class AdventureProbe {
    /** Test functions. */
    private AdventureProbe() {}

    /** @param a server
     * @param hero visitor
     * @param story story key
     * @param mode command
     * @param now clock
     * @throws Exception on storage failure */
    private static void send(Accounts a,UUID hero,String story,String mode,long now) throws Exception {
        var run=a.talks.db.transaction(c->open(c,hero,story));
        var request=data("key",UUID.randomUUID().toString(),"story",story,"mode",mode,"run",run==null?"":run.id().toString());
        var reply=Delivery.respond(a,hero,request,now);
        assertEquals(reply,Delivery.respond(a,hero,request,now+1));
    }

    /** @param db disposable profile
     * @throws Exception on persistence failure */
    static void run(Database db) throws Exception {
        for (var mode:List.of("deliver","help")) {
            boolean letter=mode.equals("deliver");
            assertTrue(Delivery.contact(Conversations.FARM,mode,!letter,letter));
            assertFalse(Delivery.contact(Conversations.FARM,mode,letter,!letter));
            assertFalse(Delivery.contact(Conversations.FARM,mode,false,false));
        }
        assertFalse(Delivery.contact(Delivery.DAILY,"deliver",false,true));
        assertTrue(Delivery.contact(Conversations.FARM,"coins",false,true));
        var a=new Accounts(db);
        var owner=a.create("villagers","village-test-only",false,false,false);
        var smith=a.heroes.create(owner.id(),"Nele","human","warrior").id();
        var healer=a.heroes.create(owner.id(),"Greta","human","priest").id();
        var speaker=UUID.randomUUID();
        for (var id:List.of(smith,healer)) {
            assertThrows(IllegalArgumentException.class,()->send(a,id,Adventure.WATCH,"adventure",1));
            for (String action:List.of("accept","clue",id.equals(smith)?"letter":"help"))
                a.talks.respond(id,speaker,TalkProbe.preview(a.talks,id,speaker,action),150);
            if (id.equals(smith)) a.rewards.respond(id,data("action","collect","item","all"),200);
            send(a,id,Conversations.FARM,id.equals(smith)?"deliver":"help",250);
            send(a,id,Conversations.FARM,"coins",300);
            assertEquals(2,db.transaction(c->Progress.read(c,id)).level());
            assertEquals(Adventure.WATCH,db.transaction(c->Adventure.offer(c,id)));
            send(a,id,Adventure.WATCH,"adventure",400);
            assertThrows(IllegalArgumentException.class,()->send(a,id,Adventure.WATCH,"deliver",500));
        }
        var jobs=a.trades;
        jobs.respond(smith,TradesProbe.job("train","",UUID.randomUUID()),500000);
        jobs.respond(smith,TradesProbe.job("study","shortsword",UUID.randomUUID()),500010);
        long now=510000;
        for (String type:List.of("ore","wood","ore")) {
            UUID id=UUID.randomUUID();
            jobs.respond(smith,TradesProbe.job("start",type,id),now);
            jobs.respond(smith,TradesProbe.job("gather",type,id),now+2000);
            now+=12000;
        }
        var forge=WorkshopProbe.start(a.workshop,smith,UUID.randomUUID(),1,"white","",550000);
        assertEquals("forge",db.transaction(c->open(c,smith,Adventure.WATCH)).phase());
        a.workshop.respond(smith,forge,552000);
        assertEquals("dragon",db.transaction(c->open(c,smith,Adventure.WATCH)).phase());
        var ledger=new Participation(UUID.randomUUID(),false);
        var team=UUID.randomUUID();
        ledger.credit(1,smith,team,"damage",22,true);
        ledger.credit(40,healer,team,"heal",3,false);
        a.rewards.book(ledger.finish("dragon"),560000);
        assertEquals("forge",db.transaction(c->open(c,healer,Adventure.WATCH)).phase());
        send(a,smith,Adventure.WATCH,"coins",570000);
        assertEquals(Adventure.HOME,db.transaction(c->Adventure.offer(c,smith)));
        send(a,smith,Adventure.HOME,"adventure",580000);
        a.talks.respond(smith,speaker,TalkProbe.preview(a.talks,smith,speaker,"räuber"),160);
        send(a,smith,Adventure.HOME,"return",590000);
        send(a,smith,Adventure.HOME,"coins",600000);
        assertEquals("",db.transaction(c->Adventure.offer(c,smith)));
        assertThrows(IllegalArgumentException.class,()->send(a,smith,Adventure.HOME,"adventure",700000));
    }
}
