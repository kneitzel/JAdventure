package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Shared auras, personal holy training and strict payment boundaries. */
@Tag("JADV-108")
final class PaladinTest {
    /** One stable team. */
    private final UUID group=UUID.randomUUID();
    /** Full simulation without automatic regeneration. */
    private final Party party=new Party(Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC),new Party.Store() {
        @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
    },"grenzland",new ChunkMap(256,20,(x,y)->'g'),new Point(72,15.5),new Point(85.5,15.5));
    /** First paladin. */
    private final UUID first=enter("Ari","");
    /** Second paladin. */
    private final UUID second=enter("Bert","Beschützer");
    /** Beneficiary. */
    private final UUID victim=enter("Cara","Richter");
    /** Additional beneficiary. */
    private final UUID fourth=enter("Dana","Lichtbringer");

    /** Fixed encounter participants. */
    PaladinTest() {
        party.participation(id->group,false);
        party.rules(p->false,(a,b)->true,false,(a,b)->{});
        party.setRolls(new java.util.Random(23));
    }

    /** @param label unique name
     * @param path trained path
     * @return test identifier */
    private UUID enter(String label,String path) {
        UUID id=UUID.randomUUID();
        party.enter(new Hero(id,label,"human","paladin"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.train(id,"PALADIN",50,path,List.of(12,7,13,7,11,10));
        party.abilities(id,new Abilities(13,7,11,12));
        return id;
    }

    /** @param count simulation ticks */
    private void run(int count) { for (int i=0;i<count;i++) party.tick(); }

    /** @param caster active paladin
     * @param name exact prayer
     * @param member selected beneficiary */
    private void pray(UUID caster,String name,String member) {
        party.technique(caster,UUID.randomUUID(),name,"",member,false);
    }

    /** Equal sources do not multiply. Crossing the radius loses the last source immediately. */
    @Test void aura() {
        var mana=party.abilities(first);
        mana.adjust("Mana",-10000,0);
        pray(first,"Aura der Zuversicht","");
        pray(second,"Aura der Zuversicht","");
        run(1);
        assertEquals(11000,party.manaRecovery(victim));
        pray(first,"Aura der Zuversicht","");
        assertEquals(11000,party.manaRecovery(victim));
        assertThrows(IllegalArgumentException.class,()->pray(first,"Aura der Standhaftigkeit",""));
        party.intervene("teleport",victim.toString(),new Point(57,15.5),"",i->{});
        assertEquals(11000,party.manaRecovery(victim));
        party.intervene("teleport",victim.toString(),new Point(56.99,15.5),"",i->{});
        assertEquals(10000,party.manaRecovery(victim));
        assertEquals(88000,mana.amount("Mana"));
        pray(second,"Segen der Weisheit","Ari");
        assertEquals(12500,party.manaRecovery(first));
        party.detach(second);
        party.abilities(first,new Abilities(mana.save(1000,false),2000));
        assertEquals(11500,party.manaRecovery(first));
        run(99);
        pray(first,"Aura der Standhaftigkeit","");
        assertEquals(88000,party.abilities(first).amount("Mana"));
    }

    /** Initial rank heals 32 and sacrifice must never kill the caster. */
    @Test void payment() {
        var caster=party.abilities(first);
        var target=party.abilities(victim);
        target.adjust("Leben",-100000,0);
        pray(first,"Handauflegen 1","Cara");
        run(29);
        assertEquals(80000,target.amount("Leben"));
        run(1);
        assertEquals(112000,target.amount("Leben"));
        assertEquals(83000,caster.amount("Mana"));
        caster.adjust("Leben",-153000,0);
        assertThrows(IllegalArgumentException.class,()->pray(first,"Opfer des Lichts","Cara"));
        assertEquals(27000,caster.amount("Leben"));
        caster.adjust("Leben",1000,0);
        pray(first,"Opfer des Lichts","Cara");
        run(1);
        assertEquals(1000,caster.amount("Leben"));
        assertEquals(166000,target.amount("Leben"));
    }

    /** The physical part bypasses a holy immunity, the two parts share one reaction. */
    @Test void immune() {
        var unit=new Npc(new ChunkMap(256,20,(x,y)->'g'),"NPC",new Point(5,5),.3);
        var attack=unit.getTraining().getPaladin().strike("Heiliger Hieb","mace",false,true);
        var defence=new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,java.util.Set.of("holy"),List.of(),0,0);
        var hit=Damage.resolve(attack,defence,party.getRolls(),(k,v)->v);
        assertEquals(2,attack.parts().size());
        assertTrue(hit.total()>0);
        assertEquals(hit.parts().getFirst().remaining(),hit.total());
        var rolls=new java.util.concurrent.atomic.AtomicInteger();
        var rng=new java.util.Random(47) {
            @Override public int nextInt(int bound) { return rolls.getAndIncrement()==0?0:bound-1; }
        };
        var alert=new Damage.Defence(new Damage.Chances(5000,0,0),0,0,0,java.util.Set.of(),List.of(),0,0);
        var avoided=Damage.resolve(attack,alert,rng,(k,v)->v);
        assertEquals(Damage.Reaction.DODGE,avoided.reaction());
        assertEquals(0,avoided.total());
        assertEquals(1,rolls.get());
        rolls.set(0);
        var shared=new java.util.Random(48) {
            @Override public int nextInt(int bound) { return rolls.getAndIncrement()==0?bound-1:0; }
        };
        var landed=Damage.resolve(attack,alert,shared,(k,v)->v);
        assertEquals(Damage.Reaction.HIT,landed.reaction());
        assertEquals(2,landed.parts().size());
        assertTrue(landed.parts().stream().allMatch(part->part.remaining()>0));
        assertEquals(2,rolls.get()); // One reaction and one critical roll for the entire attack.
    }

    /** An expired ground effect cannot lend its origin to a later timer. */
    @Test void consecration() {
        var training=new TrainedBody(new ChunkMap(32,32,(x,y)->'g'),"Ari",new Point(5,5),.3).getTraining();
        var paladin=training.getPaladin();
        training.begin("Weihe",0,21);
        paladin.setGround(new Point(4,4));
        paladin.setDue(20);
        assertTrue(paladin.pulseDue(20));
        assertFalse(paladin.pulseDue(21));
        assertNull(paladin.getGround());
        training.begin("Weihe",22,161);
        assertFalse(paladin.pulseDue(40));
    }

    /** Losing the level or changing the path clears both halves of the link. */
    @Test void loseBridge() {
        var map=new ChunkMap(32,32,(x,y)->'g');
        var state=new TrainedBody(map,"Dana",new Point(5,5),.3).getTraining();
        var ally=new TrainedBody(map,"Ari",new Point(6,5),.3);
        for (int level:List.of(14,15)) {
            state.load("PALADIN",15,"Lichtbringer",List.of());
            state.getPaladin().setBridge(ally);
            state.begin("Lichtbrücke",0,200);
            state.load("PALADIN",level,level==14?"Lichtbringer":"Richter",List.of());
            assertNull(state.getPaladin().getBridge());
            assertFalse(state.has("Lichtbrücke",1));
            state.load("PALADIN",15,"Beschützer",List.of());
            state.begin("Schutzgelöbnis",0,200);
            state.load("PALADIN",level,level==14?"Beschützer":"Richter",List.of());
            assertFalse(state.has("Schutzgelöbnis",1));
        }
    }

    /** The protector, judge and light bearer use distinct paths in a shared area. */
    @Test void advanced() {
        pray(second,"Schutzbund","Ari");
        run(1);
        pray(second,"Schutzgelöbnis","");
        assertTrue(party.posture(second).contains("Schutzbund Ari"));
        assertThrows(IllegalArgumentException.class,()->pray(victim,"Schutzgelöbnis",""));
        var injured=party.abilities(first);
        injured.adjust("Leben",-60000,0);
        pray(fourth,"Lichtbrücke","Ari");
        run(1);
        var actor=party.view(victim).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.technique(victim,UUID.randomUUID(),"Urteil",Long.toString(actor.reference()),"",false);
        var foe=party.view(fourth).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.technique(fourth,UUID.randomUUID(),"Urteil",Long.toString(foe.reference()),"",false);
        run(1);
        assertTrue(injured.amount("Leben")>120000);
        assertEquals(86000,party.abilities(victim).amount("Mana"));
        assertEquals(71000,party.abilities(fourth).amount("Mana"));
        assertEquals(65000,party.abilities(second).amount("Mana"));
    }

    /** Legacy spell commands cannot leave a prayer using stale state. */
    @Test void legacy() {
        assertThrows(IllegalArgumentException.class,()->party.command(first,
                new org.jadv.protocol.message.Command("summon","test","",0,0)));
        assertNull(party.abilities(first).pending());
    }
}
