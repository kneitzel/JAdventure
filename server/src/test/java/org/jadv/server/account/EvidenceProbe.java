package org.jadv.server.account;

import de.jadventure.world.combat.model.Participation;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.operations.Evidence;
import org.jadv.server.quest.Delivery;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.social.ChatProbe;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Bound corrections and timed deletion against a real wallet. */
public final class EvidenceProbe {
    /** Test functions. */
    private EvidenceProbe() {}

    /** @param db server
     * @throws Exception on persistence failure */
    public static void run(Database db) throws Exception {
        var a=new Accounts(db);
        var admin=a.create("recorder","evidence-test-only",false,true,false);
        var wizard=a.create("painter","evidence-test-only",false,false,true);
        var id=a.getHeroes().create(wizard.id(),"Stefan","human","paladin").id();
        var service=new Evidence(db,Map.of("JADV_OPERATION_DAYS","2","JADV_DIAGNOSTIC_DAYS","1"));
        assertThrows(IllegalArgumentException.class,()->new Evidence(db,Map.of("JADV_OPERATION_DAYS","0")));
        var game=new Sessions(a);
        var token=game.login(wizard.login(),"evidence-test-only",true).token();
        assertThrows(SecurityException.class,()->game.reviewReward(token,Map.of()));
        assertThrows(SecurityException.class,()->game.chatRecords(token,"Fall 5",0,10));
        var form=new java.util.HashMap<String,String>();
        form.put("hero",id.toString());
        for (int i=0;i<2;i++) {
            var trial=new Participation(UUID.randomUUID(),false);
            trial.credit(1,id,null,"damage",1,true);
            var outcome=trial.finish("dragon");
            a.getRewards().book(outcome,1000);
            form.put("attempt",outcome.attempt().toString());
            form.remove("approval");
            form.remove("reason");
            assertThrows(IllegalArgumentException.class,()->service.review(admin.id(),form,1100));
            form.put("reason","Fall 5");
            assertThrows(SecurityException.class,()->service.review(wizard.id(),form,1200));
            String preview=service.review(admin.id(),form,1300);
            assertTrue(preview.contains("101 → 0"),preview);
            form.put("approval",preview.substring(preview.length()-36));
            assertTrue(service.review(admin.id(),form,121300).startsWith("Veraltete"));
            form.remove("approval");
            preview=service.review(admin.id(),form,121301);
            form.put("approval",preview.substring(preview.length()-36));
            db.transaction(c->{ Rewards.money(c,id,1); return Rewards.money(c,id,-1); });
            assertTrue(service.review(admin.id(),form,121400).startsWith("Veraltete"));
            form.remove("approval");
            preview=service.review(admin.id(),form,121500);
            form.put("approval",preview.substring(preview.length()-36));
            if (i==1) {
                a.getRewards().respond(id,data("action","collect","item","all"),121550);
                assertTrue(service.review(admin.id(),form,121600).contains("Besitz"));
                assertEquals(101L,(long)db.transaction(c->Rewards.money(c,id,0)));
                break;
            }
            assertTrue(service.review(admin.id(),form,121600).startsWith("Gegengebucht"));
            service.purge(122000);
            service.purge(122000+2*Delivery.DAY);
            db.transaction(c->{
                try (var sql=c.createStatement();var row=sql.executeQuery("SELECT COUNT(*) FROM accounts.operation_log WHERE recorded<300000000")) {
                    assertTrue(row.next());
                    assertEquals(1,row.getInt(1));
                }
                return null;
            });
            assertFalse(a.getRewards().book(outcome,2000+2*Delivery.DAY).fresh());
            assertTrue(service.review(admin.id(),form,123000+2*Delivery.DAY).startsWith("Bereits"));
            assertEquals(0L,(long)db.transaction(c->Rewards.money(c,id,0)));
        }
        ChatProbe.exercise(db);
    }
}
