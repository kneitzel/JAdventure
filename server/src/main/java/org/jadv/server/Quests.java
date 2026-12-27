package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Version-bound personal stories. All writes participate in the originating transaction. */
final class Quests {
    /** Explicit versions, searchable run state and independent event receipts. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.story (
              story VARCHAR(100), edition INTEGER, content TEXT NOT NULL, PRIMARY KEY(story,edition))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.quest (
              id UUID PRIMARY KEY, hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              story VARCHAR(100) NOT NULL, edition INTEGER NOT NULL, phase VARCHAR(100) NOT NULL,
              status VARCHAR(16) NOT NULL, revision BIGINT NOT NULL, deadline BIGINT NOT NULL, content TEXT NOT NULL,
              FOREIGN KEY(story,edition) REFERENCES game_world.story(story,edition))
            ""","CREATE INDEX IF NOT EXISTS quest_owner ON game_world.quest(hero_id,story,status)","""
            CREATE TABLE IF NOT EXISTS game_world.quest_event (
              run_id UUID REFERENCES game_world.quest(id) ON DELETE CASCADE, cause UUID, content TEXT NOT NULL,
              PRIMARY KEY(run_id,cause))
            """);

    /** Terminal states are retained for permanent proof. */
    enum Status {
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
    record Phase(String title,Map<String,Integer> tasks,int required,Map<String,String> choices) {
        /** Require an achievable threshold. */
        Phase {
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
     * @param repeat allow another successful run */
    record Definition(String id,int edition,String title,String first,Map<String,Phase> stages,int copper,boolean repeat) {
        /** Verify even unused branches and all terminal paths. */
        Definition {
            stages=Map.copyOf(stages);
            if (id.isBlank() || id.length()>100 || edition<1 || title.isBlank() || copper<0 || stages.size()>128
                    || stages.keySet().stream().anyMatch(k->k.isBlank() || k.length()>100))
                throw new IllegalArgumentException("Questdefinition");
            var done=new HashSet<String>();
            visit(stages,first,new HashSet<>(),done);
            if (done.size()!=stages.size()) throw new IllegalArgumentException("Unerreichbarer Abschnitt");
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
    record Run(UUID id,UUID hero,Definition definition,String phase,Status status,long revision,long deadline,
               Map<String,Integer> counts,Map<String,String> answers) {
        /** Freeze results before returning to an observer. */
        Run { counts=Map.copyOf(counts); answers=Map.copyOf(answers); }

        /** @return current objective */
        Phase current() { return definition.stages.get(phase); }

        /** @param key local objective
         * @return count in this phase only */
        int count(String key) { return counts.getOrDefault(countKey(key),0); }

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
    static void publish(Connection c,Definition definition) throws SQLException {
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
    static Definition find(Connection c,String key,int edition) throws SQLException {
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
    static List<Run> history(Connection c,UUID hero) throws SQLException {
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
    static Run open(Connection c,UUID hero,String story) throws SQLException {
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

    /** @param c transaction
     * @param hero owner
     * @param key definition
     * @param request globally unique run identity
     * @param allowed evaluated acceptance conditions
     * @param deadline exclusive boundary
     * @return bound instance
     * @throws SQLException on storage failure */
    static Run accept(Connection c,UUID hero,String key,UUID request,Conditions.Status allowed,long deadline) throws SQLException {
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setObject(1,hero);
            try (var row=lock.executeQuery()) { if (!row.next()) throw new IllegalArgumentException("Figur"); }
        }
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
        var def=find(c,key,0);
        if (allowed!=Conditions.Status.PASSED || def==null || open(c,hero,key)!=null
                || !def.repeat && completed(c,hero,key)) throw new IllegalArgumentException("Annahme gesperrt");
        var run=new Run(request,hero,def,def.first,Status.ACTIVE,1,deadline,Map.of(),Map.of()).ready();
        try (var insert=c.prepareStatement("INSERT INTO game_world.quest VALUES(?,?,?,?,?,?,?,?,?)")) {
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
                UPDATE game_world.quest SET phase=?,status=?,revision=?,deadline=?,content=?
                WHERE id=? AND hero_id=? AND revision=? AND status IN ('ACTIVE','READY')
                """)) {
            update.setString(1,run.phase);
            update.setString(2,run.status.name());
            update.setLong(3,run.revision);
            update.setLong(4,run.deadline);
            update.setString(5,CatalogStore.encode(run));
            update.setObject(6,run.id);
            update.setObject(7,run.hero);
            update.setLong(8,run.revision-1);
            if (update.executeUpdate()!=1) throw new IllegalArgumentException("Queststand geändert");
        }
        return run;
    }
}
