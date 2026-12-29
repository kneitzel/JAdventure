package org.jadv.server.character;

import java.util.List;
import java.util.UUID;
import org.jadv.protocol.model.Vocation;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Fifteen independent paths, no prerequisites from their own rewards. */
public final class AcademyProbe {
    /** Test functions. */
    private AcademyProbe() {}

    /** @param db server
     * @throws Exception on storage failure */
    public static void run(Database db) throws Exception {
        var a=new Accounts(db);
        var owner=a.create("academy","academy-test-only",false,false,false);
        int i=0;
        for (var job:Vocation.HUMAN) {
            var name=List.of("Aron","Bilma","Colm","Diana","Elias").get(i++);
            var hero=a.getHeroes().create(owner.id(),name,"human",job.key()).id();
            var first=job.paths().getFirst();
            assertThrows(IllegalArgumentException.class,()->a.getAcademy().respond(hero,job.key(),data("action","trial","path",first),0));
            var growth=a.getClasses().read(hero).advance(4500,Progress.DEFAULT);
            db.transaction(c->{ Progress.store(c,hero,growth); return null; });
            var initial=a.getPossessions().load().pieces();
            for (var path:job.paths()) {
                var moves=Academy.LESSONS.get(path).actions();
                var result=a.getAcademy().respond(hero,job.key(),data("action","trial","path",path),0);
                assertThrows(IllegalArgumentException.class,()->a.getAcademy().respond(hero,job.key(),
                        data("action","exercise","path",path,"key",a.getAcademy().getTrials().get(hero).id.toString(),"turn",0,"move",moves.getFirst()),999));
                for (int step=0;step<12 && result.containsFields("moves");step++) {
                    int choice=path.equals("Verteidiger")?(step<2?0:1):Math.min(step,moves.size()-1);
                    result=a.getAcademy().respond(hero,job.key(),data("action","exercise","path",path,"key",text(result,"key"),
                            "turn",step,"move",moves.get(choice)),1000L*(step+1));
                }
                assertEquals(path+" erlernt",text(result,"message"));
                var change=data("action","specialise","path",path);
                assertThrows(IllegalArgumentException.class,()->a.getClasses().respond(hero,job.key(),change,true));
                assertEquals(path,text(a.getClasses().respond(hero,job.key(),change,false),"current"));
                assertEquals(growth,a.getClasses().read(hero));
                assertEquals(initial,a.getPossessions().load().pieces());
            }
            assertEquals(3,db.transaction(c->Classes.path(c,hero)).learned().size());
            a.getAcademy().respond(hero,job.key(),data("action","gearSave","path",first),17000);
            a.getAcademy().respond(hero,job.key(),data("action","gearApply","path",first,"key",UUID.randomUUID().toString()),18000);
            assertEquals(initial.keySet(),a.getPossessions().load().pieces().keySet());
            assertEquals(0L,(long)db.transaction(c->Rewards.money(c,hero,0)));
        }
        var cast=new Academy.Trial("Arkanist",0);
        assertFalse(cast.step("Unterbrechen",1000));
        assertFalse(cast.step("Unterbrechen",2000));
        assertFalse(cast.step("Abwarten",3000));
        assertTrue(cast.step("Unterbrechen",4000));
        var late=new Academy.Trial("Verteidiger",0);
        assertFalse(late.step("Binden",1000));
        assertFalse(late.step("Binden",2000));
        for (int second=3;second<=11;second++) assertFalse(late.step("Schützen",second*1000L));
        assertTrue(late.step("Schützen",12000));
        var failed=new Academy.Trial("Verteidiger",0);
        for (int second=1;second<=4;second++) assertFalse(failed.step("Schützen",second*1000L));
        assertTrue(failed.partner<=0);
    }
}
