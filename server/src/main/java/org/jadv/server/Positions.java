package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.DoorPositions;
import org.jadv.protocol.FieldEdge;
import org.jadv.protocol.Point;

/** Durable account-world positions, independent of local profile saves. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Positions {
    /** Selected database. */
    private final Database database;

    /**
     * @param id verified character
     * @return saved position or null for a new character
     */
    Location load(UUID id) {
        try {
            return database.transaction(connection -> {
                try (var sql = connection.prepareStatement("SELECT level_id,x,y FROM game_world.location WHERE hero_id=?")) {
                    sql.setObject(1,id);
                    try (var row=sql.executeQuery()) {
                        return row.next() ? new Location(row.getString(1),new Point(row.getDouble(2),row.getDouble(3))) : null;
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Position nicht lesbar.",failure);
        }
    }

    /**
     * @param hero verified character
     * @param level active instance key
     * @return previously observed pages only
     */
    Map<Integer,String> memory(UUID hero,String level) {
        var result=new java.util.HashMap<Integer,String>();
        readPages(hero,level,result::put);
        return result;
    }

    /**
     * Checks each saved page before admission but retains only a bounded working set.
     * @param hero verified character
     * @param level stable destination
     * @return private exploration for this stay only
     * @throws IllegalStateException on storage failure
     */
    de.jadventure.world.Knowledge exploration(UUID hero,String level) {
        var memory=new de.jadventure.world.Knowledge(database.settings.gameplay.pages(),
                page->page(hero,level,page));
        readPages(hero,level,memory::restore);
        try {
            memory.restoreDoors(database.transaction(c -> DoorMemories.read(c,hero,level)));
        } catch (SQLException failure) {
            throw new IllegalStateException("Türpositionen nicht lesbar.",failure);
        }
        return memory;
    }

    /**
     * Streams a stable set of pages into the selected projection.
     * @param hero verified character
     * @param level stable destination
     * @param accept consumes one committed page
     * @throws IllegalStateException on storage failure
     */
    private void readPages(UUID hero,String level,java.util.function.BiConsumer<Integer,String> accept) {
        try {
            database.transaction(c->{
                try (var sql=c.prepareStatement(
                        "SELECT page_id,cells FROM game_world.knowledge WHERE hero_id=? AND level_id=?")) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    sql.setFetchSize(database.settings.gameplay.pages());
                    try (var rows=sql.executeQuery()) {
                        while (rows.next()) accept.accept(rows.getInt(1),rows.getString(2));
                    }
                }
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Erkundung nicht lesbar.",failure);
        }
    }

    /**
     * Rehydrates only the requested committed page.
     * @param hero verified character
     * @param level bound destination
     * @param index durable page number
     * @return original saved cells
     * @throws IllegalStateException if committed memory cannot be recovered
     */
    private String page(UUID hero,String level,int index) {
        try {
            return database.transaction(c->{
                try (var sql=c.prepareStatement(
                        "SELECT cells FROM game_world.knowledge WHERE hero_id=? AND level_id=? AND page_id=?")) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    sql.setInt(3,index);
                    try (var row=sql.executeQuery()) {
                        if (!row.next()) throw new IllegalStateException("Erkundungsseite fehlt.");
                        return row.getString(1);
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Erkundung nicht lesbar.",failure);
        }
    }

    /**
     * Import a local fixture before admission.
     * @param locations positions by character
     * @throws IllegalStateException on storage failure
     */
    void save(Map<UUID,Location> locations) { save(locations,Map.of()); }

    /**
     * Import a local fixture including terrain before admission.
     * @param locations positions by character
     * @param terrain private knowledge
     * @throws IllegalStateException on storage failure
     */
    void save(Map<UUID,Location> locations,Map<UUID,Map<Integer,String>> terrain) {
        try {
            database.transaction(c->{
                for (var id:locations.keySet().stream().sorted().toList()) supersede(c,id);
                write(c,locations,terrain,Map.of());
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Position nicht gespeichert.",failure);
        }
    }

    /**
     * Commit complete departure states under each original visit in stable lock order.
     * @param captures forced checkpoints with their own authority and values
     * @throws IllegalStateException on lost ownership or storage failure
     */
    void flush(java.util.List<Snapshot> captures) {
        if (captures.isEmpty()) return;
        try {
            database.transaction(c->{
                if (captures.stream().anyMatch(Snapshot::privateRun)) PrivateRuns.lock(c);
                for (var snapshot:captures.stream().sorted(java.util.Comparator.comparing(Snapshot::actor)).toList()) {
                    fence(c,snapshot.actor,snapshot.visit);
                    snapshot.writeTo(c);
                }
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Position nicht gespeichert.",failure);
        }
    }

    /**
     * Replace independent timer state under the active checkpoint head.
     * @param c checkpoint transaction
     * @param id current character
     * @param state current independent timers or null if empty
     * @throws SQLException on storage failure
     */
    private static void timers(java.sql.Connection c,UUID id,Effects.Snapshot state) throws SQLException {
        try (var update=c.prepareStatement("UPDATE game_world.checkpoint_head SET effects=? WHERE hero_id=?")) {
            update.setString(1,state==null?null:CatalogStore.encode(state));
            update.setObject(2,id);
            if (update.executeUpdate()!=1) throw new SQLException("Aufenthalt fehlt.");
        }
    }

    /**
     * Replace positions and the captured pages in the caller's transaction.
     * @param connection single database target
     * @param locations admitted positions
     * @param terrain associated page images
     * @param namespaces saved private-run page keys by character
     * @throws SQLException on write failure
     */
    private static void write(java.sql.Connection connection,Map<UUID,Location> locations,
                              Map<UUID,Map<Integer,String>> terrain,Map<UUID,String> namespaces) throws SQLException {
        try (var remove = connection.prepareStatement("DELETE FROM game_world.location WHERE hero_id=?");
             var add = connection.prepareStatement("INSERT INTO game_world.location(hero_id,level_id,x,y) VALUES(?,?,?,?)")) {
            for (var entry : locations.entrySet()) {
                var loc = entry.getValue();
                remove.setObject(1,entry.getKey());
                remove.addBatch();
                add.setObject(1,entry.getKey());
                add.setString(2,loc.level());
                add.setDouble(3,loc.point().x());
                add.setDouble(4,loc.point().y());
                add.addBatch();
            }
            remove.executeBatch();
            add.executeBatch();
        }
        try (var remove=connection.prepareStatement(
                "DELETE FROM game_world.knowledge WHERE hero_id=? AND level_id=? AND page_id=?");
             var add=connection.prepareStatement(
                "INSERT INTO game_world.knowledge(hero_id,level_id,page_id,cells) VALUES(?,?,?,?)")) {
            for (var entry:terrain.entrySet()) {
                var id=entry.getKey();
                for (var page:entry.getValue().entrySet()) {
                    for (var sql:java.util.List.of(remove,add)) {
                        sql.setObject(1,id);
                        sql.setString(2,namespaces.getOrDefault(id,locations.get(id).level()));
                        sql.setInt(3,page.getKey());
                    }
                    add.setString(4,page.getValue());
                    remove.addBatch();
                    add.addBatch();
                }
            }
            remove.executeBatch();
            add.executeBatch();
        }
    }

    /**
     * Fence snapshots from an earlier login and load its last committed independent timers.
     * @param id admitted character
     * @param possessions owner of active timers
     * @param now login time
     * @return new private visit
     * @throws IllegalStateException when the visit cannot be installed
     */
    UUID claim(UUID id,Possessions possessions,long now) {
        return claim(id,possessions,now,null);
    }

    /** @param id verified character
     * @param possessions owner of active timers
     * @param now UTC admission time
     * @param run saved private run, absent on public maps
     * @return durable visit including its private seat */
    UUID claim(UUID id,Possessions possessions,long now,PrivateRuns.Run run) {
        UUID visit=UUID.randomUUID();
        try {
            var state=database.transaction(c->{
                if (run!=null) PrivateRuns.lock(c);
                try (var change=c.prepareStatement("UPDATE game_world.checkpoint_head SET visit=?,revision=0,motion=0 WHERE hero_id=?");
                     var insert=c.prepareStatement("INSERT INTO game_world.checkpoint_head VALUES(?,?,0,0,NULL)");
                     var previous=c.prepareStatement("SELECT effects FROM game_world.checkpoint_head WHERE hero_id=?")) {
                    change.setObject(1,visit);
                    change.setObject(2,id);
                    if (change.executeUpdate()==0) {
                        insert.setObject(1,id);
                        insert.setObject(2,visit);
                        insert.executeUpdate();
                        if (run!=null) PrivateRuns.restore(c,id,run,visit,now);
                        return null;
                    }
                    if (run!=null) PrivateRuns.restore(c,id,run,visit,now);
                    previous.setObject(1,id);
                    try (var row=previous.executeQuery()) {
                        if (!row.next()) throw new SQLException("Aufenthalt fehlt");
                        String effects=row.getString(1);
                        if (effects==null) return null;
                        var saved=CatalogStore.decode(effects,Effects.Snapshot.class);
                        if (!id.equals(saved.target())) throw new SQLException("Fremde Wirkungen");
                        return Effects.restore(saved,now);
                    }
                }
            });
            possessions.restore(id,state);
            return visit;
        } catch (SQLException failure) {
            throw new IllegalStateException("Aufenthalt nicht gesichert.",failure);
        }
    }

    /**
     * Invalidate outstanding captures only for the authorised visit.
     * @param c forced save or local intervention
     * @param id verified owner
     * @param visit current visit
     * @throws SQLException when a different writer has taken over or the update fails
     */
    static void fence(java.sql.Connection c,UUID id,UUID visit) throws SQLException {
        try (var change=c.prepareStatement("""
                UPDATE game_world.checkpoint_head SET revision=revision+1 WHERE hero_id=? AND visit=?
                """)) {
            change.setObject(1,id);
            change.setObject(2,visit);
            if (change.executeUpdate()!=1) throw new SQLException("Aufenthalt veraltet.","JA007");
        }
    }

    /**
     * Change the active writer within the travel transaction.
     * @param c travel transaction
     * @param id travelling character
     * @param previous required source visit
     * @param next already reserved visit at the destination
     * @throws SQLException on database failure
     * @throws IllegalArgumentException on superseded authority
     */
    static void cross(java.sql.Connection c,UUID id,UUID previous,UUID next) throws SQLException {
        try (var change=c.prepareStatement("""
                UPDATE game_world.checkpoint_head SET visit=?,revision=0,motion=0 WHERE hero_id=? AND visit=?
                """)) {
            change.setObject(1,next);
            change.setObject(2,id);
            change.setObject(3,previous);
            if (change.executeUpdate()!=1) throw new IllegalArgumentException("Aufenthalt veraltet.");
        }
    }

    /**
     * Invalidate outstanding snapshots in the same transaction as an immediate change.
     * @param c skill, teleport, death or final save transaction
     * @param id character, possibly without an active visit
     * @throws SQLException on database failure
     */
    static void supersede(java.sql.Connection c,UUID id) throws SQLException {
        try (var change=c.prepareStatement("UPDATE game_world.checkpoint_head SET revision=revision+1 WHERE hero_id=?")) {
            change.setObject(1,id);
            change.executeUpdate();
        }
    }

    /**
     * Detached checkpoint with a single authority and no mutable simulation references.
     * @param actor durable identity
     * @param visit current write authority
     * @param revision last acknowledged head
     * @param motion strictly increasing snapshot number within this visit
     * @param position validated location
     * @param pages captured changes
     * @param effects independent persistent timers
     * @param skills captured balances and effects
     * @param namespace map or durable private run key for exploration
     * @param seen UTC observation time for a connected seat
     * @param doors changed personal positions without current door states
     */
    record Snapshot(UUID actor,UUID visit,long revision,long motion,Location position,Map<Integer,String> pages,
                    Effects.Snapshot effects,de.jadventure.world.Abilities.State skills,String namespace,long seen,
                    List<FieldEdge.Segment> doors) {
        /**
         * @param actor durable identity
         * @param visit current write authority
         * @param revision last acknowledged head
         * @param motion strictly increasing snapshot number
         * @param position validated location
         * @param pages captured terrain changes
         * @param effects independent persistent timers
         * @param skills captured balances and effects
         * @param namespace map or durable private run key
         * @param seen UTC observation time for a connected seat
         */
        Snapshot(UUID actor,UUID visit,long revision,long motion,Location position,Map<Integer,String> pages,
                 Effects.Snapshot effects,de.jadventure.world.Abilities.State skills,String namespace,long seen) {
            this(actor,visit,revision,motion,position,pages,effects,skills,namespace,seen,null);
        }

        /** @param actor durable identity
         * @param visit current write authority
         * @param revision last acknowledged head
         * @param motion strictly increasing snapshot number
         * @param position validated location
         * @param pages captured changes
         * @param effects independent persistent timers
         * @param skills captured balances and effects */
        Snapshot(UUID actor,UUID visit,long revision,long motion,Location position,Map<Integer,String> pages,
                 Effects.Snapshot effects,de.jadventure.world.Abilities.State skills) {
            this(actor,visit,revision,motion,position,pages,effects,skills,position.level(),0);
        }

        /** Detach dirty pages from the writer. */
        Snapshot {
            pages=Map.copyOf(pages);
            if (doors!=null) doors=DoorPositions.checked(doors);
        }

        /** @return whether the snapshot uses a durable private run namespace */
        boolean privateRun() { return !namespace.equals(position.level()); }

        /**
         * Store all related data under the same checkpoint fence.
         * @param c transaction holding this character's head
         * @throws SQLException on storage failure
         */
        void writeTo(java.sql.Connection c) throws SQLException {
            timers(c,actor,effects);
            Skills.store(c,actor,skills);
            boolean privateRun=privateRun();
            boolean live=!privateRun || (pages.isEmpty() && doors==null) || PrivateRuns.exists(c,UUID.fromString(namespace.substring(1)));
            write(c,Map.of(actor,position),live?Map.of(actor,pages):Map.of(),Map.of(actor,namespace));
            if (live) DoorMemories.write(c,actor,namespace,doors);
            if (privateRun) PrivateRuns.touch(c,actor,visit,seen);
        }
    }

    /**
     * Outcome of a conditional checkpoint.
     * @param current authoritative head, negative when the visit ended
     * @param applied true only for the captured version
     */
    record Outcome(long current,boolean applied) {}

    /**
     * Commit exactly one current version. Never rebase an obsolete payload automatically.
     * @param snapshot immutable simulation capture
     * @return acknowledgement or current revision for a fresh capture
     * @throws IllegalStateException on storage failure
     */
    Outcome persist(Snapshot snapshot) {
        try {
            return database.transaction(c->{
                c.setNetworkTimeout(Runnable::run,5000);
                if (snapshot.privateRun()) PrivateRuns.lock(c);
                try (var update=c.prepareStatement("""
                        UPDATE game_world.checkpoint_head SET revision=revision+1,motion=?
                        WHERE hero_id=? AND visit=? AND revision=? AND motion<?
                        """)) {
                    update.setQueryTimeout(3);
                    update.setLong(1,snapshot.motion);
                    update.setObject(2,snapshot.actor);
                    update.setObject(3,snapshot.visit);
                    update.setLong(4,snapshot.revision);
                    update.setLong(5,snapshot.motion);
                    long start=System.nanoTime();
                    int count;
                    try { count=update.executeUpdate(); }
                    finally { database.locks.record(System.nanoTime()-start); }
                    if (count==0) {
                        try (var read=c.prepareStatement("SELECT revision FROM game_world.checkpoint_head WHERE hero_id=? AND visit=?")) {
                            read.setObject(1,snapshot.actor);
                            read.setObject(2,snapshot.visit);
                            try (var row=read.executeQuery()) { return new Outcome(row.next()?row.getLong(1):-1,false); }
                        }
                    }
                }
                snapshot.writeTo(c);
                return new Outcome(Math.incrementExact(snapshot.revision),true);
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Zwischenstand nicht bestätigt.",failure);
        }
    }
}
