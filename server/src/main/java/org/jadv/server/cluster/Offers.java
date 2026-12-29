package org.jadv.server.cluster;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.message.Game;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.config.StoreProfiles;
import org.jadv.server.simulation.LevelLoop;

/** One public slot and one optional automatic resident slot per approved host.
 * @param registry trusted deployment */
record Offers(Registry registry) {
    /** Comparable estimate of the next bottleneck.
     * @param server stable tie breaker
     * @param boot process qualified to claim this offer
     * @param starts competing loads on the same host
     * @param peak maximum predicted resource fraction */
    record Rank(UUID server,UUID boot,int starts,double peak) implements Comparable<Rank> {
        @Override public int compareTo(Rank other) {
            int byLoad=Double.compare(peak,other.peak);
            if (byLoad!=0) return byLoad;
            int byStarts=Integer.compare(starts,other.starts);
            return byStarts!=0?byStarts:server.toString().compareTo(other.server.toString());
        }
    }

    /** Include a cold map allocation and step allowance, then use measured turn cost when larger.
     * @param route persistent map key
     * @param load latest measurement from an eligible process
     * @param ceiling maximum heap in bytes
     * @param capacity configured player slots
     * @param measured previous smoothed turn cost of this route
     * @return largest fraction after placement, infinity for unusable offers */
    static double peak(String route,Registry.Load load,long ceiling,int capacity,long measured) {
        if (ceiling<=0 || capacity<=0 || load.cpu()<0 || !Double.isFinite(load.cpu()) || load.heap()<0
                || load.step()<0 || load.behind()<0 || load.players()<0 || load.reserved()<0) return Double.POSITIVE_INFINITY;
        boolean meadow=AreaStore.Mapping.route(route).level().key().equals("drachenwiese");
        double bytes=meadow?32*1024*1024:16*1024*1024;
        double turn=Math.max(meadow?4_000_000:2_000_000,measured);
        double memory=(load.heap()+bytes)/ceiling;
        double slots=(load.players()+(double)load.reserved()+(AreaStore.Mapping.resident(route)?0:1))/capacity;
        double cpu=load.cpu()+turn/LevelLoop.PERIOD;
        double ticks=(load.step()+turn)/LevelLoop.PERIOD+load.behind()/10.0;
        return Math.max(Math.max(memory,slots),Math.max(cpu,ticks));
    }

    /** Check actual UPDATE authority and connection mode without changing a row.
     * @param db verified target
     * @param table internal writer table name
     * @throws SQLException if the candidate cannot take ownership here */
    private static void writable(Database db,String table) throws SQLException {
        db.control(c->{
            try (var q=c.prepareStatement("""
                    SELECT NOT pg_is_in_recovery() AND current_setting('transaction_read_only')='off'
                        AND has_table_privilege(?, 'UPDATE')
                    """)) {
                q.setString(1,table);
                try (var r=q.executeQuery()) { if (!r.next() || !r.getBoolean(1)) throw Registry.stale(); }
            }
            return null;
        });
    }

    /** Publish only after checking listener, role, content and actual storage access outside the transaction.
     * @param store freshly checked content
     * @param load current utilization
     * @param capacity process capacity
     * @param sampled directory time before qualification
     * @throws SQLException on conflicting policy or storage failure */
    void report(AreaStore store,Registry.Load load,int capacity,java.time.OffsetDateTime sampled) throws SQLException {
        var area=store.mapping();
        writable(registry.getTargets().game(StoreProfiles.DatabaseId.DB1),"zone_store.writer");
        writable(store.db(),"zone_data.area");
        var nodes=registry.nodes;
        if (!nodes.automatic().contains(area.zone()) || !nodes.allows(area.zone(),nodes.self())) throw Registry.stale();
        registry.getDirectory().control(c->{
            Registry.available(c);
            try (var q=c.prepareStatement("""
                    INSERT INTO zone_registry.offer VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    ON CONFLICT(instance,server) DO UPDATE SET boot=excluded.boot,revision=excluded.revision,
                    reported=excluded.reported,protocol=excluded.protocol,content=excluded.content,policy=excluded.policy,
                    heap=excluded.heap,ceiling=excluded.ceiling,cpu=excluded.cpu,step_ns=excluded.step_ns,
                    behind=excluded.behind,players=excluded.players,reserved=excluded.reserved,capacity=excluded.capacity
                    """)) {
                q.setObject(1,area.instance());
                q.setObject(2,nodes.self().id());
                q.setObject(3,registry.boot);
                q.setLong(4,area.revision());
                q.setObject(5,sampled);
                q.setInt(6,AccountPacket.VERSION);
                q.setString(7,Game.CONTENT);
                q.setString(8,nodes.policy(area.zone()));
                q.setLong(9,load.heap());
                q.setLong(10,Runtime.getRuntime().maxMemory());
                q.setDouble(11,load.cpu());
                q.setLong(12,load.step());
                q.setInt(13,load.behind());
                q.setInt(14,load.players());
                q.setInt(15,load.reserved());
                q.setInt(16,capacity);
                q.executeUpdate();
            }
            return null;
        });
    }

    /** Both the election and the actual update must see a fresh candidate and, for a resident, a live parent. */
    static final String ELIGIBLE="""
            o.reported<=clock_timestamp() AND o.reported>clock_timestamp()-interval '15 seconds'
            AND (NOT ? OR EXISTS(SELECT 1 FROM zone_registry.zone z WHERE z.server=o.server
                AND z.boot=o.boot AND position('/' in z.zone)=0 AND z.phase='READY' AND z.deadline>clock_timestamp()
                AND z.reported<=clock_timestamp() AND z.reported>clock_timestamp()-interval '15 seconds'))
            """;

    /** Bound both lock acquisition and a paused JVM holding the election lock on the directory side.
     * @param c allocation transaction
     * @throws SQLException when another election or offline work prevents a timely decision */
    static void serialize(Connection c) throws SQLException {
        try (var lock=c.createStatement()) {
            lock.execute("SET LOCAL idle_in_transaction_session_timeout='2s'");
            lock.execute("SET LOCAL statement_timeout='2s'");
            Registry.available(c);
            lock.execute("SELECT pg_advisory_xact_lock(1245996122)");
        }
    }

    /** A single short directory transaction resolves both competition for a route and for the final host slot.
     * @param area placement pinned before this attempt
     * @return exclusive start for this boot, null to follow a live or pending activation or wait for capacity
     * @throws SQLException on maintenance, changed topology or unavailable directory */
    Registry.Owner tryStart(AreaStore.Mapping area) throws SQLException {
        return registry.getDirectory().control(c->{
            serialize(c);
            try (var q=c.prepareStatement("""
                    SELECT turn_cost FROM zone_registry.zone
                    WHERE instance=? AND revision=? AND automatic AND policy=? AND installed AND content=? AND protocol=?
                      AND (phase='STOPPED' OR deadline<=clock_timestamp()) FOR UPDATE
                    """)) {
                q.setObject(1,area.instance());
                q.setLong(2,area.revision());
                q.setString(3,registry.nodes.policy(area.zone()));
                q.setString(4,Game.CONTENT);
                q.setInt(5,AccountPacket.VERSION);
                try (var r=q.executeQuery()) {
                    if (!r.next()) return null;
                    var winner=best(c,area,r.getLong(1));
                    if (winner==null || !winner.server.equals(registry.nodes.self().id()) || !winner.boot.equals(registry.boot))
                        return null;
                    return registry.claim(c,area);
                }
            }
        });
    }

    /** Read no network or other target while holding the allocation lock.
     * @param c serialized transaction
     * @param area intended instance
     * @param measured previous smoothed step duration
     * @return best available offer or null
     * @throws SQLException if directory access fails */
    private Rank best(Connection c,AreaStore.Mapping area,long measured) throws SQLException {
        boolean resident=AreaStore.Mapping.resident(area.zone());
        try (var q=c.prepareStatement("""
                SELECT o.*,(SELECT count(*) FROM zone_registry.zone z WHERE z.server=o.server
                    AND z.phase='STARTING' AND z.deadline>clock_timestamp()) AS starts
                FROM zone_registry.offer o WHERE instance=? AND revision=? AND protocol=? AND content=? AND policy=?
                AND NOT EXISTS(SELECT 1 FROM zone_registry.zone z WHERE z.server=o.server AND z.automatic
                    AND (position('/' in z.zone)>0)=? AND z.phase<>'STOPPED' AND z.deadline>clock_timestamp())
                AND
                """+ELIGIBLE)) {
            q.setObject(1,area.instance());
            q.setLong(2,area.revision());
            q.setInt(3,AccountPacket.VERSION);
            q.setString(4,Game.CONTENT);
            q.setString(5,registry.nodes.policy(area.zone()));
            q.setBoolean(6,resident);
            q.setBoolean(7,resident);
            Rank best=null;
            try (var r=q.executeQuery()) {
                while (r.next()) {
                    var id=r.getObject("server",UUID.class);
                    if (!registry.nodes.allows(area.zone(),registry.nodes.peers().get(id))) continue;
                    var load=new Registry.Load(r.getInt("players"),r.getInt("reserved"),r.getLong("heap"),
                            r.getDouble("cpu"),r.getLong("step_ns"),r.getInt("behind"));
                    double peak=peak(area.zone(),load,r.getLong("ceiling"),r.getInt("capacity"),measured);
                    var rank=new Rank(id,r.getObject("boot",UUID.class),r.getInt("starts"),peak);
                    if (peak<=1 && (best==null || rank.compareTo(best)<0)) best=rank;
                }
            }
            return best;
        }
    }
}
