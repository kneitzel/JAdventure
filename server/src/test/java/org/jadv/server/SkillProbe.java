package org.jadv.server;

import de.jadventure.world.Party;
import java.time.Clock;
import java.util.UUID;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Race;

import static org.jadv.protocol.Wizard.*;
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
        var hero=accounts.heroes.create(user.id(),"Atem","human");
        var id=hero.id();
        var party=new Party(Clock.systemUTC(),accounts.possessions);
        party.enter(hero,HUMAN,null);
        party.abilities(id,accounts.skills.load(id,1000));
        party.abilities(id).adjust("Ausdauer",-30000,1000);
        var request=UUID.randomUUID();
        var action=data("action","cast","request",request.toString(),"selection",KEY);
        var preparing=accounts.skills.respond(party,id,action,1000);
        assertEquals("Atemholen",text(preparing,"preparing"));
        assertEquals(preparing,accounts.skills.respond(party,id,action,1000));
        for (int i=1;i<=8;i++) {
            party.tick();
            accounts.skills.step(party,id,1000+i*50,true,false);
        }
        assertEquals(110000,party.abilities(id).amount("Mana"));
        assertEquals(110000,party.stamina(id));
        assertTrue(accounts.skills.prior(id,request,KEY));
        return new Saved(hero,request);
    }

    /** @param db fresh pool
     * @param saved stored identity and request */
    static void read(Database db,Saved saved) {
        var accounts=new Accounts(db);
        var hero=saved.hero;
        var id=hero.id();
        var party=new Party(Clock.systemUTC(),accounts.possessions);
        party.enter(hero,HUMAN,null);
        party.abilities(id,accounts.skills.load(id,2000));
        var request=data("action","cast","request",saved.request.toString(),"selection",KEY);
        var answer=accounts.skills.respond(party,id,request,2000);
        assertEquals("Bereits ausgeführt",text(answer,"message"));
        assertEquals(4400,number(rows(answer,"skills").getFirst(),"wait"));
        assertThrows(IllegalArgumentException.class,()->accounts.skills.prior(id,saved.request,"wrong"));
        assertEquals(110000,party.abilities(id).amount("Mana"));
        assertEquals(110000,party.stamina(id));
    }
}
