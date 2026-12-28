package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Roster;

/** The shared travel decision. The pending row and its location change commit together. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Passages {
    /** First paid crossing, in copper. */
    static final long FARE=1;
    /** Change only by appending an ordered migration. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE zone_store.passage(
                hero uuid NOT NULL,request uuid NOT NULL,account uuid NOT NULL REFERENCES accounts.account(id),
                source_session uuid NOT NULL,origin text NOT NULL,destination text NOT NULL,
                arrival bigint NOT NULL,visit uuid NOT NULL,
                status text NOT NULL CHECK(status IN ('PENDING','ARRIVED','RETURNED')),
                version bigint NOT NULL DEFAULT 1,
                seat uuid NOT NULL,until_ms bigint NOT NULL,
                instance uuid NOT NULL,server uuid NOT NULL,boot uuid NOT NULL,
                activation uuid NOT NULL,term bigint NOT NULL,revision bigint NOT NULL,
                proof bytea,resume bytea, PRIMARY KEY(hero,request),
                FOREIGN KEY(hero,request) REFERENCES game_world.journey(hero_id,request_id) ON DELETE CASCADE)
            ""","CREATE UNIQUE INDEX one_crossing ON zone_store.passage(account) WHERE status='PENDING'",
            "CREATE INDEX due_crossing ON zone_store.passage(origin,arrival) WHERE status='PENDING'",
            "CREATE UNIQUE INDEX current_passage ON zone_store.passage(proof) WHERE proof IS NOT NULL",
            "CREATE UNIQUE INDEX resume_crossing ON zone_store.passage(resume) WHERE resume IS NOT NULL");
    /** Required projections for offline verification. */
    static final String CHECK="SELECT hero,request,account,source_session,origin,destination,arrival,visit,status,"
            +"version,seat,until_ms,instance,server,boot,activation,term,revision,proof,resume FROM zone_store.passage";

    /** One common booking profile. */
    private final Database db;

    /** Durable identity of a pending trip. No secret is returned by a status lookup.
     * @param hero character travelling
     * @param request original travel intention
     * @param user authenticated account
     * @param session departing session identity
     * @param origin confirmed source
     * @param destination planned target
     * @param arrival earliest arrival time in UTC milliseconds
     * @param visit in-transit visit, unusable by either simulation
     * @param version current receipt revision
     * @param seat temporary reservation identifier
     * @param until original reservation deadline
     * @param owner intended target activation */
    record Pending(UUID hero,UUID request,UUID user,UUID session,String origin,String destination,long arrival,
                   UUID visit,long version,UUID seat,long until,Registry.Owner owner) {}

    /** A validated internal seat with its locally configured public address.
     * @param target trusted game endpoint
     * @param owner target activation
     * @param seat retry key
     * @param until last instant of validity, exclusive */
    record Place(NodeSettings.Node target,Registry.Owner owner,UUID seat,long until) {}

    /** A one-use credential, never logged or sent to the registry.
     * @param place confirmed seat
     * @param proof opaque random secret
     * @param request journey key
     * @param hero authenticated traveller */
    record Ticket(Place place,String proof,UUID request,UUID hero) {
        @Override public String toString() { return "Ticket[redacted]"; }

        /** Resolve the level named by the reserved endpoint.
         * @return approved target level */
        String destination() { return place.target.zone(); }

        /** Return the approved destination and this credential only on the originating channel.
         * @param id matching caller
         * @return account protocol redirect */
        AccountPacket reply(long id) {
            return new AccountPacket(id,AccountPacket.VERSION,"destination","","","",proof,place.target.game().toString(),
                    false,false,false,new Roster(request.toString(),"",hero,List.of(),List.of(),destination()),null,null);
        }
    }

    /** Source authority frozen before committing the fare.
     * @param ticket one-time permit
     * @param user confirmed owner
     * @param session source session
     * @param resume original recovery credential */
    record Departure(Ticket ticket,UUID user,UUID session,String resume) {
        @Override public String toString() { return "Departure[redacted]"; }
    }

    /** Store only a verifier for a random high-entropy credential.
     * @param secret opaque random credential
     * @return verifier bytes */
    private static byte[] verifier(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
    }

    /** Identify a seat without disclosing the answer expected from its public game listener.
     * @param seat opaque internal challenge
     * @return public lookup key */
    static String challenge(UUID seat) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(verifier(seat.toString()));
    }

    /** Prepared on a specific source visit, with no paid authority.
     * @param ticket one-time permit held back until the charge commits
     * @param source original visit */
    record Plan(Ticket ticket,InstanceDirectory.Stay source) {
        /** Match the answer from the public listener to this exact seat.
         * @param answer returned by the client
         * @return whether the listener knew the original reservation */
        boolean accepts(String answer) { return ticket.place.seat.toString().equals(answer); }

        /** Ask the client to reach this exact target before releasing the source.
         * @param id matching caller
         * @return endpoint and public challenge */
        AccountPacket route(long id) {
            var place=ticket.place;
            return new AccountPacket(id,AccountPacket.VERSION,"route","","","",challenge(place.seat),
                    place.target.game().toString(),false,false,false,Roster.EMPTY,null,null);
        }
    }

    /** Recheck a remote reservation under the same target lock as the booking decision.
     * @param c booking transaction
     * @param place expected target
     * @throws IllegalArgumentException on an expired seat
     * @throws SQLException if the target has changed */
    private static void target(Connection c,Place place) throws SQLException {
        try (var q=c.prepareStatement("SELECT 1 FROM zone_store.writer WHERE "+Registry.MATCH+
                " AND zone=? AND deadline>clock_timestamp() FOR SHARE")) {
            Registry.bind(q,1,place.owner);
            q.setString(7,place.target.zone());
            try (var r=q.executeQuery()) { if (!r.next()) throw Registry.stale(); }
        }
        if (place.until<=System.currentTimeMillis()) throw new IllegalArgumentException("Eintritt abgelaufen.");
    }

    /** Bind the one-use permit and its exact expected activation.
     * @param q pending statement
     * @param ticket opaque ticket
     * @throws SQLException on binding failure */
    private static void bind(java.sql.PreparedStatement q,Ticket ticket) throws SQLException {
        q.setObject(1,ticket.place.seat);
        q.setLong(2,ticket.place.until);
        Registry.bind(q,3,ticket.place.owner);
        q.setBytes(9,verifier(ticket.proof));
    }

    /** Enter transit in the same commit as the charge and travel receipt.
     * @param c booking transaction
     * @param trip confirmed source session and target reservation
     * @param source zone releasing the character
     * @param visit in-transit checkpoint
     * @param now planned arrival in UTC milliseconds
     * @throws IllegalArgumentException when the reservation expired or a group claimed the traveller
     * @throws SQLException on unavailable or lost ownership */
    void stage(Connection c,Departure trip,String source,UUID visit,long now) throws SQLException {
        var ticket=trip.ticket;
        target(c,ticket.place);
        new Fellowship(db,java.time.Clock.systemUTC(),db.settings.gameplay.group()).depart(c,ticket.hero);
        try (var q=c.prepareStatement("""
                DELETE FROM zone_store.account_owner WHERE account=? AND boot=?
                """)) {
            q.setObject(1,trip.user);
            q.setObject(2,db.fence.owner.boot());
            if (q.executeUpdate()!=1) throw Registry.stale();
        }
        try (var q=c.prepareStatement("""
                INSERT INTO zone_store.passage(seat,until_ms,instance,server,boot,activation,term,revision,proof,
                    hero,request,account,source_session,origin,destination,arrival,visit,status,resume)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?)
                """)) {
            bind(q,ticket);
            q.setObject(10,ticket.hero);
            q.setObject(11,ticket.request);
            q.setObject(12,trip.user);
            q.setObject(13,trip.session);
            q.setString(14,source);
            q.setString(15,ticket.destination());
            q.setLong(16,now);
            q.setObject(17,visit);
            q.setBytes(18,verifier(trip.resume));
            q.executeUpdate();
        }
    }

    /** Recover the original receipt identity and its current activation.
     * @param row current pending passage
     * @return immutable nonsecret reference
     * @throws SQLException if the row is incomplete */
    private static Pending read(ResultSet row) throws SQLException {
        var owner=new Registry.Owner(row.getObject("instance",UUID.class),row.getObject("server",UUID.class),
                row.getObject("boot",UUID.class),row.getObject("activation",UUID.class),row.getLong("term"),row.getLong("revision"));
        return new Pending(row.getObject("hero",UUID.class),row.getObject("request",UUID.class),
                row.getObject("account",UUID.class),row.getObject("source_session",UUID.class),
                row.getString("origin"),row.getString("destination"),row.getLong("arrival"),
                row.getObject("visit",UUID.class),row.getLong("version"),row.getObject("seat",UUID.class),row.getLong("until_ms"),owner);
    }

    /** Check the one open journey under the account lock.
     * @param c login or settlement transaction
     * @param account verified account
     * @return pending receipt or null
     * @throws SQLException on lookup failure */
    static Pending pending(Connection c,UUID account) throws SQLException {
        try (var q=c.prepareStatement("SELECT * FROM zone_store.passage WHERE account=? AND status='PENDING' FOR UPDATE")) {
            q.setObject(1,account);
            try (var r=q.executeQuery()) { return r.next()?read(r):null; }
        }
    }

    /** Invalidate pending credentials after a password or role change without cancelling travel.
     * @param c administrative transaction
     * @param account affected account
     * @throws SQLException on update failure */
    static void invalidate(Connection c,UUID account) throws SQLException {
        try (var q=c.prepareStatement("""
                UPDATE zone_store.passage SET proof=NULL,resume=NULL,version=version+1 WHERE account=? AND status='PENDING'
                """)) {
            q.setObject(1,account);
            q.executeUpdate();
        }
    }

    /** Find a pending ticket before checking its version again under the account lock.
     * @param secret old session or new ticket
     * @param resume lookup by source session
     * @param now current UTC millisecond
     * @return open trip or null
     * @throws IllegalStateException on storage failure */
    Pending find(String secret,boolean resume,long now) {
        if (secret==null || !secret.matches("[A-Za-z0-9_-]{43}")) return null;
        return run(c->{
            try (var q=c.prepareStatement("SELECT * FROM zone_store.passage WHERE status='PENDING' AND "+
                    (resume?"resume=? AND arrival+30000>?":"proof=? AND until_ms>?"))) {
                q.setBytes(1,verifier(secret));
                q.setLong(2,now);
                try (var r=q.executeQuery()) { return r.next()?read(r):null; }
            }
        });
    }

    /** Refresh a credential after verified recovery. An earlier ticket immediately becomes unusable.
     * @param pending expected journey version
     * @param place confirmed seat
     * @param resume original credential instead of a new login
     * @return new single-use ticket
     * @throws SecurityException on a replaced trip or expired recovery credential
     * @throws IllegalArgumentException on an expired seat
     * @throws IllegalStateException on a lost writer or storage failure */
    Ticket renew(Pending pending,Place place,boolean resume) {
        return run(c->{
            if (!pending.equals(pending(c,pending.user)) || resume && System.currentTimeMillis()>=pending.arrival+30_000)
                throw expired();
            target(c,place);
            var ticket=new Ticket(place,Passwords.token(),pending.request,pending.hero);
            try (var q=c.prepareStatement("""
                    UPDATE zone_store.passage SET seat=?,until_ms=?,instance=?,server=?,boot=?,activation=?,term=?,revision=?,
                        proof=?,version=version+1,resume=CASE WHEN ? THEN resume ELSE NULL END
                    WHERE hero=? AND request=? AND version=? AND status='PENDING' AND destination=?
                    """)) {
                bind(q,ticket);
                q.setBoolean(10,resume);
                q.setObject(11,pending.hero);
                q.setObject(12,pending.request);
                q.setLong(13,pending.version);
                q.setString(14,place.target.zone());
                if (q.executeUpdate()!=1) throw expired();
            }
            return ticket;
        });
    }

    /** Refuse an origin checkpoint until each paid journey has a unique terminal outcome.
     * @return whether this origin must stay fenced for a later recovery */
    boolean pending() {
        if (db.fence==null) return false;
        return run(c->{
            try (var q=c.prepareStatement("SELECT 1 FROM zone_store.passage WHERE status='PENDING' AND origin=? LIMIT 1")) {
                q.setString(1,db.fence.zone);
                try (var r=q.executeQuery()) { return r.next(); }
            }
        });
    }

    /** Count unresolved returns without exposing personal data.
     * @param now current UTC millisecond
     * @return source count and oldest age in seconds */
    String report(long now) {
        if (db.fence==null) return "";
        return run(c->{
            try (var q=c.prepareStatement("SELECT count(*),min(arrival) FROM zone_store.passage WHERE status='PENDING' AND origin=?")) {
                q.setString(1,db.fence.zone);
                try (var r=q.executeQuery()) {
                    r.next();
                    long count=r.getLong(1);
                    return "Reisen offen "+count+" · älteste Reise (s) "+(count==0?0:Math.max(0,now-r.getLong(2))/1000)+"\n";
                }
            }
        });
    }

    /** Advance past blocked landings so that later returns also make progress. */
    private int offset;

    /** Locate overdue journeys for this source without taking authority from a live destination.
     * @param now UTC milliseconds
     * @return bounded batch of overdue receipts */
    List<Pending> due(long now) {
        return run(c->{
            var results=new ArrayList<Pending>();
            try (var q=c.prepareStatement("""
                    SELECT * FROM zone_store.passage WHERE origin=? AND status='PENDING' AND arrival<=?
                    ORDER BY arrival,hero LIMIT 32 OFFSET ?
                    """)) {
                q.setString(1,db.fence.zone);
                q.setLong(2,now-60_000);
                q.setInt(3,offset);
                try (var r=q.executeQuery()) { while (r.next()) results.add(read(r)); }
            }
            offset=results.size()<32?0:offset+32;
            return List.copyOf(results);
        });
    }

    /** Choose exactly one terminal state after checking both the verified identity and the safe landing.
     * @param p expected pending revision
     * @param landing checked spawn in the local simulation
     * @param returning true for automatic recovery with refund
     * @param clock time source sampled after locking
     * @throws SecurityException on stale evidence or competing settlement */
    void settle(Pending p,Location landing,boolean returning,java.time.Clock clock) {
        run(c->{
            try (var q=c.prepareStatement("SELECT 1 FROM accounts.account WHERE id=? AND (? OR active AND NOT must_change_password) FOR UPDATE")) {
                q.setObject(1,p.user);
                q.setBoolean(2,returning);
                try (var r=q.executeQuery()) { if (!r.next()) throw expired(); }
            }
            if (!p.equals(pending(c,p.user))) throw expired();
            long now=clock.millis();
            if (!landing.level().equals(db.fence.zone)
                    || now<p.arrival || (returning?!db.fence.zone.equals(p.origin) || now-p.arrival<60_000:
                    !db.fence.zone.equals(p.destination) || !db.fence.owner.equals(p.owner) || now>=p.until)) throw expired();
            Positions.cross(c,p.hero,p.visit,UUID.randomUUID());
            try (var q=c.prepareStatement("UPDATE game_world.location SET level_id=?,x=?,y=? WHERE hero_id=? AND level_id=?")) {
                q.setString(1,landing.level());
                q.setDouble(2,landing.point().x());
                q.setDouble(3,landing.point().y());
                q.setObject(4,p.hero);
                q.setString(5,p.destination);
                if (q.executeUpdate()!=1) throw expired();
            }
            if (returning) {
                var receipt=Journeys.read(c,p.hero,p.request);
                if (receipt==null || !receipt.from().equals(p.origin) || !receipt.to().level().equals(p.destination)) throw expired();
                Rewards.money(c,p.hero,receipt.fare());
            }
            try (var q=c.prepareStatement("""
                    UPDATE zone_store.passage SET status=?,proof=NULL,resume=NULL,version=version+1
                    WHERE hero=? AND request=? AND version=? AND status='PENDING'
                    """)) {
                q.setString(1,returning?"RETURNED":"ARRIVED");
                q.setObject(2,p.hero);
                q.setObject(3,p.request);
                q.setLong(4,p.version);
                if (q.executeUpdate()!=1) throw expired();
            }
            if (!returning) db.fence.account(c,p.user,true);
            return null;
        });
    }

    /** Deny stale proofs without revealing whether a journey exists.
     * @return safe diagnostic */
    private static SecurityException expired() { return new SecurityException("Reisenachweis ungültig."); }

    /** Always use the current target's transaction fence.
     * @param work passage operation
     * @param <T> materialized result type
     * @return committed result
     * @throws IllegalStateException on unconfirmed storage access */
    private <T> T run(Database.Work<T> work) {
        try { return db.transaction(work); }
        catch (SQLException failure) { throw new IllegalStateException("Reise nicht bestätigt.",failure); }
    }
}
