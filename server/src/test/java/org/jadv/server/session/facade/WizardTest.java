package org.jadv.server.session.facade;

import java.nio.file.Path;
import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Per-operation authorisation and independent full terrain stream. */
@Tag("JADV-39")
@Tag("JADV-59")
final class WizardTest {
    /** Created by JUnit. */
    WizardTest() {}

    /** @param temp disposable account database
     * @throws Exception on wire or database failure
     */
    @Test void access(@TempDir Path temp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("test").toString(),
                "JADV_ACCOUNT_LEVEL","grenzland"));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            var service=new Sessions(accounts);
            var enable=data("action","enable");
            var list=data("action","inspect","offset",0);
            for (String name:new String[]{"Operator","Ordinary","Wizard"}) {
                var account=accounts.create(name,"test-wizard-password",false,name.equals("Operator"),name.equals("Wizard"));
                var token=service.login(name,"test-wizard-password",false).token();
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,enable));
                var hero=accounts.getHeroes().create(account.id(),name+"Hero","human");
                service.roster(token,"enter",Roster.command("","",hero.id()).choose("mage"));
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,list));
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,data("action","studio","mode","read")));
                if (!account.wizard()) {
                    assertThrows(IllegalArgumentException.class,()->service.wizard(token,enable));
                    denied(service,token);
                    continue;
                }
                var baseline=AccountPacket.command(1,"frame","","","","");
                var before=service.play(token,baseline,new Updates());
                assertEquals(4096,index(service.wizard(token,enable),"width"));
                assertTrue(rows(service.wizard(token,data("action","studio","mode","read")),"entries").isEmpty());
                var overview=rows(service.wizard(token,list),"rows");
                assertEquals(3,overview.stream().filter(r->text(r,"kind").equals("player")).count());
                assertTrue(overview.stream().anyMatch(r->text(r,"key").equals("dragon")));
                assertFalse(before.frame().actors().stream().anyMatch(actor->actor.x()>100));
                int total=0;
                for (int y=0;y<4096;y+=256) for (int x=0;x<4096;x+=256) {
                    var region=service.wizard(token,data("action","region","x",x,"y",y));
                    var message=AccountPacket.command(1,"wizard","","","","").special(region);
                    String cells=text(AccountPacket.decode(message.encode(),true).special(),"cells");
                    assertEquals(65536,cells.length());
                    assertEquals(Frontier.terrain(x,y),cells.charAt(0));
                    assertFalse(cells.contains("?"));
                    total+=cells.length();
                }
                assertEquals(4096*4096,total);
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,data("action","region","x",-1,"y",0)));
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,data("action","region","x",1.5,"y",0)));
                service.wizard(token,data("action","disable"));
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,list));
                assertEquals(before.patch(),service.play(token,baseline,new Updates()).patch());
                service.wizard(token,enable);
                var web=service.login("Operator","test-wizard-password",true).token();
                service.flags(web,account.id(),true,false,false);
                denied(service,token);
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,list));
                service.flags(web,account.id(),true,false,true);
                assertThrows(IllegalArgumentException.class,()->service.wizard(token,list));
                service.wizard(token,enable);
                service.lost(token);
                var next=service.resume(token).token();
                assertThrows(IllegalArgumentException.class,()->service.wizard(next,list));
                service.wizard(next,enable);
                service.flags(web,account.id(),false,false,true);
                assertThrows(SecurityException.class,()->service.wizard(next,list));
            }
        } finally { db.release(); }
    }

    /**
     * @param service running world
     * @param token authenticated player without special rights
     */
    private static void denied(Sessions service,String token) {
        for (String action:new String[]{"teleport","relocate","createItem","moveItem","changeItem","removeItem","refill","upload","define","palette","editHistory","editApply","editCheck","editScope"}) {
            var failure=assertThrows(IllegalArgumentException.class,()->service.wizard(token,
                    data("action",action,"key","dragon","type","sword","x",19,"y",15)));
            assertEquals("Magierzugriff verweigert.",failure.getMessage());
        }
    }

    /** @throws Exception on lost resource command discriminator */
    @Test @Tag("JADV-64") void resourceHeader() throws Exception {
        var query=AccountPacket.command(1,"resource","","","","").special(data("action","definition","symbol",57344));
        assertEquals("resource",AccountPacket.decode(query.encode()).operation());
    }
}
