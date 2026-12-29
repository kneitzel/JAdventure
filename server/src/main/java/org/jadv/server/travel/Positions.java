package org.jadv.server.travel;

import com.google.protobuf.ByteString;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.simulation.facade.Party.Location;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.map.DoorPositions;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.port.Transactions.Paged;
import org.jadv.server.character.Effects;
import org.jadv.server.character.Skills;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.Possessions;

/** Durable account-world positions, independent of local profile saves. */
@lombok.RequiredArgsConstructor
public final class Positions {
    /** Authored dynamic symbols belong to their palette. Built-in symbols are stable. */
    private static final java.util.regex.Pattern DYNAMIC_CELLS=java.util.regex.Pattern.compile("[\ue000-\uf8ff]");

    /** Selected database. */
    private final Paged database;

    /**
     * @param id verified character
     * @return saved position or null for a new character
     */
    public Location load(UUID id) {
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
    public Map<Integer,String> memory(UUID hero,String level) {
        var result=new java.util.HashMap<Integer,String>();
        readPages(hero,level,(index,page)->result.put(index,page.cells()));
        return result;
    }

    /**
     * Checks each saved page before admission but retains only a bounded working set.
     * @param hero verified character
     * @param level stable destination
     * @return private exploration for this stay only
     * @throws IllegalStateException on storage failure
     */
    public Knowledge exploration(UUID hero,String level) { return exploration(hero,level,false); }

    private Knowledge exploration(UUID hero,String level,boolean authored) {
        int limit=database.pageSize();
        var memory=authored?Knowledge.authored(limit,index->page(hero,level,index)):
                new Knowledge(limit,index->page(hero,level,index).cells());
        readPages(hero,level,memory::restore);
        try {
            memory.restoreDoors(database.transaction(c -> DoorMemories.read(c,hero,level)));
        } catch (SQLException failure) {
            throw new IllegalStateException("Türpositionen nicht lesbar.",failure);
        }
        return memory;
    }

    /**
     * Opens one authored visit while preserving only safely understood remembered symbols.
     * @param hero verified character
     * @param level stable destination
     * @param palette effective palette of the loaded activation
     * @return bounded personal exploration
     * @throws IllegalStateException if the preparation or read cannot be confirmed
     */
    public de.jadventure.world.perception.Knowledge authoredExploration(UUID hero,String level,List<org.jadv.protocol.terrain.Surface> palette) {
        try {
            String fingerprint=de.jadventure.world.content.exchange.ContentPackage.checksum(
                    org.jadv.protocol.message.Game.JSON.writeValueAsBytes(palette));
            database.transaction(connection -> {
                updateMemoryPalette(connection,hero,level,fingerprint);
                return null;
            });
            return exploration(hero,level,true);
        } catch (SQLException | com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException("Geländeerinnerung nicht lesbar.",failure);
        }
    }

    /**
     * Keeps the same palette's pages and forgets only edition-dependent symbols when it changes.
     * @param connection caller transaction
     * @param hero verified character
     * @param level stable destination
     * @param fingerprint exact loaded palette
     * @throws SQLException if the palette transition cannot be stored
     */
    private static void updateMemoryPalette(java.sql.Connection connection, UUID hero,String level,String fingerprint)
            throws SQLException {
        try (var read=connection.prepareStatement("""
                SELECT fingerprint FROM game_world.authored_palette_memory WHERE hero_id=? AND level_id=?
                """)) {
            read.setObject(1,hero);
            read.setString(2,level);
            try (var row=read.executeQuery()) {
                if (row.next() && fingerprint.equals(row.getString(1))) return;
            }
        }
        try (var read=connection.prepareStatement("""
                SELECT page_id,cells FROM game_world.knowledge WHERE hero_id=? AND level_id=?
                """);
             var replace=connection.prepareStatement("""
                UPDATE game_world.knowledge SET cells=? WHERE hero_id=? AND level_id=? AND page_id=?
                """)) {
            read.setObject(1,hero);
            read.setString(2,level);
            replace.setObject(2,hero);
            replace.setString(3,level);
            try (var rows=read.executeQuery()) {
                while (rows.next()) {
                    String old=rows.getString(2);
                    String checked=DYNAMIC_CELLS.matcher(old).replaceAll("?");
                    if (!checked.equals(old)) {
                        replace.setString(1,checked);
                        replace.setInt(4,rows.getInt(1));
                        replace.addBatch();
                    }
                }
            }
            replace.executeBatch();
        }
        try (var marker=connection.prepareStatement("""
                UPDATE game_world.authored_palette_memory SET fingerprint=? WHERE hero_id=? AND level_id=?
                """)) {
            marker.setString(1,fingerprint);
            marker.setObject(2,hero);
            marker.setString(3,level);
            if (marker.executeUpdate()==1) return;
        }
        try (var marker=connection.prepareStatement("""
                INSERT INTO game_world.authored_palette_memory (hero_id,level_id,fingerprint) VALUES (?,?,?)
                """)) {
            marker.setObject(1,hero);
            marker.setString(2,level);
            marker.setString(3,fingerprint);
            marker.executeUpdate();
        }
    }

    /**
     * Streams a stable set of pages into the selected projection.
     * @param hero verified character
     * @param level stable destination
     * @param accept consumes one committed page
     * @throws IllegalStateException on storage failure
     */
    private void readPages(UUID hero,String level,java.util.function.BiConsumer<Integer,Knowledge.Page> accept) {
        try {
            database.transaction(c->{
                try (var sql=c.prepareStatement(
                        "SELECT page_id,cells,own_cells FROM game_world.knowledge WHERE hero_id=? AND level_id=?")) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    sql.setFetchSize(database.pageSize());
                    try (var rows=sql.executeQuery()) {
                        while (rows.next()) accept.accept(rows.getInt(1),page(rows,2));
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
    private Knowledge.Page page(UUID hero,String level,int index) {
        try {
            return database.transaction(c->{
                try (var sql=c.prepareStatement(
                        "SELECT cells,own_cells FROM game_world.knowledge WHERE hero_id=? AND level_id=? AND page_id=?")) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    sql.setInt(3,index);
                    try (var row=sql.executeQuery()) {
                        if (!row.next()) throw new IllegalStateException("Erkundungsseite fehlt.");
                        return page(row,1);
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Erkundung nicht lesbar.",failure);
        }
    }

    /** Decode optional provenance while leaving older terrain pages valid. */
    private static Knowledge.Page page(java.sql.ResultSet row,int column) throws SQLException {
        var own=row.getBytes(column+1);
        return new Knowledge.Page(row.getString(column),own==null?ByteString.EMPTY:ByteString.copyFrom(own));
    }

    /**
     * Import a local fixture before admission.
     * @param locations positions by character
     * @throws IllegalStateException on storage failure
     */
    public void save(Map<UUID,Location> locations) { save(locations,Map.of()); }

    /**
     * Import a local fixture including terrain before admission.
     * @param locations positions by character
     * @param terrain private knowledge
     * @throws IllegalStateException on storage failure
     */
    public void save(Map<UUID,Location> locations,Map<UUID,Map<Integer,String>> terrain) {
        try {
            database.transaction(c->{
                for (var id:locations.keySet().stream().sorted().toList()) supersede(c,id);
                write(c,locations,terrain,Map.of(),Map.of());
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
    public void flush(java.util.List<Snapshot> captures) {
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
     * @param personal direct-sight evidence captured with the matching page
     * @throws SQLException on write failure
     */
    private static void write(java.sql.Connection connection,Map<UUID,Location> locations,
                              Map<UUID,Map<Integer,String>> terrain,Map<UUID,String> namespaces,
                              Map<UUID,Map<Integer,ByteString>> personal) throws SQLException {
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
                "INSERT INTO game_world.knowledge(hero_id,level_id,page_id,cells,own_cells) VALUES(?,?,?,?,?)")) {
            for (var entry:terrain.entrySet()) {
                var id=entry.getKey();
                for (var page:entry.getValue().entrySet()) {
                    for (var sql:java.util.List.of(remove,add)) {
                        sql.setObject(1,id);
                        sql.setString(2,namespaces.getOrDefault(id,locations.get(id).level()));
                        sql.setInt(3,page.getKey());
                    }
                    add.setString(4,page.getValue());
                    var proof=personal.getOrDefault(id,Map.of()).get(page.getKey());
                    add.setBytes(5,proof==null?null:proof.toByteArray());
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
    public UUID claim(UUID id,Possessions possessions,long now) {
        return claim(id,possessions,now,null);
    }

    /** @param id verified character
     * @param possessions owner of active timers
     * @param now UTC admission time
     * @param run saved private run, absent on public maps
     * @return durable visit including its private seat */
    UUID claim(UUID id,Possessions possessions,long now,PrivateRuns.Run run) {
        return claim(id,possessions,now,run,null).visit();
    }

    /** @param visit new active checkpoint owner
     * @param arrival confirmed paid arrival whose first checkpoint is still pending */
    public record Claim(UUID visit,Journeys.Result arrival) {}

    /** Independent timers and any paid arrival state acquired in one transaction. */
    private record ClaimedState(Effects effects,Journeys.Result arrival) {}

    /** @param id verified character
     * @param possessions owner of active timers
     * @param now UTC admission time
     * @param run saved private run, absent on public maps
     * @param paidLevel admitted zone for an exact paid receipt, or null outside the paid profile
     * @return durable visit and uncheckpointed arrival for this character */
    public Claim claim(UUID id,Possessions possessions,long now,PrivateRuns.Run run,String paidLevel) {
        UUID visit=UUID.randomUUID();
        try {
            var state=database.transaction(c->{
                if (run!=null) PrivateRuns.lock(c);
                UUID previousVisit=null;
                String effects=null;
                try (var previous=c.prepareStatement("SELECT visit,effects FROM game_world.checkpoint_head WHERE hero_id=? FOR UPDATE")) {
                    previous.setObject(1,id);
                    try (var row=previous.executeQuery()) {
                        if (row.next()) {
                            previousVisit=row.getObject(1,UUID.class);
                            effects=row.getString(2);
                        }
                    }
                }
                try (var change=c.prepareStatement("UPDATE game_world.checkpoint_head SET visit=?,revision=0,motion=0 WHERE hero_id=?");
                     var insert=c.prepareStatement("INSERT INTO game_world.checkpoint_head VALUES(?,?,0,0,NULL)")) {
                    change.setObject(1,visit);
                    change.setObject(2,id);
                    if (change.executeUpdate()==0) {
                        insert.setObject(1,id);
                        insert.setObject(2,visit);
                        insert.executeUpdate();
                    }
                }
                if (run!=null) PrivateRuns.restore(c,id,run,visit,now);
                var arrival=paidLevel==null || previousVisit==null?null:Journeys.claimArrival(c,id,previousVisit,visit,paidLevel);
                if (effects==null) return new ClaimedState(null,arrival);
                var saved=CatalogStore.decode(effects,Effects.Snapshot.class);
                if (!id.equals(saved.target())) throw new SQLException("Fremde Wirkungen");
                return new ClaimedState(Effects.restore(saved,now),arrival);
            });
            possessions.restore(id,state.effects());
            return new Claim(visit,state.arrival());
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
    public static void fence(java.sql.Connection c,UUID id,UUID visit) throws SQLException {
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
    public static void cross(java.sql.Connection c,UUID id,UUID previous,UUID next) throws SQLException {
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
    public static void supersede(java.sql.Connection c,UUID id) throws SQLException {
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
     * @param personal direct-sight evidence aligned with the captured pages
     */
    public record Snapshot(UUID actor,UUID visit,long revision,long motion,Location position,Map<Integer,String> pages,
                    Effects.Snapshot effects,de.jadventure.world.combat.model.Abilities.State skills,String namespace,long seen,
                    List<FieldEdge.Segment> doors,Map<Integer,ByteString> personal) {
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
                 Effects.Snapshot effects,de.jadventure.world.combat.model.Abilities.State skills,String namespace,long seen) {
            this(actor,visit,revision,motion,position,pages,effects,skills,namespace,seen,null,Map.of());
        }

        /** @param actor durable identity
         * @param visit current write authority
         * @param revision last acknowledged head
         * @param motion strictly increasing snapshot number
         * @param position validated location
         * @param pages captured changes
         * @param effects independent persistent timers
         * @param skills captured balances and effects */
        public Snapshot(UUID actor,UUID visit,long revision,long motion,Location position,Map<Integer,String> pages,
                 Effects.Snapshot effects,de.jadventure.world.combat.model.Abilities.State skills) {
            this(actor,visit,revision,motion,position,pages,effects,skills,position.level(),0);
        }

        /** Detach dirty pages from the writer. */
        public Snapshot {
            pages=Map.copyOf(pages);
            personal=Map.copyOf(personal);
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
            write(c,Map.of(actor,position),live?Map.of(actor,pages):Map.of(),Map.of(actor,namespace),Map.of(actor,personal));
            if (live) DoorMemories.write(c,actor,namespace,doors);
            if (privateRun) PrivateRuns.touch(c,actor,visit,seen);
            Journeys.clearArrival(c,actor,visit);
        }
    }

    /**
     * Outcome of a conditional checkpoint.
     * @param current authoritative head, negative when the visit ended
     * @param applied true only for the captured version
     */
    public record Outcome(long current,boolean applied) {}

    /**
     * Commit exactly one current version. Never rebase an obsolete payload automatically.
     * @param snapshot immutable simulation capture
     * @return acknowledgement or current revision for a fresh capture
     * @throws IllegalStateException on storage failure
     */
    public Outcome persist(Snapshot snapshot) {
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
                    finally { database.recordLock(System.nanoTime()-start); }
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
