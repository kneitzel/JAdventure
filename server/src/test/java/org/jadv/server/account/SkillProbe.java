package org.jadv.server.account;

import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.server.adapter.jdbc.Database;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Confirm once and repeat after pool shutdown. */
final class SkillProbe {
    /** @param hero verified character
     * @param request original cast */
    record Saved(Hero hero,UUID request) {}

    /** Test utility. */
    private SkillProbe() {}

    /** Personal learned rank. */
    private static final String KEY="Erlernt/Atemholen/1";
    /** Test race. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** @param db disposable store
     * @return request for the restart test */
    static Saved write(Database db) {
        var accounts=new Accounts(db);
        var user=accounts.create("abilities","only-for-local-tests",false,false,false);
        var hero=accounts.getHeroes().create(user.id(),"Atem","human");
        var id=hero.id();
        var party=new Party(Clock.systemUTC(),accounts.getPossessions());
        party.enter(hero,HUMAN,null);
        party.abilities(id,accounts.getSkills().load(id,1000));
        party.abilities(id).adjust("Ausdauer",-30000,1000);
        var request=UUID.randomUUID();
        var action=data("action","cast","request",request.toString(),"selection",KEY);
        var saved=new Saved(hero,request);
        receipt(accounts,party,saved,KEY,"unknown");
        assertNull(party.abilities(id).pending());
        var preparing=accounts.getSkills().respond(party,id,action,1000);
        assertEquals("Atemholen",text(preparing,"preparing"));
        var cast=party.abilities(id).pending();
        receipt(accounts,party,saved,KEY,"pending");
        receipt(accounts,party,saved,"Erlernt/Atemholen/2","unknown");
        receipt(accounts,party,new Saved(hero,UUID.randomUUID()),KEY,"unknown");
        assertSame(cast,party.abilities(id).pending());
        assertEquals(preparing,accounts.getSkills().respond(party,id,action,1000));
        for (int i=1;i<=8;i++) {
            party.tick();
            accounts.getSkills().step(party,id,1000+i*50,true,false);
        }
        receipt(accounts,party,saved,KEY,"confirmed");
        receipt(accounts,party,saved,"Erlernt/Atemholen/2","unknown");
        var other=accounts.getHeroes().create(user.id(),"Zweit","human");
        party.enter(other,HUMAN,null);
        receipt(accounts,party,new Saved(other,request),KEY,"unknown");
        assertNull(party.abilities(id).pending());
        assertEquals(110000,party.abilities(id).amount("Mana"));
        assertEquals(110000,party.stamina(id));
        assertTrue(accounts.getSkills().prior(id,request,KEY));
        return saved;
    }

    /** Compare the entire private answer, including the original selection on a miss.
     * @param accounts isolated repositories
     * @param party current map
     * @param saved verified reader and requested invocation
     * @param selection exact rank and source under test
     * @param expected private result
     */
    private static void receipt(Accounts accounts,Party party,Saved saved,String selection,String expected) {
        String key=saved.request().toString();
        var query=data("action","skillReceipt","request",key,"selection",selection);
        assertEquals(data("request",key,"selection",selection,"result",expected),
                accounts.getSkills().receipt(party,saved.hero().id(),query));
    }

    /** @param db fresh pool
     * @param saved stored identity and request */
    static void read(Database db,Saved saved) {
        var accounts=new Accounts(db);
        var hero=saved.hero;
        var id=hero.id();
        var party=new Party(Clock.systemUTC(),accounts.getPossessions());
        party.enter(hero,HUMAN,null);
        party.abilities(id,accounts.getSkills().load(id,2000));
        receipt(accounts,party,saved,KEY,"confirmed");
        receipt(accounts,party,saved,KEY,"confirmed");
        assertNull(party.abilities(id).pending());
        var request=data("action","cast","request",saved.request.toString(),"selection",KEY);
        var answer=accounts.getSkills().respond(party,id,request,2000);
        assertEquals("Bereits ausgeführt",text(answer,"message"));
        assertEquals(4400,number(rows(answer,"skills").getFirst(),"wait"));
        assertThrows(IllegalArgumentException.class,()->accounts.getSkills().prior(id,saved.request,"wrong"));
        assertEquals(110000,party.abilities(id).amount("Mana"));
        assertEquals(110000,party.stamina(id));
    }
}
