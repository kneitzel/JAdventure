package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.*;

/** A bounded journal retains every authorized active pin while timed legacy runs leave that set. */
@Tag("JADV-191")
final class QuestBookPinTest {
    /** Created by JUnit. */
    QuestBookPinTest() {}

    /** @param temp disposable H2 directory @throws Exception on inconsistent quest storage */
    @Test void visiblePinLimitAndLegacyDeadline(@TempDir Path temp) throws Exception {
        var database=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("pins").toString()));
        database.initialize();
        try {
            var accounts=new Accounts(database);
            var account=accounts.create("pin-limits","pin-fixture-password",false,false,false);
            var hero=accounts.getHeroes().create(account.id(),"Lina","human","mage").id();
            database.transaction(c->{
                var pending=new ArrayList<UUID>();
                for (int i=0;i<QuestBook.PAGE+1;i++) pending.add(accept(c,hero,"open-"+i,0,false).id());
                var expiring=accept(c,hero,"expiring",11,false).id();
                var entitled=accept(c,hero,"ready",11,true).id();
                QuestBook.pin(c,hero,expiring,true,10);
                for (int i=0;i<QuestBook.PAGE-1;i++) QuestBook.pin(c,hero,pending.get(i),true,10);
                QuestBook.pin(c,hero,pending.getFirst(),true,10);
                var last=pending.getLast();
                var overflow=assertThrows(IllegalArgumentException.class,()->QuestBook.pin(c,hero,last,true,10));
                assertEquals("Höchstens 20 Aufgaben können angeheftet werden.",overflow.getMessage());
                assertEquals("Durchlauf nicht anheftbar.",assertThrows(IllegalArgumentException.class,
                        ()->QuestBook.pin(c,hero,expiring,true,11)).getMessage());
                QuestBook.pin(c,hero,last,true,11);
                var current=rows(QuestBook.read(c,hero,11,0),"chapters");
                assertTrue(chapter(current,last).getFieldsOrThrow("pinned").getBoolValue());
                assertFalse(chapter(current,expiring).containsFields("pinned"));
                assertFalse(chapter(current,expiring).containsFields("pinLabel"));
                assertEquals(QuestBook.PAGE,current.stream().filter(row->row.containsFields("pinned")
                        && row.getFieldsOrThrow("pinned").getBoolValue()).count());

                var closing=Quests.lockOpen(c,hero,pending.getFirst());
                Quests.save(c,closing.end(Quests.Status.ABANDONED));
                QuestBook.pin(c,hero,entitled,true,12);
                var after=rows(QuestBook.read(c,hero,12,0),"chapters");
                assertTrue(chapter(after,entitled).getFieldsOrThrow("pinned").getBoolValue());
                assertFalse(chapter(after,closing.id()).containsFields("pinned"));
                assertFalse(chapter(after,closing.id()).containsFields("pinLabel"));
                return null;
            });
        } finally { database.release(); }
    }

    /** @param rows verified personal chapters @param id exact fixture attempt @return its matching projection */
    private static Struct chapter(java.util.List<Struct> rows,UUID id) {
        return rows.stream().filter(row->text(row,"run").equals(id.toString())).findFirst().orElseThrow();
    }

    /** @param c disposable database transaction @param hero verified test character @param key legacy story ID
     * @param deadline effective deadline @param ready whether the assignment already grants a reward entitlement
     * @return ordinary accepted run @throws SQLException on write failure */
    private static Quests.Run accept(Connection c,UUID hero,String key,long deadline,boolean ready) throws SQLException {
        var tasks=ready?Map.<String,Integer>of():Map.of("VISIT:fixture",1);
        var story=new Quests.Definition(key,1,key,"work",Map.of("work",new Quests.Phase("Prüfziel",tasks,tasks.size(),Map.of())),0,false);
        Quests.publish(c,story);
        return Quests.accept(c,hero,key,UUID.randomUUID(),Conditions.Status.PASSED,deadline);
    }
}
