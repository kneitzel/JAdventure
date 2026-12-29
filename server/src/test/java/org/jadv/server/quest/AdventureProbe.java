package org.jadv.server.quest;

import de.jadventure.world.combat.model.Participation;
import java.util.List;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.crafting.TradesProbe;
import org.jadv.server.crafting.WorkshopProbe;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.quest.Quests.*;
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
        var request=request(a,hero,story,mode);
        var reply=Delivery.respond(a,hero,request,now);
        assertEquals(reply,Delivery.respond(a,hero,request,now+1));
    }

    /** @param a server
     * @param hero visitor
     * @param story story key
     * @param mode command
     * @return request for the current phase
     * @throws Exception on storage failure */
    private static com.google.protobuf.Struct request(Accounts a,UUID hero,String story,String mode) throws Exception {
        var run=a.getTalks().getDb().transaction(c->open(c,hero,story));
        return data("key",UUID.randomUUID().toString(),"story",story,"mode",mode,"run",run==null?"":run.id().toString());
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
        var smith=a.getHeroes().create(owner.id(),"Nele","human","warrior").id();
        var healer=a.getHeroes().create(owner.id(),"Greta","human","priest").id();
        var speaker=UUID.randomUUID();
        for (var id:List.of(smith,healer)) {
            var invalidadventure=request(a,id,Adventure.WATCH,"adventure");
            assertThrows(IllegalArgumentException.class,()->Delivery.respond(a,id,invalidadventure,1));
            for (String action:List.of("accept","clue",id.equals(smith)?"letter":"help"))
                a.getTalks().respond(id,speaker,TalkProbe.preview(a.getTalks(),id,speaker,action),150);
            if (id.equals(smith)) a.getRewards().respond(id,data("action","collect","item","all"),200);
            send(a,id,Conversations.FARM,id.equals(smith)?"deliver":"help",250);
            send(a,id,Conversations.FARM,"coins",300);
            assertEquals(2,db.transaction(c->Progress.read(c,id)).level());
            assertEquals(Adventure.WATCH,db.transaction(c->Adventure.offer(c,id)));
            send(a,id,Adventure.WATCH,"adventure",400);
            var invaliddeliver=request(a,id,Adventure.WATCH,"deliver");
            assertThrows(IllegalArgumentException.class,()->Delivery.respond(a,id,invaliddeliver,500));
        }
        forge(a,db,smith,500000);
        var ledger=new Participation(UUID.randomUUID(),false);
        var team=UUID.randomUUID();
        ledger.credit(1,smith,team,"damage",22,true);
        ledger.credit(40,healer,team,"heal",3,false);
        a.getRewards().book(ledger.finish("dragon"),560000);
        assertEquals("forge",db.transaction(c->open(c,healer,Adventure.WATCH)).phase());
        finish(a,db,smith,speaker,570000);
        forge(a,db,healer,620000);
        var second=new Participation(UUID.randomUUID(),false);
        second.credit(1,healer,null,"damage",22,true);
        a.getRewards().book(second.finish("dragon"),680000);
        finish(a,db,healer,speaker,690000);
    }

    /** Exercise gathering and forging independently for each quest branch.
     * @param a account services
     * @param db shared store
     * @param hero visitor
     * @param start simulated start time
     * @throws Exception on storage failure */
    private static void forge(Accounts a,Database db,UUID hero,long start) throws Exception {
        var jobs=new org.jadv.server.crafting.Trades(a.getDatabase(),a.getPossessions());
        jobs.respond(hero,TradesProbe.job("train","",UUID.randomUUID()),start);
        jobs.respond(hero,TradesProbe.job("study","shortsword",UUID.randomUUID()),start+10);
        long now=start+10000;
        for (String type:List.of("ore","wood","ore")) {
            UUID id=UUID.randomUUID();
            jobs.respond(hero,TradesProbe.job("start",type,id),now);
            jobs.respond(hero,TradesProbe.job("gather",type,id),now+2000);
            now+=12000;
        }
        var workshop=new org.jadv.server.crafting.Workshop(jobs);
        var forge=WorkshopProbe.start(workshop,hero,UUID.randomUUID(),1,"white","",start+50000);
        assertEquals("forge",db.transaction(c->open(c,hero,Adventure.WATCH)).phase());
        workshop.respond(hero,forge,start+52000);
        assertEquals("dragon",db.transaction(c->open(c,hero,Adventure.WATCH)).phase());
    }

    /** Exercise the last two settlements and verify a single completion.
     * @param a account services
     * @param db shared store
     * @param hero visitor
     * @param speaker personal dialogue contact
     * @param now simulated settlement time
     * @throws Exception on storage failure */
    private static void finish(Accounts a,Database db,UUID hero,UUID speaker,long now) throws Exception {
        send(a,hero,Adventure.WATCH,"coins",now);
        assertEquals(Adventure.HOME,db.transaction(c->Adventure.offer(c,hero)));
        send(a,hero,Adventure.HOME,"adventure",now+10000);
        a.getTalks().respond(hero,speaker,TalkProbe.preview(a.getTalks(),hero,speaker,"räuber"),160);
        send(a,hero,Adventure.HOME,"return",now+20000);
        send(a,hero,Adventure.HOME,"coins",now+30000);
        assertEquals("",db.transaction(c->Adventure.offer(c,hero)));
        var invalidadventure=request(a,hero,Adventure.HOME,"adventure");
        assertThrows(IllegalArgumentException.class,()->Delivery.respond(a,hero,invalidadventure,now+40000));
        assertEquals(Boolean.TRUE,db.transaction(c->completed(c,hero,Adventure.HOME)));
    }
}
