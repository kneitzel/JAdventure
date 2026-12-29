package org.jadv.server.travel;

import de.jadventure.world.combat.model.CombatAftermath;
import de.jadventure.world.simulation.facade.Party.Location;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.cluster.ZoneTransactions;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.reward.Rewards;

/** Local portal transaction. One authoritative location and a receipt under the character lock. */
@lombok.RequiredArgsConstructor
public final class Journeys {
    /** @param from previous level key
     * @param to confirmed arrival
     * @param fare amount charged
     * @param time original UTC confirmation
     * @param ownEntry authored passage result, when applicable
     * @param aftermath combat timers for a paid transfer or null
     * @param personalEffects versioned personal effect snapshot for a paid transfer or null */
    public record Result(String from,Location to,long fare,long time,OwnEntries.Arrival ownEntry,CombatAftermath aftermath,
                  String personalEffects) {
        /** @param now settlement time on the receiving node
         * @return remaining personal combat state or null after expiry */
        public CombatAftermath aftermathAt(long now) {
            if (aftermath==null) return null;
            long elapsed=Math.max(0,now-time);
            return elapsed>=aftermath.releaseMillis()?null:new CombatAftermath(aftermath.session(),
                    aftermath.releaseMillis()-elapsed,Math.max(0,aftermath.logoutMillis()-elapsed));
        }
    }
    /** @param facing confirmed arrival heading
     * @param quiet destination grace policy */
    public record OwnEntry(Double facing,AuthoredStartup.Quiet quiet) {}
    /** @param target staged private admission or null for a public destination
     * @param edition selected legacy private map, when used
     * @param authoredEdition checked active package fingerprint for a private authored landing, when used
     * @param entry exact source position
     * @param sourceRun current private activation or null */
    public record PrivateTravel(PrivateRuns.Plan target,MapReleases.Edition edition,String authoredEdition,Location entry,UUID sourceRun) {
        /** Use the published legacy map definition for a private admission. */
        PrivateTravel(PrivateRuns.Plan target,MapReleases.Edition edition,Location entry,UUID sourceRun) {
            this(target,edition,null,entry,sourceRun);
        }
    }
    /** The transaction ended without a usable reply and the immediate lookup failed too. */
    public static final class Unconfirmed extends IllegalStateException {
        /** Represent a delayed lookup or an unavailable receipt.
         * @param failure unavailable receipt */
        public Unconfirmed(Throwable failure) { super("Reise wird abgeglichen.",failure); }
    }

    /** Storage authority. */
    private final ZoneTransactions db;

    /** @param c transaction
     * @param id verified hero
     * @param key original journey key
     * @return original result or null
     * @throws SQLException on storage failure */
    static Result read(Connection c,UUID id,UUID key) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT j.source_level,j.target_level,j.x,j.y,j.fare,j.at_ms,e.facing,e.wait_ms,e.duration_ms,
                    a.session_id,a.release_ms,a.logout_ms,a.personal_effects
                FROM game_world.journey j LEFT JOIN game_world.own_entry e
                  ON e.hero_id=j.hero_id AND e.request_id=j.request_id
                LEFT JOIN game_world.journey_aftermath a ON a.hero_id=j.hero_id AND a.request_id=j.request_id
                WHERE j.hero_id=? AND j.request_id=?
                """)) {
            sql.setObject(1,id);
            sql.setObject(2,key);
            try (var row=sql.executeQuery()) {
                if (!row.next()) return null;
                var duration=row.getObject(9,Long.class);
                var ownEntry=duration==null?null:new OwnEntries.Arrival(row.getObject(7,Double.class),row.getLong(8),duration);
                UUID session=row.getObject(10,UUID.class);
                var aftermath=session==null?null:new CombatAftermath(session,row.getLong(11),row.getLong(12));
                return new Result(row.getString(1),new Location(row.getString(2),
                        new Point(row.getDouble(3),row.getDouble(4))),row.getLong(5),row.getLong(6),ownEntry,aftermath,row.getString(13));
            }
        }
    }

    /** Link personal transfer state to the exact terminal landing, including a confirmed refund to the origin.
     * @param c paid settlement transaction
     * @param actor verified traveller
     * @param request original paid receipt
     * @param visit fresh arrival visit
     * @param level checked terminal landing
     * @throws SQLException on unavailable storage */
    static void rememberArrival(Connection c,UUID actor,UUID request,UUID visit,String level) throws SQLException {
        try (var prior=c.prepareStatement("DELETE FROM game_world.journey_flight_head WHERE hero_id=?")) {
            prior.setObject(1,actor);
            prior.executeUpdate();
        }
        try (var insert=c.prepareStatement("""
                INSERT INTO game_world.journey_flight_head(hero_id,request_id,visit,level_id)
                SELECT hero_id,request_id,?,? FROM game_world.journey_aftermath WHERE hero_id=? AND request_id=?
                """)) {
            insert.setObject(1,visit);
            insert.setString(2,level);
            insert.setObject(3,actor);
            insert.setObject(4,request);
            insert.executeUpdate();
        }
    }

    /** Rebind one pending transfer payload under the same checkpoint lock as a destination claim.
     * @param c controlling claim transaction
     * @param actor verified traveller
     * @param previous exact existing durable visit
     * @param visit next authorized gameplay visit
     * @param level current admitted area
     * @return the confirmed arrival awaiting its first checkpoint, or null
     * @throws SQLException on unavailable storage */
    static Result claimArrival(Connection c,UUID actor,UUID previous,UUID visit,String level) throws SQLException {
        try (var update=c.prepareStatement("""
                UPDATE game_world.journey_flight_head SET visit=? WHERE hero_id=? AND visit=? AND level_id=?
                """)) {
            update.setObject(1,visit);
            update.setObject(2,actor);
            update.setObject(3,previous);
            update.setString(4,level);
            if (update.executeUpdate()==0) return null;
        }
        try (var select=c.prepareStatement("SELECT request_id FROM game_world.journey_flight_head WHERE hero_id=? AND visit=?")) {
            select.setObject(1,actor);
            select.setObject(2,visit);
            try (var row=select.executeQuery()) {
                if (!row.next()) throw new SQLException("Ankunftsnachweis fehlt.");
                return read(c,actor,row.getObject(1,UUID.class));
            }
        }
    }

    /** Retire the transfer record only when a checkpoint for the controlling visit actually commits.
     * @param c fenced checkpoint transaction
     * @param actor active resident
     * @param visit exact current visit
     * @throws SQLException on unavailable storage */
    static void clearArrival(Connection c,UUID actor,UUID visit) throws SQLException {
        try (var delete=c.prepareStatement("DELETE FROM game_world.journey_flight_head WHERE hero_id=? AND visit=?")) {
            delete.setObject(1,actor);
            delete.setObject(2,visit);
            delete.executeUpdate();
        }
    }

    /** @param hero verified character
     * @param level released secondary level
     * @return whether the character actually travelled there after migration */
    public boolean visited(UUID hero,String level) {
        try {
            return db.transaction(c->{
                try (var sql=c.prepareStatement("""
                        SELECT 1 FROM game_world.journey WHERE hero_id=? AND target_level=? FETCH FIRST ROW ONLY
                        """)) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    try (var row=sql.executeQuery()) { return row.next(); }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Zielnachweis nicht verfügbar.",failure);
        }
    }

    /** Wait for a booking on a lost connection to finish before interpreting an absent receipt.
     * @param c current transaction
     * @param id travelling character
     * @throws SQLException on lock failure */
    private static void lock(Connection c,UUID id) throws SQLException {
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setObject(1,id);
            try (var row=lock.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Unbekannte Figur");
            }
        }
    }

    /** @param id verified hero
     * @param key original request
     * @return recorded journey or null */
    public Result prior(UUID id,UUID key) {
        try {
            return db.transaction(c->{
                lock(c,id);
                return read(c,id,key);
            });
        }
        catch (SQLException failure) { throw new IllegalStateException("Reisebeleg nicht verfügbar.",failure); }
    }

    /** Avoid consuming a remote seat for a known duplicate or an unfunded trip.
     * The actual transaction checks both conditions again.
     * @param id actor
     * @param key travel request
     * @throws IllegalArgumentException on an existing receipt or uncovered fare
     * @throws IllegalStateException when the receipt cannot be read */
    public void checkFare(UUID id,UUID key) {
        try {
            db.transaction(c->{
                if (read(c,id,key)!=null) throw new IllegalArgumentException("Reise bereits gebucht.");
                if (Rewards.money(c,id,0)<Passages.FARE) throw new IllegalArgumentException("Reisekosten nicht gedeckt.");
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Reisebeleg nicht verfügbar.",failure); }
    }

    /** @param id authenticated character
     * @param key unique intention
     * @param source last validated level
     * @param arrival safe reserved spawn
     * @param fare cost in smallest units
     * @param now transaction instant
     * @return original decision, including on retry */
    public Result book(UUID id,UUID key,String source,Location arrival,long fare,long now) {
        return book(id,key,source,arrival,fare,now,null,null);
    }

    /**
     * Switch the writer and location with the fare and travel receipt.
     * @param id actor
     * @param key travel intention
     * @param source validated origin
     * @param arrival reserved landing
     * @param fare copper charge
     * @param now transaction instant
     * @param previous prior authority, absent for an offline operation
     * @param next reserved destination visit
     * @return committed result
     * @throws IllegalArgumentException on stale origin or invalid payment
     * @throws Unconfirmed if the outcome cannot be established
     */
    Result book(UUID id,UUID key,String source,Location arrival,long fare,long now,UUID previous,UUID next) {
        return book(id,key,source,arrival,fare,now,previous,next,null,null,null,null,null);
    }

    /** Book a local journey and its private binding or seat change together.
     * @param id verified traveller
     * @param key travel request
     * @param source validated origin map
     * @param arrival prepared destination
     * @param fare authorized price
     * @param now UTC confirmation time
     * @param previous controlling source visit
     * @param next staged destination visit
     * @param privateTravel private admission or departure
     * @return committed travel receipt */
    public Result book(UUID id,UUID key,String source,Location arrival,long fare,long now,UUID previous,UUID next,
                PrivateTravel privateTravel) {
        return book(id,key,source,arrival,fare,now,previous,next,null,privateTravel,null,null,null);
    }

    /** @param hero verified traveller
     * @param request stable journey key
     * @param source validated active area
     * @param destination exact authorized landing
     * @param now current UTC time
     * @param previous controlling source visit
     * @param next staged destination visit
     * @param entry approved heading and quiet policy
     * @return the confirmed passage without a fare */
    Result bookOwnEntry(UUID hero,UUID request,String source,Location destination,long now,UUID previous,
                        UUID next,OwnEntry entry) {
        return bookOwnEntry(hero,request,source,destination,now,previous,next,entry,null);
    }

    /** Confirm an authored passage and its private binding using the same receipt and ownership transaction.
     * @param hero verified traveller @param request stable journey key @param source current level
     * @param destination exact authorized landing @param now current UTC time @param previous controlling visit
     * @param next staged destination visit @param entry approved arrival policy @param privateTravel binding change
     * @return the confirmed passage without a fare */
    public Result bookOwnEntry(UUID hero,UUID request,String source,Location destination,long now,UUID previous,
                        UUID next,OwnEntry entry,PrivateTravel privateTravel) {
        return book(hero,request,source,destination,0,now,previous,next,null,privateTravel,entry,null,null);
    }

    /** Derive the paid booking entirely from trusted ticket data.
     * @param trip approved passage
     * @param portal local portal coordinate shared by both zones
     * @param now planned arrival in UTC milliseconds
     * @param previous source visit
     * @param aftermath read-only snapshot of the departing character's timing
     * @param personalEffects versioned playing-clock data for the traveller
     * @throws IllegalArgumentException on refused payment or stale request
     * @throws Unconfirmed on an ambiguous charge */
    public void depart(Passages.Departure trip,Point portal,long now,UUID previous,CombatAftermath aftermath,String personalEffects) {
        var ticket=trip.ticket();
        var departure=aftermath==null || aftermath.session()==null?null:aftermath;
        book(ticket.hero(),ticket.request(),db.fence().getZone(),new Location(ticket.destination(),portal),
                Passages.FARE,now,previous,UUID.randomUUID(),trip,null,null,departure,personalEffects);
    }

    /** Bind the travel evidence and in-transit visit to the immutable fare receipt.
     * @param id verified traveller
     * @param key journey key
     * @param source validated origin
     * @param arrival planned entry
     * @param fare copper charge
     * @param now planned arrival in UTC milliseconds
     * @param previous source visit
     * @param next in-transit visit
     * @param trip confirmed destination or null for local travel
     * @param privateTravel optional bound local admission or departure
     * @param entry optional authorized authored crossing
     * @param aftermath personal combat timers of a paid departure, if present
     * @param personalEffects versioned actor-bound effects of a paid departure, if present
     * @return committed receipt
     * @throws IllegalArgumentException on a duplicate transfer, stale origin or insufficient credit
     * @throws IllegalStateException on a refused booking without a matching receipt
     * @throws Unconfirmed if the commit status cannot be established */
    private Result book(UUID id,UUID key,String source,Location arrival,long fare,long now,UUID previous,UUID next,
                        Passages.Departure trip,PrivateTravel privateTravel,OwnEntry entry,CombatAftermath aftermath,
                        String personalEffects) {
        if (fare<0 || source.equals(arrival.level())) throw new IllegalArgumentException("Ungültige Reise");
        try {
            return db.transaction(c->{
                if (privateTravel!=null) PrivateRuns.lock(c);
                if (trip!=null && db.fence().account(c,trip.user(),true)!=null)
                    throw new IllegalArgumentException("Reise bereits offen.");
                lock(c,id);
                var existing=read(c,id,key);
                if (existing!=null) {
                    if (trip!=null) throw new IllegalArgumentException("Reise bereits gebucht.");
                    if (!existing.from.equals(source) || !existing.to.equals(arrival) || existing.fare!=fare
                            || (existing.ownEntry!=null)!=(entry!=null)
                            || entry!=null && !java.util.Objects.equals(entry.facing(),existing.ownEntry.facing()))
                        throw new IllegalArgumentException("Anderer Reiseauftrag");
                    return existing;
                }
                if (previous!=null) Positions.cross(c,id,previous,next);
                else Positions.supersede(c,id);
                if (fare>0) try (var pay=c.prepareStatement("""
                        UPDATE game_world.wallet SET balance=balance-?, revision=revision+1 WHERE hero_id=? AND balance>=?
                        """)) {
                    pay.setLong(1,fare);
                    pay.setObject(2,id);
                    pay.setLong(3,fare);
                    if (pay.executeUpdate()!=1) throw new IllegalArgumentException("Reisekosten nicht gedeckt");
                }
                try (var update=c.prepareStatement("""
                        UPDATE game_world.location SET level_id=?,x=?,y=? WHERE hero_id=? AND level_id=?
                        """)) {
                    update.setString(1,arrival.level());
                    update.setDouble(2,arrival.point().x());
                    update.setDouble(3,arrival.point().y());
                    update.setObject(4,id);
                    update.setString(5,source);
                    if (update.executeUpdate()!=1) throw new IllegalArgumentException("Abreiseort veraltet");
                }
                try (var receipt=c.prepareStatement("INSERT INTO game_world.journey VALUES(?,?,?,?,?,?,?,?)")) {
                    receipt.setObject(1,id);
                    receipt.setObject(2,key);
                    receipt.setString(3,source);
                    receipt.setString(4,arrival.level());
                    receipt.setDouble(5,arrival.point().x());
                    receipt.setDouble(6,arrival.point().y());
                    receipt.setLong(7,fare);
                    receipt.setLong(8,now);
                    receipt.executeUpdate();
                }
                if (privateTravel!=null) {
                    if (privateTravel.sourceRun()!=null) {
                        PrivateRuns.release(c,id,previous,now);
                        RunLifetime.clearReturn(c,id,privateTravel.sourceRun());
                    }
                    var plan=privateTravel.target();
                    if (plan!=null) {
                        if (plan.fresh() && !current(c,privateTravel)) throw new PrivateRuns.Changed();
                        PrivateRuns.enter(c,id,plan,privateTravel.entry(),privateTravel.sourceRun(),next,now);
                        if (plan.fresh() && privateTravel.edition()!=null) {
                            RunLifetime.configure(c,plan.run().id(),privateTravel.edition().lifetime());
                            MapReleases.preparePrivateStock(c,privateTravel.edition(),plan.run().id());
                        }
                    }
                    if (privateTravel.sourceRun()!=null) RunLifetime.sweep(c,now);
                }
                if (trip!=null) new Passages(db).stage(c,trip,source,next,now);
                if (aftermath!=null || personalEffects!=null) recordFlight(c,id,key,aftermath,personalEffects);
                OwnEntries.clearHead(c,id);
                var own=entry==null?null:OwnEntries.record(c,id,key,now,entry.facing(),entry.quiet());
                return new Result(source,arrival,fare,now,own,aftermath,personalEffects);
            });
        } catch (SQLException failure) {
            Result result;
            try { result=prior(id,key); }
            catch (IllegalStateException unavailable) {
                unavailable.addSuppressed(failure);
                throw new Unconfirmed(unavailable);
            }
            if (result!=null && result.from.equals(source) && result.to.equals(arrival) && result.fare==fare
                    && (result.ownEntry!=null)==(entry!=null)
                    && (entry==null || java.util.Objects.equals(entry.facing(),result.ownEntry.facing()))) return result;
            throw new IllegalStateException("Reise nicht bestätigt.",failure);
        }
    }

    /** Verify the exact source of a new private simulation under the same world barrier as the booking. */
    private static boolean current(Connection c,PrivateTravel travel) throws SQLException {
        if (travel.edition()!=null) return MapReleases.current(c,travel.edition());
        return travel.authoredEdition()!=null && travel.authoredEdition().equals(WorldContentStore.activeFingerprint(c));
    }

    /** Persist the personal state in the same commit as the exact paid transit receipt.
     * @param c paid booking transaction
     * @param hero verified traveller
     * @param request original travel request
     * @param aftermath remaining durations on the source turn
     * @param personalEffects versioned source-turn effects
     * @throws SQLException on booking or storage failure */
    private static void recordFlight(Connection c,UUID hero,UUID request,CombatAftermath aftermath,String personalEffects) throws SQLException {
        try (var row=c.prepareStatement("""
                INSERT INTO game_world.journey_aftermath(hero_id,request_id,session_id,release_ms,logout_ms,personal_effects)
                VALUES(?,?,?,?,?,?)
                """)) {
            row.setObject(1,hero);
            row.setObject(2,request);
            row.setObject(3,aftermath==null?null:aftermath.session());
            row.setLong(4,aftermath==null?0:aftermath.releaseMillis());
            row.setLong(5,aftermath==null?0:aftermath.logoutMillis());
            row.setString(6,personalEffects);
            row.executeUpdate();
        }
    }
}
