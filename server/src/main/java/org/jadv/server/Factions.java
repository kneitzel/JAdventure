package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Directed diplomatic relationships. Call mutations inside the transaction that proved their cause. */
final class Factions {
    /** Each receipt covers all direct consequences. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.allegiance (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE, content TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.reputation (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE, cause UUID, content TEXT NOT NULL,
              PRIMARY KEY(hero_id,cause))
            """);
    /** Membership never grants technical permissions. */
    enum Rank {
        /** Candidate for admission. */
        ANWÄRTER,
        /** Regular member. */
        MITGLIED,
        /** Senior member. */
        VETERAN,
        /** Faction representative. */
        VERTRETER
    }
    /** @param target other organisation
     * @param priority higher first
     * @param grade diplomatic contribution */
    record Link(String target,int priority,int grade) {
        /** Validate the definition before evaluation. */
        Link { if (grade< -3 || grade>3) throw new IllegalArgumentException("Haltung"); }
    }
    /** Explicit diplomacy without transitive expansion. */
    static final Map<String,List<Link>> TIES=Map.of("dorf",List.of(new Link("räuber",10,-2),new Link("orden",5,1)),
            "räuber",List.of(new Link("dorf",10,-3)),"orden",List.of());
    /** One direction suffices to bar both combinations. */
    private static final Map<String,Set<String>> EXCLUDES=Map.of("dorf",Set.of("räuber"));

    /** @param points permanent score
     * @param day UTC day of last allowed help
     * @param used positive help already applied
     * @param rank absent for non-members */
    record Standing(int points,long day,int used,Rank rank) {}
    /** @param entries discovered organisations */
    record State(Map<String,Standing> entries) {
        /** Freeze the projected view. */
        State { entries=Map.copyOf(entries); }

        /** @param name faction
         * @return neutral for unknown organisations */
        Standing get(String name) { return entries.getOrDefault(name,new Standing(0,-1,0,null)); }

        /** @param from acting faction
         * @param modifier personal or local contribution
         * @return directed action grade */
        Conditions.Grade resolve(String from,int modifier) {
            var local=get(from);
            var base=TIES.get(from).stream().filter(link->get(link.target).rank!=null)
                    .min(Comparator.comparingInt(Link::priority).reversed().thenComparingInt(Link::grade).thenComparing(Link::target))
                    .map(Link::grade).orElse(0);
            long value=(long)base+band(local.points)+(local.rank==null?0:1)+modifier;
            return Conditions.Grade.values()[Math.clamp(value,-3,3)+3];
        }
    }

    /** @param source trusted operation
     * @param change explicit direct effects
     * @param leave old membership or empty
     * @param join new membership or empty */
    record Action(String source,Map<String,Integer> change,String leave,String join) {
        /** No derived or unbounded additions. */
        Action {
            change=Map.copyOf(change);
            if (source.isBlank() || change.entrySet().stream().anyMatch(e->!TIES.containsKey(e.getKey())
                    || Math.abs((long)e.getValue())>2000)) throw new IllegalArgumentException("Rufquelle");
        }
    }
    /** @param action origin
     * @param at application instant
     * @param before original values
     * @param after final values */
    record Receipt(Action action,long at,State before,State after) {}

    /** Domain functions only. */
    private Factions() {}

    /** @param points personal reputation
     * @return contribution to grade */
    static int band(int points) { return points<=-500?-2:points<=-100?-1:points<100?0:points<500?1:2; }

    /** @param c current transaction
     * @param hero verified owner
     * @return current private state
     * @throws SQLException on read failure */
    static State read(Connection c,UUID hero) throws SQLException {
        try (var sql=c.prepareStatement("SELECT content FROM game_world.allegiance WHERE hero_id=?")) {
            sql.setObject(1,hero);
            try (var row=sql.executeQuery()) {
                return row.next()?CatalogStore.decode(row.getString(1),State.class):new State(Map.of());
            }
        }
    }

    /** @param old previous projection
     * @param action trusted consequences
     * @param now server milliseconds
     * @return proposed result */
    static State propose(State old,Action action,long now) {
        var next=new HashMap<>(old.entries);
        if (!action.leave.isEmpty()) {
            var s=old.get(action.leave);
            if (s.rank==null || action.leave.equals(action.join)) throw new IllegalArgumentException("Austritt");
            next.put(action.leave,new Standing(s.points,s.day,s.used,null));
        }
        if (!action.join.isEmpty()) {
            String name=action.join;
            var s=old.get(name);
            if (!TIES.containsKey(name)) throw new IllegalArgumentException("Fraktion");
            Rank rank=Rank.ANWÄRTER;
            if (action.source.equals("promotion")) {
                if (s.rank==null || s.rank==Rank.VERTRETER || s.points<(s.rank.ordinal()+1)*200)
                    throw new IllegalArgumentException("Rang fehlt");
                rank=Rank.values()[s.rank.ordinal()+1];
            } else if (s.rank!=null) throw new IllegalArgumentException("Schon Mitglied");
            for (var entry:next.entrySet()) if (entry.getValue().rank!=null
                    && (EXCLUDES.getOrDefault(name,Set.of()).contains(entry.getKey())
                    || EXCLUDES.getOrDefault(entry.getKey(),Set.of()).contains(name)))
                throw new IllegalArgumentException("Unvereinbare Mitgliedschaften");
            next.put(name,new Standing(s.points,s.day,s.used,rank));
        }
        for (var entry:action.change.entrySet()) {
            var s=next.getOrDefault(entry.getKey(),old.get(entry.getKey()));
            int amount=entry.getValue();
            long day=Math.floorDiv(now,86400000L);
            boolean capped=action.source.equals("help") && amount>0;
            int used=s.day==day?s.used:0;
            if (capped) amount=Math.min(amount,60-used);
            int points=Math.clamp(Math.addExact(s.points,amount),-1000,1000);
            next.put(entry.getKey(),new Standing(points,capped?day:s.day,capped?used+points-s.points:s.used,s.rank));
        }
        return new State(next);
    }

    /** @param c active transaction
     * @param hero verified owner
     * @param cause stable key
     * @param action verified membership and reputation change
     * @param now authoritative instant
     * @return original result on retry
     * @throws SQLException on write failure */
    static Receipt apply(Connection c,UUID hero,UUID cause,Action action,long now) throws SQLException {
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE");
             var prior=c.prepareStatement("SELECT content FROM game_world.reputation WHERE hero_id=? AND cause=?")) {
            lock.setObject(1,hero);
            try (var row=lock.executeQuery()) { if (!row.next()) throw new IllegalArgumentException("Figur"); }
            prior.setObject(1,hero);
            prior.setObject(2,cause);
            try (var row=prior.executeQuery()) {
                if (row.next()) {
                    var previous=CatalogStore.decode(row.getString(1),Receipt.class);
                    if (!previous.action.equals(action)) throw new IllegalArgumentException("Anlass geändert");
                    return previous;
                }
            }
        }
        var before=read(c,hero);
        var receipt=new Receipt(action,now,before,propose(before,action,now));
        try (var clear=c.prepareStatement("DELETE FROM game_world.allegiance WHERE hero_id=?");
             var put=c.prepareStatement("INSERT INTO game_world.allegiance VALUES(?,?)");
             var add=c.prepareStatement("INSERT INTO game_world.reputation VALUES(?,?,?)")) {
            clear.setObject(1,hero);
            clear.executeUpdate();
            put.setObject(1,hero);
            put.setString(2,CatalogStore.encode(receipt.after));
            put.executeUpdate();
            add.setObject(1,hero);
            add.setObject(2,cause);
            add.setString(3,CatalogStore.encode(receipt));
            add.executeUpdate();
        }
        return receipt;
    }
}
