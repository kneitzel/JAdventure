package org.jadv.server.social;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.model.Hero;
import org.jadv.server.ProbeTasks;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Admission, short disconnect and longer reservation without sleeping. */
@Tag("JADV-84")
final class GroupsTest {
    /** UTC reference. */
    private long now;
    /** Controlled authority. */
    private final Clock clock=new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    };
    /** One process. */
    private final Groups groups=new Groups(clock,6);
    /** Test members and candidates. */
    private final UUID[] ids=new UUID[10];

    /** Register distinct eligible identities. */
    GroupsTest() {
        for (int i=0;i<ids.length;i++) {
            ids[i]=UUID.randomUUID();
            groups.enter(new Hero(ids[i],"Spieler"+i,"human"));
        }
    }

    /** @param index candidate */
    private void join(int index) {
        var invite=groups.propose(ids[0],ids[index],false);
        groups.decide(ids[index],invite.id(),true);
    }

    /** @param member selected member
     * @return stable place */
    private int seat(int member) {
        return groups.view(ids[member]).members().stream().filter(m->m.actor().id().equals(ids[member]))
                .findFirst().orElseThrow().seat();
    }

    /** @throws Exception on blocked writer */
    @Test void compete() throws Exception {
        for (int i=1;i<5;i++) join(i);
        var gate=new CyclicBarrier(2);
        try (var pool=new ProbeTasks()) {
            var decisions=java.util.stream.IntStream.of(5,6).mapToObj(index->{
                var offer=groups.propose(ids[0],ids[index],false);
                return pool.submit(()->{
                    gate.await(3,TimeUnit.SECONDS);
                    try {
                        groups.decide(ids[index],offer.id(),true);
                        return 1;
                    } catch (IllegalArgumentException denied) { return 0; }
                });
            }).toList();
            assertEquals(1,pool.read(decisions.getFirst())+pool.read(decisions.getLast()));
        }
        assertEquals(6,groups.view(ids[0]).members().size());
    }

    /** Additional invitations belong only to the same newly founded group. */
    @Test void simultaneousFounding() {
        var first=groups.propose(ids[0],ids[1],false);
        var second=groups.propose(ids[0],ids[2],false);
        groups.decide(ids[1],first.id(),true);
        groups.decide(ids[2],second.id(),true);
        assertEquals(3,groups.view(ids[0]).members().size());
        assertThrows(IllegalArgumentException.class,()->new Groups(clock,7));
    }

    /** All seats expiring together retain the original leader's encounter. */
    @Test void simultaneousExpiry() {
        for (int i=1;i<6;i++) join(i);
        groups.combat(ids[0],UUID.randomUUID());
        groups.lost(ids[0]);
        groups.lost(ids[1]);
        now=330_000;
        groups.expire();
        assertEquals(ids[2],groups.view(ids[2]).leader());
        assertThrows(IllegalArgumentException.class,()->groups.propose(ids[2],ids[6],false));
        groups.combat(ids[0],null);
        groups.propose(ids[2],ids[6],false);
    }

    /** A leader change does not transfer an existing combat lock. */
    @Test @org.junit.jupiter.api.Tag("JADV-94") void originalCaptain() {
        for (int i=1;i<5;i++) join(i);
        var fight=UUID.randomUUID();
        groups.combat(ids[0],fight);
        groups.combat(ids[1],fight);
        groups.leave(ids[2]);
        join(5);
        assertEquals(6,seat(5));
        groups.lead(ids[0],"delegate",ids[1]);
        groups.combat(ids[1],null);
        assertThrows(IllegalArgumentException.class,()->join(6));
        join(2);
        assertEquals(3,seat(2));
        groups.lead(ids[1],"delegate",ids[0]);
        groups.lost(ids[2]);
        now=30_000;
        groups.expire();
        groups.lead(ids[0],"delegate",ids[1]);
        now=330_000;
        assertNull(groups.view(ids[2]));
        assertThrows(IllegalArgumentException.class,()->join(6));
        groups.combat(ids[0],null);
        join(6);
        assertEquals(3,seat(6));
    }

    /** Recheck permissions, uniqueness, expiry and the original identity. */
    @Test void offers() {
        var declined=groups.propose(ids[0],ids[1],false);
        assertNull(groups.view(ids[0]));
        groups.decide(ids[1],declined.id(),false);
        assertThrows(IllegalArgumentException.class,()->join(1));
        now=30_000;
        var old=groups.propose(ids[0],ids[1],false);
        now+=60_000;
        assertThrows(IllegalArgumentException.class,()->groups.decide(ids[1],old.id(),true));
        join(1);
        var second=groups.propose(ids[1],ids[2],false);
        assertTrue(groups.inbox(ids[2]).contains(second));
        groups.lead(ids[0],"restrict",null);
        assertFalse(groups.inbox(ids[2]).contains(second));
        assertThrows(IllegalArgumentException.class,()->groups.decide(ids[2],second.id(),true));
        groups.suppress(ids[1],true);
        var request=groups.propose(ids[2],ids[1],true);
        groups.decide(ids[0],request.id(),true);
        groups.suppress(ids[1],false);
        assertThrows(IllegalArgumentException.class,()->groups.propose(ids[4],ids[2],false));
        var pending=groups.propose(ids[0],ids[3],false);
        groups.lead(ids[0],"dissolve",null);
        join(1);
        assertThrows(IllegalArgumentException.class,()->groups.decide(ids[3],pending.id(),true));
        assertNull(new Groups(clock,6).view(ids[1]));
        groups.leave(ids[0]);
        assertNull(groups.view(ids[1]));
    }

    /** Direct departure must see the successor before deciding which fight locks the seat. */
    @Test void leaveAfterSuccession() {
        for (int i=1;i<=5;i++) join(i);
        groups.combat(ids[0],UUID.randomUUID());
        groups.lost(ids[0]);
        now=30_000;
        groups.leave(ids[5]);
        groups.decide(ids[6],groups.propose(ids[1],ids[6],false).id(),true);
        assertEquals(6,seat(6));
    }

    /** Timing boundaries and automatic return without a new invitation. */
    @Test void reconnect() {
        join(1);
        join(2);
        groups.lost(ids[0]);
        now=29_999;
        assertEquals(ids[0],groups.view(ids[1]).leader());
        now++;
        assertEquals(ids[1],groups.view(ids[1]).leader());
        assertTrue(groups.view(ids[1]).members().getFirst().reserved());
        now=329_999;
        groups.enter(new Hero(ids[0],"Spieler0","human"));
        assertEquals(1,seat(0));
        assertEquals(ids[1],groups.view(ids[1]).leader());
        groups.lost(ids[0]);
        now+=330_000;
        assertNull(groups.view(ids[0]));
        groups.enter(new Hero(ids[0],"Spieler0","human"));
        assertNull(groups.view(ids[0]));
    }

    /** Addressing is exact and the recipient can stop invitations. */
    @Test void privacy() {
        assertThrows(IllegalArgumentException.class,()->groups.named("Spieler"));
        assertEquals(ids[0],groups.named("spieler0").id());
        groups.suppress(ids[0],true);
        assertThrows(IllegalArgumentException.class,()->groups.propose(ids[1],ids[0],false));
        groups.suppress(ids[0],false);
        for (int i=1;i<=5;i++) groups.propose(ids[i],ids[0],false);
        assertEquals(5,groups.inbox(ids[0]).size());
        assertThrows(IllegalArgumentException.class,()->groups.propose(ids[6],ids[0],false));
    }

    /** Two distinct persisted names can compare equal with equalsIgnoreCase. */
    @Test void nameKeys() {
        var first=new Hero(UUID.randomUUID(),"Ilse","human");
        var second=new Hero(UUID.randomUUID(),"İlse","human");
        groups.enter(first);
        groups.enter(second);
        assertEquals(first,groups.named("ilse"));
        assertEquals(second,groups.named("I\u0307lse"));
    }

    /** A retired captain cannot retain the previous encounter or its seat locks. */
    @Test void exitCombat() {
        join(1);
        join(2);
        groups.combat(ids[0],UUID.randomUUID());
        groups.leave(ids[1]);
        groups.exit(ids[0]);
        assertFalse(groups.fighting(ids[0]));
        groups.enter(new Hero(ids[0],"Spieler0","human"));
        assertFalse(groups.fighting(ids[0]));
    }

    /** A retained fighting body outlives the disconnected leader's group reservation. */
    @Test void retainedLeader() {
        for (int i=1;i<=5;i++) join(i);
        groups.combat(ids[0],UUID.randomUUID());
        groups.leave(ids[5]);
        groups.lost(ids[0]);
        now=330_000;
        groups.expire();
        assertTrue(groups.fighting(ids[0]));
        assertThrows(IllegalArgumentException.class,()->groups.propose(ids[1],ids[6],false));
        groups.combat(ids[0],null);
        groups.decide(ids[6],groups.propose(ids[1],ids[6],false).id(),true);
    }

    /** Serialize the retired captain separately from the roster until the original combat ends.
     * @throws java.sql.SQLException on malformed state */
    @Test @Tag("JADV-155") void retainedAcrossRefresh() throws java.sql.SQLException {
        var owner=UUID.randomUUID();
        for (var id:ids) groups.checkOwner(id,owner,true);
        for (int i=1;i<=5;i++) join(i);
        groups.combat(ids[0],UUID.randomUUID());
        groups.leave(ids[5]);
        groups.lost(ids[0]);
        now=330_000;
        groups.expire();
        var copy=Groups.Codec.restore(clock,6,Groups.Codec.encode(groups),java.util.Set.of(owner));
        assertFalse(copy.connected(ids[0]));
        assertTrue(copy.owned(ids[0],owner));
        assertTrue(copy.fighting(ids[0]));
        assertThrows(IllegalArgumentException.class,()->copy.propose(ids[1],ids[6],false));
        copy.combat(ids[0],null);
        var free=Groups.Codec.restore(clock,6,Groups.Codec.encode(copy));
        assertFalse(free.owned(ids[0],owner));
        free.decide(ids[6],free.propose(ids[1],ids[6],false).id(),true);
    }

    /** A returning member cannot pass the original lock to a new recruit. */
    @Test void seatStillBound() {
        for (boolean reconnect:new boolean[]{false,true}) {
            for (int i=1;i<=5;i++) join(i);
            groups.combat(ids[0],UUID.randomUUID());
            if (reconnect) {
                groups.lost(ids[5]);
                now+=30_000;
                groups.expire();
                groups.resume(ids[5]);
            } else {
                groups.leave(ids[5]);
                join(5);
            }
            groups.lead(ids[0],"delegate",ids[1]);
            groups.leave(ids[5]);
            assertThrows(IllegalArgumentException.class,()->groups.propose(ids[1],ids[6],false));
            groups.combat(ids[0],null);
            groups.decide(ids[6],groups.propose(ids[1],ids[6],false).id(),true);
            for (var id:ids) groups.leave(id);
        }
    }
}
