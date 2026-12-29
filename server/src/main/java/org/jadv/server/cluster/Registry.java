package org.jadv.server.cluster;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.message.Game;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.Targets;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.config.StoreProfiles;

/** PostgreSQL directory for explicitly assigned shared zones. No gameplay or credentials belong here. */
public final class Registry implements AutoCloseable {
    /** All resident and public activations report the same process launch. */
    final UUID boot=UUID.randomUUID();
    /** Reuse the booking pool for the identical physical profile. */
    final boolean shared;
    /** Directory profile, isolated only if the operator selected a different connection. */
    @lombok.Getter
    private final Database directory;
    /** Profile lifetime is bounded by the local service. */
    @lombok.Getter
    private final Targets targets;
    /** Local allowlist including this process. */
    final NodeSettings nodes;
    /** Operator-selected process responsibilities and limits. */
    private final ServerSettings settings;

    /** Durable identity of one writer, independent of the address and database connection.
     * @param instance stable playthrough
     * @param server approved host
     * @param boot unique process launch
     * @param activation unique load of the playthrough
     * @param term increasing owner number
     * @param revision selected data placement revision */
    public record Owner(UUID instance,UUID server,UUID boot,UUID activation,long term,long revision) {}

    /** Compact non-secret health report.
     * @param players current occupants
     * @param reserved pending entry reservations
     * @param heap used heap bytes
     * @param cpu process load fraction, negative if unavailable
     * @param step last measured simulation duration in nanoseconds
     * @param behind missed ticks */
    public record Load(int players,int reserved,long heap,double cpu,long step,int behind) {}

    /** Select exactly one configured catalogue. Only an absent override means the booking database.
     * @param target common booking store
     * @param nodes reviewed deployment */
    public Registry(Database target,NodeSettings nodes) {
        this.nodes=nodes;
        settings=target.getSettings();
        targets=new Targets(target);
        directory=targets.registry();
        shared=directory==target;
    }

    /** Serialize every server reservation with the durable maintenance barrier.
     * @param c registry transaction
     * @throws SQLException while a transfer owns the deployment */
    public static void available(java.sql.Connection c) throws SQLException {
        try (var sql=c.createStatement();var rows=sql.executeQuery(
                "SELECT 1 FROM zone_registry.maintenance WHERE id=1 AND instance IS NULL FOR SHARE")) {
            if (!rows.next()) throw stale();
        }
    }

    /** Bind a logical profile to a single physical deployment.
     * @param c registry transaction
     * @param name logical key
     * @param identity actual deployment
     * @throws SQLException if an existing key refers to different data */
    private static void register(java.sql.Connection c,String name,UUID identity) throws SQLException {
        try (var q=c.prepareStatement("""
                INSERT INTO zone_registry.profile VALUES(?,?) ON CONFLICT(name)
                DO UPDATE SET identity=excluded.identity WHERE zone_registry.profile.identity=excluded.identity
                """)) {
            q.setString(1,name);
            q.setObject(2,identity);
            if (q.executeUpdate()!=1) throw stale();
        }
    }

    /** Retain the last confirmed minimum for each target during migration and offline moves.
     * @param booking term for the economic writer
     * @param content term for the published edition */
    public record Markers(long booking,long content) {
        /** Compare the last known grants to the actual physical rows before accepting a source.
         * @param db1 common booking store
         * @param source original physical placement, including an already demoted row during recovery
         * @throws SQLException on rollback, a missing grant or active use */
        public void verify(Database db1,AreaStore source) throws SQLException {
            verify(db1,"zone_store.writer",source.mapping().instance(),booking);
            verify(source.db(),"zone_data.area",source.mapping().instance(),content);
        }

        /** Require an intact, released grant before copying data from this store.
         * @param db physical profile
         * @param table internal writer relation
         * @param instance persistent route key
         * @param term minimum confirmed term
         * @throws SQLException on missing or conflicting authority */
        private static void verify(Database db,String table,UUID instance,long term) throws SQLException {
            db.control(c->{
                c.setReadOnly(true);
                try (var q=c.prepareStatement("SELECT term FROM "+table+" WHERE instance=? AND deadline<=clock_timestamp()")) {
                    q.setObject(1,instance);
                    try (var r=q.executeQuery()) { if (!r.next() || r.getLong(1)<term) throw stale(); }
                }
                return null;
            });
        }
    }

    /** Preserve legacy grants instead of silently adopting older copies. A moved edition without a
     * recorded term needs one verified clean activation on the predecessor before upgrade.
     * @param target common booking store
     * @return legacy terms to compare again under the schema lock
     * @throws SQLException if an existing installation is inconsistent or still running */
    private Map<UUID,Long> legacy(Database target) throws SQLException {
        var terms=directory.control(c->{
            c.setReadOnly(true);
            var prior=new java.util.HashMap<UUID,Long>();
            try (var sql=c.createStatement()) {
                try (var row=sql.executeQuery("SELECT to_regclass('zone_registry.schema_history')")) {
                    if (!row.next() || row.getString(1)==null) return prior;
                }
                try (var row=sql.executeQuery("SELECT max(version) FROM zone_registry.schema_history")) {
                    if (!row.next() || row.getInt(1)!=2) return prior;
                }
                try (var r=sql.executeQuery("SELECT instance,term,phase,installed FROM zone_registry.zone")) {
                    while (r.next()) {
                        if (!"STOPPED".equals(r.getString(3)) || !r.getBoolean(4)) throw stale();
                        prior.put(r.getObject(1,UUID.class),r.getLong(2));
                    }
                }
            }
            return prior;
        });
        for (var entry:terms.entrySet()) {
            var term=entry.getValue();
            new Markers(term,term).verify(target,area(mapping(entry.getKey())));
        }
        return terms;
    }

    /** Create the first set of immutable routes offline. Repeating setup cannot reassign a zone.
     * @param target common booking store
     * @throws SQLException on conflicting assignments or inaccessible storage */
    void install(Database target) throws SQLException {
        var prior=legacy(target);
        UUID store=ZoneFence.identify(target,true);
        if (!store.equals(AreaStore.install(target,store))) throw stale();
        UUID second=targets.split()?AreaStore.install(targets.game(StoreProfiles.DatabaseId.DB2),UUID.randomUUID()):null;
        directory.control(c->{
            try (var sql=c.createStatement();var r=sql.executeQuery("SELECT pg_try_advisory_xact_lock(1245996121)")) {
                if (!r.next() || !r.getBoolean(1)) throw stale();
            }
            ZoneSchema.REGISTRY.apply(c);
            available(c);
            for (var entry:prior.entrySet()) {
                try (var q=c.prepareStatement("""
                        UPDATE zone_registry.zone SET booking_term=term,data_term=term
                        WHERE instance=? AND term=? AND phase='STOPPED' AND deadline<=clock_timestamp()
                        """)) {
                    q.setObject(1,entry.getKey());
                    q.setLong(2,entry.getValue());
                    if (q.executeUpdate()!=1) throw stale();
                }
            }
            register(c,"db1",store);
            if (second!=null) register(c,"db2",second);
            for (var entry:nodes.routes().entrySet()) {
                var n=entry.getValue();
                var route=AreaStore.Mapping.route(entry.getKey());
                try (var insert=c.prepareStatement("""
                        INSERT INTO zone_registry.zone(zone,instance,server,game,internal,target,revision,content,protocol)
                        VALUES (?,?,?,?,?,?,1,?,?) ON CONFLICT(zone) DO NOTHING
                        """)) {
                    insert.setString(1,entry.getKey());
                    insert.setObject(2,UUID.randomUUID());
                    insert.setObject(3,n.id());
                    insert.setString(4,n.game().toString());
                    insert.setString(5,n.internal().toString());
                    insert.setString(6,settings.getPlacements().initial(route.level().key(),route.route()).key());
                    insert.setString(7,Game.CONTENT);
                    insert.setInt(8,AccountPacket.VERSION);
                    insert.executeUpdate();
                }
            }
            upgradeProtocol(c);
            for (var entry:nodes.routes().entrySet()) {
                var route=entry.getKey();
                var home=entry.getValue();
                try (var install=c.prepareStatement("""
                        UPDATE zone_registry.zone SET policy=?,automatic=?,server=?,game=?,internal=?
                        WHERE zone=? AND phase='STOPPED' AND policy IS DISTINCT FROM ?
                        AND (policy IS NULL AND (server=? AND game=? AND internal=?)
                             OR split_part(policy,'|',1)=?)
                        """)) {
                    install.setString(1,nodes.policy(route));
                    install.setBoolean(2,nodes.automatic().contains(route));
                    endpoint(install,3,home);
                    install.setString(6,route);
                    install.setString(7,nodes.policy(route));
                    endpoint(install,8,home);
                    install.setString(11,home.id().toString());
                    install.executeUpdate();
                }
            }
            routes(c,true);
            return null;
        });
        var assignments=assignments(target,true);
        ZoneFence.install(target,assignments);
        for (var id:assignments.values()) {
            var placement=mapping(id);
            var area=area(placement);
            if (!directory.control(c->{
                try (var q=c.prepareStatement("SELECT installed FROM zone_registry.zone WHERE instance=?")) {
                    q.setObject(1,id);
                    try (var rows=q.executeQuery()) { if (!rows.next()) throw stale(); return rows.getBoolean(1); }
                }
            })) {
                area.initialize();
                directory.control(c->{
                    available(c);
                    try (var q=c.prepareStatement("UPDATE zone_registry.zone SET installed=true WHERE instance=? AND revision=1")) {
                        q.setObject(1,id);
                        if (q.executeUpdate()!=1) throw stale();
                    }
                    return null;
                });
            }
            area.db().control(area::read);
        }
    }

    /** Bind only the local deployment's pinned addresses.
     * @param statement pending directory operation
     * @param index first SQL position
     * @param host approved identity
     * @throws SQLException on binding failure */
    private static void endpoint(java.sql.PreparedStatement statement,int index,NodeSettings.Node host) throws SQLException {
        statement.setObject(index,host.id());
        statement.setString(index+1,host.game().toString());
        statement.setString(index+2,host.internal().toString());
    }

    /** Migrate only a homogeneous, stopped predecessor. The surrounding transaction
     * validates the configured routes before publishing any change.
     * @param c installation transaction after checking the maintenance barrier
     * @throws SQLException for concurrent startup, mixed or unsupported protocols */
    private static void upgradeProtocol(java.sql.Connection c) throws SQLException {
        int previous=0;
        try (var sql=c.createStatement();var rows=sql.executeQuery(
                "SELECT protocol,phase FROM zone_registry.zone ORDER BY zone FOR UPDATE")) {
            while (rows.next()) {
                int version=rows.getInt(1);
                if (version!=AccountPacket.VERSION && (version!=2 || !"STOPPED".equals(rows.getString(2)))
                        || previous!=0 && previous!=version) throw stale();
                previous=version;
            }
        }
        if (previous==2) {
            try (var update=c.prepareStatement("UPDATE zone_registry.zone SET protocol=? WHERE protocol=2")) {
                update.setInt(1,AccountPacket.VERSION);
                update.executeUpdate();
            }
        }
    }

    /** Compare all persisted endpoint, version and placement choices to the deployment.
     * @param target expected booking target
     * @return instance key for each zone
     * @throws SQLException on inconsistency or catalogue failure */
    public Map<String,UUID> assignments(Database target) throws SQLException { return assignments(target,false); }

    /** Reject a partial route table outside initial enrollment.
     * @param target booking profile
     * @param enrolling permit unpublished first releases during explicit installation
     * @return all fixed route identities
     * @throws SQLException on any discrepancy */
    private Map<String,UUID> assignments(Database target,boolean enrolling) throws SQLException {
        UUID store=ZoneFence.identify(target,false);
        return directory.control(c->{
            c.setReadOnly(true);
            ZoneSchema.REGISTRY.verify(c);
            try (var sql=c.createStatement();var row=sql.executeQuery(
                    "SELECT 1 FROM zone_registry.maintenance WHERE id=1 AND instance IS NULL")) {
                if (!row.next()) throw stale();
            }
            checkProfile(c,store);
            return routes(c,enrolling);
        });
    }

    /** Validate the entire directory before committing even one new route.
     * @param c installation or readiness transaction
     * @param enrolling accept unpublished entries only while installing
     * @return all fixed route identities
     * @throws SQLException on conflicting topology or contents */
    private Map<String,UUID> routes(java.sql.Connection c,boolean enrolling) throws SQLException {
        var result=new java.util.HashMap<String,UUID>();
        try (var query=c.createStatement();var rows=query.executeQuery("SELECT * FROM zone_registry.zone")) {
            while (rows.next()) {
                var n=nodes.peers().get(rows.getObject("server",UUID.class));
                String route=rows.getString("zone");
                if (!nodes.routes().containsKey(route) || !nodes.allows(route,n)
                        || !nodes.policy(route).equals(rows.getString("policy"))
                        || nodes.automatic().contains(route)!=rows.getBoolean("automatic")
                        || !n.game().toString().equals(rows.getString("game"))
                        || !n.internal().toString().equals(rows.getString("internal"))
                        || !Game.CONTENT.equals(rows.getString("content"))
                        || AccountPacket.VERSION!=rows.getInt("protocol")
                        || !java.util.Set.of("db1","db2").contains(rows.getString("target"))
                        || rows.getLong("revision")<1 || !enrolling && !rows.getBoolean("installed")) throw stale();
                result.put(rows.getString("zone"),rows.getObject("instance",UUID.class));
            }
        }
        if (result.size()!=nodes.routes().size()) throw stale();
        return Map.copyOf(result);
    }

    /** Read the recorded profile instead of applying today's configuration.
     * @param instance registered identity
     * @return immutable stored choice, independent of current defaults
     * @throws SQLException on missing profile or assignment */
    public AreaStore.Mapping mapping(UUID instance) throws SQLException {
        return directory.control(c->{
            c.setReadOnly(true);
            try (var q=c.prepareStatement("""
                    SELECT zone,revision,target,identity FROM zone_registry.zone
                    JOIN zone_registry.profile ON name=target WHERE instance=?
                    """)) {
                q.setObject(1,instance);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw stale();
                    return AreaStore.Mapping.read(r.getString(1),instance,r.getLong(2),r.getString(3),r.getObject(4,UUID.class));
                }
            }
        });
    }

    /** Pin the approved target before accessing the edition.
     * @param mapping selected persistent assignment
     * @return profile pinned to that assignment
     * @throws SQLException on missing configuration */
    public AreaStore area(AreaStore.Mapping mapping) throws SQLException {
        if (!mapping.target().equals("db1") && !(mapping.target().equals("db2") && targets.split())) throw stale();
        return new AreaStore(targets.game(mapping.store()),mapping);
    }

    /** Compare a durable target identity instead of trusting a matching logical name alone.
     * @param c registry transaction
     * @param store expected deployment
     * @throws SQLException on conflicting stores */
    public static void checkProfile(java.sql.Connection c,UUID store) throws SQLException {
        try (var sql=c.createStatement();var r=sql.executeQuery("SELECT identity FROM zone_registry.profile WHERE name='db1'")) {
            if (!r.next() || !store.equals(r.getObject(1,UUID.class))) throw stale();
        }
    }

    /** Reserve the one active zone slot and an entire activation in a single short transaction.
     * @param instance expected fixed route
     * @throws SQLException on competing ownership or storage failure
     * @return exclusive but not yet executable reservation */
    Owner reserve(UUID instance) throws SQLException {
        var assigned=mapping(instance);
        return reserve(assigned);
    }

    /** Compare the original assignment again at reservation time.
     * @param assigned exact placement checked before startup
     * @return conditional reservation
     * @throws SQLException on changed assignment, maintenance or competing start */
    Owner reserve(AreaStore.Mapping assigned) throws SQLException {
        if (nodes.automatic().contains(assigned.zone()) || !nodes.allows(assigned.zone(),nodes.self())) throw stale();
        return directory.control(c->{
            available(c);
            return claim(c,assigned);
        });
    }

    /** Change addresses, start identity and ownership atomically, retaining both prior fence markers.
     * @param c serialized directory operation
     * @param assigned pinned placement
     * @return new starter
     * @throws SQLException if the owner or policy has changed */
    Owner claim(java.sql.Connection c,AreaStore.Mapping assigned) throws SQLException {
        var instance=assigned.instance();
        var activation=UUID.randomUUID();
        try (var update=c.prepareStatement("""
                    UPDATE zone_registry.zone AS candidate SET boot=?,activation=?,term=term+1,phase='STARTING',extended=NULL,renewed=NULL,
                      deadline=clock_timestamp()+interval '60 seconds',reported=NULL,label=?,roles=?,capacity=?,
                      players=0,reserved=0,heap=0,cpu=-1,step_ns=0,behind=0,server=?,game=?,internal=?
                    WHERE zone=? AND instance=? AND installed AND content=? AND protocol=? AND policy=?
                      AND revision=? AND target=? AND (phase='STOPPED' OR deadline<=clock_timestamp())
                      AND (NOT automatic OR EXISTS(SELECT 1 FROM zone_registry.offer o WHERE o.instance=candidate.instance
                          AND o.server=? AND o.boot=? AND o.protocol=candidate.protocol AND o.content=candidate.content
                          AND o.revision=candidate.revision AND o.policy=candidate.policy AND
                    """+Offers.ELIGIBLE+")) RETURNING term,revision")) {
            update.setObject(1,boot);
            update.setObject(2,activation);
            update.setString(3,nodes.name());
            boolean primary=nodes.self().zone().equals(assigned.zone());
            update.setString(4,primary?settings.getRoles().stream().map(Enum::name).sorted()
                    .collect(java.util.stream.Collectors.joining(",")):"SIMULATION");
            update.setInt(5,primary?settings.getGameplay().capacity():0);
            endpoint(update,6,nodes.self());
            update.setString(9,assigned.zone());
            update.setObject(10,instance);
            update.setString(11,Game.CONTENT);
            update.setInt(12,AccountPacket.VERSION);
            update.setString(13,nodes.policy(assigned.zone()));
            update.setLong(14,assigned.revision());
            update.setString(15,assigned.target());
            update.setObject(16,nodes.self().id());
            update.setObject(17,boot);
            update.setBoolean(18,AreaStore.Mapping.resident(assigned.zone()));
            try (var rows=update.executeQuery()) {
                if (!rows.next()) throw stale();
                return new Owner(instance,nodes.self().id(),boot,activation,rows.getLong(1),rows.getLong(2));
            }
        }
    }

    /** Bind all fields of the current ownership including placement.
     * @param q pending statement
     * @param at first JDBC index
     * @param owner immutable writer identity
     * @throws SQLException on binding failure */
    public static void bind(java.sql.PreparedStatement q,int at,Owner owner) throws SQLException {
        q.setObject(at,owner.instance());
        q.setObject(at+1,owner.server());
        q.setObject(at+2,owner.boot());
        q.setObject(at+3,owner.activation());
        q.setLong(at+4,owner.term());
        q.setLong(at+5,owner.revision());
    }

    /** Same identity predicate for the registry and each write target. */
    public static final String MATCH="instance=? AND server=? AND boot=? AND activation=? AND term=? AND revision=?";

    /** Each physical grant must be confirmed separately and in order. */
    enum Grant {
        /** Common booking writer. */
        BOOKING,
        /** Edition row in the selected store. */
        CONTENT
    }

    /** Return the minimum acceptable predecessor. An older physical copy needs operator review.
     * @param owner active starter
     * @param grant mandatory physical authority
     * @return last recorded fence in this target, including an interrupted takeover
     * @throws SQLException on stale ownership or missing directory */
    long predecessor(Owner owner,Grant grant) throws SQLException {
        return directory.control(c->{
            try (var q=c.prepareStatement("SELECT booking_term,data_term FROM zone_registry.zone WHERE "+MATCH+
                    " AND phase='STARTING' AND deadline>clock_timestamp()")) {
                bind(q,1,owner);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw stale();
                    return r.getLong(grant==Grant.CONTENT?2:1);
                }
            }
        });
    }

    /** Record a committed physical fence, never an intention to acquire it.
     * @param owner loading writer
     * @param grant mandatory physical authority
     * @throws SQLException on expiry or out-of-order progress */
    void fenced(Owner owner,Grant grant) throws SQLException {
        change(owner,grant==Grant.CONTENT?"data_term=term":"booking_term=term","STARTING",
                grant==Grant.CONTENT?"booking_term=term AND data_term<term":"booking_term<term AND data_term<term");
    }

    /** Establish the registered execution deadline independently of load reports.
     * @param owner active writer
     * @param first accept only a live start reservation
     * @throws SQLException on expiry or replacement */
    void renew(Owner owner,boolean first) throws SQLException {
        String end="clock_timestamp()+interval '30 seconds'";
        change(owner,"extended=clock_timestamp(),deadline="+(first?"least(deadline,"+end+")":end),
                first?"STARTING":"READY","booking_term=term AND data_term=term");
    }

    /** Expose the start of the last extension confirmed by both stores, never a partial attempt.
     * @param owner active writer
     * @param first conversion of the initial reservation
     * @throws SQLException on stale or unconfirmed directory state */
    void confirmed(Owner owner,boolean first) throws SQLException {
        change(owner,"renewed=extended",first?"STARTING":"READY",
                "extended IS NOT NULL AND booking_term=term AND data_term=term");
    }

    /** Publish readiness after fencing, initialization and any required listener binding.
     * @param owner initialized writer
     * @throws SQLException on loss of reservation */
    void ready(Owner owner) throws SQLException { change(owner,"phase='READY',reported=NULL,deadline=renewed+interval '30 seconds'",
            "STARTING","booking_term=term AND data_term=term AND renewed IS NOT NULL"); }

    /** Stop assigning new work before final checkpoints.
     * @param owner running process
     * @throws SQLException if the owner can no longer be confirmed */
    void drain(Owner owner) throws SQLException { change(owner,"phase='DRAINING'","READY","true"); }

    /** A clean release is permitted only after fencing the old target.
     * @param owner released process
     * @throws SQLException if the owner can no longer be confirmed */
    void stopped(Owner owner) throws SQLException { change(owner,"phase='STOPPED',deadline=clock_timestamp()","DRAINING","true"); }

    /** Acquire the row before evaluating the deadline so time spent waiting counts.
     * @param c registry transaction
     * @param owner immutable caller
     * @throws SQLException on stale ownership or storage failure */
    private static void lock(java.sql.Connection c,Owner owner) throws SQLException {
        try (var q=c.prepareStatement("SELECT 1 FROM zone_registry.zone WHERE "+MATCH+" FOR UPDATE")) {
            bind(q,1,owner);
            try (var r=q.executeQuery()) { if (!r.next()) throw stale(); }
        }
    }

    /** Apply a fixed lifecycle transition, never a caller-provided SQL fragment.
     * @param owner expected writer
     * @param change internal assignment
     * @param phase required predecessor
     * @param guard fixed predicate on the durable takeover markers
     * @throws SQLException on rejected transition */
    private void change(Owner owner,String change,String phase,String guard) throws SQLException {
        directory.control(c->{
            lock(c,owner);
            try (var q=c.prepareStatement("UPDATE zone_registry.zone SET "+change+" WHERE "+MATCH+
                    " AND phase=? AND deadline>clock_timestamp() AND "+guard)) {
                bind(q,1,owner);
                q.setString(7,phase);
                if (q.executeUpdate()!=1) throw stale();
            }
            return null;
        });
    }

    /** Time collection on the same clock that decides whether the result is still fresh.
     * @return conservative lower bound on measurement time
     * @throws SQLException if the catalogue is unavailable */
    java.time.OffsetDateTime sample() throws SQLException {
        return directory.control(c->{
            try (var sql=c.createStatement();var r=sql.executeQuery("SELECT clock_timestamp()")) {
                if (!r.next()) throw stale();
                return r.getObject(1,java.time.OffsetDateTime.class);
            }
        });
    }

    /** Report capacity without changing any ownership deadline.
     * @param owner reporting process
     * @param load current utilization
     * @param sampled directory time before collection
     * @throws SQLException on lost authority or storage failure */
    void report(Owner owner,Load load,java.time.OffsetDateTime sampled) throws SQLException {
        directory.control(c->{
            lock(c,owner);
            try (var q=c.prepareStatement("""
                    UPDATE zone_registry.zone SET reported=?,players=?,reserved=?,heap=?,cpu=?,
                    step_ns=?,behind=?,turn_cost=CASE WHEN ?<=0 THEN turn_cost
                    ELSE (turn_cost*7+least(?,50000000))/8 END WHERE
                    """+MATCH+" AND phase='READY' AND deadline>clock_timestamp()")) {
                q.setObject(1,sampled);
                q.setInt(2,load.players());
                q.setInt(3,load.reserved());
                q.setLong(4,load.heap());
                q.setDouble(5,load.cpu());
                q.setLong(6,load.step());
                q.setInt(7,load.behind());
                q.setLong(8,load.step());
                q.setLong(9,load.step());
                bind(q,10,owner);
                if (q.executeUpdate()!=1) throw stale();
            }
            return null;
        });
    }

    /** Locate an eligible target before an internal call.
     * @param server approved recipient
     * @return live current owner
     * @throws SQLException on missing capacity report or revoked assignment */
    Owner resolve(UUID server) throws SQLException {
        var host=nodes.peers().get(server);
        if (host==null) throw stale();
        var owner=destination(host.zone());
        if (!server.equals(owner.server())) throw stale();
        return owner;
    }

    /** Follow the current public activation while checking the replacement policy locally.
     * @param zone intended public destination
     * @return approved live owner
     * @throws SQLException on a mismatch, open start or missing report */
    Owner destination(String zone) throws SQLException {
        return directory.control(c->{
            try (var q=c.prepareStatement("""
                    SELECT instance,boot,activation,term,revision,server,game,internal,policy,protocol,content FROM zone_registry.zone
                    WHERE zone=? AND position('/' in zone)=0 AND phase='READY' AND deadline>clock_timestamp()
                    AND reported<=clock_timestamp() AND reported>clock_timestamp()-interval '15 seconds'
                    """)) {
                q.setString(1,zone);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw stale();
                    var server=r.getObject(6,UUID.class);
                    var host=nodes.peers().get(server);
                    if (!nodes.allows(zone,host) || !host.game().toString().equals(r.getString(7))
                            || !host.internal().toString().equals(r.getString(8)) || !nodes.policy(zone).equals(r.getString(9))
                            || AccountPacket.VERSION!=r.getInt(10) || !Game.CONTENT.equals(r.getString(11))) throw stale();
                    return new Owner(r.getObject(1,UUID.class),server,r.getObject(2,UUID.class),
                            r.getObject(3,UUID.class),r.getLong(4),r.getLong(5));
                }
            }
        });
    }

    /** Distinguish a definitive rejection from a temporary network outage.
     * @return redacted ownership failure */
    public static SQLException stale() { return ZoneSchema.stale(); }

    @Override public void close() { targets.close(); }
}
