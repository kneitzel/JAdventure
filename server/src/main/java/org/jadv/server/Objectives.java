package org.jadv.server;

import de.jadventure.world.Participation;
import org.jadv.protocol.Point;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Consume verified events in the transaction of the source. Never replay a group lookup after a commit. */
final class Objectives {
    /** Server evidence only. */
    enum Kind { VISIT, GATHER, ESCORT, ACTION, VICTORY, DELIVER }
    /** @param key stable cause
     * @param kind source
     * @param target checked definition key
     * @param amount effective quantity
     * @param at effective time */
    record Event(UUID key,Kind kind,String target,int amount,long at) {
        /** Require actual positive credit. */
        Event {
            if (key==null || target.isBlank() || amount<=0) throw new IllegalArgumentException("Nachweis");
        }
    }

    /** @param attempt active escort identity
     * @param placement verified companion
     * @param destination required area centre
     * @param radius inclusive arrival distance */
    record Escort(UUID attempt,String placement,Point destination,double radius) {
        /** @param c event transaction
         * @param owner active participant
         * @param actual current attempt
         * @param companion actual placement
         * @param position observed position
         * @param alive current life state
         * @param now effective time
         * @return valid arrival
         * @throws SQLException on write failure */
        boolean arrive(Connection c,UUID owner,UUID actual,String companion,Point position,boolean alive,long now) throws SQLException {
            if (!alive || !attempt.equals(actual) || !placement.equals(companion)
                    || !(Math.hypot(position.x()-destination.x(),position.y()-destination.y())<=radius)) return false;
            apply(c,Set.of(owner),new Event(attempt,Kind.ESCORT,placement,1,now));
            return true;
        }
    }

    /** Evidence operations only. */
    private Objectives() {}

    /** @param origin original event location
     * @param member current location
     * @return inclusive shared radius */
    static boolean within(Point origin,Point member) {
        double x=origin.x()-member.x(),y=origin.y()-member.y();
        return x*x+y*y<=900;
    }

    /** @param hero verified finder
     * @param groups membership authority
     * @param worlds current instances
     * @return connected characters present at the discovery */
    static Set<UUID> witnesses(UUID hero,Groups groups,Worlds worlds) {
        var result=new HashSet<UUID>();
        result.add(hero);
        var group=groups.view(hero);
        var area=worlds.party(hero);
        if (group!=null) for (var member:group.members()) {
            var id=member.actor().id();
            if (member.connected() && !member.reserved() && worlds.party(id)==area && area.living(id)
                    && within(area.point(hero),area.point(id))) result.add(id);
        }
        return Set.copyOf(result);
    }

    /** @param c settlement transaction
     * @param victory sealed effective credits
     * @param now settlement time
     * @throws SQLException on write failure */
    static void victory(Connection c,Participation.Victory victory,long now) throws SQLException {
        var actors=new HashSet<UUID>();
        for (var actor:victory.records().values()) if (actor.first()>=0 && !actor.fled()) actors.add(actor.actor());
        apply(c,actors,new Event(victory.attempt(),Kind.VICTORY,victory.enemy(),1,now));
    }

    /** @param c originating transaction
     * @param actors immutable snapshot
     * @param event verified evidence
     * @throws SQLException on persistence failure */
    static void apply(Connection c,Set<UUID> actors,Event event) throws SQLException {
        for (var actor:actors.stream().sorted().toList()) {
            try (var find=c.prepareStatement("""
                    SELECT content FROM game_world.quest WHERE hero_id=? AND status='ACTIVE'
                    ORDER BY id FOR UPDATE
                    """)) {
                find.setObject(1,actor);
                try (var rows=find.executeQuery()) {
                    while (rows.next()) advance(c,CatalogStore.decode(rows.getString(1),Quests.Run.class),event);
                }
            }
        }
    }

    /** @param c current transaction
     * @param run original active section
     * @param event evidence
     * @throws SQLException on write failure */
    private static void advance(Connection c,Quests.Run run,Event event) throws SQLException {
        if (run.deadline()>0 && event.at>=run.deadline()) return;
        String task=event.kind.name()+":"+event.target;
        var counts=new HashMap<>(run.counts());
        for (var entry:run.current().tasks().entrySet()) {
            String name=entry.getKey();
            boolean legacy=run.definition().id().equals(Conversations.FARM) && run.definition().edition()<3
                    && name.equals(event.target) && (task.equals("DELIVER:letter") || task.equals("VISIT:help"));
            if (!legacy && !name.equals(task) && !name.startsWith(task+"#")) continue;
            int value=(int)Math.min(entry.getValue(),(long)run.count(name)+event.amount);
            counts.put(run.phase()+"/"+name,value);
        }
        if (counts.equals(run.counts())) return;
        try (var prior=c.prepareStatement("SELECT content FROM game_world.quest_event WHERE run_id=? AND cause=?")) {
            prior.setObject(1,run.id());
            prior.setObject(2,event.key);
            try (var row=prior.executeQuery()) { if (row.next()) return; }
        }
        var result=new Quests.Run(run.id(),run.hero(),run.definition(),run.phase(),run.status(),run.revision()+1,
                run.deadline(),counts,run.answers()).ready();
        if (result.achieved() && result.current().choices().keySet().equals(Set.of("next"))) {
            result=new Quests.Run(run.id(),run.hero(),run.definition(),result.current().choices().get("next"),
                    run.status(),result.revision(),run.deadline(),counts,run.answers()).ready();
        }
        try (var put=c.prepareStatement("INSERT INTO game_world.quest_event VALUES(?,?,?)")) {
            put.setObject(1,run.id());
            put.setObject(2,event.key);
            put.setString(3,CatalogStore.encode(event));
            put.executeUpdate();
        }
        Quests.save(c,result);
    }
}
