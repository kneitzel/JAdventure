package org.jadv.server.quest;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.content.projection.AuthoredDialogue;

/** Version-bound personal stories. All writes participate in the originating transaction. */
public final class Quests {
    /** Convert a released quest to an immutable edition for the run engine.
     * @param quest validated publication
     * @param edition assigned in the caller's transaction
     * @return executable definition */
    public static Definition definition(AuthoredDialogue.Quest quest,int edition) {
        var tasks=new java.util.LinkedHashMap<String,Integer>();
        quest.objectives().forEach(objective->tasks.put(objective.evidence(),objective.required()));
        String heading=quest.objectives().stream().map(AuthoredDialogue.Objective::label)
                .collect(java.util.stream.Collectors.joining(" · "));
        var phase=AuthoredDialogue.PHASE;
        return new Definition(quest.id().toString(),edition,quest.title(),phase,
                Map.of(phase,new Phase(heading,tasks,tasks.size(),Map.of())),quest.copper(),!quest.once(),quest);
    }

    /** Terminal states are retained for permanent proof. */
    public enum Status {
        /** Objectives in progress. */
        ACTIVE,
        /** Ready for completion. */
        READY,
        /** Successfully completed. */
        DONE,
        /** Failure condition met. */
        FAILED,
        /** Given up by the hero. */
        ABANDONED
    }
    /** @param title public objective
     * @param tasks task identifiers and required positive quantities
     * @param required number of distinct tasks to finish
     * @param choices eligible responses to successor identifiers */
    public record Phase(String title,Map<String,Integer> tasks,int required,Map<String,String> choices) {
        /** Require an achievable threshold. */
        public Phase {
            tasks=Map.copyOf(tasks);
            choices=Map.copyOf(choices);
            if (title.isBlank() || required<0 || required>tasks.size() || tasks.values().stream().anyMatch(x->x<=0)
                    || tasks.keySet().stream().anyMatch(String::isBlank) || choices.containsKey(""))
                throw new IllegalArgumentException("Aufgabenschwelle");
        }
    }

    /** @param id stable story key
     * @param edition immutable publication
     * @param title quest name
     * @param first starting phase
     * @param stages connected acyclic graph
     * @param copper fixed reward
     * @param repeat allow another successful run
     * @param authored fully bound authored quest and both dialogue versions, absent for existing stories */
    public record Definition(String id,int edition,String title,String first,Map<String,Phase> stages,int copper,boolean repeat,
                      AuthoredDialogue.Quest authored) {
        /** Verify even unused branches and all terminal paths. */
        public Definition {
            stages=Map.copyOf(stages);
            if (id.isBlank() || id.length()>100 || edition<1 || title.isBlank() || copper<0 || stages.size()>128
                    || stages.keySet().stream().anyMatch(k->k.isBlank() || k.length()>100))
                throw new IllegalArgumentException("Questdefinition");
            var done=new HashSet<String>();
            visit(stages,first,new HashSet<>(),done);
            if (done.size()!=stages.size()) throw new IllegalArgumentException("Unerreichbarer Abschnitt");
        }

        /** @param id stable legacy story @param edition immutable publication @param title public label
         * @param first starting phase @param stages connected graph @param copper reward @param repeat whether repeatable */
        public Definition(String id,int edition,String title,String first,Map<String,Phase> stages,int copper,boolean repeat) {
            this(id,edition,title,first,stages,copper,repeat,null);
        }
    }

    /** @param id acceptance request
     * @param hero personal owner
     * @param definition frozen story
     * @param phase current chapter
     * @param status durable lifecycle
     * @param revision monotonic transaction revision
     * @param deadline exclusive UTC boundary, zero for none
     * @param counts phase-qualified progress
     * @param answers immutable previous choices */
    public record Run(UUID id,UUID hero,Definition definition,String phase,Status status,long revision,long deadline,
               Map<String,Integer> counts,Map<String,String> answers) {
        /** Freeze results before returning to an observer. */
        public Run { counts=Map.copyOf(counts); answers=Map.copyOf(answers); }

        /** @return current objective */
        Phase current() { return definition.stages.get(phase); }

        /** @param key local objective
         * @return count in this phase only */
        public int count(String key) { return counts.getOrDefault(countKey(key),0); }

        /** @return eligibility for advancement */
        boolean achieved() {
            return current().tasks.entrySet().stream().filter(e->count(e.getKey())>=e.getValue()).count()>=current().required;
        }

        /** @param answer authorized response
         * @return next objective */
        Run choose(String answer) {
            var target=current().choices.get(answer);
            if (target==null || status!=Status.ACTIVE || !achieved()) throw new IllegalArgumentException("Antwort gesperrt");
            var changed=new HashMap<>(answers);
            changed.put(phase,answer);
            return new Run(id,hero,definition,target,status,revision+1,deadline,counts,changed).ready();
        }

        /** @param key objective name, including any slashes
         * @return the escaped phase and the unmodified objective */
        String countKey(String key) { return phase.replace("%","%25").replace("/","%2F")+"/"+key; }

        /** @return the first actionable or completed node of this acyclic definition */
        Run ready() {
            if (status==Status.ACTIVE && achieved() && current().choices.keySet().equals(Set.of("next")))
                return new Run(id,hero,definition,current().choices.get("next"),status,revision,deadline,counts,answers).ready();
            return status==Status.ACTIVE && achieved() && current().choices.isEmpty()
                    ?new Run(id,hero,definition,phase,Status.READY,revision,deadline,counts,answers):this;
        }

        /** @param end permanent status
         * @return closed run */
        Run end(Status end) {
            if (end==Status.ACTIVE || end==Status.READY || end==Status.DONE && status!=Status.READY
                    || status!=Status.ACTIVE && status!=Status.READY) throw new IllegalArgumentException("Abschluss");
            return new Run(id,hero,definition,phase,end,revision+1,deadline,counts,answers);
        }
    }

    /** State is stored by the transaction. */
    private Quests() {}

    /** @param graph all nodes
     * @param key current vertex
     * @param path active stack
     * @param done completed vertices */
    private static void visit(Map<String,Phase> graph,String key,Set<String> path,Set<String> done) {
        if (done.contains(key)) return;
        if (!graph.containsKey(key) || !path.add(key)) throw new IllegalArgumentException("Questpfad "+key);
        for (String next:graph.get(key).choices.values()) visit(graph,next,path,done);
        path.remove(key);
        done.add(key);
    }

    /** @param c active transaction
     * @param definition validated edition
     * @throws SQLException on conflicting release */
    public static void publish(Connection c,Definition definition) throws SQLException {
        try (var put=c.prepareStatement("INSERT INTO game_world.story VALUES(?,?,?)")) {
            put.setString(1,definition.id);
            put.setInt(2,definition.edition);
            put.setString(3,CatalogStore.encode(definition));
            put.executeUpdate();
        }
    }

    /** @param c transaction
     * @param key story
     * @param edition exact release or zero for latest
     * @return definition, absent for unconfigured story
     * @throws SQLException on corrupt release */
    public static Definition find(Connection c,String key,int edition) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT content FROM game_world.story WHERE story=? AND (?=0 OR edition=?)
                ORDER BY edition DESC FETCH FIRST 1 ROW ONLY
                """)) {
            sql.setString(1,key);
            sql.setInt(2,edition);
            sql.setInt(3,edition);
            try (var row=sql.executeQuery()) { return row.next()?CatalogStore.decode(row.getString(1),Definition.class):null; }
        }
    }

    /** @param c transaction
     * @param hero owner
     * @return private history
     * @throws SQLException on incompatible history */
    public static List<Run> history(Connection c,UUID hero) throws SQLException {
        var result=new ArrayList<Run>();
        try (var sql=c.prepareStatement("SELECT content FROM game_world.quest WHERE hero_id=? ORDER BY story,id")) {
            sql.setObject(1,hero);
            try (var rows=sql.executeQuery()) {
                while (rows.next()) result.add(CatalogStore.decode(rows.getString(1),Run.class));
            }
        }
        return result;
    }

    /** @param c current transaction
     * @param hero owner
     * @param story key
     * @return active or ready run
     * @throws SQLException on read failure */
    public static Run open(Connection c,UUID hero,String story) throws SQLException {
        return open(c,hero,story,false);
    }

    /** @param c current transaction
     * @param hero owner
     * @param story key
     * @return active or ready run held for settlement
     * @throws SQLException on read failure */
    static Run lockOpen(Connection c,UUID hero,String story) throws SQLException {
        return open(c,hero,story,true);
    }

    /** @param c transaction
     * @param hero owner
     * @param story stable story key
     * @param lock acquire exclusive control for the current transaction
     * @return matching open run
     * @throws SQLException on storage failure */
    private static Run open(Connection c,UUID hero,String story,boolean lock) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT content FROM game_world.quest
                WHERE hero_id=? AND story=? AND status IN ('ACTIVE','READY')
                """+(lock?" FOR UPDATE":""))) {
            sql.setObject(1,hero);
            sql.setString(2,story);
            try (var rows=sql.executeQuery()) {
                return rows.next()?CatalogStore.decode(rows.getString(1),Run.class):null;
            }
        }
    }

    /** @param c transaction already holding the owner @param hero verified reward recipient
     * @param now transaction time @return still active runs locked in stable order
     * @throws SQLException on read failure */
    static List<Run> lockActive(Connection c,UUID hero,long now) throws SQLException {
        var result=new ArrayList<Run>();
        try (var query=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE hero_id=? AND status='ACTIVE' AND (deadline=0 OR deadline>?)
                ORDER BY id FOR UPDATE
                """)) {
            query.setObject(1,hero);
            query.setLong(2,now);
            try (var rows=query.executeQuery()) {
                while (rows.next()) result.add(CatalogStore.decode(rows.getString(1),Run.class));
            }
        }
        return List.copyOf(result);
    }

    /** @param c transaction already holding the owner @param hero authenticated actor @param run original exact claim scope
     * @param now transaction time @return locked active run or null when the scoped claim can no longer be taken
     * @throws SQLException on read failure */
    static Run lockActive(Connection c,UUID hero,UUID run,long now) throws SQLException {
        try (var query=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE id=? AND hero_id=? AND status='ACTIVE' AND (deadline=0 OR deadline>?) FOR UPDATE
                """)) {
            query.setObject(1,run);
            query.setObject(2,hero);
            query.setLong(3,now);
            try (var row=query.executeQuery()) { return row.next()?CatalogStore.decode(row.getString(1),Run.class):null; }
        }
    }

    /** @param c active transaction @param hero authenticated actor @param run exact personal attempt
     * @return active or ready run, if present @throws SQLException on storage failure */
    static Run open(Connection c,UUID hero,UUID run) throws SQLException { return open(c,hero,run,false); }

    /** @param c transaction already holding the owner @param hero authenticated actor @param run exact personal attempt
     * @return active or ready run held for settlement, if present @throws SQLException on storage failure */
    static Run lockOpen(Connection c,UUID hero,UUID run) throws SQLException { return open(c,hero,run,true); }

    /** @param c active transaction @param hero authenticated actor @param run exact personal attempt @param lock request row locking
     * @return open run in the selected scope @throws SQLException on storage failure */
    private static Run open(Connection c,UUID hero,UUID run,boolean lock) throws SQLException {
        try (var query=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE id=? AND hero_id=? AND status IN ('ACTIVE','READY')
                """+(lock?" FOR UPDATE":""))) {
            query.setObject(1,run);
            query.setObject(2,hero);
            try (var row=query.executeQuery()) { return row.next()?CatalogStore.decode(row.getString(1),Run.class):null; }
        }
    }

    /** @param c current transaction
     * @param hero owner
     * @param story key
     * @return permanent completion predicate
     * @throws SQLException on read failure */
    static boolean completed(Connection c,UUID hero,String story) throws SQLException {
        return completed(c,hero,story,null);
    }

    /** @param c active transaction
     * @param hero character
     * @param story story identifier
     * @param deadline daily boundary or null for permanent proof
     * @return whether a matching completion exists
     * @throws SQLException on read failure */
    static boolean completed(Connection c,UUID hero,String story,Long deadline) throws SQLException {
        String query="SELECT 1 FROM game_world.quest WHERE hero_id=? AND story=? AND status='DONE'";
        try (var sql=c.prepareStatement(query+(deadline==null?"":" AND deadline=?")+" FETCH FIRST 1 ROW ONLY")) {
            sql.setObject(1,hero);
            sql.setString(2,story);
            if (deadline!=null) sql.setLong(3,deadline);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** @param c transaction @param hero owner @param story stable quest
     * @return the last completed run, carrying its original dialogue versions @throws SQLException on read failure */
    static Run completedRun(Connection c,UUID hero,String story) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT content FROM game_world.quest WHERE hero_id=? AND story=? AND status='DONE'
                ORDER BY edition DESC,id FETCH FIRST 1 ROW ONLY
                """)) {
            sql.setObject(1,hero);
            sql.setString(2,story);
            try (var row=sql.executeQuery()) { return row.next()?CatalogStore.decode(row.getString(1),Run.class):null; }
        }
    }

    /** @param c transaction
     * @param hero owner
     * @param key definition
     * @param request globally unique run identity
     * @param allowed evaluated acceptance conditions
     * @param deadline exclusive boundary
     * @return bound instance
     * @throws SQLException on storage failure */
    public static Run accept(Connection c,UUID hero,String key,UUID request,Conditions.Status allowed,long deadline) throws SQLException {
        return accept(c,hero,key,null,request,allowed,deadline);
    }

    /** @param c transaction @param hero owner @param offered immutable edition selected by the current conversation
     * @param request globally unique run identity @return bound instance @throws SQLException on storage failure */
    public static Run acceptOffered(Connection c,UUID hero,Definition offered,UUID request) throws SQLException {
        return accept(c,hero,offered.id,offered,request,Conditions.Status.PASSED,0);
    }

    /** @param c active transaction @param hero existing character whose quest writes will be serialized
     * @throws SQLException on storage failure */
    static void lockOwner(Connection c,UUID hero) throws SQLException {
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setObject(1,hero);
            try (var row=lock.executeQuery()) { if (!row.next()) throw new IllegalArgumentException("Figur"); }
        }
    }

    /** Apply both acceptance paths after taking the same per-character lock. */
    private static Run accept(Connection c,UUID hero,String key,Definition offered,UUID request,Conditions.Status allowed,long deadline)
            throws SQLException {
        lockOwner(c,hero);
        try (var replay=c.prepareStatement("SELECT content FROM game_world.quest WHERE id=? AND hero_id=?")) {
            replay.setObject(1,request);
            replay.setObject(2,hero);
            try (var row=replay.executeQuery()) {
                if (row.next()) {
                    var existing=CatalogStore.decode(row.getString(1),Run.class);
                    if (!existing.definition.id.equals(key)) throw new IllegalArgumentException("Auftrag geändert");
                    return existing;
                }
            }
        }
        var def=find(c,key,offered==null?0:offered.edition);
        if (allowed!=Conditions.Status.PASSED || def==null || offered!=null && !offered.equals(def) || open(c,hero,key)!=null
                || !def.repeat && completed(c,hero,key)) throw new IllegalArgumentException("Annahme gesperrt");
        var run=new Run(request,hero,def,def.first,Status.ACTIVE,1,deadline,Map.of(),Map.of()).ready();
        try (var insert=c.prepareStatement("""
                INSERT INTO game_world.quest(id,hero_id,story,edition,phase,status,revision,deadline,content) VALUES(?,?,?,?,?,?,?,?,?)
                """)) {
            insert.setObject(1,request);
            insert.setObject(2,hero);
            insert.setString(3,key);
            insert.setInt(4,def.edition);
            insert.setString(5,run.phase);
            insert.setString(6,run.status.name());
            insert.setLong(7,run.revision);
            insert.setLong(8,deadline);
            insert.setString(9,CatalogStore.encode(run));
            insert.executeUpdate();
        }
        return run;
    }

    /** @param c active transaction
     * @param run successor revision
     * @return stored result
     * @throws SQLException on storage failure */
    static Run save(Connection c,Run run) throws SQLException {
        try (var update=c.prepareStatement("""
                UPDATE game_world.quest SET phase=?,status=?,revision=?,deadline=?,content=?,pinned=CASE WHEN ? THEN pinned ELSE FALSE END
                WHERE id=? AND hero_id=? AND revision=? AND status IN ('ACTIVE','READY')
                """)) {
            update.setString(1,run.phase);
            update.setString(2,run.status.name());
            update.setLong(3,run.revision);
            update.setLong(4,run.deadline);
            update.setString(5,CatalogStore.encode(run));
            update.setBoolean(6,run.status==Status.ACTIVE || run.status==Status.READY);
            update.setObject(7,run.id);
            update.setObject(8,run.hero);
            update.setLong(9,run.revision-1);
            if (update.executeUpdate()!=1) throw new IllegalArgumentException("Queststand geändert");
        }
        return run;
    }
}
