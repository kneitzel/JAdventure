package org.jadv.server.quest;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.reward.Rewards;

/** Personal victory finds and the separate, immovable holdings of a quest run. */
public final class QuestLoot {
    /** Access is always scoped to the caller's transaction. */
    private QuestLoot() {}

    /** @param id private claim identity and original pickup evidence
     * @param hero verified beneficiary of the victory @param attempt settled ordinary victory
     * @param run personal quest attempt @param objective exact authored objective key
     * @param item stable authored item @param units quantity rolled before pickup
     * @param label frozen visible item name */
    public record Find(UUID id,UUID hero,UUID attempt,UUID run,String objective,UUID item,int units,String label) {
        /** Require a complete private find before it can enter victory evidence. */
        public Find {
            Objects.requireNonNull(id);
            Objects.requireNonNull(hero);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(run);
            Objects.requireNonNull(item);
            if (objective.isBlank() || label.isBlank() || units<=0) throw new IllegalArgumentException("Questfund");
        }

        /** @return original personal quantity and the item label */
        public String name() { return units==1?label:units+" × "+label; }
    }

    /** @param c victory transaction holding the recipient @param hero authorized reward beneficiary
     * @param attempt unique victory @param source sealed NPC definition @param now transaction time
     * @param rng separate personal quest channel @return newly rolled claims, before actual pickup
     * @throws SQLException on unavailable quest state */
    public static List<Find> draw(Connection c,UUID hero,UUID attempt,UUID source,long now,RandomGenerator rng) throws SQLException {
        var result=new ArrayList<Find>();
        for (var run:Quests.lockActive(c,hero,now)) {
            var authored=run.definition().authored();
            if (authored==null) continue;
            for (var goal:authored.objectives()) {
                if (source.equals(goal.source()) && needs(run,goal))
                    result.add(new Find(UUID.randomUUID(),hero,attempt,run.id(),goal.key(),goal.item(),draw(goal,rng),goal.itemName()));
            }
        }
        return List.copyOf(result);
    }

    /** @param run current personal quest @param goal original authored objective
     * @return whether that objective still needs actual collection, independent of pending finds */
    static boolean needs(Quests.Run run,AuthoredDialogue.Objective goal) {
        return goal.kind()==AuthoredDialogue.ObjectiveKind.EXCLUSIVE && run.current().tasks().containsKey(goal.evidence())
                && run.count(goal.evidence())<goal.required();
    }

    /** @param goal checked authored distribution @param rng quest loot channel @return rolled quantity */
    private static int draw(AuthoredDialogue.Objective goal,RandomGenerator rng) {
        int mark=rng.nextInt(10_000);
        for (var quantity:goal.quantities()) {
            mark-=quantity.chanceBp();
            if (mark<0) return quantity.count();
        }
        throw new IllegalStateException("Unvollständiger Questwurf");
    }

    /** @param c original victory transaction @param find one checked and personally attributable result
     * @throws SQLException if the exact owner, victory and run cannot be recorded */
    public static void reserve(Connection c,Find find) throws SQLException {
        try (var insert=c.prepareStatement("""
                INSERT INTO game_world.quest_find(id,hero_id,attempt,run_id,objective,item_id,units,label)
                SELECT ?,hero_id,?,?,?,?,?,? FROM game_world.quest WHERE id=? AND hero_id=?
                """)) {
            insert.setObject(1,find.id());
            insert.setObject(2,find.attempt());
            insert.setObject(3,find.run());
            insert.setString(4,find.objective());
            insert.setObject(5,find.item());
            insert.setInt(6,find.units());
            insert.setString(7,find.label());
            insert.setObject(8,find.run());
            insert.setObject(9,find.hero());
            if (insert.executeUpdate()!=1) throw new SQLException("Questfund ohne eigenen Durchlauf","JA006");
        }
    }

    /** @param c authenticated transaction @param hero exact recipient @param now authoritative time
     * @param selection null for display, all for a batch, or the selected claim UUID
     * @param attempt optional original corpse selection @return bounded visible or selectable pending finds
     * @throws SQLException on read failure */
    public static List<Find> finds(Connection c,UUID hero,long now,String selection,UUID attempt) throws SQLException {
        boolean single=selection!=null && !selection.equals("all");
        String query="""
                SELECT f.id,f.attempt,f.run_id,f.objective,f.item_id,f.units,f.label FROM game_world.quest_find f
                JOIN game_world.quest q ON q.id=f.run_id AND q.hero_id=f.hero_id
                WHERE f.hero_id=? AND q.status='ACTIVE' AND (q.deadline=0 OR q.deadline>?)
                """+(single?" AND f.id=?":"")+(attempt==null?"":" AND f.attempt=?")+" ORDER BY f.id"
                +(single?"":selection==null?" FETCH FIRST 100 ROWS ONLY":" FETCH FIRST "+Rewards.BATCH_LIMIT+" ROWS ONLY");
        var result=new ArrayList<Find>();
        try (var sql=c.prepareStatement(query)) {
            sql.setObject(1,hero);
            sql.setLong(2,now);
            if (single) sql.setObject(3,UUID.fromString(selection));
            if (attempt!=null) sql.setObject(single?4:3,attempt);
            try (var rows=sql.executeQuery()) {
                while (rows.next()) result.add(new Find(rows.getObject(1,UUID.class),hero,rows.getObject(2,UUID.class),
                        rows.getObject(3,UUID.class),rows.getString(4),rows.getObject(5,UUID.class),rows.getInt(6),rows.getString(7)));
            }
        }
        return List.copyOf(result);
    }

    /** @param c pickup transaction already holding the owning figure
     * @param find selected private claim @param now authoritative time
     * @return units actually added independently of the ordinary pack
     * @throws SQLException on conflicting or unavailable proof */
    public static int take(Connection c,Find find,long now) throws SQLException {
        var run=Quests.lockActive(c,find.hero(),find.run(),now);
        if (run==null) return 0;
        var authored=run.definition().authored();
        var goal=authored==null?null:authored.objectives().stream().filter(candidate->candidate.key().equals(find.objective())
                && candidate.kind()==AuthoredDialogue.ObjectiveKind.EXCLUSIVE && candidate.item().equals(find.item())).findFirst().orElse(null);
        if (goal==null || !run.current().tasks().containsKey(goal.evidence())) throw new SQLException("Questfund widersprüchlich","JA006");
        int need=goal.required()-run.count(goal.evidence());
        if (need<=0) return 0;
        int amount=Math.min(need,find.units());
        try (var delete=c.prepareStatement("DELETE FROM game_world.quest_find WHERE id=? AND hero_id=? AND run_id=? AND objective=?")) {
            delete.setObject(1,find.id());
            delete.setObject(2,find.hero());
            delete.setObject(3,run.id());
            delete.setString(4,goal.key());
            if (delete.executeUpdate()!=1) return 0;
        }
        var held=units(c,run.id(),goal.key());
        if (held!=run.count(goal.evidence()) || !Objectives.creditExclusive(c,run,goal,find.id(),amount,now))
            throw new SQLException("Questbesitz widersprüchlich","JA006");
        store(c,find,held,held+amount);
        if (amount==need) purge(c,find);
        return amount;
    }

    /** @param c current transaction @param run exact personal attempt @param objective exact target
     * @return physically collected amount, without counting outstanding finds @throws SQLException on read failure */
    public static int units(Connection c,UUID run,String objective) throws SQLException {
        try (var query=c.prepareStatement("SELECT units FROM game_world.quest_piece WHERE run_id=? AND objective=?")) {
            query.setObject(1,run);
            query.setString(2,objective);
            try (var row=query.executeQuery()) { return row.next()?row.getInt(1):0; }
        }
    }

    /** @param c current transaction @param run exact personal attempt @param objective exact target
     * @return total offered units, independent of any display ceiling @throws SQLException on read failure */
    public static long pending(Connection c,UUID run,String objective) throws SQLException {
        try (var query=c.prepareStatement("SELECT SUM(units) FROM game_world.quest_find WHERE run_id=? AND objective=?")) {
            query.setObject(1,run);
            query.setString(2,objective);
            try (var row=query.executeQuery()) { row.next(); return row.getLong(1); }
        }
    }

    /** Verify the actual exclusive goals before consuming the completed run's holdings.
     * @param c terminal transaction holding the exact run @param run verified ready attempt
     * @throws SQLException on unavailable storage @throws IllegalArgumentException on insufficient held pieces */
    static void consume(Connection c,Quests.Run run) throws SQLException {
        try (var query=c.prepareStatement("SELECT item_id,units FROM game_world.quest_piece WHERE run_id=? AND objective=?")) {
            for (var goal:run.definition().authored().objectives()) {
                if (goal.kind()!=AuthoredDialogue.ObjectiveKind.EXCLUSIVE) continue;
                query.setObject(1,run.id());
                query.setString(2,goal.key());
                try (var row=query.executeQuery()) {
                    if (!row.next() || !goal.item().equals(row.getObject(1,UUID.class)) || row.getInt(2)!=goal.required())
                        throw new IllegalArgumentException("Passendes Queststück fehlt.");
                }
            }
        }
        clear(c,run);
    }

    /** @param c terminal transaction holding the exact run @param run attempt whose holdings and outstanding finds must end
     * @throws SQLException on write failure */
    static void clear(Connection c,Quests.Run run) throws SQLException {
        try (var held=c.prepareStatement("DELETE FROM game_world.quest_piece WHERE run_id=?");
             var pending=c.prepareStatement("DELETE FROM game_world.quest_find WHERE run_id=? AND hero_id=?")) {
            held.setObject(1,run.id());
            held.executeUpdate();
            pending.setObject(1,run.id());
            pending.setObject(2,run.hero());
            pending.executeUpdate();
        }
    }

    /** @param c pickup transaction @param find exact quest destination @param before prior amount
     * @param after total durable held amount @throws SQLException on write failure */
    private static void store(Connection c,Find find,int before,int after) throws SQLException {
        String statement=before==0?"INSERT INTO game_world.quest_piece(units,run_id,objective,item_id) VALUES(?,?,?,?)"
                :"UPDATE game_world.quest_piece SET units=? WHERE run_id=? AND objective=? AND item_id=?";
        try (var write=c.prepareStatement(statement)) {
            write.setInt(1,after);
            write.setObject(2,find.run());
            write.setString(3,find.objective());
            write.setObject(4,find.item());
            if (write.executeUpdate()!=1) throw new SQLException("Questbesitz nicht verändert","JA006");
        }
    }

    /** @param c pickup transaction @param find fulfilled target whose remaining claims must vanish
     * @throws SQLException on write failure */
    private static void purge(Connection c,Find find) throws SQLException {
        try (var delete=c.prepareStatement("DELETE FROM game_world.quest_find WHERE hero_id=? AND run_id=? AND objective=?")) {
            delete.setObject(1,find.hero());
            delete.setObject(2,find.run());
            delete.setString(3,find.objective());
            delete.executeUpdate();
        }
    }
}
