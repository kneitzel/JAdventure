package org.jadv.server.content;

import com.google.protobuf.Struct;
import java.util.TreeMap;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.Quests;
import org.jadv.server.session.facade.Sessions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.content.Releases.*;
import static org.junit.jupiter.api.Assertions.*;

/** Competing authors and personal binding across revisions. */
public final class ReleaseProbe {
    /** Utility operations. */
    private ReleaseProbe() {}

    /** @param base immutable starting point
     * @param field field to change
     * @param value new data
     * @return valid candidate */
    private static Sandbox.Bundle edit(Sandbox.Bundle base,String field,String value) {
        var config=new TreeMap<>(base.scenario().values());
        config.put(field,value);
        return new Sandbox.Bundle(base.origin(),base.revision(),base.definitions(),new Scenarios(config));
    }

    /** @param db isolated server
     * @throws Exception on storage failure */
    public static void run(Database db) throws Exception {
        var a=new Accounts(db);
        var left=a.create("leftauthor","release-test-only",false,true,true).id();
        var right=a.create("rightauthor","release-test-only",false,false,true).id();
        var one=a.getHeroes().create(left,"Alva","human").id();
        var two=a.getHeroes().create(right,"Bruno","human").id();
        var base=db.transaction(c->get(c,0));
        var story=Conversations.FARM;
        var old=db.transaction(c->Quests.accept(c,one,story,UUID.randomUUID(),Conditions.Status.PASSED,0));
        var first=db.transaction(c->publish(c,left,edit(base,"quest.copper","82"),10));
        assertEquals(1,first.revision());
        var combined=db.transaction(c->publish(c,right,edit(base,"trade.price","30"),11));
        assertEquals(2,combined.revision());
        assertEquals("82",combined.scenario().values().get("quest.copper"));
        assertEquals(combined,db.transaction(c->publish(c,right,edit(base,"trade.price","30"),12)));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(base,"quest.copper","96"),13)));
        assertEquals(75,old.definition().copper());
        var recent=db.transaction(c->Quests.accept(c,two,story,UUID.randomUUID(),Conditions.Status.PASSED,0));
        assertEquals(82,recent.definition().copper());
        for (String id:java.util.List.of("occupiedBridge","floorLocation","dialogue.speaker"))
            assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(combined,id,"missing"),14)));
        var sessions = new Sessions(a);
        String editor = open(sessions, "leftauthor", one);
        String withdrawn = open(sessions, "rightauthor", two);
        String administrator = sessions.login("leftauthor", "release-test-only", true).token();
        var original = command(sessions, withdrawn, "reload");
        assertEquals(2, index(original, "base"));
        var changed = command(sessions, withdrawn, "restore", "revision", "0");
        assertTrue(changed.getFieldsOrThrow("dirty").getBoolValue());
        assertTrue(command(sessions, withdrawn, "undo").getFieldsOrThrow("redo").getBoolValue());
        command(sessions, withdrawn, "redo");
        var firstPreview = command(sessions, withdrawn, "preview", "time", "4000", "seed", "19");
        assertEquals(firstPreview, command(sessions, withdrawn, "preview", "time", "4000", "seed", "19"));
        assertTrue(text(firstPreview, "message").contains("Kupfer"));
        assertEquals(combined, db.transaction(c -> get(c, -1)));

        sessions.flags(administrator, right, true, false, false);
        assertThrows(IllegalArgumentException.class, () -> command(sessions, withdrawn, "publish", "base", 2));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->publish(c,right,edit(combined,"trade.price","40"),15)));
        sessions.flags(administrator, right, true, false, true);
        assertThrows(IllegalArgumentException.class, () -> command(sessions, withdrawn, "export"));
        sessions.wizard(withdrawn, data("action", "enable"));
        assertFalse(command(sessions, withdrawn, "reload").getFieldsOrThrow("dirty").getBoolValue());
        assertFalse(command(sessions, withdrawn, "reload").getFieldsOrThrow("undo").getBoolValue());

        assertEquals(2, index(command(sessions, editor, "reload"), "base"));
        assertEquals(2, index(command(sessions, editor, "restore", "revision", "0"), "base"));
        assertTrue(text(command(sessions, editor, "publish", "base", 1), "message").startsWith("Fehler"));
        assertEquals(combined, db.transaction(c -> get(c, -1)));
        var receipt = command(sessions, editor, "publish", "base", 2);
        assertEquals(3, index(receipt, "base"));
        assertFalse(receipt.getFieldsOrThrow("undo").getBoolValue());
        db.transaction(c->{
            assertEquals(75,Quests.find(c,story,0).copper());
            assertEquals(old,Quests.open(c,one,story));
            assertEquals(recent,Quests.open(c,two,story));
            assertEquals(first,get(c,1));
            return null;
        });
    }
    /** Open the same privileged studio entry point used by the desktop.
     * @param sessions running isolated server
     * @param login test author
     * @param hero selected test character
     * @return authenticated game token
     */
    private static String open(Sessions sessions, String login, UUID hero) {
        String token = sessions.login(login, "release-test-only", false).token();
        sessions.roster(token, "enter", Roster.command("", "", hero).choose("mage"));
        sessions.wizard(token, data("action", "enable"));
        return token;
    }

    /** Dispatch a supported studio command through the actual wizard service.
     * @param sessions running isolated server
     * @param token author bound to an existing visit
     * @param mode studio operation
     * @param fields alternating additional field values
     * @return complete acknowledgement or validation result
     */
    private static Struct command(Sessions sessions, String token, String mode, Object... fields) {
        var request = new java.util.ArrayList<Object>(java.util.List.of("action", "studio", "mode", mode));
        request.addAll(java.util.List.of(fields));
        return sessions.wizard(token, data(request.toArray()));
    }
}
