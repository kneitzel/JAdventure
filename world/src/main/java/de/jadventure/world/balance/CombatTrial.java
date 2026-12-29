package de.jadventure.world.balance;

import de.jadventure.world.combat.HomeRecovery;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.CombatLevels;
import de.jadventure.world.combat.model.WeaponPractice;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;

/** Runs ordinary world turns in an isolated reference arena with a committed in-memory inventory. */
public final class CombatTrial {
    /** Stable area identity used only in the isolated arena. */
    private static final String ARENA="combat-reference";
    /** Canonical common party identity for trials with more than one visitor. */
    private static final UUID GROUP=new UUID(36,1);
    /** Upper time bound, in the same 50-ms turns as live combat. */
    public static final int MAX_TURNS=1_600;
    /** Delay before retrying an unavailable ordinary command. */
    private static final int RETRY_TURNS=4;
    /** Exact life ledger key. */
    private static final String LIFE="Leben";

    /** Completion of one bounded encounter. */
    public enum Outcome {
        /** Every opponent was defeated. */ WIN,
        /** Every fighter was defeated. */ LOSS,
        /** Measured allotted time expired. */ TIMEOUT
    }

    /** @param hero stable identity and class @param race actual footprint and sight
     * @param position checked starting position @param heading initial facing in degrees
     * @param level trained level @param attributes permanent attributes in progression order
     * @param practice confirmed skill tenths @param inventory actual prepared stock with matching ownership
     * @param resources factory for private fresh class pools on every trial */
    public record Fighter(Hero hero,Race race,Point position,double heading,int level,List<Integer> attributes,
                          Map<String,Integer> practice,List<ItemInstance> inventory,Supplier<Abilities> resources) {
        /** Keep immutable inputs even when the caller reuses its construction buffers. */
        public Fighter {
            attributes=List.copyOf(attributes);
            practice=Map.copyOf(practice);
            inventory=List.copyOf(inventory);
        }
    }

    /** @param fighters admitted roster in stable tactical order
     * @param opponents checked slots with positions and fixed trials levels
     * @param items effective item valuation @param levels effective damage level adjustment
     * @param practice effective ordinary weapon exercise @param recovery effective NPC recovery
     * @param pack whether extra prepared NPCs become encounter targets only when actually recruited
     * @param seed recorded combat seed @param turns positive upper step bound */
    public record Scenario(List<Fighter> fighters,List<Population.Slot> opponents,ItemBudget items,CombatLevels levels,
                           WeaponPractice practice,HomeRecovery recovery,boolean pack,long seed,int turns) {
        /** Refuse empty encounters and guarantee a finite execution horizon. */
        public Scenario {
            fighters=List.copyOf(fighters);
            opponents=List.copyOf(opponents);
            if (fighters.isEmpty() || opponents.isEmpty() || turns<1 || turns>MAX_TURNS)
                throw new IllegalArgumentException("Ungültiger Prüfkampf.");
        }
    }

    /** @param maximum opening health capacity in normal raw health units
     * @param minimum lowest observed health @param remaining last observed health */
    public record Life(int maximum,int minimum,int remaining) {}

    /** @param turns elapsed live simulation steps @param outcome encounter completion
     * @param life fighter health in input order @param recruited largest number of actual allies from one call */
    public record Result(int turns,Outcome outcome,List<Life> life,int recruited) {
        /** Copy the independent outcome rows. */
        public Result { life=List.copyOf(life); }
    }

    /** No state survives between trials. */
    private CombatTrial() {}

    /** Run the same ordinary attack, movement, NPC and settlement rules used by a live Party.
     * @param scenario fixed trial inputs and normal rule projections
     * @param timeBudget callback that throws if the complete report's allowance was exhausted
     * @return deterministic measurements independent of live identities and time
     * @throws CancellationException if the caller cancelled the work or its allowance expired */
    public static Result run(Scenario scenario,Runnable timeBudget) {
        requireRunning(timeBudget);
        var stock=new ArenaStore(scenario.fighters());
        var clock=new TrialClock();
        var world=new Party(clock,stock,ARENA,new ChunkMap(64,64,(x,y)->'g'),scenario.fighters().getFirst().position(),null);
        world.seed(scenario.seed());
        world.inhabitants(scenario.opponents(),new SplittableRandom(scenario.seed()));
        world.ordinaryBudget(scenario.items());
        world.combatLevels(scenario.levels());
        world.weaponPractice(scenario.practice());
        if (scenario.recovery()!=null) world.homeRecovery(scenario.recovery());
        if (scenario.fighters().size()>1) {
            world.participation(id->GROUP,false,stock::fighter);
            world.rules(point->false,(first,second)->stock.fighter(first) && stock.fighter(second),false,(id,session)->{});
        }
        var recruitment=new Recruitment(scenario);
        world.setPackRecruitment((caller,helper)->recruitment.accept(world.step(),caller,helper));
        world.prepare();
        // Begin at contact with adult residents. The actual spawn rest elapses without any visitor in the arena.
        int rest=scenario.recovery()==null?0:scenario.recovery().restSteps();
        for (int step=0;step<rest;step++) advance(clock,world,timeBudget);
        var lifetimes=new ArrayList<Vitals>();
        for (var fighter:scenario.fighters()) {
            var identity=fighter.hero();
            world.requireAuthoredStart(fighter.race(),fighter.position());
            world.enterAuthored(identity,fighter.race(),new Party.Location(ARENA,fighter.position()),new Knowledge(Map.of()),fighter.heading());
            var job=Vocation.require(identity.vocation()).family();
            world.train(identity.id(),job,fighter.level(),"",fighter.attributes());
            world.mastery(identity.id(),fighter.practice());
            var book=fighter.resources().get();
            world.abilities(identity.id(),book);
            lifetimes.add(new Vitals(book));
        }
        var opponents=world.inhabitants().stream().filter(recruitment::active).toList();
        for (int elapsed=1;elapsed<=scenario.turns();elapsed++) {
            if ((elapsed-1)%RETRY_TURNS==0) for (var fighter:scenario.fighters()) {
                UUID actor=fighter.hero().id();
                if (world.living(actor) && !world.pursuingAttack(actor)) attack(world,actor,elapsed,opponents);
            }
            advance(clock,world,timeBudget);
            lifetimes.forEach(Vitals::sample);
            opponents=world.inhabitants().stream().filter(recruitment::active).toList();
            boolean lost=scenario.fighters().stream().noneMatch(fighter->world.living(fighter.hero().id()));
            if (opponents.isEmpty() || lost) return result(elapsed,lost?Outcome.LOSS:Outcome.WIN,lifetimes,recruitment);
        }
        return result(scenario.turns(),Outcome.TIMEOUT,lifetimes,recruitment);
    }

    /** @param clock controllable time @param world ordinary simulation @param timeBudget the shared allowance check
     * @throws CancellationException when no further work is authorized */
    private static void advance(TrialClock clock,Party world,Runnable timeBudget) {
        requireRunning(timeBudget);
        clock.millis+=Party.STEP_MILLIS;
        world.tick(true,false,()->{},()->{},phase->{});
    }

    /** @param timeBudget shared wall-clock check
     * @throws CancellationException after interruption or exhaustion of the budget */
    private static void requireRunning(Runnable timeBudget) {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Prüfkampf abgebrochen.");
        timeBudget.run();
    }

    /** @param world current authoritative arena @param hero ordinary observer @param elapsed step of command
     * @param opponents surviving opponent snapshots in placement order */
    private static void attack(Party world,UUID hero,int elapsed,List<Population.Resident> opponents) {
        var actors=world.view(hero).actors();
        for (var opponent:opponents) {
            var reference=actors.stream().filter(actor->observes(actor,opponent)).findFirst();
            if (reference.isPresent()) {
                world.command(hero,new Command("attack","trial-"+elapsed,Long.toString(reference.get().reference()),0,0));
                return;
            }
        }
    }

    /** @param actor personally visible presentation @param opponent exact living body
     * @return whether the actual ordinary view yields the matching actionable reference */
    private static boolean observes(Actor actor,Population.Resident opponent) {
        var point=opponent.position();
        return actor.harmfulTarget() && actor.name().equals(opponent.name())
                && Math.abs(actor.x()-point.x())<1.e-6 && Math.abs(actor.y()-point.y())<1.e-6;
    }

    /** @param turns elapsed steps @param outcome final status @param lives observed books @param recruit measured assistance
     * @return independent immutable measurement */
    private static Result result(int turns,Outcome outcome,List<Vitals> lives,Recruitment recruit) {
        return new Result(turns,outcome,lives.stream().map(Vitals::result).toList(),recruit.maximum);
    }

    /** Time follows the same fixed step cadence irrespective of process load. */
    private static final class TrialClock extends Clock {
        /** Fixed initial epoch then advanced only by committed turns. */
        private long millis=1_000_000L;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    /** Observe actual recruitment callbacks, counting only simultaneous recruits of the same caller. */
    private static final class Recruitment {
        /** Exact active opponents by the stable placement represented in normal combat. */
        private final Set<String> fighters=new HashSet<>();
        /** Most recent step that had a successful call. */
        private long turn=-1;
        /** Number accepted by each actual caller on that step. */
        private final Map<String,Integer> calls=new HashMap<>();
        /** Largest completed direct helper count. */
        private int maximum;

        /** @param scenario checked arena layout, including any inactive candidates for a pack call */
        private Recruitment(Scenario scenario) {
            var opponents=scenario.pack()?scenario.opponents().subList(0,1):scenario.opponents();
            for (var opponent:opponents) fighters.add(opponent.placement()+"/"+opponent.slot());
        }

        /** @param opponent current NPC state @return whether this living body is part of the measured encounter */
        private boolean active(Population.Resident opponent) {
            return opponent.alive() && fighters.contains(opponent.placement()+"/"+opponent.slot());
        }

        /** @param step actual combat step @param caller responsible resident @param helper actually notified candidate */
        private void accept(long step,ResidentNpc caller,ResidentNpc helper) {
            String key=caller.getCharacter().getPlacement().key();
            if (!fighters.contains(key)) return;
            fighters.add(helper.getCharacter().getPlacement().key());
            if (turn!=step) {
                turn=step;
                calls.clear();
            }
            maximum=Math.max(maximum,calls.merge(key,1,Integer::sum));
        }
    }

    /** Retain the minimum during each trial, including a later spell or natural recovery. */
    private static final class Vitals {
        /** The actual private pool from the live combat participant. */
        private final Abilities book;
        /** Starting limit in raw health units. */
        private final int maximum;
        /** Least life remaining through any completed step. */
        private int minimum;

        /** @param book actual resources from a freshly admitted fighter */
        private Vitals(Abilities book) {
            this.book=book;
            maximum=book.maximum(LIFE);
            minimum=book.amount(LIFE);
        }

        /** Include the just completed ordinary step. */
        private void sample() { minimum=Math.min(minimum,book.amount(LIFE)); }

        /** @return data independent of the discarded arena */
        private Life result() { return new Life(maximum,minimum,book.amount(LIFE)); }
    }

    /** Unlimited reuse of the same in-memory source per arena, with real inventory transitions. */
    private static final class ArenaStore implements Party.Store {
        /** Verified base carrying strength for admitted trial fighters. */
        private final Map<String,Integer> strength=new HashMap<>();
        /** Current authoritative inventory, including committed arrows and worn condition. */
        private ItemStock stock;

        /** @param fighters roster and privately generated stock for this one arena */
        private ArenaStore(List<Fighter> fighters) {
            var pieces=new LinkedHashMap<String,ItemInstance>();
            for (var fighter:fighters) {
                strength.put(fighter.hero().id().toString(),fighter.attributes().getFirst());
                for (var item:fighter.inventory()) {
                    if (pieces.putIfAbsent(item.id(),item)!=null) throw new IllegalArgumentException("Doppeltes Prüfexemplar.");
                }
            }
            stock=new ItemStock(Map.of(),pieces,Map.of());
        }

        /** @param id verified UUID @return whether the character belongs to this simulation's actual roster */
        private boolean fighter(UUID id) { return strength.containsKey(id.toString()); }

        @Override public ItemStock load() { return stock; }
        @Override public Packing.Limits limits(ItemStock current,String owner) {
            return new Packing.Limits(Packing.DEFAULT.slots(),strength.getOrDefault(owner,10));
        }
        @Override public boolean commit(ItemStock replacement,UUID owner,String request) {
            stock=replacement;
            return true;
        }
        @Override public void delete(UUID owner,UUID hero,ItemStock replacement) { stock=replacement; }
    }
}
