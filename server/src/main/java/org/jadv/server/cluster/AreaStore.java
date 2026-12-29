package org.jadv.server.cluster;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.level.model.LevelDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.Targets;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.StoreProfiles;
import org.jadv.server.content.Frontier;
import org.jadv.server.simulation.InstanceDirectory;

/** The complete instanced data set. Economic state and personal observations never enter this store.
 * @param db selected physical profile
 * @param mapping immutable directory selection */
public record AreaStore(Database db,Mapping mapping) {
    /** One committed placement. The server identity is deliberately not part of it.
     * @param destination level and route
     * @param run persistent playthrough
     * @param revision placement version
     * @param store logical profile
     * @param identity physical deployment */
    public record Mapping(InstanceDirectory.Destination destination,InstanceDirectory.InstanceId run,long revision,
                   StoreProfiles.DatabaseId store,UUID identity) {
        /** Decode one verified directory row.
         * @param zone persisted route
         * @param instance registered UUID
         * @param revision assignment version
         * @param target profile identifier
         * @param identity physical deployment
         * @return typed choice
         * @throws SQLException on unsupported destination */
        static Mapping read(String zone,UUID instance,long revision,String target,UUID identity) throws SQLException {
            return new Mapping(route(zone),new InstanceDirectory.InstanceId(instance),revision,
                    Targets.stored(target),identity);
        }

        /** Decode a fixed route.
         * @param name registry key
         * @return versioned public or resident destination */
        public static InstanceDirectory.Destination route(String name) {
            var fields=name.split("/",2);
            return new InstanceDirectory.Destination(new InstanceDirectory.LevelId(fields[0],1),
                    fields.length==1?"public":fields[1]);
        }

        /** Distinguish an auxiliary route from the shared public destination.
         * @param name enrolled route
         * @return whether admission is simulation-only */
        public static boolean resident(String name) { return NodeSettings.resident(name); }

        /** Encode the placement for SQL.
         * @return persistent route */
        public String zone() {
            return destination.level().key()+(destination.route().equals("public")?"":"/"+destination.route());
        }

        /** Convert the domain identity to a JDBC value.
         * @return registered UUID */
        public UUID instance() { return run.value(); }

        /** Encode the storage choice for SQL.
         * @return profile key */
        public String target() { return store.key(); }
    }

    /** Address another revision without changing the physical store.
     * @param revision signed placement version
     * @return handle for exactly that revision */
    public AreaStore atRevision(long revision) {
        return new AreaStore(db,new Mapping(mapping.destination,mapping.run,revision,mapping.store,mapping.identity));
    }

    /** Released placements for the bundled terrain and catalogues.
     * @param zone required template
     * @param content required bundle
     * @param start default arrival
     * @param dragon patrol origin
     * @param beacon optional light */
    public record Edition(String zone,String content,Point start,Point dragon,Point beacon) {
        /** Resolve the positions of the bundled level.
         * @param level stable template
         * @return the supported release
         * @throws SQLException on a missing dependency */
        public static Edition released(String level) throws SQLException {
            if (Frontier.ID.equals(level))
                return new Edition(level,Game.CONTENT,Frontier.ROAD,new Point(120,12),new Point(160.5,15.5));
            if (!"drachenwiese".equals(level)) throw Registry.stale();
            var starts=LevelDefinition.meadow(ItemSpawn.defaults()).starts();
            return new Edition(level,Game.CONTENT,starts.get("Robin"),starts.get("Drache"),null);
        }
    }

    /** Complete transferable state. Loads count successfully read editions, not player admissions.
     * @param payload immutable edition
     * @param loads persistent activation counter
     * @param digest checksum over instance, counter and exact payload */
    public record Snapshot(String payload,long loads,String digest) {
        /** Tie edition bytes and activation count to one playthrough.
         * @param instance permanent identifier
         * @param payload exact source bytes as UTF-8 text
         * @param loads number of loaded editions
         * @return the checksummed record */
        static Snapshot create(UUID instance,String payload,long loads) {
            try {
                var bytes=(instance+"\n"+loads+"\n"+payload).getBytes(StandardCharsets.UTF_8);
                return new Snapshot(payload,loads,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            } catch (java.security.NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
        }

        /** Compare both the digest and the installed template.
         * @param mapping expected deployment
         * @return validated reference data
         * @throws SQLException on a corrupt or unsupported edition */
        public Edition verify(Mapping mapping) throws SQLException {
            if (loads<0 || !equals(create(mapping.instance(),payload,loads))) throw Registry.stale();
            try {
                var edition=Game.JSON.readValue(payload,Edition.class);
                if (!Edition.released(mapping.destination.level().key()).equals(edition)) throw Registry.stale();
                return edition;
            } catch (IOException malformed) { throw Registry.stale(); }
        }
    }

    /** Give a new game store a stable identity, sharing the booking identity for db1.
     * @param db approved target
     * @param id proposed identity for first installation only
     * @return actual deployment
     * @throws SQLException on missing schema or conflicting history */
    static UUID install(Database db,UUID id) throws SQLException {
        return db.control(c->{
            ZoneSchema.DATA.apply(c);
            try (var q=c.prepareStatement("INSERT INTO zone_data.deployment VALUES (1,?) ON CONFLICT(id) DO NOTHING")) {
                q.setObject(1,id);
                q.executeUpdate();
            }
            return identity(c);
        });
    }

    /** Read the durable identity independently of network addresses.
     * @param c selected profile
     * @return persistent deployment
     * @throws SQLException on missing identity */
    private static UUID identity(Connection c) throws SQLException {
        try (var sql=c.createStatement();var rows=sql.executeQuery("SELECT identity FROM zone_data.deployment WHERE id=1")) {
            if (!rows.next()) throw Registry.stale();
            return rows.getObject(1,UUID.class);
        }
    }

    /** Validate the migration history before accepting this physical deployment.
     * @param c selected profile
     * @throws SQLException on incomplete schema or a different physical deployment */
    public void verify(Connection c) throws SQLException {
        ZoneSchema.DATA.verify(c);
        if (!mapping.identity.equals(identity(c))) throw Registry.stale();
    }

    /** Create only an unpublished first release, never rebuild a missing published area.
     * @throws SQLException on missing dependencies or a conflicting area */
    void initialize() throws SQLException {
        db.control(c->{
            verify(c);
            try {
                String payload=Game.JSON.writeValueAsString(Edition.released(mapping.destination.level().key()));
                insert(c,Snapshot.create(mapping.instance(),payload,0),1);
            } catch (IOException corrupt) { throw Registry.stale(); }
            read(c);
            return null;
        });
    }

    /** Insert on first enrollment or while staging an offline copy.
     * @param c verified target
     * @param state complete data
     * @param revision positive for enrollment, negative for unpublished copies
     * @throws SQLException on invalid data */
    public void insert(Connection c,Snapshot state,long revision) throws SQLException {
        state.verify(mapping);
        try (var q=c.prepareStatement("""
                INSERT INTO zone_data.area(instance,zone,revision,payload,loads,digest)
                VALUES(?,?,?,?,?,?) ON CONFLICT(instance) DO NOTHING
                """)) {
            q.setObject(1,mapping.instance());
            q.setString(2,mapping.zone());
            q.setLong(3,revision);
            q.setString(4,state.payload);
            q.setLong(5,state.loads);
            q.setString(6,state.digest);
            q.executeUpdate();
        }
    }

    /** Require a unique match for the registered playthrough and placement.
     * @param c selected database transaction
     * @return exactly one complete, supported data set
     * @throws SQLException on missing or stale content */
    public Snapshot read(Connection c) throws SQLException {
        verify(c);
        try (var q=c.prepareStatement("SELECT payload,loads,digest FROM zone_data.area WHERE instance=? AND zone=? AND revision=?")) {
            q.setObject(1,mapping.instance());
            q.setString(2,mapping.zone());
            q.setLong(3,mapping.revision);
            try (var rows=q.executeQuery()) {
                if (!rows.next()) throw Registry.stale();
                var state=new Snapshot(rows.getString(1),rows.getLong(2),rows.getString(3));
                state.verify(mapping);
                return state;
            }
        }
    }

    /** Load and count this activation under the local writer lock.
     * @param guard same activation as the booking fence
     * @return required level data for the simulation
     * @throws SQLException on stale authority, damaged data or concurrent update */
    Edition load(ZoneFence guard) throws SQLException {
        if (guard==null || !mapping.instance().equals(guard.getOwner().instance())
                || mapping.revision!=guard.getOwner().revision() || !mapping.zone().equals(guard.getZone())) throw Registry.stale();
        return db.execute(c->{
            var old=read(c);
            var next=Snapshot.create(mapping.instance(),old.payload,Math.incrementExact(old.loads));
            try (var q=c.prepareStatement("UPDATE zone_data.area SET loads=?,digest=? WHERE instance=? AND revision=? AND digest=?")) {
                q.setLong(1,next.loads);
                q.setString(2,next.digest);
                q.setObject(3,mapping.instance());
                q.setLong(4,mapping.revision);
                q.setString(5,old.digest);
                if (q.executeUpdate()!=1) throw Registry.stale();
            }
            return old.verify(mapping);
        },guard);
    }
}
