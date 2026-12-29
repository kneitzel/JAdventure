package org.jadv.server.social;

import java.util.Map;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.config.AuditPolicy.Channel;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated audit storage and controlled retention on both database profiles. */
public final class ChatProbe {
    /** Test utility. */
    private ChatProbe() {}

    /** @param db disposable store
     * @throws Exception on database failure */
    public static void exercise(Database db) throws Exception {
        var admin=UUID.randomUUID();
        var actor=UUID.randomUUID();
        var off=new ChatAudit(db,Map.of());
        var line=new Chat.Line(10,actor,"Mira",Channel.SAY,"Lichtung",null);
        off.record(line,1);
        assertTrue(off.inspect(admin,"Test",0,100,100).isEmpty());
        var audit=new ChatAudit(db,Map.of("JADV_CHAT_SAY","CONTENT","JADV_CHAT_GROUP","META"));
        assertTrue(audit.notice().contains("Text 7 Tage"));
        audit.record(line,1);
        audit.record(new Chat.Line(11,actor,"Mira",Channel.GROUP,"privat",UUID.randomUUID()),2);
        assertThrows(IllegalArgumentException.class,()->audit.inspect(admin," ",0,100,100));
        assertThrows(IllegalArgumentException.class,()->audit.inspect(admin,"Test",0,86_400_001,100));
        var entries=audit.inspect(admin,"Test",0,100,100);
        assertEquals(2,entries.size());
        assertEquals("Lichtung",entries.getFirst().body());
        assertNull(entries.getLast().body());
        long day=86_400_000;
        assertNull(audit.inspect(admin,"Test",0,100,10+7*day).getFirst().body());
        audit.purge(11+7*day);
        db.transaction(c->{
            try (var sql=c.createStatement()) {
                try (var rows=sql.executeQuery("SELECT COUNT(body) FROM accounts.chat_record")) {
                    assertTrue(rows.next());
                    assertEquals(0,rows.getInt(1));
                }
                try (var rows=sql.executeQuery("SELECT COUNT(*) FROM accounts.chat_access")) {
                    assertTrue(rows.next());
                    assertEquals(3,rows.getInt(1));
                }
            }
            return null;
        });
        audit.purge(11+14*day);
        assertTrue(audit.inspect(admin,"Test",0,100,10).isEmpty());
        for (int i=0;i<101;i++) audit.record(line,1);
        var page=audit.inspect(admin,"Test",0,100,100);
        assertEquals(100,page.size());
        var last=page.getLast();
        var more=audit.inspect(admin,"Test",0,100,100,last.at()+"/"+last.id());
        assertEquals(1,more.size());
        assertFalse(page.contains(more.getFirst()));
    }
}
