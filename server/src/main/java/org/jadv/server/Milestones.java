package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Milestone;
import de.jadventure.world.Party;
import de.jadventure.world.Participation;
import org.jadv.protocol.Game;
import org.jadv.protocol.Point;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.jadv.protocol.Wizard.data;

/** A shared durable stage journal, with translations from every immutable author release. */
final class Milestones {
    /** No transient combat state is stored in either table. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.milestone_alias (
                map_key VARCHAR(48) NOT NULL, edition INTEGER NOT NULL, stage VARCHAR(48) NOT NULL,
                canonical VARCHAR(64) NOT NULL,
                PRIMARY KEY(map_key,edition,stage), UNIQUE(map_key,edition,canonical),
                FOREIGN KEY(map_key,edition) REFERENCES game_world.map_release(map_key,revision))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.milestone_progress (
                run_id UUID NOT NULL REFERENCES game_world.private_run(id) ON DELETE CASCADE,
                canonical VARCHAR(64) NOT NULL, reached_ms BIGINT NOT NULL,
                PRIMARY KEY(run_id,canonical))
            """);
    /** Participating claim writer, within the original stage transaction. */
    @FunctionalInterface interface Loot {
        /** @param connection stage transaction
         * @param run stable instance key
         * @param canonical immutable logical stage identity
         * @param item authored reward
         * @param eligible effective personal entitlements by figure and original reward circle
         * @param now transaction time
         * @throws SQLException on unconfirmed claim write */
        void earn(Connection connection,UUID run,String canonical,String item,Map<UUID,UUID> eligible,long now) throws SQLException;
    }

    /** Transactional transition of a successfully completed run. */
    @FunctionalInterface interface Complete {
        /** @param connection stage transaction
         * @param run origin run
         * @param now confirmation time
         * @throws SQLException on unavailable lifecycle state */
        void finish(Connection connection,UUID run,long now) throws SQLException;
    }

    /** Each loaded authored simulation receives its own current projection. */
    static final class State {
        /** Durable logical run. */
        final UUID id;
        /** Immutable source used by the loaded simulation. */
        final MapReleases.Edition edition;
        /** Local authored labels mapped to logical stage identities. */
        final Map<String,String> aliases;
        /** Required canonical stages from the loaded edition. */
        private final Set<String> required;
        /** Last confirmed progress, guarded by the simulation writer. */
        private Set<String> done;
        /** Restored progress needs confirmation once the first visitor is active. */
        private boolean restoredComplete;
        /** Logical stages whose reconstruction effects are already projected in the active simulation. */
        private final Set<String> applied=new HashSet<>();

        /** @param id verified run, also used during tentative first landing
         * @param edition current immutable map release
         * @param aliases canonical stage references
         * @param done already confirmed logical stages */
        State(UUID id,MapReleases.Edition edition,Map<String,String> aliases,Set<String> done) {
            this.id=id;
            this.edition=edition;
            this.aliases=aliases;
            this.done=done;
            required=edition.definition().milestones().entrySet().stream().filter(row->row.getValue().required())
                    .map(row->aliases.get(row.getKey())).collect(java.util.stream.Collectors.toUnmodifiableSet());
            restoredComplete=complete(done);
        }

        /** @param reached confirmed canonical stages
         * @return whether the loaded edition has required stages and all are achieved */
        boolean complete(Set<String> reached) { return !required.isEmpty() && reached.containsAll(required); }

        /** @param key local authored stage
         * @return whether the run previously confirmed the logical stage */
        boolean done(String key) { return done.contains(aliases.get(key)); }
    }

    /** Owning game world storage. */
    private final Database database;
    /** Committed personal claim creation. */
    private final Loot loots;
    /** Committed run completion. */
    private final Complete completion;

    /** @param database authoritative account-world store
     * @param loots durable reward writer
     * @param completion durable finish transition */
    Milestones(Database database,Loot loots,Complete completion) {
        this.database=database;
        this.loots=loots;
        this.completion=completion;
    }

    /** @param c startup transaction
     * @throws SQLException on invalid schema */
    static void verify(Connection c) throws SQLException {
        try (var sql=c.createStatement()) {
            sql.executeQuery("SELECT map_key,edition,stage,canonical FROM game_world.milestone_alias WHERE 1=0").close();
            sql.executeQuery("SELECT run_id,canonical,reached_ms FROM game_world.milestone_progress WHERE 1=0").close();
        }
    }

    /** Map every previous source stage that could still confirm in a resident run.
     * @param c publication transaction
     * @param previous prior immutable release, or null
     * @param next checked proposed edition
     * @return all local-to-canonical rows for the proposed release
     * @throws SQLException on unavailable versions */
    static Map<String,String> check(Connection c,MapReleases.Edition previous,MapReleases.Edition next) throws SQLException {
        var nextGoals=next.definition().milestones();
        var renames=next.definition().milestoneAliases();
        if ((!nextGoals.isEmpty() || !renames.isEmpty()) && !next.privateMap())
            throw new IllegalArgumentException("Etappenziele benötigen eine private Map.");
        var result=new HashMap<String,String>();
        var old=previous==null?Map.<String,String>of():aliases(c,previous);
        for (var alias:renames.entrySet())
            if (!old.containsKey(alias.getKey()) && (previous==null
                    || !alias.getValue().equals(previous.definition().milestoneAliases().get(alias.getKey()))))
                throw new IllegalArgumentException("Unbekannte vorherige Etappenkennung: "+alias.getKey());
        boolean live=previous!=null && live(c,next.map());
        var newBlockers=next.definition().map().edges().stream()
                .filter(edge->edge.blocksMovement() || edge.blocksSight()).toList();
        for (var entry:old.entrySet()) {
            String target=nextGoals.containsKey(entry.getKey())?entry.getKey():renames.get(entry.getKey());
            if (target==null) {
                if (live) throw new IllegalArgumentException("Etappenzuordnung fehlt: "+entry.getKey());
                continue;
            }
            var before=previous.definition().milestones().get(entry.getKey());
            var after=nextGoals.get(target);
            if (live && !before.opens().isEmpty()) {
                var previousPassage=previous.definition().map().edges().stream()
                        .filter(edge->before.opens().contains(edge.id())).flatMap(edge->edge.segments().stream())
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
                boolean closes=newBlockers.stream().anyMatch(edge->(before.opens().contains(edge.id())
                        || edge.segments().stream().anyMatch(previousPassage::contains)) && !after.opens().contains(edge.id()));
                if (closes) throw new IllegalArgumentException("Eine erreichte Etappe würde eine notwendige Tür schließen: "+target);
            }
            if (result.putIfAbsent(target,entry.getValue())!=null)
                throw new IllegalArgumentException("Zwei Etappen können nicht dieselbe dauerhafte Kennung übernehmen: "+target);
        }
        nextGoals.keySet().forEach(key->result.putIfAbsent(key,next.revision()+"/"+key));
        return Map.copyOf(result);
    }

    /** @param c current release read
     * @param map stable authored map
     * @return whether a run can still provide events from an older loaded edition
     * @throws SQLException on unavailable lifecycle records */
    private static boolean live(Connection c,String map) throws SQLException {
        try (var sql=c.prepareStatement("SELECT 1 FROM game_world.private_run WHERE map_key=? FETCH FIRST 1 ROW ONLY")) {
            sql.setString(1,map);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** @param c exact immutable release transaction, after inserting the release
     * @param edition newly published map
     * @param refs prevalidated canonical identifiers
     * @throws SQLException on incomplete installation */
    static void publish(Connection c,MapReleases.Edition edition,Map<String,String> refs) throws SQLException {
        if (refs.isEmpty()) return;
        try (var put=c.prepareStatement("INSERT INTO game_world.milestone_alias (map_key,edition,stage,canonical) VALUES (?,?,?,?)")) {
            for (var entry:refs.entrySet()) {
                put.setString(1,edition.map());
                put.setInt(2,edition.revision());
                put.setString(3,entry.getKey());
                put.setString(4,entry.getValue());
                put.addBatch();
            }
            put.executeBatch();
        }
    }

    /** @param c transaction
     * @param edition installed map
     * @return complete canonical references of that edition
     * @throws SQLException on missing durable references */
    private static Map<String,String> aliases(Connection c,MapReleases.Edition edition) throws SQLException {
        var result=new HashMap<String,String>();
        try (var sql=c.prepareStatement("SELECT stage,canonical FROM game_world.milestone_alias WHERE map_key=? AND edition=?")) {
            sql.setString(1,edition.map());
            sql.setInt(2,edition.revision());
            try (var rows=sql.executeQuery()) {
                while (rows.next()) result.put(rows.getString(1),rows.getString(2));
            }
        }
        if (!result.keySet().equals(edition.definition().milestones().keySet())) throw new SQLException("Etappenzuordnung unvollständig.");
        return Map.copyOf(result);
    }

    /** @param c current run transaction
     * @param id durable run
     * @return immutable set of logical stages achieved
     * @throws SQLException on unavailable run progress */
    private static Set<String> achieved(Connection c,UUID id) throws SQLException {
        var result=new HashSet<String>();
        try (var sql=c.prepareStatement("SELECT canonical FROM game_world.milestone_progress WHERE run_id=?")) {
            sql.setObject(1,id);
            try (var rows=sql.executeQuery()) { while (rows.next()) result.add(rows.getString(1)); }
        }
        return Set.copyOf(result);
    }

    /** @param edition latest installed version selected for activation
     * @param run durable private identity
     * @param party new simulation
     * @return activated state or absent for maps without goals */
    State activate(MapReleases.Edition edition,PrivateRuns.Run run,Party party) {
        if (edition==null || run==null || edition.definition().milestones().isEmpty()) return null;
        try {
            var state=database.transaction(c->new State(run.id(),edition,aliases(c,edition),achieved(c,run.id())));
            apply(state,party,state.done);
            return state;
        } catch (SQLException failure) {
            throw new IllegalStateException("Etappenstand nicht bestätigt.",failure);
        }
    }

    /** @param state loaded stage view
     * @param party active simulation under its writer
     * @param done newly confirmed durable projection */
    void apply(State state,Party party,Set<String> done) {
        if (state==null || done==null) return;
        state.done=done;
        for (var entry:state.edition.definition().milestones().entrySet()) {
            var canonical=state.aliases.get(entry.getKey());
            if (!state.done(entry.getKey()) || state.applied.contains(canonical)) continue;
            var goal=entry.getValue();
            goal.opens().forEach(door->party.doorOpened(null,door,true));
            if (goal.trigger()==Milestone.Trigger.VICTORY) party.milestoneVictory(goal.target());
            if (!goal.reward().isEmpty()) MilestoneLoot.published();
            state.applied.add(canonical);
        }
    }

    /** @param state loaded run
     * @param party active map
     * @param actors connected action owners
     * @param now server time */
    void arrivals(State state,Party party,Set<UUID> actors,long now) {
        if (state==null) return;
        if (state.restoredComplete && !actors.isEmpty()) finishRestored(state,now);
        for (var entry:state.edition.definition().milestones().entrySet()) {
            var goal=entry.getValue();
            if (goal.trigger()!=Milestone.Trigger.ARRIVE || state.done(entry.getKey())) continue;
            UUID person=actors.stream().sorted().filter(hero->party.present(hero) && party.portalReachable(hero,goal.point(),.7))
                    .findFirst().orElse(null);
            if (person!=null) confirm(state,party,List.of(entry.getKey()),Map.of(person,person),now);
        }
    }

    /** A release can make already restored objectives sufficient for completion.
     * @param state accepted private activation with confirmed progress
     * @param now time of the first durable world step with an active visitor */
    private void finishRestored(State state,long now) {
        try {
            database.transaction(c->{
                PrivateRuns.lock(c);
                completion.finish(c,state.id,now);
                return null;
            });
            state.restoredComplete=false;
        } catch (SQLException failure) {
            throw new IllegalStateException("Etappenabschluss nicht bestätigt.",failure);
        }
    }

    /** @param stages confirmed run progress
     * @param receipt pending ordinary victory delivery without item claims */
    private record VictoryResult(Set<String> stages,Rewards.Booking receipt) {}

    /** @param state loaded run or null
     * @param party active map
     * @param fight sealed victory with effective contribution records
     * @param now server time
     * @return settlement for a stage encounter, or null for a regular encounter */
    Rewards.Booking victory(State state,Party party,Participation.Victory fight,long now) {
        if (state==null) return null;
        var keys=keys(state,Milestone.Trigger.VICTORY,fight.enemy());
        if (keys.isEmpty()) return null;
        var participants=fight.records().values().stream().filter(Participation.Record::eligible)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Participation.Record::actor,Participation.Record::circle));
        try {
            var result=database.transaction(c->{
                PrivateRuns.lock(c);
                if (RunLifetime.expired(c,state.id,now)) {
                    var prior=Rewards.prior(c,fight.attempt());
                    return new VictoryResult(state.done,prior!=null?prior:
                            new Rewards.Booking(new Rewards.Result(fight.attempt(),fight.enemy(),List.of()),false));
                }
                var booking=Rewards.stagedVictory(c,fight,now);
                return new VictoryResult(confirm(c,state,keys,participants,now),booking);
            });
            apply(state,party,result.stages());
            return result.receipt();
        } catch (SQLException failure) {
            throw new IllegalStateException("Etappensieg nicht bestätigt.",failure);
        }
    }

    /** @param state loaded stage authority
     * @param party active map
     * @param hero verified visitor
     * @param object requested fixed object
     * @param now server time */
    void use(State state,Party party,UUID hero,String object,long now) {
        if (state==null || !objectReachable(state,party,hero,object)) throw new IllegalArgumentException("Etappenobjekt nicht erreichbar.");
        var keys=keys(state,Milestone.Trigger.USE,object);
        if (keys.isEmpty()) throw new IllegalArgumentException("Etappenobjekt nicht verfügbar.");
        confirm(state,party,keys,Map.of(hero,hero),now);
    }

    /** @param c active opening transaction under the realm lock
     * @param state loaded private stage graph
     * @param hero user who confirmed the opening
     * @param door exact approved door
     * @param now server time
     * @return committed stage set for applying after the same door transaction
     * @throws SQLException on unavailable stage or reward state */
    Set<String> door(Connection c,State state,UUID hero,String door,long now) throws SQLException {
        return state==null?null:confirm(c,state,keys(state,Milestone.Trigger.USE,door),Map.of(hero,hero),now);
    }

    /** @param state loaded stage graph
     * @param type verified trigger category
     * @param target authoritative object or enemy
     * @return matching local stage keys in deterministic order */
    private static List<String> keys(State state,Milestone.Trigger type,String target) {
        return state.edition.definition().milestones().entrySet().stream()
                .filter(row->row.getValue().trigger()==type && row.getValue().target().equals(target))
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** @param state loaded stage authority
     * @param party active geometry
     * @param hero verified viewer
     * @param object ordinary visible authored object
     * @return whether its interaction point is currently reachable */
    private static boolean objectReachable(State state,Party party,UUID hero,String object) {
        var placement=state.edition.definition().objects().get(object);
        if (placement==null || !placement.visible()) return false;
        var p=placement.shape();
        Point eye=party.point(hero);
        double dx=eye.x()-p.x(),dy=eye.y()-p.y(),length=Math.hypot(dx,dy);
        double offset=placement.blocksMovement()?p.radius()+.01:0;
        Point target=length==0?new Point(p.x(),p.y()):new Point(p.x()+dx*offset/length,p.y()+dy*offset/length);
        return party.portalReachable(hero,target,Game.REACH);
    }

    /** @param state shared progress or absent
     * @param party live simulation
     * @param hero viewer
     * @return completed and pending stages, plus only personally reachable fixed-object controls */
    List<Struct> journal(State state,Party party,UUID hero) {
        if (state==null) return List.of();
        var rows=new ArrayList<Struct>();
        for (var entry:state.edition.definition().milestones().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var goal=entry.getValue();
            boolean done=state.done(entry.getKey());
            String use=!done && goal.trigger()==Milestone.Trigger.USE && objectReachable(state,party,hero,goal.target())?goal.target():"";
            rows.add(data("id",entry.getKey(),"title",goal.title(),"done",done,"use",use));
        }
        return List.copyOf(rows);
    }

    /** @param state loaded stage graph
     * @param party local world
     * @param keys newly observed target stages
     * @param actors verified contributors and their reward circles
     * @param now server time */
    private void confirm(State state,Party party,List<String> keys,Map<UUID,UUID> actors,long now) {
        if (keys.stream().allMatch(state::done)) return;
        try {
            apply(state,party,database.transaction(c->{
                PrivateRuns.lock(c);
                return confirm(c,state,keys,actors,now);
            }));
        } catch (SQLException failure) {
            throw new IllegalStateException("Etappenziel nicht bestätigt.",failure);
        }
    }

    /** @param c transaction locked under the common realm authority
     * @param state exact loaded source version
     * @param keys witnessed local stages
     * @param actors independent eligible participants and their reward circles
     * @param now common confirmation time
     * @return durable progress for the complete run
     * @throws SQLException when a stage, reward or completion could not be saved */
    private Set<String> confirm(Connection c,State state,List<String> keys,Map<UUID,UUID> actors,long now) throws SQLException {
        if (keys.isEmpty()) return state.done;
        if (RunLifetime.expired(c,state.id,now)) return state.done;
        var known=new HashSet<>(achieved(c,state.id));
        var latest=MapReleases.latest(c,state.edition.map());
        var current=aliases(c,latest);
        for (String key:keys) {
            String canonical=state.aliases.get(key);
            if (!current.containsValue(canonical)) throw new IllegalStateException("Etappe hat keinen kompatiblen Nachfolger.");
            if (!known.add(canonical)) continue;
            var goal=state.edition.definition().milestones().get(key);
            try (var put=c.prepareStatement("INSERT INTO game_world.milestone_progress (run_id,canonical,reached_ms) VALUES (?,?,?)")) {
                put.setObject(1,state.id);
                put.setString(2,canonical);
                put.setLong(3,now);
                put.executeUpdate();
            }
            if (!goal.reward().isEmpty()) loots.earn(c,state.id,canonical,goal.reward(),actors,now);
        }
        if (state.complete(known)) completion.finish(c,state.id,now);
        return Set.copyOf(known);
    }
}
