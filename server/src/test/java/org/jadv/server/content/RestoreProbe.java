package org.jadv.server.content;

import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.QuestProbe;

import static org.junit.jupiter.api.Assertions.*;

/** Simulate a broken backup inside a transaction, without persisting the damage. */
public final class RestoreProbe {
    /** Test functions. */
    private RestoreProbe() {}

    /** @param db server
     * @throws Exception on storage failure */
    public static void run(Database db) throws Exception {
        db.transaction(c->{ Releases.verify(c); return null; });
        var bad=assertThrows(IllegalStateException.class,()->db.transaction(c->{
            try (var sql=c.createStatement()) { assertEquals(1,sql.executeUpdate("DELETE FROM game_world.release_history WHERE revision=2")); }
            Releases.verify(c);
            return null;
        }));
        assertTrue(bad.getMessage().contains("Paket 2"));
        var latest=assertThrows(IllegalStateException.class,()->db.transaction(c->{
            try (var sql=c.createStatement()) { assertEquals(1,sql.executeUpdate("DELETE FROM game_world.release_history WHERE revision=3")); }
            Releases.verify(c);
            return null;
        }));
        assertTrue(latest.getMessage().contains("Fehlendes Paket"));
        assertThrows(IllegalStateException.class,()->db.transaction(c->{
            try (var sql=c.prepareStatement("UPDATE game_world.story SET content=? WHERE story=? AND edition=3")) {
                sql.setString(1,CatalogStore.encode(QuestProbe.story(3)));
                sql.setString(2,Conversations.FARM);
                assertEquals(1,sql.executeUpdate());
            }
            Releases.verify(c);
            return null;
        }));
        db.transaction(c->{ Releases.verify(c); assertEquals(3,Releases.get(c,-1).revision()); return null; });
    }
}
