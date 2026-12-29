package org.jadv.server.social;

import com.google.protobuf.Struct;
import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.jadv.server.inventory.Possessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Live communication over an actual spatial and membership authority. */
@Tag("JADV-86")
final class ChatTest {
    /** Content retention only constrains channels that record text. */
    @Test void retention() {
        assertDoesNotThrow(()->new ChatAudit(null,Map.of("JADV_CHAT_META_DAYS","1")));
        assertDoesNotThrow(()->new ChatAudit(null,Map.of("JADV_CHAT_META_DAYS","1","JADV_CHAT_GROUP","META")));
        assertThrows(IllegalArgumentException.class,()->new ChatAudit(null,Map.of("JADV_CHAT_META_DAYS","1","JADV_CHAT_GROUP","CONTENT")));
    }

    /** Current test clock. */
    private long now;
    /** Controlled time. */
    private final Clock clock=new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    };

    /** Created by JUnit. */
    ChatTest() {}

    /** @param channel selected user channel
     * @param target addressed name
     * @return bounded message */
    private static Struct message(String channel,String target) {
        return data("action","chat","channel",channel,"name",target,"body","Wiese");
    }

    /** @param chat delivery service
     * @param id verified recipient
     * @return count on the actual wire projection */
    private static int received(Chat chat,UUID id) {
        return rows(chat.deliver(id,data()),"messages").size();
    }

    /** @param root isolated test directory */
    @Test void live(@TempDir Path root) {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",root.resolve("chat").toString()));
        try {
            db.initialize();
            var team=new Groups(clock,6);
            var party=new Party(clock,new Possessions(db),Frontier.ID,Frontier.create(),new Point(17.5,15),new Point(80,15));
            var chat=new Chat(clock,team,party,new ChatAudit(db,Map.of()));
            var a=UUID.randomUUID();
            var b=UUID.randomUUID();
            var c=UUID.randomUUID();
            var race=new Race("human","Mensch","",180,43,200,100,"human",true);
            for (var hero:java.util.List.of(new Hero(a,"Amber","human"),new Hero(b,"Boris","human"),new Hero(c,"Inga","human"))) {
                team.enter(hero);
                party.enter(hero,race,new Party.Location(Frontier.ID,new Point(hero.id()==a?17.5:hero.id()==b?37.5:37.51,15)));
            }
            assertEquals(37.5,party.point(b).x());
            chat.send(a,message("SAY",""));
            assertEquals(1,received(chat,a));
            assertEquals(1,received(chat,b));
            assertEquals(0,received(chat,c));
            assertEquals(0,received(chat,b));
            chat.send(b,data("action","ignore","name","STRASSE"));
            assertThrows(IllegalArgumentException.class,()->chat.send(b,data("action","typo","name","STRASSE")));
            chat.disconnect(b);
            assertTrue(chat.muted(b,"Straße"));
            chat.forget(b);
            assertFalse(chat.muted(b,"Straße"));
            chat.send(b,data("action","ignore","name","STRASSE"));
            chat.send(b,data("action","unignore","name","straße"));
            assertFalse(chat.muted(b,"STRASSE"));
            var invite=team.propose(a,b,false);
            team.decide(b,invite.id(),true);
            team.lost(a);
            chat.reward(a,"Belohnung");
            assertEquals(0,received(chat,b));
            team.resume(a);
            chat.reward(a,"Belohnung");
            assertEquals(1,received(chat,a));
            assertEquals(0,received(chat,b));
            chat.send(a,message("GROUP",""));
            assertEquals(1,received(chat,b));
            chat.send(a,message("GROUP",""));
            team.leave(b);
            assertEquals(0,received(chat,b));
            assertThrows(IllegalArgumentException.class,()->chat.send(a,message("GROUP","")));
            now=10000;
            chat.send(a,message("WHISPER","Bori"));
            assertEquals(0,received(chat,b));
            chat.send(a,message("WHISPER","Boris"));
            assertEquals(1,received(chat,b));
            chat.send(b,data("action","ignore","name","Amber"));
            chat.send(a,message("WHISPER","Boris"));
            assertEquals(0,received(chat,b));
            chat.system(b,"Status");
            assertEquals(1,received(chat,b));
            chat.send(b,data("action","unignore","name","Amber"));
            chat.send(a,message("WHISPER","Boris"));
            chat.disconnect(b);
            assertEquals(0,received(chat,b));
            team.lost(b);
            chat.send(a,message("WHISPER","Boris"));
            team.resume(b);
            assertEquals(0,received(chat,b));
            assertThrows(IllegalArgumentException.class,()->chat.send(a,message("WHISPER","Boris")));
            now+=10_000;
            assertThrows(IllegalArgumentException.class,()->chat.send(a,message("SYSTEM","")));
            assertThrows(IllegalArgumentException.class,()->chat.send(a,data("action","chat","channel","SAY",
                    "body","x".repeat(501),"name","")));
            chat.send(a,message("WHISPER","Boris"));
            assertEquals(1,received(chat,b));
        } finally { db.release(); }
    }
}
