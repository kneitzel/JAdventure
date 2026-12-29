package de.jadventure.world.encounter;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A published source can supply quest finds without transferring those rights to its temporary copy. */
@Tag("JADV-205")
final class SummonedQuestSupplierTest {
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC);
    private static final Point START=new Point(18.5,15.5);
    private static final Point HOME=new Point(20.5,15.5);
    private static final Point SUMMON=new Point(19.5,13.5);
    private static final Race HUMAN=new Race("human","Mensch","",180,43,180,100,"human",true);

    @Test void personallyIdentifiedCopyOfARewardBearingBlueprintNeverAcquiresItsRing() {
        for (var reward:EncounterPlan.SummonReward.values()) {
            var kind=new Population.Kind(UUID.randomUUID(),"Wolf","WOLF","wolf",false,.4,
                    Population.Aggression.PASSIVE,0,20,0,1,true,Population.Behavior.ROAM_MELEE,0,0,
                    new Population.Reward(UUID.randomUUID(),BigDecimal.TEN));
            var party=new Party(CLOCK,new Party.Store() {
                @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
                @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
                @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
            },"arena",new ChunkMap(64,12,(x,y)->'g'),START,null);
            party.seed(88);
            party.inhabitants(List.of(slot("original",kind,HOME)),new Random(59));
            party.encounters(List.of(new EncounterPlan(UUID.randomUUID(),EncounterPlan.Scope.OPEN,null,
                    EncounterPlan.Reset.RECREATE,30,6,EncounterPlan.Draws.WITHIN_RUN,new EncounterPlan.Slot("original",0),
                    List.of(),reward,List.of(new EncounterPlan.Summon("copy",null,0,slot("copy",kind,SUMMON),
                    List.of(),List.of())))));
            party.prepare();
            var visitor=UUID.randomUUID();
            party.enter(new Hero(visitor,"Kaja","human","warrior"),HUMAN,new Party.Location("arena",START));
            party.train(visitor,"WARRIOR",50,"",List.of(10,10,20,10,10,10));
            var abilities=new Abilities(20,10,10,10);
            abilities.physical(true);
            party.abilities(visitor,abilities);
            var original=at(party.view(visitor).actors(),HOME);
            party.command(visitor,new Command("once",UUID.randomUUID().toString(),Long.toString(original.reference()),0,0));
            for (int step=0;step<50 && party.summons().isEmpty();step++) party.tick();
            var summoned=party.summons().getFirst();
            var living=party.inhabitants().stream().filter(npc->npc.placement().equals("original")).findFirst().orElseThrow();
            assertEquals(living.blueprint(),summoned.blueprint());
            var frame=party.observation(visitor,null,List.of(),Set.of(living.blueprint())).data();
            var originalView=at(frame.actors(),living.position());
            var summonedView=at(frame.actors(),summoned.position());
            assertNotNull(summonedView.inspection(),"the summon is actually identified by the same viewer");
            assertNotEquals(originalView.reference(),summonedView.reference());
            assertTrue(originalView.questSupplier());
            assertFalse(summonedView.questSupplier(),reward.toString());
        }
    }

    private static Actor at(List<Actor> rows,Point position) {
        return rows.stream().filter(row->row.inspection()!=null && row.observation()>0
                && Math.hypot(row.x()-position.x(),row.y()-position.y())<.05).findFirst().orElseThrow();
    }

    private static Population.Slot slot(String key,Population.Kind kind,Point position) {
        return new Population.Slot(key,0,kind,position,null,0,List.of(new Population.LevelWeight(3,1)),0,0,false,null);
    }
}
