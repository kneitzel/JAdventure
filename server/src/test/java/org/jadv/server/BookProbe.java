package org.jadv.server;

import java.sql.SQLException;
import static org.junit.jupiter.api.Assertions.*;
import static org.jadv.protocol.Wizard.*;

/** Inspect the final private wire projection with independent outcomes. */
final class BookProbe {
    /** Test functions. */
    private BookProbe() {}

    /** @param db server
     * @param pair personal histories
     * @throws SQLException on read failure */
    static void run(Database db,QuestProbe pair) throws SQLException {
        db.transaction(c->{
            var robin=QuestBook.read(c,pair.robin(),Delivery.DAY+90000);
            var mira=QuestBook.read(c,pair.mira(),Delivery.DAY+90000);
            assertTrue(robin.toString().contains("Brief"));
            assertFalse(mira.toString().contains("Brief"));
            assertTrue(robin.toString().contains("Lieferfrist"));
            assertTrue(text(robin,"factions").contains("50 Kupfer"));
            assertFalse(text(mira,"factions").contains("Fahndung"));
            assertFalse(robin.toString().contains(pair.mira().toString()));
            for (var body:java.util.List.of(robin,mira)) {
                assertEquals(java.util.Set.of("chapters","daily","factions","warrants"),body.getFieldsMap().keySet());
                for (var row:rows(body,"chapters")) assertEquals(java.util.Set.of("run","story","label","phase","coins"),
                        row.getFieldsMap().keySet());
            }
            return null;
        });
    }
}
