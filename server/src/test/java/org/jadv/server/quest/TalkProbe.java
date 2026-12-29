package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.social.Factions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two simultaneous conversations and invalidations of private approvals. */
public final class TalkProbe {
    /** Test functions. */
    private TalkProbe() {}

    /** @param service speaker authority
     * @param hero visitor
     * @param npc incarnation
     * @param id choice
     * @return matching approval */
    public static Struct preview(Conversations service,UUID hero,UUID npc,String id) {
        var menu=service.respond(hero,npc,data("mode","menu"),100);
        var step=service.respond(hero,npc,data("mode","preview","id",id,"key",text(menu,"key")),110);
        return data("mode","confirm","key",text(step,"key"));
    }

    /** @param db server
     * @param pair separate characters
     * @throws SQLException on read failure */
    static void run(Database db,QuestProbe pair) throws SQLException {
        var routes=Conversations.routes(java.util.Map.of("help","smith"));
        assertEquals(java.util.Set.of("help"),routes.keySet());
        assertTrue(routes.get("help").contains("Schmied"));
        assertTrue(Conversations.routes(java.util.Map.of("letter","unknown")).isEmpty());
        var chats=new Conversations(db);
        var a=pair.robin();
        var b=pair.mira();
        var npc=UUID.randomUUID();
        for (var hero:java.util.List.of(a,b)) chats.respond(hero,npc,preview(chats,hero,npc,"accept"),150);
        var clue=preview(chats,a,npc,"clue");
        chats.respond(a,npc,clue,160,()->java.util.Set.of(a,b));
        var one=preview(chats,a,npc,"letter");
        var two=preview(chats,b,npc,"help");
        var result=chats.respond(a,npc,one,200);
        assertEquals(result,new Conversations(db).respond(a,npc,one,210));
        assertEquals(result,new Conversations(db).respond(a,null,one,211));
        var receipt=data("mode","receipt","key",text(one,"key"));
        assertEquals(result,new Conversations(db).respond(a,null,receipt,211));
        assertEquals("absent",text(chats.respond(b,null,receipt,211),"state"));
        assertThrows(IllegalArgumentException.class,()->new Conversations(db).respond(b,null,one,211));
        chats.respond(b,npc,two,200);
        assertEquals("smith",db.transaction(c->Quests.open(c,a,Conversations.FARM)).phase());
        assertEquals("mill",db.transaction(c->Quests.open(c,b,Conversations.FARM)).phase());
        assertThrows(IllegalArgumentException.class,()->chats.respond(b,npc,one,220));
        var old=preview(chats,a,npc,"dorf");
        var open=chats.getMenus().get(a);
        assertEquals(result,chats.respond(a,npc,one,220));
        assertSame(open,chats.getMenus().get(a));
        assertThrows(IllegalArgumentException.class,()->chats.respond(a,UUID.randomUUID(),old,200));
        var away=preview(chats,a,npc,"dorf");
        assertThrows(IllegalArgumentException.class,()->chats.respond(a,null,away,200));
        assertThrows(IllegalArgumentException.class,()->chats.respond(a,npc,away,210));
        var stale=preview(chats,a,npc,"dorf");
        db.transaction(c->Factions.apply(c,a,UUID.randomUUID(),new Factions.Action("help",java.util.Map.of("dorf",20),"",""),120));
        assertThrows(IllegalArgumentException.class,()->chats.respond(a,npc,stale,200));
        assertThrows(IllegalArgumentException.class,()->chats.respond(a,npc,preview(chats,a,npc,"dorf"),30100));
        chats.respond(a,npc,preview(chats,a,npc,"dorf"),210);
        chats.respond(a,npc,preview(chats,a,npc,"räuber"),220);
        var state=db.transaction(c->Factions.read(c,a));
        assertEquals(20,state.get("dorf").points());
        assertNull(state.get("dorf").rank());
        assertEquals(Factions.Rank.ANWÄRTER,state.get("räuber").rank());
    }
}
