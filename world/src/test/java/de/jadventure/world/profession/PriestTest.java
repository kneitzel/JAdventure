package de.jadventure.world.profession;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Simultaneous priest effects and accepted resurrection on an active boss. */
@Tag("JADV-106")
final class PriestTest {
    /** One stable team. */
    private final UUID group=UUID.randomUUID();
    /** Full simulation without automatic regeneration. */
    private final Party party=new Party(Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC),new Party.Store() {
        @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
    },"grenzland",new ChunkMap(256,20,(x,y)->'g'),new Point(84,15.5),new Point(85.5,15.5));
    /** First priest. */
    private final UUID first=enter("Ari","");
    /** Second priest. */
    private final UUID second=enter("Bert","Bewahrer");
    /** Beneficiary. */
    private final UUID victim=enter("Cara","Heiler");
    /** Additional beneficiary. */
    private final UUID fourth=enter("Dana","Schattenpriester");

    /** Fixed encounter participants. */
    PriestTest() {
        party.participation(id->group,false);
        party.rules(p->false,(a,b)->true,false,(a,b)->{});
        party.setRolls(new java.util.Random(23));
    }

    /** @param label unique name
     * @param path trained path
     * @return test identifier */
    private UUID enter(String label,String path) {
        UUID id=UUID.randomUUID();
        party.enter(new Hero(id,label,"human","priest"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.train(id,"PRIEST",50,path,List.of(7,8,11,11,15,8));
        party.abilities(id,new Abilities(11,11,15,7));
        return id;
    }

    /** @param count simulation ticks */
    private void run(int count) { for (int i=0;i<count;i++) party.tick(); }

    /** @param caster active priest
     * @param name exact prayer
     * @param member selected beneficiary */
    private void pray(UUID caster,String name,String member) {
        party.technique(caster,UUID.randomUUID(),name,"",member,false);
    }

    /** No instantaneous heal. Six grants of eight. Full health gives no effective credit. */
    @Test void renewal() {
        var life=party.abilities(victim);
        life.adjust("Leben",-48000,0);
        pray(first,"Erneuerung","Cara");
        run(20);
        assertEquals(112000,life.amount("Leben"));
        for (int i=1;i<=6;i++) {
            run(i==1?1:20);
            assertEquals(112000+8000*i,life.amount("Leben"));
            assertEquals(80000,party.credits().getFirst().amount());
        }
        pray(first,"Grundheilung 1","Cara");
        run(30);
        assertTrue(party.credits().stream().noneMatch(c->c.amount()>0));
        assertEquals(105000,party.abilities(first).amount("Mana"));
    }

    /** Strongest remaining ward survives a later weaker one, no contribution until consumed. */
    @Test void shields() {
        pray(second,"Schutzwort","Cara");
        run(1);
        pray(first,"Schutzwort","Cara");
        run(1);
        assertTrue(party.posture(first).contains("Cara · Leben 160 / 160 · Schutz 57"));
        assertTrue(party.credits().isEmpty());
        run(160);
        assertFalse(party.posture(first).contains("Schutz 57"));
        assertTrue(party.credits().isEmpty());
        assertThrows(IllegalArgumentException.class,()->pray(first,"Reinigung","Cara"));
        party.cleanser((id,magic,apply)->!magic && id.equals(victim));
        pray(first,"Reinigung","Cara");
        run(1);
        assertEquals(106000,party.abilities(first).amount("Mana"));
    }

    /** The original timing survives refresh. A second caster maintains an independent clock. */
    @Test void refresh() {
        var life=party.abilities(victim);
        life.adjust("Leben",-100000,0);
        pray(first,"Erneuerung","Cara");
        run(10);
        pray(second,"Erneuerung","Cara");
        run(11);
        assertEquals(68000,life.amount("Leben"));
        pray(first,"Erneuerung","Cara");
        run(10);
        assertEquals(76000,life.amount("Leben"));
        run(10);
        assertEquals(84000,life.amount("Leben"));
    }

    /** Kneeling over a dead character uses the separate non-combat recovery terms. */
    @Test void ordinary() {
        party.abilities(victim).adjust("Leben",-160000,1000);
        run(1);
        party.abilities(victim).life().confirmed();
        pray(first,"Wiederbelebung","Cara");
        run(120);
        var choice=party.choices(victim).getFirst();
        assertEquals(Revival.Route.PRAYER,choice.route());
        assertTrue(party.revive(victim,choice.id(),(p,s)->assertEquals(61000,s.revival().weakUntil())));
        assertEquals(48000,party.abilities(victim).amount("Leben"));
        assertEquals(98000,party.abilities(first).amount("Mana"));
    }

    /** Effective healing admits a priest to the open attempt, mere presence does not. */
    @Test void openRecall() {
        party.boss(false);
        var dragon=party.view(victim).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(victim,new Command("once","start",Long.toString(dragon.reference()),0,0));
        run(8);
        party.abilities(victim).adjust("Leben",-42000,1000);
        pray(first,"Erneuerung","Cara");
        run(21);
        assertTrue(party.credits().stream().anyMatch(c->first.equals(c.source().getHero()) && c.amount()>0));
        party.abilities(victim).adjust("Leben",-160000,1000);
        run(1);
        party.abilities(victim).life().confirmed();
        assertThrows(IllegalArgumentException.class,()->pray(second,"Rückruf","Cara"));
        pray(first,"Rückruf","Cara");
        run(80);
        assertEquals(Revival.Route.RECALL,party.choices(victim).getFirst().route());
    }

    /** Enter a locked encounter and confirm the deaths of two team members. */
    private void encounter() {
        party.boss(true);
        var target=party.view(victim).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(victim,new Command("once","start",Long.toString(target.reference()),0,0));
        run(8);
        assertTrue(party.sealed());
        for (var id:List.of(victim,fourth)) party.abilities(id).adjust("Leben",-160000,1000);
        run(1);
        for (var id:List.of(victim,fourth)) party.abilities(id).life().confirmed();
    }

    /** A failed write and two paid offers leave one durable return. */
    @Test void competing() {
        encounter();
        assertThrows(IllegalArgumentException.class,()->pray(first,"Wiederbelebung","Cara"));
        party.recalls(false);
        assertThrows(IllegalArgumentException.class,()->pray(first,"Rückruf","Cara"));
        party.recalls(true);
        pray(first,"Rückruf","Cara");
        pray(second,"Rückruf","Dana");
        run(79);
        assertTrue(party.choices(victim).isEmpty());
        run(1);
        assertEquals(73000,party.abilities(first).amount("Mana"));
        assertEquals(73000,party.abilities(second).amount("Mana"));
        var a=party.choices(victim).getFirst().id();
        var b=party.choices(fourth).getFirst().id();
        assertThrows(IllegalStateException.class,()->party.revive(victim,a,(p,s)->{ throw new IllegalStateException("write"); }));
        assertEquals(1,party.choices(fourth).size());
        assertTrue(party.revive(victim,a,(p,s)->assertEquals(31000,s.revival().weakUntil())));
        assertEquals(27600,party.abilities(victim).amount("Mana"));
        assertFalse(party.revive(victim,a,(p,s)->fail()));
        assertTrue(party.choices(fourth).isEmpty());
        assertThrows(IllegalArgumentException.class,()->party.revive(fourth,b,(p,s)->fail()));
        assertTrue(party.sealed());
    }

    /** Same death, two priests. Decline only one. Reset invalidates the other. */
    @Test void reset() {
        encounter();
        pray(first,"Rückruf","Cara");
        pray(second,"Rückruf","Cara");
        run(80);
        var offers=party.choices(victim);
        assertEquals(2,offers.size());
        party.abilities(victim).life().decline(offers.getFirst().id());
        assertEquals(1,party.choices(victim).size());
        party.abortEncounter();
        assertThrows(IllegalArgumentException.class,()->party.revive(victim,offers.getLast().id(),(p,s)->fail()));
    }

    /** The second ward has the same amount but a later expiry. */
    @Test void equalWards() {
        pray(first,"Schutzwort","Cara");
        run(20);
        pray(fourth,"Schutzwort","Cara");
        run(145);
        assertTrue(party.posture(first).contains("Cara · Leben 160 / 160 · Schutz 50"));
        run(20);
        assertFalse(party.posture(first).contains("Schutz 50"));
    }

    /** A late receipt consumes the group recall without restoring a departed body to the index. */
    @Test @Tag("JADV-98") void departedDuringRecovery() {
        encounter();
        pray(first,"Rückruf","Cara");
        pray(second,"Rückruf","Dana");
        run(80);
        var choice=party.choices(victim).getFirst().id();
        var point=party.point(victim);
        var unavailable=new java.util.concurrent.atomic.AtomicBoolean(true);
        assertThrows(IllegalStateException.class,()->party.revive(victim,choice,(p,state)->{
            assertEquals(choice,state.revival().accepted());
            throw new IllegalStateException("ack");
        },()->{
            if (unavailable.get()) throw new IllegalStateException("read");
            return true;
        }));
        party.leave(victim);
        unavailable.set(false);
        party.tick();
        assertFalse(party.within(point,20).contains(victim));
        assertTrue(party.choices(fourth).isEmpty());
    }

    /** Uncertain commit followed by a failed lookup must block the other group offer until reconciliation. */
    @Test void lostAcknowledgement() {
        encounter();
        pray(first,"Rückruf","Cara");
        pray(second,"Rückruf","Dana");
        run(80);
        var a=party.choices(victim).getFirst().id();
        var b=party.choices(fourth).getFirst().id();
        var receipt=new java.util.concurrent.atomic.AtomicReference<UUID>();
        var offline=new java.util.concurrent.atomic.AtomicBoolean(true);
        var origin=party.point(first);
        party.follow(first,new Point(81,15.5),0);
        assertThrows(IllegalStateException.class,()->party.revive(victim,a,(p,state)->{
            receipt.set(state.revival().accepted());
            throw new IllegalStateException("ack");
        },()->{
            if (offline.get()) throw new IllegalStateException("read");
            return a.equals(receipt.get());
        }));
        assertThrows(IllegalStateException.class,()->party.revive(fourth,b,(p,s)->fail()));
        assertDoesNotThrow(()->party.stop(first));
        assertThrows(IllegalStateException.class,party::locations);
        offline.set(false);
        var saved=party.locations().get(victim);
        assertEquals(saved.point(),party.point(victim));
        var revived=party.view(victim).actors().getFirst();
        assertNotEquals("dead",revived.action());
        assertTrue(party.living(victim));
        assertFalse(party.revive(victim,a,(p,s)->fail()));
        run(3);
        assertEquals(origin,party.point(first));
        assertTrue(party.living(victim));
        assertTrue(party.choices(fourth).isEmpty());
        assertThrows(IllegalArgumentException.class,()->party.revive(fourth,b,(p,s)->fail()));
    }
}
