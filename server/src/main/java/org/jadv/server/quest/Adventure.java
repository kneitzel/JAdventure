package org.jadv.server.quest;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.content.model.Conditions;

import static org.jadv.server.quest.Quests.*;

/** Shared meadow landmarks, personal progress and a return to the neutral village. */
final class Adventure {
    /** First quest after either farmer route. */
    static final String WATCH="drachenwache";
    /** One return visit after the dragon. */
    static final String HOME="heimkehr";
    /** Definition functions only. */
    private Adventure() {}

    /** @param key selected village story
     * @return complete versioned path */
    static Definition story(String key) {
        return switch (key) {
            case WATCH -> new Definition(key,1,"Die Drachenwache","forge",Map.of(
                    "forge",new Phase("Schmiede ein Kurzschwert",Map.of("ACTION:white",1,"ACTION:green",1),1,Map.of("next","dragon")),
                    "dragon",new Phase("Hilf beim Sieg über den Drachen",Map.of("VICTORY:dragon",1),1,Map.of())),125,false);
            case HOME -> new Definition(key,1,"Heimkehr","return",Map.of(
                    "return",new Phase("Melde dich beim Bauern",Map.of("VISIT:return",1),1,Map.of())),30,false);
            default -> throw new IllegalArgumentException("Unbekannter Dorfauftrag");
        };
    }

    /** @param c current ledger transaction
     * @param hero visitor
     * @return next available task or empty string
     * @throws SQLException on read failure */
    static String offer(Connection c,UUID hero) throws SQLException {
        if (!completed(c,hero,Conversations.FARM)) return "";
        String key=completed(c,hero,WATCH)?HOME:WATCH;
        return completed(c,hero,key) || open(c,hero,key)!=null?"":key;
    }

    /** @param c current ledger transaction
     * @param hero visitor
     * @param key desired story
     * @param request client action
     * @return personal confirmation
     * @throws SQLException on write failure */
    static String take(Connection c,UUID hero,String key,UUID request) throws SQLException {
        if (key.isEmpty() || !offer(c,hero).equals(key)) throw new IllegalArgumentException("Voraussetzung fehlt");
        if (find(c,key,0)==null) publish(c,story(key));
        accept(c,hero,key,request,Conditions.Status.PASSED,0);
        return "Angenommen · "+story(key).title();
    }
}
