package org.jadv.server;

import de.jadventure.world.Abilities;
import de.jadventure.world.Gear.Profession;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Permanent level, ability credit and practice. All causes are idempotent inside the caller transaction. */
final class Progress {
    /** Append-only receipts and current character state. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.progress (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              body TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.advancement (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              cause UUID NOT NULL, result TEXT NOT NULL, PRIMARY KEY(hero_id,cause))
            """);

    /** Initial level table version. */
    static final Rules DEFAULT=new Rules(1,50,100,5000);

    /** @param version published table
     * @param cap highest regular level
     * @param unit multiplier of current level
     * @param threshold ability credit above the cap */
    record Rules(int version,int cap,int unit,long threshold) {
        /** Bound work and reject nonpositive thresholds. */
        Rules {
            if (version<1 || cap<1 || cap>1000 || unit<1 || threshold<1) throw new IllegalArgumentException("Stufentabelle");
        }
    }

    /** @param job permanent class
     * @param level current level
     * @param rest unspent experience
     * @param points banked ability credit with no spending operation
     * @param free available attribute points
     * @param stats strength, dexterity, constitution, intelligence, wisdom, charisma
     * @param practice training tenths by skill */
    record State(Profession job,int level,long rest,long points,int free,List<Integer> stats,Map<String,Integer> practice) {
        /** Detached value. */
        State {
            stats=List.copyOf(stats);
            practice=Map.copyOf(practice);
            if (level<1 || rest<0 || points<0 || free<0 || stats.size()!=6) throw new IllegalArgumentException("Fortschritt");
        }

        /** @param book current resource ledger
         * @param combat preserve absolute amounts */
        void resize(Abilities book,boolean combat) {
            book.maximum("Leben",50+10*stats.get(2),combat);
            if (job==Profession.WARRIOR || job==Profession.ROGUE) book.physical(job==Profession.WARRIOR);
            else book.maximum("Mana",20+8*stats.get(3)+2*stats.get(4),combat);
            book.maximum("Ausdauer",50+5*stats.get(2)+2*stats.get(0),combat);
        }

        /** @param award confirmed nonnegative experience
         * @param rules versioned level curve
         * @return all crossed thresholds, exactly once */
        State advance(long award,Rules rules) {
            if (award<0 || level>rules.cap) throw new IllegalArgumentException("Ungültige Stufenänderung");
            var pending=java.math.BigInteger.valueOf(rest).add(java.math.BigInteger.valueOf(award));
            int next=level;
            var attributes=new ArrayList<>(stats);
            String cycle=switch (job) {
                case WARRIOR -> "002012022012";
                case MAGE -> "334234133234";
                case PRIEST -> "244234034234";
                case ROGUE -> "011123112012";
                case PALADIN -> "024024023024";
            };
            while (next<rules.cap && pending.compareTo(java.math.BigInteger.valueOf((long)rules.unit*next))>=0) {
                pending=pending.subtract(java.math.BigInteger.valueOf((long)rules.unit*next));
                for (int i=0;i<3;i++) {
                    int key=cycle.charAt((next-1)%4*3+i)-'0';
                    attributes.set(key,Math.incrementExact(attributes.get(key)));
                }
                next++;
            }
            long credits=points;
            if (next==rules.cap) {
                var balance=pending.divideAndRemainder(java.math.BigInteger.valueOf(rules.threshold));
                credits=Math.addExact(credits,balance[0].longValueExact());
                pending=balance[1];
            }
            return new State(job,next,pending.longValueExact(),credits,Math.addExact(free,2*(next-level)),attributes,practice);
        }

        /** @param input accepted practice
         * @return updated skill progress up to the exercise limit */
        State train(Grant input) {
            if (input.skill.isBlank() || input.limit<=0) return this;
            var next=new java.util.HashMap<>(practice);
            int prior=next.getOrDefault(input.skill,0);
            if (prior>=10*input.limit) return this;
            next.put(input.skill,prior+1);
            return new State(job,level,rest,points,free,stats,next);
        }
    }

    /** @param amount final experience
     * @param rules published thresholds
     * @param skill effective practice or empty
     * @param limit exercise-specific cap */
    record Grant(long amount,Rules rules,String skill,int limit) {
        /** Guard even when no level is crossed. */
        Grant {
            if (amount<0 || skill.length()>120 || limit<0 || limit>100) throw new IllegalArgumentException("Lernwert");
        }
    }

    /** @param grant immutable request
     * @param state committed result */
    record Receipt(Grant grant,State state) {}

    /** Utility. */
    private Progress() {}

    /** @param job chosen class
     * @return start distribution for a human */
    static State initial(Profession job) {
        return new State(job,1,0,0,0,switch (job) {
            case WARRIOR -> List.of(14,10,14,6,8,8);
            case MAGE -> List.of(6,10,8,16,12,8);
            case PRIEST -> List.of(7,8,11,11,15,8);
            case ROGUE -> List.of(10,16,10,10,7,7);
            case PALADIN -> List.of(12,7,13,7,11,10);
        },Map.of());
    }

    /** @param base encounter experience
     * @param count distinct participating characters
     * @param delta enemy level minus personal level
     * @return one final rounded award */
    static long share(long base,int count,int delta) {
        if (count<1 || base<0) throw new IllegalArgumentException("Verteilung");
        int rate=delta<=-10?0:delta<=-6?25:delta<=-3?60:delta<=2?100:delta<=5?120:150;
        var divisor=BigInteger.valueOf(500L*count);
        return BigInteger.valueOf(base).multiply(BigInteger.valueOf((4L+count)*rate))
                .add(divisor.shiftRight(1)).divide(divisor).longValueExact();
    }

    /** @param c active transaction
     * @param id verified hero
     * @return current progression or null before class selection
     * @throws SQLException on read failure */
    static State read(Connection c,UUID id) throws SQLException {
        try (var sql=c.prepareStatement("SELECT body FROM game_world.progress WHERE hero_id=?")) {
            sql.setObject(1,id);
            try (var rows=sql.executeQuery()) {
                return rows.next()?CatalogStore.decode(rows.getString(1),State.class):null;
            }
        }
    }

    /** @param c transaction holding the character lock
     * @param id character id
     * @param state current state
     * @throws SQLException on persistence failure */
    static void store(Connection c,UUID id,State state) throws SQLException {
        try (var remove=c.prepareStatement("DELETE FROM game_world.progress WHERE hero_id=?");
             var add=c.prepareStatement("INSERT INTO game_world.progress VALUES(?,?)")) {
            remove.setObject(1,id);
            remove.executeUpdate();
            add.setObject(1,id);
            add.setString(2,CatalogStore.encode(state));
            add.executeUpdate();
        }
    }

    /** @param c enclosing award transaction
     * @param id verified character
     * @param cause stable victory or practice identity
     * @param grant fixed distribution
     * @return original receipt, including after a retry
     * @throws SQLException on database failure */
    static Receipt award(Connection c,UUID id,UUID cause,Grant grant) throws SQLException {
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setObject(1,id);
            try (var row=lock.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Figur fehlt");
            }
        }
        try (var sql=c.prepareStatement("SELECT result FROM game_world.advancement WHERE hero_id=? AND cause=?")) {
            sql.setObject(1,id);
            sql.setObject(2,cause);
            try (var row=sql.executeQuery()) {
                if (row.next()) {
                    var prior=CatalogStore.decode(row.getString(1),Receipt.class);
                    if (!prior.grant.equals(grant)) throw new IllegalArgumentException("Abweichende Erfahrung");
                    return prior;
                }
            }
        }
        var state=read(c,id);
        if (state==null) throw new IllegalArgumentException("Zuerst Klasse wählen");
        var result=new Receipt(grant,state.advance(grant.amount,grant.rules).train(grant));
        store(c,id,result.state);
        try (var sql=c.prepareStatement("INSERT INTO game_world.advancement VALUES(?,?,?)")) {
            sql.setObject(1,id);
            sql.setObject(2,cause);
            sql.setString(3,CatalogStore.encode(result));
            sql.executeUpdate();
        }
        return result;
    }
}
