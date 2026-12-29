package org.jadv.server.quest;

import java.sql.SQLException;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Inspect the final private wire projection with independent outcomes. */
final class BookProbe {
    /** Test functions. */
    private BookProbe() {}

    /** @param db server
     * @param pair personal histories
     * @throws SQLException on read failure */
    static void run(Database db,QuestProbe pair) throws SQLException {
        db.transaction(c->{
            var robin=QuestBook.read(c,pair.robin(),Delivery.DAY+90000,0);
            var mira=QuestBook.read(c,pair.mira(),Delivery.DAY+90000,0);
            assertTrue(robin.toString().contains("Brief"));
            assertFalse(mira.toString().contains("Brief"));
            assertTrue(robin.toString().contains("Lieferfrist"));
            assertTrue(text(robin,"factions").contains("50 Kupfer"));
            assertFalse(text(mira,"factions").contains("Fahndung"));
            assertFalse(robin.toString().contains(pair.mira().toString()));
            for (var body:java.util.List.of(robin,mira)) {
                assertEquals(java.util.Set.of("chapters","daily","factions","warrants","page","more"),body.getFieldsMap().keySet());
                for (var row:rows(body,"chapters")) {
                    boolean open=!text(row,"phase").equals("closed");
                    assertEquals(open?java.util.Set.of("run","story","label","phase","coins","revision","pinned","pinLabel")
                            :java.util.Set.of("run","story","label","phase","coins","revision"),row.getFieldsMap().keySet());
                    if (open) {
                        var pin=row.getFieldsOrThrow("pinned");
                        assertTrue(pin.hasBoolValue());
                        assertFalse(pin.getBoolValue());
                        assertFalse(text(row,"pinLabel").isBlank());
                    }
                }
            }
            var savepoint=c.setSavepoint();
            try {
                for (int i=0;i<=QuestBook.PAGE;i++) {
                    var daily=Quests.accept(c,pair.mira(),Delivery.DAILY,java.util.UUID.randomUUID(),
                            Conditions.Status.PASSED,Delivery.DAY*(i+3));
                    Quests.save(c,daily.end(Quests.Status.ABANDONED));
                }
                var expired=Quests.accept(c,pair.mira(),Delivery.DAILY,java.util.UUID.randomUUID(),
                        Conditions.Status.PASSED,Delivery.DAY);
                var front=QuestBook.read(c,pair.mira(),Delivery.DAY+90000,0);
                assertTrue(front.getFieldsOrThrow("more").getBoolValue());
                var back=QuestBook.read(c,pair.mira(),Delivery.DAY+90000,1);
                var closed=rows(front,"chapters").stream().filter(q->text(q,"phase").equals("closed"))
                        .map(q->text(q,"run")).toList();
                assertEquals(QuestBook.PAGE,closed.size());
                assertTrue(rows(back,"chapters").stream().anyMatch(q->text(q,"phase").equals("closed")));
                assertFalse(rows(back,"chapters").stream().anyMatch(q->closed.contains(text(q,"run"))));
                assertTrue(rows(back,"chapters").stream().anyMatch(q->text(q,"run").equals(expired.id().toString())));
                assertEquals("yes",text(front,"daily"));
                assertEquals(text(front,"daily"),text(back,"daily"));
            } finally { c.rollback(savepoint); }
            return null;
        });
    }
}
