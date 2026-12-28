package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Local portal transaction. One authoritative location and a receipt under the character lock. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Journeys {
    /** First wallet in indivisible units. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.wallet (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              balance BIGINT NOT NULL CHECK(balance>=0))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.journey (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              request_id UUID NOT NULL, source_level VARCHAR(48) NOT NULL,
              target_level VARCHAR(48) NOT NULL, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL,
              fare BIGINT NOT NULL, at_ms BIGINT NOT NULL, PRIMARY KEY(hero_id,request_id))
            """);
    /** @param from previous level key
     * @param to confirmed arrival
     * @param fare amount charged
     * @param time original UTC confirmation */
    record Result(String from,Location to,long fare,long time) {}
    /** @param target staged private admission or null for a public destination
     * @param edition selected private map data, used when constructing a new run
     * @param entry exact source position
     * @param sourceRun current private activation or null */
    record PrivateTravel(PrivateRuns.Plan target,MapReleases.Edition edition,Location entry,UUID sourceRun) {}
    /** The transaction ended without a usable reply and the immediate lookup failed too. */
    static final class Unconfirmed extends IllegalStateException {
        /** Represent a delayed lookup or an unavailable receipt.
         * @param failure unavailable receipt */
        Unconfirmed(Throwable failure) { super("Reise wird abgeglichen.",failure); }
    }

    /** Storage authority. */
    private final Database db;

    /** @param c transaction
     * @param id verified hero
     * @param key original journey key
     * @return original result or null
     * @throws SQLException on storage failure */
    static Result read(Connection c,UUID id,UUID key) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT source_level,target_level,x,y,fare,at_ms FROM game_world.journey
                WHERE hero_id=? AND request_id=?
                """)) {
            sql.setObject(1,id);
            sql.setObject(2,key);
            try (var row=sql.executeQuery()) {
                return !row.next()?null:new Result(row.getString(1),new Location(row.getString(2),
                        new Point(row.getDouble(3),row.getDouble(4))),row.getLong(5),row.getLong(6));
            }
        }
    }

    /** @param hero verified character
     * @param level released secondary level
     * @return whether the character actually travelled there after migration */
    boolean visited(UUID hero,String level) {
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
    Result prior(UUID id,UUID key) {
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
    void checkFare(UUID id,UUID key) {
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
    Result book(UUID id,UUID key,String source,Location arrival,long fare,long now) {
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
        return book(id,key,source,arrival,fare,now,previous,next,null,null);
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
    Result book(UUID id,UUID key,String source,Location arrival,long fare,long now,UUID previous,UUID next,
                PrivateTravel privateTravel) {
        return book(id,key,source,arrival,fare,now,previous,next,null,privateTravel);
    }

    /** Derive the paid booking entirely from trusted ticket data.
     * @param trip approved passage
     * @param portal local portal coordinate shared by both zones
     * @param now planned arrival in UTC milliseconds
     * @param previous source visit
     * @throws IllegalArgumentException on refused payment or stale request
     * @throws Unconfirmed on an ambiguous charge */
    void depart(Passages.Departure trip,Point portal,long now,UUID previous) {
        var ticket=trip.ticket();
        book(ticket.hero(),ticket.request(),db.fence.zone,new Location(ticket.destination(),portal),
                Passages.FARE,now,previous,UUID.randomUUID(),trip,null);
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
     * @return committed receipt
     * @throws IllegalArgumentException on a duplicate transfer, stale origin or insufficient credit
     * @throws IllegalStateException on a refused booking without a matching receipt
     * @throws Unconfirmed if the commit status cannot be established */
    private Result book(UUID id,UUID key,String source,Location arrival,long fare,long now,UUID previous,UUID next,
                        Passages.Departure trip,PrivateTravel privateTravel) {
        if (fare<0 || source.equals(arrival.level())) throw new IllegalArgumentException("Ungültige Reise");
        try {
            return db.transaction(c->{
                if (privateTravel!=null) PrivateRuns.lock(c);
                if (trip!=null && db.fence.account(c,trip.user(),true)!=null)
                    throw new IllegalArgumentException("Reise bereits offen.");
                lock(c,id);
                var existing=read(c,id,key);
                if (existing!=null) {
                    if (trip!=null) throw new IllegalArgumentException("Reise bereits gebucht.");
                    if (!existing.from.equals(source) || !existing.to.equals(arrival) || existing.fare!=fare)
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
                        if (plan.fresh() && !MapReleases.current(c,privateTravel.edition())) throw new PrivateRuns.Changed();
                        PrivateRuns.enter(c,id,plan,privateTravel.entry(),privateTravel.sourceRun(),next,now);
                        if (plan.fresh()) {
                            RunLifetime.configure(c,plan.run().id(),privateTravel.edition().lifetime());
                            MapReleases.preparePrivateStock(c,privateTravel.edition(),plan.run().id());
                        }
                    }
                    if (privateTravel.sourceRun()!=null) RunLifetime.sweep(c,now);
                }
                if (trip!=null) new Passages(db).stage(c,trip,source,next,now);
                return new Result(source,arrival,fare,now);
            });
        } catch (SQLException failure) {
            Result result;
            try { result=prior(id,key); }
            catch (IllegalStateException unavailable) {
                unavailable.addSuppressed(failure);
                throw new Unconfirmed(unavailable);
            }
            if (result!=null && result.from.equals(source) && result.to.equals(arrival) && result.fare==fare) return result;
            throw new IllegalStateException("Reise nicht bestätigt.",failure);
        }
    }
}
