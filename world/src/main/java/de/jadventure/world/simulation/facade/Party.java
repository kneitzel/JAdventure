package de.jadventure.world.simulation.facade;

import de.jadventure.world.profession.TrainedBody;
import de.jadventure.world.encounter.Spirit;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import de.jadventure.world.combat.Draws;
import de.jadventure.world.combat.HomeRecovery;
import de.jadventure.world.encounter.Recalls;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.Spells;
import de.jadventure.world.encounter.Threat;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.CombatAftermath;
import de.jadventure.world.combat.model.CombatLevels;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.combat.model.WeaponPractice;
import de.jadventure.world.encounter.Encounter;
import de.jadventure.world.encounter.EncounterAssets;
import de.jadventure.world.encounter.EncounterPlan;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.encounter.NpcCorrections;
import de.jadventure.world.encounter.Patrol;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.encounter.SpawnDemand;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.Inventory;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.ItemValues;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.RouteSearch;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.perception.Audience;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.Optics;
import de.jadventure.world.perception.Perception;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.profession.Mage;
import de.jadventure.world.profession.Prayer;
import de.jadventure.world.profession.Rogue;
import de.jadventure.world.profession.Training;
import de.jadventure.world.profession.Warrior;
import de.jadventure.world.simulation.Events;
import de.jadventure.world.simulation.GameCharacter;
import de.jadventure.world.simulation.Intervention;
import de.jadventure.world.simulation.Triggers;
import de.jadventure.world.simulation.model.CharacterId;
import de.jadventure.world.simulation.model.TurnPhase;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.DoorTerrain;
import de.jadventure.world.terrain.Editions;
import de.jadventure.world.terrain.GroundDraft;
import de.jadventure.world.terrain.Regions;
import de.jadventure.world.terrain.SpatialIndex;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Account world, serialised by the session authority. Players share space freely. */
public final class Party {
    /** A movement segment completed by a visitor's own movement order.
     * @param hero verified visitor
     * @param from prior centre
     * @param to accepted centre */
    public record OwnStep(UUID hero,Point from,Point to) {}

    /** Accepted segments waiting for this area's portal decisions. Null when there is no consumer. */
    private List<OwnStep> ownSteps;

    /** @param enabled whether this simulation reports accepted own movement for portals */
    public void ownSteps(boolean enabled) {
        if (!enabled) ownSteps=null;
        else if (ownSteps==null) ownSteps=new java.util.ArrayList<>();
    }

    /** @return completed own steps in their acceptance order, once */
    public List<OwnStep> drainOwnSteps() {
        if (ownSteps==null || ownSteps.isEmpty()) return List.of();
        var accepted=List.copyOf(ownSteps);
        ownSteps.clear();
        return accepted;
    }

    /** Bounded protection against new hostile targeting on an arrived body.
     * @param confirmed confirmed entry time
     * @param anchor latest possible or first confirmed readiness time
     * @param duration protected time after readiness
     * @param waiting whether the first readiness acknowledgement may still set the anchor */
    private record ArrivalQuiet(long confirmed,long anchor,long duration,boolean waiting) {
        /** @param now authoritative current time
         * @return the same interval or one anchored to the first readiness acknowledgement */
        ArrivalQuiet ready(long now) {
            return waiting?new ArrivalQuiet(confirmed,Math.clamp(now,confirmed,anchor),duration,false):this;
        }

        /** @param now authoritative current time
         * @return whether the arrival is still protected from new targeting */
        boolean active(long now) { return now<quietDeadline(anchor,duration); }
    }

    /** Install a confirmed grace grant on the actual arrived body.
     * @param hero arrived visitor
     * @param confirmationMillis when travel was confirmed
     * @param readyWaitMillis maximum wait for the first acknowledged playable view
     * @param durationMillis protected interval after readiness
     * @throws IllegalArgumentException on an absent visitor or invalid duration */
    public void arrivalQuiet(UUID hero,long confirmationMillis,long readyWaitMillis,long durationMillis) {
        var walker=walkers.get(hero);
        if (walker==null || readyWaitMillis<0 || durationMillis<=0) throw new IllegalArgumentException("Ankunftsruhe");
        long deadline=quietDeadline(confirmationMillis,readyWaitMillis);
        walker.arrivalQuiet=new ArrivalQuiet(confirmationMillis,deadline,durationMillis,readyWaitMillis>0);
    }

    /** @param start interval anchor
     * @param span validated nonnegative duration
     * @return the latest representable deadline when the complete interval exceeds the clock */
    private static long quietDeadline(long start,long span) {
        return start>Long.MAX_VALUE-span?Long.MAX_VALUE:start+span;
    }

    /** @param hero visitor whose first playable view has been acknowledged */
    public void arrivalReady(UUID hero) {
        var walker=walkers.get(hero);
        if (walker!=null && walker.arrivalQuiet!=null) walker.arrivalQuiet=walker.arrivalQuiet.ready(clock.millis());
    }

    /** @param hero visitor in this simulation
     * @return whether the visitor currently has confirmed arrival protection */
    public boolean arrivalQuiet(UUID hero) {
        var walker=walkers.get(hero);
        return walker!=null && walker.arrivalQuiet!=null && walker.arrivalQuiet.active(clock.millis());
    }

    /** Spatial membership transitions for this activation. */
    private final Triggers triggers;
    /** Local observation state for subscribed characters only. */
    private final Set<UUID> watching=new HashSet<>(),fighting=new HashSet<>();

    /** Register a trusted area at level construction.
     * @param key area identifier
     * @param point centre
     * @param radius radius in metres
     * @throws IllegalArgumentException on invalid geometry or identifier */
    public void trigger(String key,Point point,double radius) { triggers.put(key,point,radius); }

    /**
     * Publish membership changes for the actual accepted segment.
     * @param id moving actor
     * @param start old position or null on entry
     * @param end new position or null on departure
     * @param jump discontinuous movement
     */
    private void moved(UUID id,Point start,Point end,boolean jump) {
        if (start!=null && end!=null && !start.equals(end)) geometry.getRegions().object(start,walkers.get(id).optics);
        for (var change:triggers.changes(start,end,jump)) store.notice(id,change);
    }

    /**
     * Compute private transitions only for actual subscribers.
     * @param walker current authorized observer
     */
    private void observe(Walker walker) {
        var id=walker.getHero();
        if (store.observes(id,Events.Combat.class)) {
            boolean active=walker.getCombat().session()!=null;
            if (active?fighting.add(id):fighting.remove(id)) store.notice(id,new Events.Combat(active));
        }
        if (smith!=null && store.observes(id,Events.Contact.class)) {
            boolean visible=walker.alive() && smith.alive() && walker.eyes.identifies(walker.getGeometry(),walker.getPosition(),smith,GUARD,ticks);
            if (visible?watching.add(id):watching.remove(id)) store.notice(id,new Events.Contact("smith",visible));
        }
    }

    /** Per-enemy ledgers. */
    private final Map<Npc,Participation> attempts=new LinkedHashMap<>();
    /** Server group identity, independent of formation and visibility. */
    private java.util.function.Function<UUID,UUID> team=id->null;
    /** Trusted live connection state for visitors at the defeat step. */
    private java.util.function.Predicate<UUID> connected=id->false;
    /** Ordinary reward proximity policy selected at defeat. */
    private java.util.function.Function<Population.Reward,Double> rewardRadius=Population.Reward::partyRadius;
    /** World boss exception for this placement. */
    private boolean openLoot;
    /** Results waiting for durable confirmation. */
    private final java.util.Deque<Participation.Victory> victories=new java.util.ArrayDeque<>();
    /** Corpse expiration steps. */
    private final Map<Npc,Long> respawns=new LinkedHashMap<>();

    /** @param placement durable placement key @param slot zero-based occurrence */
    private record ResidentKey(String placement,int slot) {
        /** @param definition placement description @return stable slot within the level */
        static ResidentKey of(Population.Slot definition) { return new ResidentKey(definition.placement(),definition.slot()); }

        /** @param definition encounter placement @return matching local population key */
        static ResidentKey of(EncounterPlan.Slot definition) { return new ResidentKey(definition.placement(),definition.slot()); }
    }

    /** Lifecycle reserved to one placement in this loaded simulation. */
    private static final class ResidentSlot {
        /** Definition for the next incarnation. */
        private Population.Slot next;
        /** Current or most recently defeated incarnation. */
        private ResidentNpc body;
        /** Earliest replacement step, absent until a timed defeat. */
        private long ready=-1;
        /** Original defeat step used whenever demand shortens the remaining wait. */
        private long defeatedAt;
        /** Exclusive owning encounter, if this slot is part of a placed boss fight. */
        private PlacedEncounter encounter;
        /** Whether the current preparation has already restored this slot. */
        private boolean encounterReset;

        /** @param next initial definition */
        private ResidentSlot(Population.Slot next) { this.next=next; }
    }

    /** Stable slots of this activation in population order. */
    private final Map<ResidentKey,ResidentSlot> population=new LinkedHashMap<>();
    /** Loaded encounter definitions in stable author order. */
    private List<PlacedEncounter> encounters=List.of();
    /** Exact generated bodies attached to one live attempt, separate from ordinary population slots. */
    private final Map<ResidentNpc,PlacedEncounter> summoned=new LinkedHashMap<>();
    /** Optional durable instance identity for within-run encounter draws after a cold reopen. */
    private UUID encounterRun;

    /** @param plan checked author policy @param fight current attempt @param anchor main opponent's slot
     * @param participants all owned placements, including the anchor @param recalls local internal rescue offers
     * @param assets generated bodies and timed resources of the active attempt */
    private record PlacedEncounter(EncounterPlan plan,Encounter fight,ResidentSlot anchor,List<ResidentSlot> participants,
                                   Recalls recalls,EncounterAssets assets) {}

    /** Install encounter ownership before preparing any population.
     * @param plans authored definitions from this level activation
     * @throws IllegalStateException after preparation
     * @throws IllegalArgumentException on unknown, protected or multiply assigned placements */
    public void encounters(List<EncounterPlan> plans) {
        if (stock!=null || populationLoaded || !encounters.isEmpty()) throw new IllegalStateException("Begegnungen bereits vorbereitet");
        var owned=new HashSet<ResidentSlot>();
        var transientKeys=new HashSet<ResidentKey>();
        var ids=new HashSet<UUID>();
        var checked=new java.util.ArrayList<PlacedEncounter>();
        for (var plan:plans) {
            if (!ids.add(plan.id())) throw new IllegalArgumentException("Begegnung doppelt belegt");
            var area=plan.scope()==EncounterPlan.Scope.AREA_WHILE_ACTIVE?plan.area():null;
            var anchor=encounterSlot(plan.anchor(),owned,area);
            var participants=new java.util.ArrayList<ResidentSlot>();
            participants.add(anchor);
            for (var slot:plan.participants()) participants.add(encounterSlot(slot,owned,area));
            for (var summon:plan.summons()) {
                var key=ResidentKey.of(summon.placement());
                if (population.containsKey(key) || !transientKeys.add(key) || !validHome(summon.placement())
                        || area!=null && !area.contains(summon.placement().home()))
                    throw new IllegalArgumentException("Ungeeigneter Beschwörungsplatz: "+summon.key());
                for (var obstacle:summon.obstacles()) {
                    var centre=new Point(obstacle.x(),obstacle.y());
                    if (!Navigation.supportsPlacement(geometry,centre,obstacle.radius()) || (area!=null && !area.contains(centre))
                            || policy.settlement().crosses(centre,centre,obstacle.radius()))
                        throw new IllegalArgumentException("Ungeeignetes Beschwörungshindernis: "+summon.key());
                }
                for (var pulse:summon.pulses()) if (!Navigation.supportsPlacement(geometry,pulse.point(),0)
                        || area!=null && !area.contains(pulse.point()))
                    throw new IllegalArgumentException("Ungeeignete Beschwörungsfläche: "+summon.key());
            }
            var binding=new Encounter(new Encounter.Definition(plan.scope()!=EncounterPlan.Scope.OPEN,plan.rescueSteps(),List.of()));
            var rescue=new Recalls();
            rescue.setEnabled(recalls.isEnabled());
            checked.add(new PlacedEncounter(plan,binding,anchor,List.copyOf(participants),rescue,new EncounterAssets(plan.summons())));
        }
        checked.forEach(binding->binding.participants.forEach(slot->slot.encounter=binding));
        encounters=List.copyOf(checked);
    }

    /** @param run authorized persistent instance for encounter draws
     * @throws IllegalStateException after preparation */
    public void encounterRun(UUID run) {
        if (stock!=null || populationLoaded) throw new IllegalStateException("Begegnungen bereits vorbereitet");
        encounterRun=java.util.Objects.requireNonNull(run);
    }

    /** @param key effective placement @param owned placements already reserved @param area optional roster region
     * @return existing hostile slot */
    private ResidentSlot encounterSlot(EncounterPlan.Slot key,Set<ResidentSlot> owned,EncounterPlan.Region area) {
        var slot=population.get(ResidentKey.of(key));
        if (slot==null || slot.next.kind().protectedBody() || !owned.add(slot)
                || area!=null && !area.contains(slot.next.home()))
            throw new IllegalArgumentException("Ungeeigneter Begegnungsplatz: "+key.placement()+"/"+key.slot());
        return slot;
    }

    /** @param npc exact current participant @return its configured encounter, if any */
    private PlacedEncounter encounterOf(Npc npc) {
        if (!(npc instanceof ResidentNpc resident)) return null;
        if (resident.isEncounterSummon()) return summoned.get(resident);
        var slot=population.get(ResidentKey.of(resident.getPlacement()));
        return slot!=null && slot.body==npc?slot.encounter:null;
    }

    /** @return administrative projection of generated bodies for the current attempts only */
    public List<Population.Resident> summons() { return summoned.keySet().stream().map(ResidentNpc::snapshot).toList(); }

    /** @param body incarnation supplied by a late action @return whether that body still belongs to this world */
    private boolean currentResident(ResidentNpc body) {
        if (body.isEncounterSummon()) return summoned.containsKey(body);
        var slot=population.get(ResidentKey.of(body.getPlacement()));
        return slot==null || slot.body==body;
    }
    /** Display deadlines for defeated ordinary incarnations, including those replaced in their slot. */
    private final Map<ResidentNpc,ResidentCorpse> residentCorpses=new LinkedHashMap<>();

    /** @param expires last step before removal from the visible scene
     * @param attempt optional victory bound to the exact body */
    private record ResidentCorpse(long expires,UUID attempt) {}
    /** Level draws independent of combat and movement. */
    private java.util.random.RandomGenerator populationLevels;
    /** Whether the configured starting inhabitants have been created. */
    private boolean populationLoaded;
    /** Verified hunting activity belongs to this level activation. */
    private SpawnDemand spawnDemand=new SpawnDemand(SpawnDemand.Profile.standard());
    /** Only the external coordinator may authorize a due replacement in a managed area. */
    private boolean coordinatedPopulation;
    /** Last logical step allowed by the exclusive coordinator's current check. */
    private long populationAuthorization=-1;
    /** Exact replacements checked for that turn. */
    private Set<ResidentKey> authorizedResidents=Set.of();

    /**
     * @param slots validated placement slots for this level
     * @param levels dedicated random stream for level draws
     * @throws IllegalStateException once gameplay preparation has begun
     */
    public void inhabitants(List<Population.Slot> slots,java.util.random.RandomGenerator levels) {
        if (stock!=null || populationLoaded) throw new IllegalStateException("Bewohner bereits vorbereitet.");
        var checked=populationSlots(slots);
        populationLevels=java.util.Objects.requireNonNull(levels);
        population.clear();
        checked.forEach((key,slot)->population.put(key,new ResidentSlot(slot)));
    }

    /** @param profile active world balancing for hunting activity in this activation */
    public void spawnDemand(SpawnDemand.Profile profile) {
        if (stock!=null || populationLoaded) throw new IllegalStateException("Bewohner bereits vorbereitet.");
        spawnDemand=new SpawnDemand(profile);
    }

    /** Require an exclusive content check before a simulation turn can spawn a replacement. */
    public void coordinatePopulation() {
        if (stock!=null || populationLoaded) throw new IllegalStateException("Bewohner bereits vorbereitet.");
        coordinatedPopulation=true;
    }

    /** @param slots current slot definitions @return validated stable order and unique keys */
    private static Map<ResidentKey,Population.Slot> populationSlots(List<Population.Slot> slots) {
        var result=new LinkedHashMap<ResidentKey,Population.Slot>();
        for (var slot:slots) if (result.putIfAbsent(ResidentKey.of(slot),slot)!=null)
            throw new IllegalArgumentException("Doppelter NPC-Platz: "+slot.placement()+"/"+slot.slot());
        return result;
    }

    /** @return administrative snapshot, independent of any character's observations */
    public List<Population.Resident> inhabitants() {
        return population.values().stream().map(slot->slot.body).filter(java.util.Objects::nonNull)
                .map(ResidentNpc::snapshot).toList();
    }

    /** @return tables still needed by living incarnations or unresolved ordinary victories */
    public Set<UUID> lootTablesInUse() {
        var result=new java.util.HashSet<UUID>();
        for (var slot:population.values()) if (slot.body!=null && slot.body.alive()) {
            var reward=slot.body.getPlacement().kind().reward();
            if (reward!=null) result.add(reward.lootTable());
        }
        for (var victory:victories) if (victory.resident()!=null) result.add(victory.resident().lootTable());
        return Set.copyOf(result);
    }

    /** @return definitions of slots ready and physically free on the next turn */
    public List<Population.Slot> populationDueSlots() {
        return population.values().stream().filter(slot->replacementDue(slot,ticks+1))
                .map(slot->slot.next).toList();
    }

    /** @return whether the next turn could spawn a replacement */
    public boolean populationDue() { return !populationDueSlots().isEmpty(); }

    /** Rebind future incarnations and authorize the next step without mutating existing bodies.
     * @param slots current projection of the level's stable placement slots
     * @throws IllegalArgumentException when a slot was added or removed outside a new level activation */
    public void updatePopulation(List<Population.Slot> slots) {
        var checked=populationSlots(slots);
        if (!checked.keySet().equals(population.keySet()))
            throw new IllegalArgumentException("Veränderte NPC-Plätze benötigen eine neue Level-Aktivierung.");
        var due=new HashSet<ResidentKey>();
        population.forEach((key,slot)->{
            if (replacementDue(slot,ticks+1)) due.add(key);
        });
        checked.forEach((key,next)->population.get(key).next=next);
        authorizedResidents=Set.copyOf(due);
        populationAuthorization=ticks+1;
    }

    /** @param slot proposed incarnation
     * @return whether the level still accepts the authored home and its full footprint */
    private boolean validHome(Population.Slot slot) {
        var home=slot.home();
        double radius=slot.kind().footprint();
        return Navigation.supportsPlacement(geometry,home,radius)
                && (slot.confinement()==null || slot.confinement().permits(home,home,radius))
                && (slot.kind().protectedBody() || !policy.settlement().crosses(home,home,radius));
    }

    /** @param slot proposed incarnation @return whether no living body occupies its home */
    private boolean vacantHome(Population.Slot slot) {
        return vacantFootprint(slot.home(),slot.kind().footprint());
    }

    /** @param centre new footprint centre @param radius moving or generated radius
     * @return whether the footprint is free of live players and residents */
    private boolean vacantFootprint(Point centre,double radius) {
        return !occupiedArrival(radius,centre) && walkers.values().stream().noneMatch(w->w.alive()
                && Navigation.distance(w.getPosition(),centre)<w.getRadius()+radius);
    }

    /** Validate all homes before registering any initial body or drawing a level. */
    private void preparePopulation() {
        if (populationLevels==null || populationLoaded) return;
        var prior=new java.util.ArrayList<Population.Slot>();
        for (var slot:population.values()) {
            var next=slot.next;
            if (!validHome(next) || !vacantHome(next) || prior.stream().anyMatch(old->overlappingHomes(old,next)))
                throw new IllegalArgumentException("Ungeeigneter NPC-Heimatpunkt: "+next.placement()+"/"+next.slot());
            prior.add(next);
        }
        var bodies=prior.stream().map(this::newResident).toList().iterator();
        for (var slot:population.values()) installResident(slot,bodies.next());
        populationLoaded=true;
    }

    /** @param a existing home
     * @param b proposed home
     * @return whether the footprints or the placement's minimum separation conflict */
    private static boolean overlappingHomes(Population.Slot a,Population.Slot b) {
        double separation=a.kind().footprint()+b.kind().footprint();
        if (a.placement().equals(b.placement())) separation=Math.max(separation,Math.max(a.spacing(),b.spacing()));
        return Navigation.distance(a.home(),b.home())+1e-8<separation;
    }

    /** @param slot effective future placement @return fresh body before publication */
    private ResidentNpc newResident(Population.Slot slot) {
        var binding=population.get(ResidentKey.of(slot)).encounter;
        if (encounterRun==null || binding==null || binding.plan.draws()!=EncounterPlan.Draws.WITHIN_RUN)
            return newResident(slot,slot.draw(populationLevels));
        var id=binding.plan.id();
        long seed=encounterRun.getMostSignificantBits()^Long.rotateLeft(encounterRun.getLeastSignificantBits(),17)
                ^id.getMostSignificantBits()^Long.rotateLeft(id.getLeastSignificantBits(),32)
                ^((long)slot.placement().hashCode()<<32)^slot.slot();
        return newResident(slot,slot.draw(new java.util.Random(seed)));
    }

    /** @param slot pinned placement @param realized selected level @return fresh unpublished body */
    private ResidentNpc newResident(Population.Slot slot,int realized) {
        var npc=new ResidentNpc(geometry,slot,realized,ticks);
        if (!slot.kind().protectedBody()) restrictHostile(npc);
        var owning=population.get(ResidentKey.of(slot)).encounter;
        if (owning!=null && owning.plan.scope()==EncounterPlan.Scope.AREA_WHILE_ACTIVE) npc.setEncounterArea(owning.plan.area());
        npc.onAbandon(this::startReturn);
        if (spawnQuiet) npc.quietUntil(ticks+homeRecovery.restSteps());
        return npc;
    }

    /** @param slot owning lifecycle slot @param npc validated new incarnation */
    private void installResident(ResidentSlot slot,ResidentNpc npc) {
        if (slot.body!=null && !residentCorpses.containsKey(slot.body)) discardResident(slot.body);
        slot.body=npc;
        slot.ready=-1;
        residents.add(npc);
        admit(npc);
    }

    /** @param slot slot with a possible replacement @param step proposed turn @return whether replacement is ready */
    private boolean replacementDue(ResidentSlot slot,long step) {
        return slot.ready>=0 && step>=slot.ready && validHome(slot.next) && vacantHome(slot.next);
    }

    /** End expired corpse observations and spawn each eligible ordinary replacement once. */
    private void maintainPopulation() {
        residentCorpses.entrySet().removeIf(entry->{
            if (ticks<entry.getValue().expires) return false;
            discardResident(entry.getKey());
            return true;
        });
        for (var entry:population.entrySet()) {
            var slot=entry.getValue();
            if ((!coordinatedPopulation || ticks<=populationAuthorization && authorizedResidents.contains(entry.getKey()))
                    && replacementDue(slot,ticks)) {
                installResident(slot,newResident(slot.next));
                if (slot.encounter!=null && slot.encounter.anchor==slot) slot.encounter.fight.ready();
            }
        }
    }

    /** Recognize a completed defeat once per authored incarnation and establish its independent timers. */
    private void noteResidentDefeats() {
        for (var slot:population.values()) {
            var npc=slot.body;
            if (npc==null || npc.alive() || residentCorpses.containsKey(npc) || !residents.contains(npc)) continue;
            var placed=slot.encounter;
            if (placed!=null && placed.fight.status()!=Encounter.Status.WON) {
                if (npc.defeated(ticks)) {
                    forgetTarget(npc,true);
                    npc.getThreat().anchor(npc.getPosition());
                }
                continue;
            }
            npc.defeated(ticks);
            UUID attempt=sealResidentVictory(npc);
            releaseTarget(npc,true);
            npc.getThreat().anchor(npc.getPosition());
            residentCorpses.put(npc,new ResidentCorpse(ticks+30L*Body.HZ,attempt));
            if (npc.getPlacement().respawnMillis()>0) {
                slot.defeatedAt=ticks;
                slot.ready=Math.addExact(ticks,SpawnDemand.delay(npc.getPlacement(),1));
            }
        }
    }

    /** @param npc exact defeated ordinary inhabitant @return sealed current attempt, if this body had one */
    private UUID sealResidentVictory(ResidentNpc npc) {
        var reward=npc.getPlacement().kind().reward();
        var ledger=attempts.remove(npc);
        if (reward==null || ledger==null) return null;
        var records=ledger.records(ticks,nearbyGroupMembers(npc.getPosition(),rewardRadius.apply(reward)));
        var levels=ledger.eligibleLevels(records,id->{
            var player=walkers.get(id);
            return player==null?0:Math.max(1,player.combatLevel());
        });
        var defeat=new Participation.ResidentDefeat(npc.getCharacter().getId().value(),npc.getPlacement().kind().blueprint(),
                reward.lootTable(),level,npc.getPosition(),ticks,npc.getLevel(),reward.experience(npc.getLevel()),levels);
        var encounter=encounterOf(npc);
        String enemy=encounter!=null && encounter.anchor.body==npc?npc.getCharacter().getPlacement().key():npc.getPlacement().kind().species();
        victories.addLast(new Participation.Victory(ledger.identity(),enemy,records,defeat));
        return ledger.identity();
    }

    /** @param defeated authoritative position at the end of the lethal turn
     * @param radius largest direct distance in metres, null when the defeat requires contribution
     * @return living, connected group members in this activation whose positions qualify */
    private Map<UUID,UUID> nearbyGroupMembers(Point defeated,Double radius) {
        if (radius==null) return Map.of();
        var nearby=new LinkedHashMap<UUID,UUID>();
        for (var walker:walkers.values()) {
            if (!walker.alive() || walker.isShielded() || policy.protectedAt(walker.getPosition())
                    || Navigation.distance(walker.getPosition(),defeated)>radius || !connected.test(walker.getHero())) continue;
            var group=team.apply(walker.getHero());
            if (group!=null) nearby.put(walker.getHero(),group);
        }
        return nearby;
    }

    /** @param attempt durable claim window key @param incarnation exact current corpse identity */
    public record LootCorpse(UUID attempt,UUID incarnation) {}

    /** Resolve a personal observation as a loot-only reference. Ownership is checked by the claim ledger.
     * @param observer current visitor
     * @param observationKey previously released personal actor key
     * @return exact reachable corpse, or null for a stale, hidden or otherwise unauthorised observation */
    public LootCorpse lootCorpse(UUID observer,String observationKey) {
        var viewer=walkers.get(observer);
        if (viewer==null || !viewer.alive() || observationKey==null || !observationKey.startsWith("#")) return null;
        var reach=new Navigation(viewer.getGeometry(),0,List.of());
        for (var body:inhabitants.within(viewer.getPosition(),Game.REACH)) {
            if (!(body instanceof ResidentNpc npc) || npc.alive() || !viewer.eyes.identifiedKey(npc,observationKey)) continue;
            var corpse=residentCorpses.get(npc);
            if (corpse==null || corpse.attempt==null || ticks>=corpse.expires
                    || !reach.reached(viewer.getPosition(),npc.getPosition(),Game.REACH)) continue;
            var view=npcView(viewer,npc,Set.of());
            if (view!=null && view.inspection()!=null && view.inspection().lifePercent()==0 && view.key().equals(observationKey))
                return new LootCorpse(corpse.attempt,npc.getCharacter().getId().value());
        }
        return null;
    }

    /** @param placement stable authored service key on this level
     * @param incarnation exact current merchant or quest giver */
    public record ServiceContact(String placement,UUID incarnation) {}

    /** @param visitor verified local character
     * @param reference positive personal action reference
     * @param role exact released service role
     * @return reachable, personally identified service, or null */
    public ServiceContact serviceContact(UUID visitor,long reference,String role) {
        return serviceContact(visitor,reference,role,3);
    }

    /** @param visitor verified local character @param reference positive personal observation
     * @param role permitted role @param reach service-specific interaction distance
     * @return the exact currently reachable service, or null */
    public ServiceContact serviceContact(UUID visitor,long reference,String role,double reach) {
        var target=serviceBody(visitor,reference,role,reach);
        return target==null?null:new ServiceContact(target.getPlacement().placement(),target.getCharacter().getId().value());
    }

    /** @param visitor current observer @param reference actor reference already in the fresh personal frame
     * @param role permitted role from that frame @return its stable local placement without testing interaction distance */
    public String visibleServicePlacement(UUID visitor,long reference,String role) {
        var viewer=walkers.get(visitor);
        if (viewer==null || reference<=0) return null;
        String key="#"+reference;
        for (var body:residentsNear(viewer)) if (body instanceof ResidentNpc npc && npc.alive()
                && role.equals(npc.getPlacement().kind().role()) && viewer.eyes.identifiedKey(npc,key))
            return npc.getPlacement().placement();
        return null;
    }

    /** A volatile counter token can be withdrawn by the level while a worker books the cart. */
    private record ServiceOffer(ResidentNpc merchant,long reference) {}
    private final Map<UUID,ServiceOffer> serviceOffers=new HashMap<>();

    /** @param visitor verified customer
     * @param reference current personal merchant action reference
     * @return revocable terms for the actual merchant */
    public GameCharacter.Counter merchantCounter(UUID visitor,long reference) {
        var merchant=serviceBody(visitor,reference,"MERCHANT",3);
        if (merchant==null) throw new IllegalArgumentException("Händler nicht erreichbar.");
        var previous=serviceOffers.put(visitor,new ServiceOffer(merchant,reference));
        if (previous!=null && previous.merchant()!=merchant) previous.merchant().getCharacter().withdraw(visitor);
        return merchant.getCharacter().counter(visitor);
    }

    private ResidentNpc serviceBody(UUID visitor,long reference,String role,double reach) {
        var viewer=walkers.get(visitor);
        if (viewer==null || !viewer.alive() || retained(visitor) || reference<=0 || !(reach>0 && reach<=3)) return null;
        String key="#"+reference;
        var route=new Navigation(viewer.getGeometry(),0,List.of());
        for (var body:inhabitants.within(viewer.getPosition(),reach)) {
            if (!(body instanceof ResidentNpc npc) || !npc.alive() || !role.equals(npc.getPlacement().kind().role())
                    || npc.getCombat().session()!=null || !viewer.eyes.identifiedKey(npc,key)
                    || !route.reached(viewer.getPosition(),npc.getPosition(),reach)) continue;
            var view=npcView(viewer,npc,Set.of());
            if (view!=null && view.inspection()!=null && view.reference()==reference) return npc;
        }
        return null;
    }

    private void withdrawService(UUID visitor) {
        var offer=serviceOffers.remove(visitor);
        if (offer!=null) offer.merchant().getCharacter().withdraw(visitor);
    }

    /** @param actor verified customer @return immutable personal equipment eligibility for a booking worker */
    public Gear.Wearer wearer(UUID actor) {
        var walker=walkers.get(actor);
        var attributes=new LinkedHashMap<String,java.math.BigDecimal>();
        var names=List.of("strength","dexterity","constitution","intellect","wisdom","charisma");
        for (int i=0;i<names.size();i++) attributes.put(names.get(i),java.math.BigDecimal.valueOf(walker.getTraining().stats().get(i)));
        return new Gear.Wearer(walker.family,Math.max(1,walker.combatLevel()),primaryAttribute(actor,null),attributes);
    }

    /** @return the active shared valuation used for projections in this instance */
    public ItemBudget comparisonBudget() { return ordinaryBudget; }

    /** @param actor active viewer @param key exact personal floor identifier
     * @return the current identifiable item, or null when only an outline or no item is visible */
    public ItemInstance comparableGround(UUID actor,String key) {
        var walker=walkers.get(actor);
        var item=stock==null?null:stock.pieces().get(key);
        if (walker==null || !walker.alive() || item==null || item.position()==null
                || Navigation.distance(walker.getPosition(),item.position())>walker.eyes.itemRange()) return null;
        return floor(walker,true).grades().containsKey(key)?item:null;
    }

    /** @param actor active character @param excluding item under consideration
     * @return the class's independently earned primary attribute before equipment */
    public int primaryAttribute(UUID actor,ItemInstance excluding) {
        var walker=walkers.get(actor);
        if (ordinaryBudget==null || walker==null || walker.family==null) return 0;
        String key=ordinaryBudget.attribute("primaryAttribute",walker.family);
        int index=List.of("strength","dexterity","constitution","intellect","wisdom","charisma").indexOf(key);
        return walker.getTraining().stats().get(index);
    }

    /** Apply current local hunting demand before an exclusive next-spawn check or after committed effects. */
    public void refreshPopulationDeadlines() {
        spawnDemand.expire(ticks);
        for (var slot:population.values()) if (slot.ready>ticks && slot.body.getPlacement().dynamicRespawn()) {
            long delay=spawnDemand.delay(slot.body.getPlacement(),this::hunterLocation,team,ticks);
            slot.ready=Math.min(slot.ready,Math.addExact(slot.defeatedAt,delay));
        }
    }

    /** @param hero verified character with recent hunting activity @return its living local centre, or null */
    private Point hunterLocation(UUID hero) {
        var walker=walkers.get(hero);
        return walker==null || !walker.alive()?null:walker.getPosition();
    }

    /** @param source responsible actor @param resident original target */
    private void noteHunt(Body source,ResidentNpc resident) {
        if (source instanceof Walker hunter && walkers.get(hunter.getHero())==hunter && hunter.alive())
            spawnDemand.record(resident.getPlacement(),hunter.getHero(),hunter.getPosition(),ticks);
    }

    /** A lethal periodic effect also qualifies without renewing activity for nonlethal pulses. */
    private void noteHuntingKills() {
        if (credits.isEmpty()) return;
        var killers=new LinkedHashMap<ResidentNpc,Body>();
        for (var credit:credits) if (credit.amount()>0 && credit.kind().equals("damage")
                && credit.target() instanceof ResidentNpc resident && !resident.alive()
                && encounterOf(resident)==null && resident.getPlacement().dynamicRespawn())
            killers.put(resident,credit.source().responsible());
        killers.forEach((resident,killer)->noteHunt(killer,resident));
    }

    /** @param npc ordinary body leaving the visible scene */
    private void discardResident(ResidentNpc npc) {
        if (!residents.remove(npc)) return;
        withdraw(npc);
        forgetTarget(npc);
    }

    /** Return timings for this area's active NPCs. */
    private HomeRecovery homeRecovery=HomeRecovery.standard();
    /** Configured authored areas also apply rest to new incarnations. */
    private boolean spawnQuiet;
    /** Bounded aggregate corrections of this area. */
    private final NpcCorrections npcCorrections=new NpcCorrections();

    /** @param profile effective return, recovery and initial rest rules for this level */
    public void homeRecovery(HomeRecovery profile) {
        homeRecovery=java.util.Objects.requireNonNull(profile);
        spawnQuiet=true;
    }

    /** @return current aggregate NPC correction diagnostics for this level */
    public List<NpcCorrections.Entry> corrections() { return npcCorrections.entries(ticks); }

    /** @return an aggregate snapshot for the current and previous simulation hour */
    public NpcCorrections.Report hourlyCorrections() { return npcCorrections.hourly(ticks); }

    /** Effective equipment budget of this authored level, when supplied. */
    private ItemBudget ordinaryBudget;

    /** @param budget immutable profile used by ordinary budgeted weapons in this level */
    public void ordinaryBudget(ItemBudget budget) { ordinaryBudget=budget; }

    /** @param actor active character on this instance
     * @param item piece selected from a character's equipment
     * @return effective direct values for the active wearer */
    public ItemValues equipmentValues(UUID actor,ItemInstance item) {
        var walker=walkers.get(actor);
        var held=stock==null || item==null?null:stock.pieces().get(item.id());
        if (ordinaryBudget==null || walker==null || walker.family==null || held==null || !held.equipped()
                || !actor.toString().equals(held.owner()) || held.craft()==null || !held.craft().intact()
                || held.craft().origin()==null || !walker.trained(held)) return new ItemValues(Map.of());
        var craft=held.craft();
        var recipe=craft.additional();
        boolean augmented=recipe!=null && recipe.activeFor(Math.max(1,walker.combatLevel()),primaryAttribute(actor,held));
        return ItemUpgrades.values(ordinaryBudget,craft,socketGem(actor,held),walker.family,augmented);
    }

    /** @param actor active item owner @param parent confirmed owned or carried equipment
     * @return the associated valued gem, or null */
    public ItemInstance socketGem(UUID actor,ItemInstance parent) {
        if (parent.craft()==null || parent.craft().upgradeBase()==null || parent.craft().upgradeBase().sockets()==0
                || !actor.toString().equals(parent.owner())) return null;
        String place="gem:"+parent.id();
        return loadout(actor).carried().stream().filter(piece->place.equals(piece.place()) && piece.craft()!=null
                && piece.craft().origin()!=null).findFirst().orElse(null);
    }

    /** @param actor verified owner @param item exact item in the private inventory projection
     * @return the configured base value including permanent additions, if present */
    public java.util.Optional<java.math.BigDecimal> equipmentBasePrice(UUID actor,ItemInstance item) {
        if (ordinaryBudget==null || item.craft()==null || item.craft().origin()==null
                || !actor.toString().equals(item.owner())) return java.util.Optional.empty();
        return ordinaryBudget.price(item.typeId(),ItemUpgrades.totalBudget(item.craft(),socketGem(actor,item)));
    }

    /** @param walker active wearer @param effect registered direct effect
     * @return the sum from eligible worn pieces */
    private java.math.BigDecimal wornValue(Walker walker,String effect) {
        var total=java.math.BigDecimal.ZERO;
        if (ordinaryBudget==null) return total;
        for (var item:loadout(walker.getHero()).worn()) {
            if (item.craft()==null || item.craft().origin()==null) continue;
            total=total.add(equipmentValues(walker.getHero(),item).value(effect));
        }
        return total;
    }

    /** @param wearer active fighter @param item equipped weapon @return its fixed multiplier for rolled base damage */
    private int weaponBudget(Walker wearer,ItemInstance item) {
        if (ordinaryBudget==null || item==null || item.craft()==null || item.craft().itemLevel()==null)
            return Damage.ONE;
        boolean twoHanded=Gear.slots(item).containsAll(List.of("main","off"));
        var slot=twoHanded?ItemBudget.Slot.TWO_HAND:ItemBudget.Slot.ONE_HAND;
        int nominal=twoHanded?20:10;
        var origin=item.craft().origin();
        var points=origin==null?ordinaryBudget.points(item.craft().itemLevel(),slot)
                :equipmentValues(wearer.getHero(),item).value("damagePerSecond");
        return points
                .multiply(java.math.BigDecimal.valueOf(Damage.ONE/nominal))
                .min(java.math.BigDecimal.valueOf(Integer.MAX_VALUE))
                .setScale(0,java.math.RoundingMode.HALF_UP).intValueExact();
    }

    /** Effective outgoing level adjustment, absent on the legacy reference worlds. */
    private CombatLevels combatLevels;
    /** Released weapon exercise curve for authored residents, absent on older worlds. */
    private WeaponPractice weaponPractice;

    /** @param profile published limits for effective practice with ordinary weapons */
    public void weaponPractice(WeaponPractice profile) { weaponPractice=profile; }

    /** @param levels immutable authored level scaling */
    public void combatLevels(CombatLevels levels) { combatLevels=levels; }

    /** @param teams trusted identity
     * @param open explicitly open dragon loot */
    public void participation(java.util.function.Function<UUID,UUID> teams,boolean open) {
        participation(teams,open,id->false);
    }

    /** @param teams trusted identity
     * @param open explicitly open dragon loot
     * @param presence whether this exact visitor is connected during the serialized turn */
    public void participation(java.util.function.Function<UUID,UUID> teams,boolean open,
                              java.util.function.Predicate<UUID> presence) {
        team=teams;
        openLoot=open;
        connected=presence;
    }

    /** @param radius resolves the published proximity radius for the exact resident reward, null for contribution only */
    public void rewardProximity(java.util.function.Function<Population.Reward,Double> radius) {
        rewardRadius=java.util.Objects.requireNonNull(radius);
    }

    /** @param id admitted member
     * @param group actual group at admission */
    public void joined(UUID id,UUID group) {
        attempts.values().forEach(p->p.member(ticks,id,group));
    }

    /** @param id verified living figure who voluntarily left present fights */
    public void abandon(UUID id) {
        var walker=walkers.get(id);
        if (walker==null || !walker.alive()) return;
        attempts.forEach((npc,ledger)->{
            boolean participates=npc instanceof ResidentNpc?ledger.involved(id):ledger.associated(id,team.apply(id));
            if (participates || fights(walker,npc)) ledger.abandon(id);
        });
    }

    /** Confirm participation even when the first contact produced no damage. */
    private boolean fights(Walker walker,Npc npc) {
        if (directlyFights(walker,npc)) return true;
        var encounter=encounterOf(npc);
        return encounter!=null && encounter.anchor.body==npc
                && encounter.assets.bodies().stream().anyMatch(summon->directlyFights(walker,summon));
    }

    /** @param walker verified visitor @param npc exact participant or generated opponent
     * @return whether the visitor currently has an established link to the body */
    private boolean directlyFights(Walker walker,Npc npc) {
        return walker.getCombat().linked(ticks,npc) || npc.getThreat().amount(walker)>0
                || walker.spirit!=null && npc.getThreat().amount(walker.spirit)>0;
    }

    /** Settlement exits deferred until all victory decisions for the movement step are immutable. */
    private final Map<UUID,Set<Participation>> shelterEscapes=new LinkedHashMap<>();

    /** @param walker protected resident whose hostile links are about to be removed */
    private void shelterEscape(Walker walker) {
        if (sealed() || !walker.alive()) return;
        attempts.forEach((npc,ledger)->{
            if (fights(walker,npc)) shelterEscapes.computeIfAbsent(walker.getHero(),key->new HashSet<>()).add(ledger);
        });
    }

    /** Exclude voluntary escapes only from fights that survived this step. */
    private void settleShelterEscapes() {
        shelterEscapes.forEach((id,ledgers)->{
            var walker=walkers.get(id);
            if (walker!=null && walker.alive()) ledgers.forEach(ledger->ledger.abandon(id));
        });
        shelterEscapes.clear();
    }

    /** @return next confirmed simulation decision awaiting storage */
    public Participation.Victory victory() { return victories.peekFirst(); }

    /** @param attempt durable receipt */
    public void delivered(UUID attempt) {
        if (victory()!=null && victory().attempt().equals(attempt)) victories.removeFirst();
    }

    /** @param npc placed enemy
     * @return history independent of the current threat list */
    private Participation trial(Npc npc) {
        return attempts.computeIfAbsent(npc,key->{
            var placed=encounterOf(npc);
            UUID fight=key==patrol?attempt():placed!=null && placed.anchor.body==key?placed.fight.id():null;
            var ledger=new Participation(fight==null?UUID.randomUUID():fight,key==patrol && openLoot);
            for (var id:walkers.keySet()) ledger.member(ticks,id,team.apply(id));
            return ledger;
        });
    }

    /** @param actor responsible character
     * @param target protected placement
     * @param kind offence category
     * @param encounter attempt key
     * @param when effective instant
     * @param witnesses identifying observers
     * @param effective verified contribution
     * @param authorized permitted act */
    public record Offence(UUID actor,String target,String kind,UUID encounter,long when,int witnesses,
                          boolean effective,boolean authorized) {}
    /** Confirm before removal, including after storage failure. */
    private final java.util.Deque<Offence> offences=new java.util.ArrayDeque<>();
    /** @return first pending report */
    public Offence offence() { return offences.peekFirst(); }
    /** Remove the committed incident. */
    public void reported() { offences.removeFirst(); }

    /** @param actor beneficiary
     * @param cause reserved learning point
     * @param skill applied family
     * @param limit current opponent ceiling */
    public record Practice(UUID actor,UUID cause,String skill,int limit) {}
    /** Personal advancement pending durable settlement. */
    private final java.util.Deque<Practice> learning=new java.util.ArrayDeque<>();
    /** @return original point during retry */
    public Practice practice() { return learning.peekFirst(); }
    /** Acknowledge one confirmed point. */
    public void learned() { learning.removeFirst(); }

    /** An effective weapon contact can teach its exact family once in a turn.
     * @param actor active weapon owner
     * @param target original recipient whose landed hit produced actual life loss
     * @param type exact released weapon type */
    private void practiceWeapon(Walker actor,Body target,String type) {
        if (weaponPractice==null || !(target instanceof ResidentNpc resident) || resident.isEncounterSummon()) return;
        String skill=WeaponPractice.skill(type);
        if (skill==null) return;
        int limit=weaponPractice.limit(resident.getLevel());
        if (actor.practiceMastery.getOrDefault(skill,0)>=limit*10
                || actor.weaponPracticeSteps.getOrDefault(skill,-1L)==ticks) return;
        actor.weaponPracticeSteps.put(skill,ticks);
        learning.addLast(new Practice(actor.getHero(),UUID.randomUUID(),skill,limit));
    }

    /** Resolve a weapon hit with the same settlement that confirms its effective practice.
     * @param actor verified attacker
     * @param target original opponent
     * @param type weapon used for this specific hit
     * @param hit independently resolved hit */
    private void weaponContact(Walker actor,Body target,String type,Damage.Hit hit) {
        if (weaponPractice!=null && target instanceof ResidentNpc && WeaponPractice.skill(type)!=null)
            health.contact(actor,target,hit,actor.drain(),()->practiceWeapon(actor,target,type));
        else health.hit(actor,target,hit,actor.drain());
    }

    /** At most one effective use per actor, family and simulation step. */
    private void practiceCredits() {
        var seen=new java.util.HashSet<UUID>();
        for (var credit:credits) if (credit.amount()>0 && credit.source() instanceof Walker w && w.getHero()!=null) {
            if (credit.target() instanceof ResidentNpc resident && resident.isEncounterSummon()) continue;
            var school=w.getTraining();
            int opponent=credit.kind().equals("damage") && credit.target() instanceof Npc npc
                    ? Math.max(1,npc.combatLevel())
                    : attempts.entrySet().stream().filter(e->e.getValue().involved(credit.target().responsible().getHero())
                            || e.getKey().getThreat().amount(credit.target())>0)
                    .mapToInt(e->Math.max(1,e.getKey().combatLevel())).max().orElse(0);
            if (opponent==0) continue;
            int limit=(int)Math.min(100,opponent*2L+10);
            String skill;
            if (school.job().equals("MAGE") && credit.kind().equals("damage") && credit.type().equals("fire")
                    && school.getMage().getFire()<limit) skill="Feuer";
            else if ((school.job().equals("PRIEST") || school.job().equals("PALADIN"))
                    && credit.kind().equals("heal") && school.getHealing()<limit) skill="Heilkunst";
            else continue;
            if (seen.add(w.getHero())) learning.addLast(new Practice(w.getHero(),UUID.randomUUID(),skill,limit));
        }
    }

    /** Record successful hostile acts before simultaneous support. */
    private void participation() {
        for (var credit:credits) if (credit.amount()>0 && credit.kind().equals("damage")
                && credit.target() instanceof Npc npc && countsForVictory(npc)) {
            var offender=credit.source().responsible();
            if (offender.getHero()!=null) hostile(npc,offender,"damage",credit.amount());
        }
        for (var credit:credits) if (credit.amount()>0 && !credit.kind().equals("damage")) {
            UUID actor=credit.source().responsible().getHero();
            UUID helped=credit.target().responsible().getHero();
            if (actor!=null) attempts.forEach((npc,ledger)->{
                if (ledger.involved(helped) || npc.getThreat().amount(credit.target())>0) {
                    ledger.credit(ticks,actor,team.apply(actor),credit.kind(),credit.amount(),false);
                    ledger.level(actor,credit.source().responsible().combatLevel());
                    if (npc==patrol && walkers.containsKey(actor) && ledger.involved(actor))
                        encounter.support(actor,ledger.identity());
                    var placed=encounterOf(npc);
                    if (placed!=null && walkers.containsKey(actor) && ledger.involved(actor))
                        placed.fight.support(actor,placed.fight.id());
                }
            });
        }
        practiceCredits();
        for (var w:walkers.values()) if (!w.alive()) attempts.values().forEach(p->p.death(w.getHero()));
    }

    /** @param npc exact target @return whether verified contributions establish a reward attempt */
    private boolean countsForVictory(Npc npc) {
        if (npc instanceof ResidentNpc resident && resident.isEncounterSummon()) {
            var placed=summoned.get(resident);
            return placed!=null && placed.plan.summonReward()==EncounterPlan.SummonReward.BUDGETED;
        }
        return npc==patrol || npc==smith || encounterOf(npc)!=null
                || npc instanceof ResidentNpc resident && resident.getPlacement().kind().reward()!=null;
    }

    /** Credit a confirmed attack and identify its owner independently of combat target eligibility.
     * @param npc attacked resident
     * @param offender responsible character
     * @param kind successful hostile action
     * @param amount effective contribution */
    private void hostile(Npc npc,Body offender,String kind,long amount) {
        Npc rewardTarget=npc;
        if (npc instanceof ResidentNpc resident && resident.isEncounterSummon()) {
            var placed=summoned.get(resident);
            if (placed==null || placed.plan.summonReward()!=EncounterPlan.SummonReward.BUDGETED
                    || placed.fight.status()!=Encounter.Status.ACTIVE) return;
            rewardTarget=placed.anchor.body;
        }
        var history=trial(rewardTarget);
        var id=offender.getHero();
        history.credit(ticks,id,team.apply(id),kind,amount,true);
        history.level(id,offender.combatLevel());
        if (npc!=smith) return;
        smith.getCharacter().attacked();
        if (store.scriptedSmith()) store.smithEvent(smithId().value(),new Events.Attacked(id,new Events.EncounterContext(smithPhase,smith.alive())));
        else if (smith.alive()) for (var piece:smith.equipment().pieces().values())
            if (piece.typeId().equals("greatsword") && !piece.equipped()) {
                try { equipSmith(piece); }
                catch (IllegalArgumentException refused) { /* Keep both old hand slots. The attack still happened. */ }
                break;
            }
        int seen=0;
        for (var witness:residents) if (witness.alive() && !(witness instanceof Spirit)
                && (witness==smith || appearance(witness,smith))
                && detail(witness,offender)==Sight.Detail.IDENTITY) seen++;
        if (history.reportAttack(id,seen))
            offences.addLast(new Offence(id,"smith","attack",history.identity(),clock.millis(),seen,true,false));
    }

    /** Publish only after the encounter decision has had a chance to reset the attempt. */
    private void finishDefeated() {
        for (var npc:List.copyOf(attempts.keySet())) if (!npc.alive() && (npc==patrol || npc==smith)) {
            if (npc==patrol && encounter.status()!=Encounter.Status.WON) continue;
            victories.addLast(attempts.remove(npc).finish(npc==patrol?"dragon":"smith"));
            respawns.put(npc,ticks+(npc==patrol?3600:600));
            npc.getThreat().anchor(npc.getThreat().home());
            alerted.remove(npc);
        }
    }

    /** Rebuild the defeated authored enemy without publishing a victory or another reward.
     * @param placement confirmed milestone enemy placement */
    public void milestoneVictory(String placement) {
        if (patrol==null || !"dragon".equals(placement)) {
            var placed=encounters.stream().filter(entry->entry.anchor.body.getCharacter().getPlacement().key().equals(placement))
                    .findFirst().orElseThrow(()->new IllegalArgumentException("Unbekannter Etappengegner"));
            placed.fight.restoredVictory();
            var anchor=placed.anchor.body;
            anchor.getBook().adjust("Leben",-anchor.getBook().amount("Leben"),clock.millis());
            anchor.defeated(ticks);
            releaseTarget(anchor,true);
            residentCorpses.put(anchor,new ResidentCorpse(Long.MAX_VALUE,null));
            return;
        }
        patrol.getBook().adjust("Leben",-patrol.getBook().amount("Leben"),clock.millis());
        patrol.getThreat().anchor(patrol.getThreat().home());
        respawns.remove(patrol);
        alerted.remove(patrol);
        attempts.remove(patrol);
    }

    /** Never restore a blocking enemy on top of a resident. */
    private void respawn() {
        for (var npc:List.copyOf(respawns.keySet())) {
            if (ticks<respawns.get(npc)) continue;
            if (npc==patrol) {
                if (walkers.values().stream().anyMatch(w->w.alive() && Navigation.distance(w.getPosition(),patrol.home())<w.getRadius()+patrol.getRadius())) continue;
                releaseTarget(npc);
                geometry.getRegions().object(npc.getPosition(),Perception.DRAGON);
                patrol=patrol.respawn();
                restrictHostile(patrol);
                geometry.getRegions().object(patrol.home(),Perception.DRAGON);
                patrol.relocate(patrol.home(),ticks);
                boss(lockBoss);
            } else {
                releaseTarget(npc);
                withdraw(npc);
                smith=npc.respawn();
                armSmith();
                residents.set(residents.indexOf(npc),smith);
                admit(smith);
            }
            respawns.remove(npc);
        }
    }

    /** Retained policy for later lives. */
    private boolean lockBoss;

    /** @param sequence observer-private event number
     * @param message approved event summary */
    public record Line(long sequence,String message) {}

    /** @param status combat, phase and resources
     * @param target freshly approved selection
     * @param reference selection scoped to this projection
     * @param events private bounded event history */
    public record Battle(String status,String target,String reference,List<Line> events) {}

    /** @param id verified hero
     * @param reference decimal actor reference from this viewer’s projection
     * @return private view without participant keys, raw formulas or positions */
    public Battle battle(UUID id,String reference) {
        reconcileRevival();
        var w=walkers.get(id);
        var book=w.getBook();
        var action=switch (w.getActions().phase()) {
            case FREE -> w.gestureUntil>ticks?"Geste":"Bereit";
            case WINDUP -> "Ausholen";
            case APPROACH -> "Annähern";
            case RECOVERY -> "Erholung";
            case SWITCH -> "Wechsel";
        };
        long phase=Math.max(w.getActions().remaining(ticks),Math.max(0,w.gestureUntil-ticks));
        String status=(!w.alive()?"Gefallen":w.getPower()<10000?"Schwäche · 80 %":retained(id)?"Im Kampf":"Friedlich")+" · "+action+" "+phase*50+" ms · Waffe "+
                w.getActions().interval(ticks)*50+" ms\nLeben "+book.amount("Leben")/1000+" / "+book.maximum("Leben")/1000+
                " · "+book.primary()+" "+book.available(book.primary())/1000+" · Ausdauer "+book.available("Ausdauer")/1000+
                (book.pending()==null?"":"\nVorbereitung · "+book.pending().grant().name());
        String detail="";
        var selected=w.selection(reference,true);
        var target=selected==null?null:selected.body;
        if (target instanceof Npc npc) {
            detail=target.getName()+" · Leben "+target.getBook().amount("Leben")/1000+
                    " · Bedrohung "+npc.getThreat().amount(w)/Damage.ONE;
            if (npc instanceof ResidentNpc resident) detail+=" · Stufe "+resident.getLevel();
            if (npc==patrol && encounter.status()==Encounter.Status.ACTIVE)
                detail+=" · Versuch aktiv · Phase "+(encounter.phase()+1);
            var placed=encounterOf(npc);
            if (placed!=null && placed.fight.status()==Encounter.Status.ACTIVE) detail+=" · Versuch aktiv";
            if (placed!=null && placed.fight.status()==Encounter.Status.PREPARING) detail+=" · Vorbereitung";
            if (attempts.containsKey(npc) && attempts.get(npc).locked(ticks,id)) detail+=" · Beute gesperrt";
        }
        return new Battle(status,detail,detail.isEmpty()?"":Long.toString(selected.reference),List.copyOf(w.history));
    }

    /** Default open encounter, optional locked deployment. */
    private Encounter encounter=new Encounter(new Encounter.Definition(false,300,List.of()));

    /** @param locked whether this deployment uses an inclusive boss attempt */
    public void boss(boolean locked) {
        if (encounter.status()==Encounter.Status.ACTIVE) throw new IllegalStateException("Versuch aktiv");
        lockBoss=locked;
        encounter=new Encounter(new Encounter.Definition(locked,300,locked?
                List.of(new Encounter.Gate(75,true),new Encounter.Gate(50,false),new Encounter.Gate(25,true)):List.of()));
    }

    /** @param id verified hero
     * @return access to voluntary actions */
    public boolean living(UUID id) { return walkers.get(id).alive(); }

    /** @param a verified visitor
     * @param b other visitor
     * @return both may currently trade at the same spot */
    public boolean partners(UUID a,UUID b) {
        var x=walkers.get(a);
        var y=walkers.get(b);
        return x!=null && y!=null && x!=y && x.alive() && y.alive() && !retained(a) && !retained(b)
                && !x.getSpells().active() && !y.getSpells().active() && near(x,y,2)
                && x.eyes.actor(x.getGeometry(),x.getPosition(),y,apparent(y,x.getPosition()),ticks,Set.of())!=null
                && y.eyes.actor(y.getGeometry(),y.getPosition(),x,apparent(x,y.getPosition()),ticks,Set.of())!=null;
    }

    /** @param id dead recipient
     * @param source verified name
     * @param route restoration path
     * @return server offer for this life only */
    public Revival.Offer offer(UUID id,String source,Revival.Route route) {
        var w=walkers.get(id);
        if ((encounterRecallBlocked(id) || w.getCombat().session()!=null) && route!=Revival.Route.COMBAT && route!=Revival.Route.RECALL)
            throw new IllegalArgumentException("Nur Kampfwiederbelebung möglich");
        return w.getBook().getLife().offer(clock.millis(),source,w.getPosition(),route);
    }

    /** @param id current character
     * @return local point and offers */
    public List<Revival.Offer> choices(UUID id) {
        reconcileRevival();
        var w=walkers.get(id);
        return w.getBook().getLife().choices(clock.millis(),encounterRecallBlocked(id),w.getCombat().session()!=null,revival==null?start:revival).stream()
                .filter(o->o.route()!=Revival.Route.RECALL || mayAccept(w,o.id())).toList();
    }

    /** Decline the exact removable offer still available to the character.
     * @param id authenticated recipient
     * @param key original offer
     * @throws IllegalArgumentException when the offer ended or is the fallback to the level start
     */
    public void decline(UUID id,UUID key) {
        if (choices(id).stream().noneMatch(o->o.id().equals(key) && o.route()!=Revival.Route.POINT))
            throw new IllegalArgumentException("Angebot abgelaufen");
        walkers.get(id).getBook().getLife().decline(key);
    }

    /** One active attempt with an effective contribution by the observer.
     * @param attempt exact attempt UUID
     * @param enemy known role of the opponent
     * @param eligible whether the observer currently qualifies for rewards
     */
    public record RewardAttempt(UUID attempt,String enemy,boolean eligible) {}

    /** Expose only attempts the character has actually contributed to.
     * @param id authenticated participant
     * @return the active personal attempts without other participants or hidden coordinates
     */
    public List<RewardAttempt> rewardAttempts(UUID id) {
        var viewer=walkers.get(id);
        return attempts.entrySet().stream().filter(entry->entry.getValue().involved(id))
                .map(entry->new RewardAttempt(entry.getValue().identity(),rewardOpponent(viewer,entry.getKey()),
                        entry.getValue().eligible(id)))
                .toList();
    }

    /** @param viewer interested participant @param npc actual body @return only the opponent name allowed to this viewer */
    private String rewardOpponent(Walker viewer,Npc npc) {
        if (npc==patrol) return "Jungdrache";
        if (npc==smith) return "Dorfschmied";
        return viewer!=null && viewer.eyes.identityGranted(npc)?npc.getName():"Gegner";
    }

    /** @param id authenticated recipient
     * @param choice unique offer
     * @param commit atomic location and resource save
     * @return true on first success, false for a lost response */
    public boolean revive(UUID id,UUID choice,java.util.function.BiConsumer<Location,Abilities.State> commit) {
        return revive(id,choice,commit,()->false);
    }

    /** At most one uncertain transaction in the serialised instance. */
    private Runnable pendingRevival;

    /** Resolve the durable offer receipt before another decision, simulation step or checkpoint. */
    private void reconcileRevival() {
        if (pendingRevival!=null) {
            pendingRevival.run();
            pendingRevival=null;
        }
    }

    /** Apply a resurrection once, reconciling any uncertain earlier save first.
     * @param id authenticated recipient
     * @param choice unique offer
     * @param commit atomic location, accepted offer and resource save
     * @param confirmed re-read the accepted offer from the durable state after an uncertain write
     * @return true on first success, false for a duplicate request */
    public boolean revive(UUID id,UUID choice,java.util.function.BiConsumer<Location,Abilities.State> commit,
                          java.util.function.BooleanSupplier confirmed) {
        reconcileRevival();
        var w=walkers.get(id);
        if (choice.equals(w.getBook().getLife().saved().accepted())) return false;
        var offer=choices(id).stream().filter(o->choice.equals(o.id())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Angebot abgelaufen"));
        if (w.alive() || offer.route()!=Revival.Route.POINT && !offer.point().equals(w.getPosition()))
            throw new IllegalArgumentException("Todesort hat sich geändert");
        var point=offer.route()==Revival.Route.POINT && revival!=null?revival
                :w.navigation(blockingPatrol()?List.of(patrol):List.of()).freeSpawn(offer.point());
        if (offer.route()==Revival.Route.POINT && revival!=null) {
            if (!Navigation.supportsPlacement(w.getGeometry(),point,w.getRadius())) throw new IllegalArgumentException("Wiederbelebungspunkt nicht begehbar.");
            if (occupiedArrival(w.getRadius(),point)) throw new IllegalArgumentException("Wiederbelebungspunkt belegt.");
        }
        if (!encounterMovement(w.getPosition(),point,w.getRadius())) throw new IllegalArgumentException("Gebiet gesperrt.");
        long now=clock.millis();
        var next=w.getBook().getLife().restore(w.getBook(),offer,now);
        var rescue=offer.route()==Revival.Route.RECALL?rescueOffer(w,choice):null;
        var recall=rescue==null?null:rescue.authority.ticket(choice);
        Runnable install=()->{
            if (rescue!=null) rescue.authority.confirm(recall,rescue.fight.id());
            // A confirmed recall is spent even if its recipient left or entered with a new body.
            if (walkers.get(id)!=w) return;
            moved(id,w.getPosition(),point,true);
            w.relocate(point);
            locate(id,point);
            w.setBook(next);
            refreshLife(w);
            enforceSettlement();
            w.log("Wiederbelebt");
            w.knowledge.arrive(w.getGeometry(),point,w.eyes.sight());
        };
        try {
            commit.accept(new Location(level,point),next.save(now,false));
        } catch (IllegalStateException failure) {
            pendingRevival=()->{ if (confirmed.getAsBoolean()) install.run(); };
            reconcileRevival();
            if (w.getBook()!=next) throw failure;
            return true;
        }
        install.run();
        return true;
    }

    /** @param w participating body */
    private void refreshLife(Walker w) {
        long now=clock.millis();
        var saved=w.getBook().getLife().saved();
        w.setShielded(now<saved.safeUntil());
        w.setPower(now<saved.weakUntil()?8000:10000);
    }

    /** @param walker visitor whose offensive action was accepted */
    private static void offensive(Walker walker) {
        walker.arrivalQuiet=null;
        walker.getBook().getLife().hostile();
        walker.setShielded(false);
    }

    /** @param source actor providing effective or newly activated assistance
     * @param recipient ally receiving that support */
    private void combatSupport(Body source,Body recipient) {
        var owner=source.responsible();
        if (owner instanceof Walker walker && walker.arrivalQuiet!=null && owner!=recipient.responsible()
                && recipient.getCombat().active(ticks))
            walker.arrivalQuiet=null;
    }

    /** Final death decision after all simultaneous effects. */
    private void fallen() {
        for (var w:walkers.values()) if (!w.alive() && w.getBook().getLife().fall(clock.millis())) {
            stop(w.getHero());
            w.arrivalQuiet=null;
            w.getWards().clear();
            w.clearProtection();
            w.getTraining().getRogue().reveal();
            w.getTraining().getRogue().setTrap(null);
            if (w.getBook().primary().equals("Energie")) w.getBook().adjust("Kombopunkte",-5000,clock.millis());
            if (w.getTraining().tracked("Letztes Aufgebot"))
                w.getBook().maximum("Leben",50+10*w.getTraining().stats().get(2),true);
            w.getTraining().clearEffects();
            w.setRescue(false);
            w.getTraining().getPaladin().setGround(null);
            w.getTraining().getWarrior().clear();
            if (w.getBook().primary().equals("Wut")) w.getBook().adjust("Wut",-w.getBook().amount("Wut"),clock.millis());
            w.sprint=false;
            if (patrol!=null) patrol.getThreat().forget(w);
            if (smith!=null) smith.getThreat().forget(w);
            w.log("Gefallen");
        }
    }

    /** @return whether the legacy fight or a configured active attempt closes the entire instance */
    public boolean sealed() {
        return encounter.locked() || encounters.stream().anyMatch(placed->placed.fight.locked()
                && placed.plan.scope()==EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE);
    }

    /** @return whether a fight or physical preparation needs the active simulation */
    public boolean encounterOngoing() {
        return encounter.status()==Encounter.Status.ACTIVE || encounters.stream().anyMatch(placed->
                placed.fight.status()==Encounter.Status.ACTIVE || placed.fight.status()==Encounter.Status.PREPARING);
    }

    /** @param hero verified visitor @param at concrete landing center, or null for a whole-instance preflight
     * @param sameStay verified continuation of the exact existing stay
     * @return whether some active encounter refuses this destination */
    public boolean encounterEntryBlocked(UUID hero,Point at,boolean sameStay) {
        var current=walkers.get(hero);
        return encounterEntryBlocked(hero,at,current==null?0:current.getRadius(),sameStay);
    }

    /** @param hero verified visitor @param at concrete landing center, or null for a whole-instance preflight
     * @param radius intended body footprint @param sameStay verified continuation of the exact existing stay
     * @return whether some active encounter refuses this destination */
    public boolean encounterEntryBlocked(UUID hero,Point at,double radius,boolean sameStay) {
        if (encounter.locked() && !(sameStay && encounter.includes(hero))) return true;
        return encounters.stream().anyMatch(placed->placed.fight.locked() && affected(placed,at,radius)
                && !(sameStay && placed.fight.includes(hero)));
    }

    /** @param hero current visitor @return whether an active encounter prohibits their voluntary special recall */
    public boolean encounterRecallBlocked(UUID hero) {
        var walker=walkers.get(hero);
        return walker!=null && encounterEntryBlocked(hero,walker.getPosition(),false);
    }

    /** @param placed configured encounter @param point candidate center, absent during whole-instance checks
     * @return whether its scope controls the location */
    private static boolean affected(PlacedEncounter placed,Point point) {
        return affected(placed,point,0);
    }

    /** @param placed configured encounter @param point candidate center, absent during whole-instance checks
     * @param radius body footprint at the candidate @return whether its scope controls the location */
    private static boolean affected(PlacedEncounter placed,Point point,double radius) {
        return switch (placed.plan.scope()) {
            case OPEN -> false;
            case AREA_WHILE_ACTIVE -> point!=null && placed.plan.area().crosses(point,point,radius);
            case INSTANCE_WHILE_ACTIVE -> true;
        };
    }

    /** @param from current center @param to proposed center @param radius moving footprint
     * @return whether a new local approach would cross into an active area */
    private boolean encounterMovement(Point from,Point to,double radius) {
        for (var placed:encounters) if (placed.fight.locked()
                && placed.plan.scope()==EncounterPlan.Scope.AREA_WHILE_ACTIVE) {
            var area=placed.plan.area();
            if (!area.contains(from) && area.crosses(from,to,radius)
                    && (area.crosses(from,to,0) || area.crosses(to,to,radius) || !area.crosses(from,from,radius))) return false;
        }
        return true;
    }

    /** @param a original body @param b opposed body @return whether their new hostile contact is authorized */
    private boolean encounterCombat(Body a,Body b) {
        if (a instanceof ResidentNpc resident && !currentResident(resident)
                || b instanceof ResidentNpc target && !currentResident(target)) return false;
        var actor=a.responsible();
        var other=b.responsible();
        if (actor.getHero()!=null && b instanceof Npc npc) return encounterContact(actor,npc);
        if (other.getHero()!=null && a instanceof Npc npc) return encounterContact(other,npc);
        return true;
    }

    /** @param visitor responsible hero @param npc exact participating NPC
     * @return whether the hero can interact with this placed fight */
    private boolean encounterContact(Body visitor,Npc npc) {
        var placed=encounterOf(npc);
        if (placed==null) return true;
        var area=placed.plan.scope()==EncounterPlan.Scope.AREA_WHILE_ACTIVE?placed.plan.area():null;
        return (area==null || area.contains(npc.getPosition()) && area.contains(visitor.getPosition()))
                && (!placed.fight.locked() || placed.fight.includes(visitor.getHero()));
    }

    /** @return current attempt identity, never an award */
    public UUID attempt() { return encounter.id(); }

    /** @param source verified original attacker
     * @param target original receiver */
    private void released(Body source,Body target) {
        var owner=source.responsible();
        var hero=owner.getHero();
        if (target instanceof ResidentNpc resident && hero!=null && policy.allows(source,resident)) {
            var placed=encounterOf(resident);
            if (placed==null) noteHunt(owner,resident);
            else startEncounter(placed,hero);
            resident.wake();
            if (resident.getThreat().amount(owner)==0) resident.getThreat().add(owner,Damage.ONE,ticks);
            alerted.add(resident);
            callPack(resident,owner);
        }
        if (target!=null && target==smith && hero!=null && policy.allows(source,smith)) {
            smith.wake();
            trial(smith);
        }
        if (patrol==null || target!=patrol || hero==null) return;
        if (encounter.status()!=Encounter.Status.ACTIVE) recalls.reset();
        if (encounter.attack(hero,walkers.keySet()) && encounter.locked())
            for (var member:walkers.values()) if (member.alive()) engage(member,patrol);
        trial(patrol);
    }

    /** @param placed effective fight @param hero verified owner of the released attack */
    private void startEncounter(PlacedEncounter placed,UUID hero) {
        var present=new HashSet<UUID>();
        for (var walker:walkers.values()) if (placed.plan.scope()==EncounterPlan.Scope.OPEN || affected(placed,walker.getPosition()))
            present.add(walker.getHero());
        if (!placed.fight.attack(hero,present)) return;
        placed.recalls.reset();
        var anchor=placed.anchor.body;
        placed.assets.start(placed.fight.id(),anchor,ticks);
        trial(anchor);
        if (placed.fight.locked()) for (var member:placed.fight.members()) {
            var walker=walkers.get(member);
            if (walker.alive()) engage(walker,anchor);
        }
    }

    /** Decide after all simultaneous effects and rescues. */
    private void resolveEncounter() {
        for (var placed:encounters) resolvePlacedEncounter(placed);
        if (encounter.status()!=Encounter.Status.ACTIVE) return;
        var capable=continuing(encounter,recalls,patrol);
        for (int phase:encounter.decide(ticks,patrol.getBook().amount("Leben"),patrol.getBook().maximum("Leben"),capable)) {
            patrol.setDefence(new Damage.Defence(new Damage.Chances(0,0,0),phase*10,0,0,Set.of(),List.of(),0,0));
        }
        if (encounter.status()==Encounter.Status.RESET) restoreBoss();
        else if (encounter.status()==Encounter.Status.WON) {
            alerted.remove(patrol);
            patrol.getThreat().anchor(patrol.home());
            for (var actor:walkers.values()) actor.getCombat().end(ticks,patrol);
        } else if (encounter.locked()) {
            for (var id:capable) if (walkers.get(id).alive()) walkers.get(id).getCombat().hold(ticks,patrol);
        }
    }

    /** @param placed configured bodies and their independent attempt state */
    private void resolvePlacedEncounter(PlacedEncounter placed) {
        var fight=placed.fight;
        if (fight.status()!=Encounter.Status.ACTIVE) return;
        var anchor=placed.anchor.body;
        var capable=anchor.alive()?continuing(fight,placed.recalls,anchor):Set.<UUID>of();
        fight.decide(ticks,anchor.getBook().amount("Leben"),anchor.getBook().maximum("Leben"),capable);
        if (fight.status()==Encounter.Status.RESET) resetEncounter(placed);
        else if (fight.status()==Encounter.Status.WON) {
            placed.recalls.reset();
            closeEncounterAssets(placed);
            for (var slot:placed.participants) for (var actor:walkers.values()) actor.getCombat().end(ticks,slot.body);
        } else if (fight.locked()) {
            for (var id:capable) if (walkers.get(id).alive()) walkers.get(id).getCombat().hold(ticks,anchor);
        }
    }

    /** @param fight current attempt @param rescue current fight's recall authority @param anchor actual opponent
     * @return present, connected members capable of a real attack or an internal rescue */
    private Set<UUID> continuing(Encounter fight,Recalls rescue,Npc anchor) {
        var result=new HashSet<UUID>();
        var members=fight.members().stream().map(walkers::get).filter(java.util.Objects::nonNull)
                .filter(walker->connected.test(walker.getHero())).toList();
        for (var member:members) {
            if (member.alive()) {
                if (members.stream().anyMatch(dead->canOfferRecall(member,dead,fight,rescue)) || canReachFight(member,anchor))
                    result.add(member.getHero());
            } else if (hasInternalRescue(member,fight,rescue)) result.add(member.getHero());
        }
        return result;
    }

    /** @param walker exact living participant @param anchor continued opponent
     * @return whether combat contact exists now or can be reached through the actual topology */
    private boolean canReachFight(Walker walker,Npc anchor) {
        if (policy.protectedAt(walker.getPosition()) || !encounterContact(walker,anchor)) return false;
        var weapon=walker.ordinaryWeapon().weapon();
        double reach=weapon==null?0:weapon.reach();
        for (var art:walker.getTraining().arts()) if (affordable(walker,art)) {
            if (walker.getTraining().job().equals("MAGE")) reach=Math.max(reach,walker.getTraining().getMage().range(art.scope()));
            if (Prayer.harmful(art.scope())) reach=Math.max(reach,Prayer.range(art.scope()));
        }
        if (reach<=0) return false;
        var navigation=new Navigation(walker.getGeometry(),walker.getRadius(),List.of(),policy.settlement(),
                (from,to,radius)->encounterMovement(from,to,radius)&&!policy.protectedAt(to));
        double limit=reach+walker.getRadius()+anchor.getRadius();
        if (navigation.reached(walker.getPosition(),anchor.getPosition(),limit)) return true;
        try {
            var route=navigation.route(walker.getPosition(),anchor.getPosition(),limit);
            return !route.isEmpty() && navigation.reached(route.getLast(),anchor.getPosition(),limit);
        } catch (ChunkMap.Unavailable pending) { return true; }
    }

    /** @param caster local connected participant @param dead local connected potential recipient
     * @param fight exact active attempt @param rescue exact recall authority
     * @return whether the caster could legally spend a battle resurrection here */
    private boolean canOfferRecall(Walker caster,Walker dead,Encounter fight,Recalls rescue) {
        if (dead.alive() || caster.getTraining().ready()>ticks || caster.getTraining().has("Zeitgewinn",ticks)
                || !validRecall(caster,dead,new Rescue(fight,rescue),team.apply(caster.getHero()))) return false;
        var active=caster.getTraining().getPrayer();
        if (caster.getSpells().active()) return active.getAction().equals("Rückruf") && active.getTarget()==dead;
        return caster.getTraining().arts().stream().filter(art->art.scope().equals("Rückruf"))
                .anyMatch(art->affordable(caster,art));
    }

    /** @param caster exact participant @param art authorized art @return whether the reservation could be funded now */
    private boolean affordable(Walker caster,Training.Art art) {
        return caster.getBook().ready(art.scope(),clock.millis())
                && caster.getBook().available(art.pool())>=Damage.ONE*caster.getTraining().cost(art,ticks);
    }

    /** @param member fallen member in the same visit @param fight active attempt @param rescue its recall authority
     * @return whether an already issued internal rescue remains usable */
    private boolean hasInternalRescue(Walker member,Encounter fight,Recalls rescue) {
        return member.getBook().getLife().choices(clock.millis(),true,true,member.getPosition()).stream()
                .filter(offer->offer.point().equals(member.getPosition()))
                .anyMatch(offer->offer.route()==Revival.Route.COMBAT || offer.route()==Revival.Route.RECALL
                        && validRecallOffer(member,rescue.ticket(offer.id()),fight,rescue));
    }

    /** Stop an unfinished attempt without a reward. */
    public void abortEncounter() {
        for (var placed:encounters) if (placed.fight.status()==Encounter.Status.ACTIVE) {
            placed.fight.abort();
            resetEncounter(placed);
        }
        if (encounter.status()==Encounter.Status.ACTIVE) {
            encounter.abort();
            restoreBoss();
        }
    }

    /** Discard effects tied to the previous combat attempt.
     * @param target reset body whose previous attempt has ended */
    private void clearHostile(Npc target) {
        target.getTraining().clearEffects();
        target.getWards().clear();
        target.clearProtection();
        target.getSpells().cancel();
        wounds.removeIf(wound->wound.enemy==target);
        flames.removeIf(flame->flame.victim==target);
        blessings.removeIf(blessing->blessing.target==target);
    }

    /** Enter the protected state before any pending hit could resolve.
     * @param npc living body that just lost its final opponent */
    private void startReturn(Npc npc) {
        var placed=encounterOf(npc);
        if (placed!=null && placed.fight.status()==Encounter.Status.ACTIVE) {
            npc.getThreat().setReturning(false);
            return;
        }
        if (!npc.startReturn(ticks)) return;
        clearHostile(npc);
        npc.getSpells().cleanse();
        health.withdraw(npc);
        attempts.remove(npc);
        npc.getCombat().reset();
        npc.getBook().cancel();
        npc.clearRoute();
        npc.setRescue(false);
        for (var actor:walkers.values()) retireCombatTarget(actor,npc);
        alerted.add(npc);
    }

    /** Complete a genuine route or a successful correction at the exact home point.
     * @param npc returning body at its home */
    private void finishReturn(Npc npc) {
        npc.getThreat().setReturning(false);
        npc.reachedHome(ticks+homeRecovery.restSteps());
        npc.getBook().restoreAtHome(clock.millis());
        npc.getActions().reset();
        npc.getSpells().reset();
        npc.getCombat().reset();
        npc.clearRoute();
        npc.animate("idle",ticks,false);
        if (npc instanceof ResidentNpc resident) resident.returned();
    }

    /** @param placed privately owned failed attempt; admission reopens before any movement or correction */
    private void resetEncounter(PlacedEncounter placed) {
        placed.recalls.reset();
        closeEncounterAssets(placed);
        placed.fight.prepare(ticks,placed.plan.preparationSteps());
        for (var slot:placed.participants) {
            var npc=slot.body;
            var home=npc.getPlacement().home();
            releaseTarget(npc,true);
            health.withdraw(npc);
            if (placed.plan.reset()==EncounterPlan.Reset.RECREATE) endEncounterEffects(npc);
            npc.getThreat().anchor(home);
            npc.clearRoute();
            npc.getCombat().reset();
            npc.getActions().reset();
            npc.getSpells().reset();
            npc.getBook().cancel();
            npc.setEncounterPreparing(true);
            if (placed.plan.reset()==EncounterPlan.Reset.RETURN_HOME && npc.alive() && !npc.getPosition().equals(home)) {
                startReturn(npc);
                npc.getThreat().setReturning(true);
            }
        }
        prepareEncounterBodies(placed);
    }

    /** @param placed completed attempt whose temporary resources must be retired */
    private void closeEncounterAssets(PlacedEncounter placed) {
        boolean obstaclesChanged=placed.assets.close(body->{
            summoned.remove(body);
            releaseTarget(body);
            health.withdraw(body);
            endEncounterEffects(body);
            discardResident(body);
        });
        if (obstaclesChanged) publishEncounterScenery();
    }

    /** @param body replaced or generated source of encounter-local ongoing effects */
    private void endEncounterEffects(Npc body) {
        wounds.removeIf(wound->wound.owner==body);
    }

    /** Refresh the active collision layer without changing any saved terrain revision. */
    private void publishEncounterScenery() {
        geometry.encounterScenery(encounters.stream().flatMap(placed->placed.assets.obstacles().stream()).toList());
    }

    /** @param encounter exact active attempt @param definition due generated body
     * @return the admitted incarnation or null while its checked placement is obstructed */
    private ResidentNpc admitSummon(PlacedEncounter encounter,EncounterPlan.Summon definition) {
        var placement=definition.placement();
        try {
            if (!validHome(placement) || !vacantHome(placement)) return null;
            for (var obstacle:definition.obstacles()) {
                var centre=new Point(obstacle.x(),obstacle.y());
                double radius=obstacle.radius();
                if (!Navigation.supportsPlacement(geometry,centre,radius) || !vacantFootprint(centre,radius)
                        || Navigation.distance(placement.home(),centre)<placement.kind().footprint()+radius) return null;
            }
        } catch (ChunkMap.Unavailable pending) { return null; }
        var body=new ResidentNpc(geometry,placement,placement.levels().getFirst().level(),ticks,true);
        if (encounter.plan.scope()==EncounterPlan.Scope.AREA_WHILE_ACTIVE) body.setEncounterArea(encounter.plan.area());
        restrictHostile(body);
        body.onAbandon(this::startReturn);
        summoned.put(body,encounter);
        residents.add(body);
        admit(body);
        return body;
    }

    /** Publish due attempt-owned bodies and terrain. */
    private void advanceSummons() {
        for (var placed:encounters) if (placed.fight.status()==Encounter.Status.ACTIVE)
            placed.assets.spawn(ticks,definition->admitSummon(placed,definition),this::publishEncounterScenery);
    }

    /** Retain the defeated appearance for this attempt with no weapon reference or claim. */
    private void noteSummonDefeats() {
        for (var body:summoned.keySet()) if (!body.alive() && body.defeated(ticks)) {
            body.getThreat().anchor(body.getPosition());
            alerted.remove(body);
            forgetTarget(body,true);
        }
    }

    /** @param source live generated caster @param pulse original approved effect geometry */
    private void encounterPulse(ResidentNpc source,EncounterPlan.Pulse pulse) {
        var line=new Navigation(geometry,0,List.of());
        var targets=members.within(pulse.point(),pulse.radius()).stream().map(walkers::get)
                .filter(target->target!=null && policy.allows(source,target)
                        && policy.settlementAllows(pulse.point(),target.getPosition())
                        && line.reached(pulse.point(),target.getPosition(),pulse.radius())).toList();
        if (targets.isEmpty()) return;
        var attack=source.melee(10,false);
        int share=Damage.ONE/targets.size(), remainder=Damage.ONE%targets.size();
        for (int i=0;i<targets.size();i++) {
            var target=targets.get(i);
            int allocation=share+(i<remainder?1:0);
            var hit=damage(source,target,attack,target.getDefence(),"encounter-area",Damage.ONE,allocation,(kind,value)->value);
            health.hit(source,target,hit,0);
        }
    }

    /** Recover configured placements without applying an independent ordinary spawn timer. */
    private void prepareEncounters() {
        for (var placed:encounters) {
            if (placed.fight.status()!=Encounter.Status.PREPARING) continue;
            if (!prepareEncounterBodies(placed) || !placed.fight.elapsed(ticks)) continue;
            for (var slot:placed.participants) {
                slot.body.setEncounterPreparing(false);
                slot.body.wake();
                slot.encounterReset=false;
            }
            placed.fight.ready();
        }
    }

    /** @param placed preparing encounter @return whether all bodies reached or were restored to their homes */
    private boolean prepareEncounterBodies(PlacedEncounter placed) {
        if (placed.participants.stream().allMatch(slot->slot.encounterReset)) return true;
        if (placed.participants.stream().anyMatch(slot->slot.body.returning())) return false;
        try {
            if (!encounterHomesAvailable(placed)) return false;
        } catch (ChunkMap.Unavailable pending) { return false; }
        for (var slot:placed.participants) prepareEncounterBody(placed,slot);
        return true;
    }

    /** @param placed current preparation @return whether every required restorative placement is lawful */
    private boolean encounterHomesAvailable(PlacedEncounter placed) {
        var owned=placed.participants.stream().map(slot->slot.body).collect(java.util.stream.Collectors.toUnmodifiableSet());
        for (var body:owned) {
            if (!validHome(body.getPlacement())) return false;
            var home=body.getPlacement().home();
            if (walkers.values().stream().anyMatch(w->w.alive() && Navigation.distance(w.getPosition(),home)<w.getRadius()+body.getRadius())
                    || residents.stream().anyMatch(npc->npc.alive() && !owned.contains(npc)
                    && Navigation.distance(npc.getPosition(),home)<npc.getRadius()+body.getRadius())
                    || patrol!=null && patrol.alive() && Navigation.distance(patrol.getPosition(),home)<patrol.getRadius()+body.getRadius()) return false;
        }
        return true;
    }

    /** @param placed executing strategy @param slot exact owning participant placement */
    private void prepareEncounterBody(PlacedEncounter placed,ResidentSlot slot) {
        if (slot.encounterReset) return;
        var npc=slot.body;
        if (placed.plan.reset()==EncounterPlan.Reset.RECREATE) {
            int drawn=placed.plan.draws()==EncounterPlan.Draws.WITHIN_RUN?npc.getLevel():npc.getPlacement().draw(populationLevels);
            var next=newResident(npc.getPlacement(),drawn);
            next.setEncounterPreparing(true);
            installResident(slot,next);
        } else {
            var previous=npc.getPosition();
            if (!previous.equals(npc.getPlacement().home())) {
                npc.correct(npc.getPlacement().home());
                relocateNpc(npc,previous);
            }
            npc.resetEncounter(ticks);
            npc.setRescue(false);
            finishReturn(npc);
        }
        slot.encounterReset=true;
    }

    /**
     * Invalidates references before an incarnation disappears.
     * @param retired defeated actor
     */
    private void releaseTarget(Npc retired) {
        releaseTarget(retired,false);
    }

    /** @param retired defeated actor
     * @param retainAppearance preserve the display key of the same visible corpse */
    private void releaseTarget(Npc retired,boolean retainAppearance) {
        retired.endReturn();
        clearHostile(retired);
        attempts.remove(retired);
        alerted.remove(retired);
        forgetTarget(retired,retainAppearance);
    }

    /**
     * Cancels every remaining local action and effect tied to a departing body.
     * @param retired departed player, summon or replaced opponent
     */
    private void forgetTarget(Body retired) {
        forgetTarget(retired,false);
    }

    /** @param retired departed or defeated incarnation
     * @param retainAppearance preserve continuity while the same incarnation remains visible */
    private void forgetTarget(Body retired,boolean retainAppearance) {
        for (var actor:walkers.values()) {
            actor.audience.forget(retired);
            actor.sharing.forget(retired);
            if (!retainAppearance) actor.eyes.forget(retired);
            retireCombatTarget(actor,retired);
        }
    }

    /** End combat against this body while keeping a known visible selection.
     * @param actor affected player
     * @param target original NPC incarnation */
    private void retireCombatTarget(Walker actor,Body target) {
        actor.getSpells().forget(target);
        actor.getCombat().end(ticks,target);
        actor.getActions().revoke(body->body==target);
        actor.getTraining().forget(target);
        actor.getWards().removeIf(ward->ward.getSource()==target);
        actor.unlink(target);
    }

    /** Release temporary NPC state. Leave character consumables untouched. */
    private void restoreBoss() {
        clearHostile(patrol);
        attempts.remove(patrol);
        alerted.remove(patrol);
        geometry.getRegions().object(patrol.getPosition(),Perception.DRAGON);
        patrol.resetEncounter(ticks);
        geometry.getRegions().object(patrol.getPosition(),Perception.DRAGON);
        patrol.setBook(new Abilities(10,10,10,10));
        patrol.setDefence(new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,Set.of(),List.of(),0,0));
        for (var actor:walkers.values()) {
            actor.eyes.forget(patrol);
            actor.getCombat().end(ticks,patrol);
            if (actor.getActions().target()==patrol) actor.getActions().cancel();
        }
        recalls.reset();
    }

    /** Default server policy has no player versus player combat. */
    private Combat.Policy policy=new Combat.Policy(point->false,(a,b)->false,false,SettlementProtection.NONE,this::encounterCombat);
    /** Publishes combat status immediately under the simulation lock. */
    private java.util.function.BiConsumer<UUID,UUID> status=(id,session)->{};

    /** @param zone protected points
     * @param allied current party membership
     * @param pvp explicit ruleset switch
     * @param status combat publication */
    public void rules(java.util.function.Predicate<Point> zone,java.util.function.BiPredicate<UUID,UUID> allied,
                      boolean pvp,java.util.function.BiConsumer<UUID,UUID> status) {
        policy=new Combat.Policy(zone,allied,pvp,policy.settlement(),this::encounterCombat);
        this.status=status;
    }

    /** Install the authored settlement geometry before admitting visitors.
     * @param protection trusted closed area for this activation
     * @throws IllegalStateException once the area starts preparing gameplay
     * @throws IllegalArgumentException if it overlaps a hostile NPC placement */
    public void settlementProtection(SettlementProtection protection) {
        if (stock!=null || !walkers.isEmpty()) throw new IllegalStateException("Siedlungsschutz bereits aktiv.");
        java.util.Objects.requireNonNull(protection,"protection");
        if (patrol!=null) patrol.avoidSettlement(protection);
        policy=new Combat.Policy(policy.protectedArea(),policy.allies(),policy.pvp(),protection,this::encounterCombat);
    }

    /** Apply this activation's movement restriction when creating a hostile placement.
     * @param npc actual body with its checked home already set */
    void restrictHostile(Npc npc) { npc.avoidSettlement(policy.settlement()); }

    /** @param point authoritative location
     * @return whether existing or authored protection applies at the point */
    public boolean protectedAt(Point point) { return policy.protectedAt(point); }

    /** End only the hostile relationships crossed by actual accepted placement changes. */
    private void enforceSettlement() {
        if (policy.settlement()==SettlementProtection.NONE) return;
        for (var walker:walkers.values()) enforceSettlement(walker);
        if (patrol!=null) enforceSettlement(patrol);
        for (var resident:residents) enforceSettlement(resident);
    }

    /** @param body actor whose existing relationships may now cross protection */
    private void enforceSettlement(Body body) {
        boolean outside=policy.outsideSettlement(body);
        java.util.function.Predicate<Body> blocked=other->!outside || !policy.outsideSettlement(other);
        if (!outside && body instanceof Walker walker) shelterEscape(walker);
        var target=body.getActions().target();
        body.getActions().revoke(blocked);
        body.getCombat().revoke(ticks,blocked);
        if (body instanceof Npc npc) npc.getThreat().revoke(blocked);
        if (body instanceof Walker walker && walker.getTraining().getWarrior().getCharge()!=null
                && blocked.test(walker.getTraining().getWarrior().getCharge())) walker.stop();
        if (target!=null && body.getActions().target()==null && !body.getActions().busy() && body.getPath().isEmpty())
            body.animate("idle",ticks,false);
    }

    /** @param id verified hero
     * @return whether the player may leave voluntarily */
    public boolean canLeave(UUID id) {
        var actor=walkers.get(id);
        return !encounterRecallBlocked(id) && (!actor.alive() || actor.getCombat().canLeave(ticks));
    }

    /** @param id authenticated participant
     * @return living and still fighting or recovering */
    public boolean retained(UUID id) {
        var w=walkers.get(id);
        return encounterRecallBlocked(id) || w.alive() && w.getCombat().session()!=null;
    }

    /** @param actor attacker or recipient
     * @param opponent one active opponent */
    private void engage(Body actor,Body opponent) {
        if (!policy.settlementAllows(actor,opponent)) return;
        actor.getCombat().engage(ticks,opponent);
        if (actor.getHero()!=null) status.accept(actor.getHero(),actor.getCombat().session());
    }

    /** @param id currently admitted participant @return numeric portable aftermath without active targets */
    public CombatAftermath combatAftermath(UUID id) { return walkers.get(id).getCombat().aftermath(ticks); }

    /** @param id confirmed destination recipient @param aftermath portably confirmed combat timers */
    public void arrivedWithAftermath(UUID id,CombatAftermath aftermath) {
        var walker=walkers.get(id);
        walker.getCombat().arrive(ticks,aftermath);
        status.accept(id,walker.getCombat().session());
    }

    /** @param aftermath numeric combat status on the departure tick
     * @param personal applied effects that resume in the destination simulation */
    public record DepartureCombat(CombatAftermath aftermath,PersonalEffects personal) {}

    /** Timers that belong to a watched target, aura emitter or area ability. */
    private static final Set<String> SPATIAL_EFFECTS=Set.of("Abfangen","Schwachstelle erkennen","Waldläufermarke",
            "Urteilsmarke","Ruf","Schlachtruf","Verteidigungsruf","Durchhalteruf");

    /** JSON transfer limit for one already bounded character state. */
    private static final int PERSONAL_EFFECT_CHAR_LIMIT=256*1024;
    /** Bound durable collections before installing them in the simulation. */
    private static final int PERSONAL_EFFECT_LIMIT=256;

    /**
     * Portable committed effects. Durations and pulse offsets are measured in remaining 50 ms simulation steps.
     * The persisted wrapper contains {@code version:1} and an {@code effects} object with these fields.
     * @param active remaining personal timed effects by their existing action name
     * @param wounds previously applied damage pulses with fixed potency and no source body reference
     * @param wards remaining absorption capacities
     * @param renewals previously applied healing pulses
     * @param breaths outstanding pulses of the warrior's own recovery
     * @param nextBreath next recovery pulse offset
     */
    public record PersonalEffects(Map<String,Long> active,List<ArrivalWound> wounds,List<ArrivalWard> wards,
                                  List<ArrivalRenewal> renewals,int breaths,long nextBreath) {
        /** Strict codec for the durable paid-transfer receipt. */
        private static final JsonMapper JSON=JsonMapper.builder().disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

        /** Freeze collections before the simulation changes or the receipt reaches storage. */
        public PersonalEffects {
            active=java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(active));
            wounds=List.copyOf(wounds);
            wards=List.copyOf(wards);
            renewals=List.copyOf(renewals);
        }

        /** Apply durable input limits only at the paid receipt boundary. */
        private void validatePortable() {
            if (active.size()>PERSONAL_EFFECT_LIMIT || wounds.size()>PERSONAL_EFFECT_LIMIT
                    || wards.size()>PERSONAL_EFFECT_LIMIT || renewals.size()>PERSONAL_EFFECT_LIMIT
                    || !effectCount(breaths,true) || !effectSteps(nextBreath,true))
                throw new IllegalArgumentException("Ungültiger persönlicher Reiseeffekt.");
            active.forEach((key,remaining)->{
                if (!effectName(key) || remaining==null || SPATIAL_EFFECTS.contains(key) || !effectSteps(remaining,false))
                    throw new IllegalArgumentException("Ungültiger persönlicher Effektzeitraum.");
            });
            wounds.forEach(ArrivalWound::validatePortable);
            wards.forEach(ArrivalWard::validatePortable);
            renewals.forEach(ArrivalRenewal::validatePortable);
        }

        /** @return whether the receipt can omit this payload */
        public boolean empty() {
            return active.isEmpty() && wounds.isEmpty() && wards.isEmpty() && renewals.isEmpty() && breaths==0;
        }

        /** @return versioned JSON stored privately with a paid departure */
        public String encode() {
            validatePortable();
            try {
                var encoded=JSON.writeValueAsString(new EncodedEffects(1,this));
                if (encoded.length()>PERSONAL_EFFECT_CHAR_LIMIT) throw new IllegalArgumentException("Zu viele persönliche Reiseeffekte.");
                return encoded;
            } catch (JsonProcessingException malformed) {
                throw new IllegalArgumentException("Persönliche Reiseeffekte konnten nicht gespeichert werden.",malformed);
            }
        }

        /** @param encoded private versioned payload @return exact committed effects with unadvanced simulation offsets
         * @throws IllegalArgumentException for unknown or invalid receipt data */
        public static PersonalEffects decode(String encoded) {
            if (encoded==null || encoded.length()>PERSONAL_EFFECT_CHAR_LIMIT)
                throw new IllegalArgumentException("Ungültiger Umfang persönlicher Reiseeffekte.");
            try {
                var result=JSON.readValue(encoded,EncodedEffects.class);
                if (result==null || result.version!=1 || result.effects==null)
                    throw new IllegalArgumentException("Unbekannte Fassung persönlicher Reiseeffekte.");
                result.effects.validatePortable();
                return result.effects;
            } catch (JsonProcessingException malformed) {
                throw new IllegalArgumentException("Ungültige persönliche Reiseeffekte.",malformed);
            }
        }
    }

    /** @param version persisted payload format @param effects independent personal effect clocks */
    private record EncodedEffects(int version,PersonalEffects effects) {}

    /** @param id verified source visitor @return side-effect-free snapshot for a proposed paid departure */
    public PersonalEffects personalEffects(UUID id) {
        var walker=walkers.get(id);
        var active=new HashMap<String,Long>();
        walker.getTraining().effects((effect,end)->{
            if (end>ticks && !SPATIAL_EFFECTS.contains(effect)) active.put(effect,end-ticks);
        });
        var applied=wounds.stream().filter(wound->wound.enemy==walker)
                .map(wound->new ArrivalWound(wound.pulse,wound.left,Math.max(0,wound.due-ticks),wound.period)).toList();
        var wards=walker.getWards().stream().filter(ward->ward.getEnd()>ticks && ward.getLeft()>0)
                .map(ward->new ArrivalWard(ward.getPriority(),ward.getEnd()-ticks,ward.getTypes(),ward.getLeft())).toList();
        var renewals=blessings.stream().filter(blessing->blessing.target==walker)
                .map(blessing->new ArrivalRenewal(blessing.personalPower?blessing.power:Damage.scale(blessing.power,blessing.owner.getPower()),
                        blessing.remaining,Math.max(0,blessing.due-ticks))).toList();
        var warrior=walker.getTraining().getWarrior();
        return new PersonalEffects(active,applied,wards,renewals,warrior.getPulses(),Math.max(0,warrior.getPulse()-ticks));
    }

    /** Capture personal active effects and conclude local preparations after confirmed travel.
     * @param id source visitor while still controlled by this world
     * @param voluntary whether this confirmed departure abandons active participation
     * @return data to install on the new incarnation */
    public DepartureCombat finishDeparture(UUID id,boolean voluntary) {
        var departure=new DepartureCombat(combatAftermath(id),personalEffects(id));
        if (voluntary) abandon(id);
        stop(id);
        return departure;
    }

    /** Restore the confirmed visitor's personal state after installation in the new world.
     * @param id confirmed destination visitor
     * @param departure source-state snapshot without source body references */
    public void arrivedFromFlight(UUID id,DepartureCombat departure) {
        arrivedWithAftermath(id,departure.aftermath);
        arrivedWithPersonalEffects(id,departure.personal);
    }

    /** Restore personal effects on their own simulation clock, independently of any elapsed combat aftermath.
     * @param id confirmed destination visitor
     * @param effects immutable state after a confirmed departure */
    public void arrivedWithPersonalEffects(UUID id,PersonalEffects effects) {
        var walker=walkers.get(id);
        effects.active.forEach((name,remaining)->walker.getTraining().restore(name,ticks+remaining));
        for (var wound:effects.wounds)
            wounds.add(new Wound(null,walker,wound.pulse,wound.left,ticks+wound.due,wound.period));
        for (var ward:effects.wards) {
            var carried=Settlement.Ward.restore(walker,ward.priority,ticks+ward.remaining,ward.types,ward.left);
            walker.getWards().add(carried);
        }
        for (var renewal:effects.renewals)
            blessings.add(new Blessing(walker,walker,null,renewal.power,renewal.left,ticks+renewal.due,true));
        walker.setRescue(walker.getTraining().has("Rettungsgebet",ticks));
        walker.getTraining().getWarrior().setPulses(effects.breaths);
        walker.getTraining().getWarrior().setPulse(ticks+effects.nextBreath);
    }

    /** @param value effect or damage type identifier @return whether it is representable in a receipt */
    private static boolean effectName(String value) { return value!=null && !value.isBlank() && value.length()<=128; }

    /** @param remaining remaining simulation steps @param zero whether an immediately due pulse is possible
     * @return whether the timer is in the simulation's representable interval */
    private static boolean effectSteps(long remaining,boolean zero) {
        return remaining>=(zero?0:1) && remaining<=Integer.MAX_VALUE;
    }

    /** @param count pulses remaining @param zero whether no pulses is an idle state @return whether the count fits */
    private static boolean effectCount(int count,boolean zero) {
        return count>=(zero?0:1) && count<=PERSONAL_EFFECT_LIMIT;
    }

    /** @param pulse original fixed potency and attribution @param left pulses remaining
     * @param due source-relative next pulse @param period interval in steps */
    private record ArrivalWound(AppliedPulse pulse,int left,long due,int period) {
        /** Validate previously committed damage on the durable boundary. */
        private void validatePortable() {
            if (pulse==null || !effectName(pulse.type) || pulse.power<0 || pulse.power>Integer.MAX_VALUE*10L
                    || pulse.level<1 || pulse.factor<0 || pulse.factor>100*Damage.ONE
                    || !effectCount(left,false) || !effectSteps(due,true) || period<=0)
                throw new IllegalArgumentException("Ungültige übertragene Verletzung.");
        }
    }

    /** @param priority absorption group @param remaining remaining life in steps
     * @param types absorbed damage categories @param left unchanged remaining capacity */
    private record ArrivalWard(int priority,long remaining,Set<String> types,long left) {
        /** Stabilize category order in the receipt. */
        ArrivalWard { types=java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(types)); }

        /** Validate the absorption balance on the durable boundary. */
        private void validatePortable() {
            if (!effectSteps(remaining,false) || left<=0 || left>(long)Integer.MAX_VALUE*Damage.ONE
                    || types.size()>PERSONAL_EFFECT_LIMIT || types.stream().anyMatch(type->!effectName(type)))
                throw new IllegalArgumentException("Ungültiger übertragener Schild.");
        }
    }

    /** @param power fixed effective restoration @param left pulses remaining @param due source-relative next pulse */
    private record ArrivalRenewal(long power,int left,long due) {
        /** Validate the scheduled personal renewal on the durable boundary. */
        private void validatePortable() {
            if (power<0 || power>Integer.MAX_VALUE*10L || !effectCount(left,false) || !effectSteps(due,true))
                throw new IllegalArgumentException("Ungültige übertragene Erneuerung.");
        }
    }

    /** Only active NPCs need combat decisions. */
    private final Set<Npc> alerted=new java.util.LinkedHashSet<>();

    /** Shared step resolution. */
    @lombok.Getter
    private final Settlement health=new Settlement();
    /** Step-local credited effects for combat systems. */
    List<Settlement.Credit> credits=List.of();

    /** @return step-local credited effects for combat systems */
    public List<Settlement.Credit> credits() { return credits; }

    /** Optional scripted generator for isolated balance tests. */
    @lombok.Getter @lombok.Setter
    private java.util.random.RandomGenerator rolls;
    /** Stable per-operation streams owned by this writer. */
    private Draws draws=new Draws(new java.util.Random().nextLong());

    /** Select a stream without using the current worker or unrelated actions.
     * @param source acting body
     * @param target affected body or null for a field
     * @param purpose mechanic
     * @return random draws scoped to this occurrence */
    private java.util.random.RandomGenerator draw(Body source,Body target,String purpose) {
        return rolls!=null?rolls:draws.forAction(ticks,source,target,purpose);
    }

    /** @param source original attacker @param target original defender
     * @param attack damage profile @param defence current defences @param purpose replay key
     * @param modifier existing incoming modifiers @return value after damage and defence resolution
     */
    private Damage.Hit damage(Body source,Body target,Damage.Attack attack,Damage.Defence defence,String purpose,
                              Damage.Incoming modifier) {
        return damage(source,target,attack,defence,purpose,Damage.ONE,modifier);
    }

    /** @param source original attacker @param target original defender
     * @param attack damage profile @param defence current defences @param purpose replay key
     * @param budget factor for the weapon base @param modifier existing incoming modifiers
     * @return result with one outgoing level factor before any defence calculation
     */
    private Damage.Hit damage(Body source,Body target,Damage.Attack attack,Damage.Defence defence,String purpose,
                              int budget,Damage.Incoming modifier) {
        return damage(source,target,attack,defence,purpose,budget,Damage.ONE,modifier);
    }

    /** @param source original attacker @param target original defender
     * @param attack approved attack @param defence current defences @param purpose replay key
     * @param budget factor for the weapon base @param allocation this target's share of a single hit budget
     * @param modifier existing incoming modifiers @return result after the shared outgoing and target-specific factors */
    private Damage.Hit damage(Body source,Body target,Damage.Attack attack,Damage.Defence defence,String purpose,
                              int budget,int allocation,Damage.Incoming modifier) {
        boolean ordinary=source instanceof ResidentNpc || target instanceof ResidentNpc;
        int levels=combatLevels!=null && ordinary
                ?combatLevels.basisPoints(Math.max(1,source.combatLevel()),Math.max(1,target.combatLevel())):Damage.ONE;
        int outgoing=source instanceof ResidentNpc resident
                ?Math.toIntExact(Damage.scale(levels,resident.getCombatStats().damageBasisPoints())):levels;
        return Damage.resolve(attack,defence,draw(source,target,purpose),budget,
                Math.toIntExact(Damage.scale(outgoing,allocation)),modifier);
    }

    /**
     * Select a deterministic combat stream when constructing a replay.
     * @param seed recorded initial value
     * @throws IllegalStateException once play has started
     */
    public void seed(long seed) {
        if (ticks!=0) throw new IllegalStateException("Simulation läuft.");
        rolls=null;
        draws=new Draws(seed);
    }

    /** Common geometry with private collision data. */
    private final Editions geometry;
    /** Private door terrain is unnecessary on all existing maps without doors. */
    private final boolean hasDoors;
    /** Durable personal openings supplied before entry, kept separate from borrowed sight. */
    private final Map<UUID,Set<String>> personalDoors=new HashMap<>();
    /** Level default, distinct from the current patrol centre, or null without a patrol. */
    private final Point dragonStart;
    /** Persistent map identity. */
    private final String level;
    /** Shared, validated start in the default level. */
    private final Point start;
    /** Authored exact revival point, or null for the existing best-effort level start. */
    private final Point revival;
    /** Optional fixed light, supplied by the server level. */
    private final Point beacon;
    /** The optional patrol shares the simulation clock with players. */
    private Patrol patrol;

    /**
     * Resolves the current incarnation for a scoped group marker.
     * @return hostile identity or null without a dragon, never sent to the client
     */
    public CharacterId dragonId() { return patrol==null?null:patrol.getCharacter().getId(); }
    /** Membership follows authoritative positions only. */
    private final SpatialIndex<UUID> members;
    /** Candidate bands never grant sight. */
    private final Optics<UUID> signatures;
    /** Observers remain independently searchable by centre. */
    private final SpatialIndex<UUID> observers;

    /** Advance every spatial projection at the same admission boundary.
     * @param id verified inhabitant
     * @param point new centre */
    private void locate(UUID id,Point point) {
        var walker=walkers.get(id);
        walker.eyes.release();
        members.put(id,point);
        observers.put(id,point);
        signatures.put(id,point,walker.optics);
        geometry.getRegions().object(point,walker.optics);
        geometry.getRegions().require(point);
    }

    /** Locate observer centres.
     * @param centre point of interest
     * @param range inclusive search distance
     * @return possible observers, without revealing visibility */
    public List<UUID> observers(Point centre,double range) { return observers.within(centre,range); }

    /** Release the last spatial dependencies of a retiring activation. */
    public void retire() {
        for (var walker:walkers.values()) walker.release();
        residentCorpses.keySet().forEach(this::discardResident);
        residentCorpses.clear();
        for (var slot:population.values()) if (slot.body!=null) discardResident(slot.body);
        population.clear();
        spawnDemand.clear();
        populationAuthorization=-1;
        authorizedResidents=Set.of();
        geometry.getRegions().close();
    }

    /** Players indexed by durable identities, never by login. */
    private final Map<UUID,Walker> walkers = new LinkedHashMap<>();
    /** Admission rank of the last accepted pickup in this activation. */
    private long pickups;
    /** Simulation time in twentieths of a second. */
    private long ticks;

    /** Transactional item storage supplied by the owning server. */
    public interface Store {
        /** @return last committed stock or a freshly persisted initial stock */
        ItemStock load();

        /** @param level stable public identity of the map
         * @return local stock namespace, including the run when applicable */
        default String floor(String level) { return level; }

        /** @param stock simulation state
         * @return durable replacement if the previous commit was uncertain */
        default ItemStock reconcile(ItemStock stock) { return stock; }

        /** @param order verified intention
         * @return existing result or null before first use */
        default InventoryReceipt prior(InventoryOrder order) { return null; }

        /** Reserve a cost before releasing the corresponding attack. Hold through settlement.
         * @return false to retain the preparation and give due work priority on a later turn */
        default boolean reserveCost() { return true; }

        /** Reserve a direct player transfer until delivery on this same visit.
         * @param next proposed stock
         * @param order validated input
         * @param now server UTC milliseconds
         * @param message success notice
         * @param completion confirmed receipt or rejection, invoked only under owner access
         * @return true when the asynchronous writer owns this operation
         * @throws IllegalArgumentException on a stale, reserved or refused piece
         * @throws IllegalStateException on lost authority, a busy actor or full queue */
        default boolean defer(ItemStock next,InventoryOrder order,long now,String message,
                              java.util.function.BiConsumer<InventoryReceipt,String> completion) { return false; }

        /** @param next proposed stock
         * @param order inventory intent
         * @param now server UTC milliseconds
         * @param message success notice
         * @return true only after a new commit
         * @throws IllegalStateException on a pending writer or unavailable storage */
        default boolean transfer(ItemStock next, InventoryOrder order, long now, String message) {
            return commit(next, order.hero(), order.request());
        }

        /** @param stock current or proposed possessions
         * @param owner player or NPC key
         * @return derived carrying capacity */
        default Packing.Limits limits(ItemStock stock,String owner) { return Packing.DEFAULT; }

        /** Permit reuse while stock and base strength match. Movement checks timed equipment separately.
         * @param stock current local stock revision
         * @param owner player identity
         * @return current base strength, or null when the store cannot guarantee stable other inputs */
        default Integer stableStrength(ItemStock stock,UUID owner) { return null; }

        /** @param utc server time
         * @param active current participants */
        default void effects(long utc,Set<UUID> active) {}

        /** @param id departing character */
        default void departed(UUID id) {}

        /** @param id active observer
         * @param base racial eyesight
         * @return effective sight including temporary effects */
        default int vision(UUID id,int base) { return base; }

        /** @param next proposed inventory
         * @param command verified action
         * @return state including acquisition bindings */
        default ItemStock bind(ItemStock next,Command command) { return next; }

        /** @return whether the meadow contains a smith */
        default boolean smith() { return false; }

        /** Check interest before computing private transitions.
         * @param actor subject of a private transition
         * @param kind event type
         * @return true for an active subscription */
        default boolean observes(UUID actor,Class<? extends Events.Fact> kind) { return false; }

        /** Forward a confirmed transition.
         * @param actor local subject
         * @param fact change without private position data */
        default void notice(UUID actor,Events.Fact fact) {}

        /** Select the registered reaction path.
         * @return whether the simulation controls workshop reactions */
        default boolean scriptedSmith() { return false; }

        /** Resolve the local conversation range.
         * @return approved maximum conversation distance */
        default double smithRange() { return 3; }

        /** Bind the new incarnation.
         * @param actor newly published seller */
        default void smithSpawn(UUID actor) {}

        /** Queue a verified trigger.
         * @param actor current seller
         * @param fact confirmed trigger for the next eligible decision */
        default void smithEvent(UUID actor,Events.Fact fact) {}

        /** Supplies the optional merchant loadout without transferring a durable player item.
         * @return fresh templates for this placement, empty for an unarmed smith */
        default List<String> smithGear() { return List.of(); }

        /** @return stationary nonblocking characters supplied by the level */
        default List<Point> residents() { return List.of(); }

        /** @return persistent type versions before loading any references */
        default List<org.jadv.protocol.terrain.Surface> surfaces() { return List.of(); }

        /** @return entire committed editing sequence, oldest first */
        default List<Editions.Revision> revisions() { return List.of(); }

        /** @return persistent patrol override or null for the level default */
        default Point patrolHome() { return null; }

        /**
         * @param next replacement including all vacancies
         * @param owner requesting character or null for scheduled work
         * @param request durable request key or null for scheduled work
         * @return false on a repeated request
         */
        boolean commit(ItemStock next,UUID owner,String request);

        /**
         * @param owner private account
         * @param hero verified character being removed
         * @param next replacement without that character’s possessions
         */
        void delete(UUID owner,UUID hero,ItemStock next);
    }

    /** Last committed state, loaded on first entry. */
    private ItemStock stock;
    /** Stock version used to derive the next floor expiry. */
    private ItemStock scheduled;
    /** First pending ground expiration. */
    private long expireAt=Long.MAX_VALUE;
    /** Source of absolute refill deadlines. */
    private final Clock clock;
    /** Durable transaction service. */
    private final Store store;

    /**
     * @param clock real or controlled UTC clock
     * @param store transaction service
     */
    public Party(Clock clock,Store store) {
        this(clock,store,LevelDefinition.meadow(ItemSpawn.defaults()));
    }

    /**
     * @param clock simulation clock
     * @param store inventory authority
     * @param meadow small reference profile
     */
    public Party(Clock clock,Store store,LevelDefinition meadow) {
        this(clock,store,meadow.id(),meadow.collisionMap(),meadow.starts().get("Robin"),meadow.starts().get("Drache"));
    }

    /**
     * @param clock time for refill deadlines
     * @param store inventory repository
     * @param level persistent level key
     * @param geometry server terrain
     * @param start default spawn
     * @param dragon patrol centre, or null for a level without the reference patrol
     */
    public Party(Clock clock,Store store,String level,Terrain geometry,Point start,Point dragon) {
        this(clock,store,level,geometry,start,dragon,null);
    }

    /**
     * @param clock world clock
     * @param store transactional stock
     * @param level persistent key
     * @param geometry server map
     * @param start default arrival
     * @param dragon patrol centre, or null for a level without the reference patrol
     * @param beacon optional fixed light
     */
    public Party(Clock clock,Store store,String level,Terrain geometry,Point start,Point dragon,Point beacon) {
        this(clock,store,level,geometry,start,dragon,beacon,null);
    }

    /** @param clock world clock
     * @param store transactional stock
     * @param level persistent key
     * @param geometry server map
     * @param start default arrival
     * @param dragon optional patrol centre
     * @param beacon optional fixed light
     * @param revival exact authored revival point, when configured */
    public Party(Clock clock,Store store,String level,Terrain geometry,Point start,Point dragon,Point beacon,Point revival) {
        this.beacon=beacon;
        this.revival=revival;
        this.geometry=new Editions(geometry);
        hasDoors=geometry.edges().stream().anyMatch(DoorTerrain::door);
        this.dragonStart=dragon;
        this.level=level;
        this.start=start;
        this.patrol=dragon==null?null:new Patrol(this.geometry,dragon);
        int width=geometry.width(),height=geometry.height();
        triggers=new Triggers(width,height);
        inhabitants=new SpatialIndex<>(width,height,32);
        members=new SpatialIndex<>(width,height,32);
        observers=new SpatialIndex<>(width,height,32);
        signatures=new Optics<>(width,height,32);
        groundIndex=new SpatialIndex<>(width,height,32);
        this.clock=clock;
        this.store=store;
    }

    /**
     * Builds terrain, stock and actor indexes before publication to an admission route.
     * @throws IllegalStateException on inconsistent or unavailable storage
     */
    public void prepare() {
        load();
        refill();
    }

    /**
     * Drops private item references without a database read during a transfer.
     * @param id departing visitor
     */
    public void forgetInventory(UUID id) {
        if (stock!=null) {
            var keep=new LinkedHashMap<>(stock.pieces());
            if (keep.values().removeIf(item->id.toString().equals(item.owner())))
                publishStock(new ItemStock(stock.spawns(),keep,stock.vacant()));
        }
        scheduled=null;
    }

    /** Builds a fresh temporary kit and equips both ordinary hand slots before publication. */
    private void armSmith() {
        smith.onAbandon(this::startReturn);
        smithPhase=0;
        called=false;
        smith.provision(store.smithGear(),store.scriptedSmith());
        for (var item:smith.equipment().pieces().values())
            if (item.typeId().equals("sword") || item.typeId().equals("shield")) equipSmith(item);
        store.smithSpawn(smithId().value());
    }

    /**
     * Uses the same final carrying checks as a player change.
     * @param piece selected transient weapon
     * @return strength after complete validation
     * @throws IllegalArgumentException on an illegal proposal
     */
    private int equipSmith(ItemInstance piece) {
        var owner=smith.getCharacter().getId();
        var current=smith.equipment();
        var proposal=smith.getCharacter().equip(current,piece,store.limits(current,piece.owner()),smith.getCombat().session()!=null);
        var limits=store.limits(proposal,piece.owner());
        Packing.verify(current,proposal,piece.owner(),limits);
        smith.accept(owner,current,proposal);
        geometry.getRegions().object(smith.getPosition(),GUARD);
        return limits.strength();
    }

    /** Load on first use, after the database has completed its migrations. */
    private void load() {
        if (stock!=null) {
            preparePopulation();
            return;
        }
        for (var surface:store.surfaces()) geometry.register(surface);
        for (var revision:store.revisions()) geometry.publish(revision);
        var home=store.patrolHome();
        if (home!=null && patrol!=null) patrol.relocate(home,ticks);
        publishStock(store.load());
        if (stock!=null) for (var item:stock.pieces().values()) {
            var floor=Custody.floor(item);
            if (floor!=null && !level.equals(floor.level())) throw new IllegalStateException("Falscher Bodenort");
        }
        if (store.smith()) {
            smith=new Npc(geometry,Game.SMITH,new Point(15.5,15),.3,new GameCharacter.PlacementId("smith"));
            armSmith();
            residents.add(smith);
            admit(smith);
            farmer=new Npc(geometry,Game.FARMER,new Point(18.5,16),.3,new GameCharacter.PlacementId("farmer"));
            residents.add(farmer);
            admit(farmer);
        }
        for (var point:store.residents()) {
            var npc=new Npc(geometry,"Wache · "+residents.size(),point,.3);
            npc.onAbandon(this::startReturn);
            residents.add(npc);
            admit(npc);
        }
        preparePopulation();
    }

    /** @param hero verified active character
     * @param id item to drop
     * @param consent verified warning
     * @return proposal at an unobstructed nearby position, for one guarded commit */
    public ItemStock drop(UUID hero,String id,Custody.Consent consent) {
        var w=walkers.get(hero);
        if (w==null || level.isBlank()) throw new IllegalArgumentException("Kein Ablageort");
        var navigation=w.navigation(List.of());
        for (int i=0;i<8;i++) {
            double angle=Math.PI*i/4;
            var point=new Point(w.getPosition().x()+Math.cos(angle),w.getPosition().y()+Math.sin(angle));
            if (!navigation.canMove(w.getPosition(),point)
                    || !new Navigation(geometry.newInstance(),0,List.of()).canMove(point,point)
                    || stock.pieces().values().stream()
                    .anyMatch(p->p.position()!=null && Navigation.distance(p.position(),point)<.4)) continue;
            return Custody.drop(stock,hero,id,consent,store.floor(level),point,clock.millis());
        }
        throw new IllegalArgumentException("Kein freier Ablageort");
    }

    /** Handle downtime and empty instances using the same clock. */
    private void refill() {
        publishStock(store.reconcile(stock));
        if (scheduled!=stock) {
            scheduled=stock;
            expireAt=Custody.earliest(stock.pieces());
        }
        long now=clock.millis();
        var next=(now>=expireAt ? stock.expire(now) : stock).replenish(now);
        if (next!=stock && store.commit(next,null,null)) publishStock(next);
    }

    /**
     * @param level stable level key
     * @param point last position in metres
     */
    public record Location(String level,Point point) {}

    /**
     * @param hero verified identity
     * @param race catalogue attributes
     * @param saved previous location, absent on first entry
     * @throws ChunkMap.Unavailable when landing must be retried after loading
     * @throws IllegalStateException on duplicate entry or unavailable placement
     */
    public void enter(Hero hero,Race race,Location saved) {
        enter(hero,race,saved,Map.of());
    }

    /**
     * @param hero verified character
     * @param race catalogue attributes
     * @param saved stored location
     * @param memory personal fixed terrain for this instance
     * @throws ChunkMap.Unavailable when landing must be retried after loading
     * @throws IllegalStateException on duplicate entry or unavailable placement
     */
    public void enter(Hero hero,Race race,Location saved,Map<Integer,String> memory) {
        enter(hero,race,saved,new Knowledge(memory));
    }

    /** @param id verified hero
     * @return authoritative movement and sight terrain of this visitor */
    private Terrain terrainFor(UUID id) {
        if (!hasDoors) return geometry;
        var terrain=new DoorTerrain(geometry);
        personalDoors.getOrDefault(id,Set.of()).forEach(terrain::openDoor);
        return terrain;
    }

    /** @param id verified visitor
     * @param point authoritative portal location
     * @param reach permitted metres from the portal
     * @return true on an unobstructed approach */
    public boolean portalReachable(UUID id,Point point,double reach) {
        var actor=walkers.get(id);
        return actor!=null && actor.alive()
                && new Navigation(actor.getGeometry(),0,List.of()).reached(actor.getPosition(),point,reach);
    }

    /** @param id verified visitor
     * @param door exact published placement
     * @return whether the visitor already has the confirmed open geometry */
    public boolean doorIsOpen(UUID id,String door) {
        var actor=walkers.get(id);
        return actor!=null && actor.getGeometry().edges().stream().anyMatch(edge->door.equals(edge.id())
                && DoorTerrain.door(edge) && !edge.blocksMovement() && !edge.blocksSight());
    }

    /** @param id verified viewer
     * @param edge stable door reference
     * @return whether the viewer personally sees a reachable door boundary */
    public boolean doorReachable(UUID id,org.jadv.protocol.terrain.FieldEdge edge) {
        var actor=walkers.get(id);
        if (actor==null || !actor.alive()) return false;
        return actor.eyes.sight().strength()>0 && Navigation.doorReachable(actor.getGeometry(),actor.getPosition(),edge);
    }

    /** @param id owner or null for a common restoration
     * @param key stable door placement
     * @param shared publish the opening to every visitor of this activation */
    public void doorOpened(UUID id,String key,boolean shared) {
        if (shared) {
            geometry.openDoor(key);
            walkers.values().forEach(this::doorChanged);
        } else {
            personalDoors.computeIfAbsent(id,ignored->new HashSet<>()).add(key);
            var actor=walkers.get(id);
            if (actor!=null && actor.getGeometry() instanceof DoorTerrain terrain) {
                terrain.openDoor(key);
                doorChanged(actor);
            }
        }
    }

    /** Drop observation proofs recorded against a different personal opening.
     * @param actor affected viewer */
    private void doorChanged(Walker actor) {
        actor.floor=null;
        actor.audience.clear();
        actor.sharing.clear();
        actor.eyes.release();
        actor.knowledge.observe(actor.getGeometry(),actor.getPosition(),actor.eyes.sight());
    }

    /** @param id verified actor
     * @param request original user action after door transaction confirms */
    public void doorConfirmed(UUID id,String request) {
        var actor=walkers.get(id);
        actor.notice="Tür geöffnet";
        actor.reply=request;
    }

    /** Verify a landing against the same geometry used by actual entry.
     * @param race traveller dimensions
     * @param saved intended location or null for the starting point
     * @return safe placement
     * @throws ChunkMap.Unavailable if the landing must be retried after loading
     * @throws IllegalStateException if no placement exists */
    public Point landing(Race race,Location saved) {
        return landing(race,saved,geometry);
    }

    /** @param race traveller dimensions
     * @param saved intended location or null
     * @param terrain actual personal door view
     * @return safe placement */
    private Point landing(Race race,Location saved,Terrain terrain) {
        double radius=race.radiusCm()/100.0;
        var planner = new Navigation(terrain,radius,blockingPatrol() ? List.of(
                new org.jadv.protocol.terrain.Obstacle("npc",patrol.getPosition().x(),patrol.getPosition().y(),patrol.getRadius())) : List.of());
        Point origin = saved==null || !level.equals(saved.level()) ? start : saved.point();
        if (!Double.isFinite(origin.x()) || !Double.isFinite(origin.y())) origin=start;
        Point spawn;
        try {
            spawn=planner.freeSpawn(origin);
        } catch (ChunkMap.Unavailable pending) {
            throw pending;
        } catch (IllegalStateException unavailable) {
            spawn=planner.freeSpawn(start);
        }
        return spawn;
    }

    /** A living NPC occupies a permitted exact arrival. The admission caller can retry. */
    public static final class StartOccupied extends IllegalArgumentException {
        /** Explain why the character could not enter after the admission window elapsed. */
        public StartOccupied() { super("Ein Bewohner blockiert den Eintrittspunkt."); }
    }

    /**
     * Checks an authored arrival before claiming a durable visit. Player bodies may overlap here.
     * @param race traveller dimensions
     * @param point exact world position
     * @throws StartOccupied when a living NPC overlaps the point
     */
    public void requireAuthoredStart(Race race,Point point) {
        if (point==null || !Navigation.supportsPlacement(geometry,point,race.radiusCm()/100.0))
            throw new IllegalArgumentException("Startpunkt nicht begehbar.");
        if (occupiedArrival(race.radiusCm()/100.0,point)) throw new StartOccupied();
    }

    /** @param race traveller dimensions
     * @param point exact world position
     * @return whether the saved or named point can currently admit this body */
    public boolean authoredLanding(Race race,Point point) {
        return point!=null && Navigation.supportsPlacement(geometry,point,race.radiusCm()/100.0)
                && !occupiedArrival(race.radiusCm()/100.0,point);
    }

    /** @param radius traveller footprint
     * @param point exact world position
     * @return whether any living non-player body overlaps the proposed footprint */
    private boolean occupiedArrival(double radius,Point point) {
        return overlapsArrival(patrol,point,radius)
                || residents.stream().anyMatch(npc->overlapsArrival(npc,point,radius));
    }

    /** @param npc candidate body, if present
     * @param point exact world position
     * @param radius entrant footprint
     * @return true for an overlapping living body */
    private static boolean overlapsArrival(Npc npc,Point point,double radius) {
        return npc!=null && npc.alive() && Navigation.distance(npc.getPosition(),point)<npc.getRadius()+radius;
    }

    /**
     * Accepts exclusive ownership of the arriving character's exploration.
     * @param hero verified identity
     * @param race catalogue attributes
     * @param saved saved position or null
     * @param memory private pages for exactly one stay
     * @throws ChunkMap.Unavailable when landing must be retried after loading
     * @throws IllegalStateException on duplicate entry or unavailable placement
     * @throws IllegalArgumentException on a locked encounter
     */
    public void enter(Hero hero,Race race,Location saved,Knowledge memory) {
        enter(hero,race,saved,memory,null);
    }

    /**
     * Accepts a visitor and an optional authored orientation for initial entry.
     * @param hero verified identity
     * @param race catalogue attributes
     * @param saved saved or expressly selected position
     * @param memory private pages for exactly one stay
     * @param facing authored heading in degrees, or null to use the normal default
     * @throws IllegalArgumentException on an invalid heading or locked encounter
     */
    public void enter(Hero hero,Race race,Location saved,Knowledge memory,Double facing) {
        enter(hero,race,saved,memory,facing,false);
    }

    /** Attach a visitor at the exact position already checked in the same exclusive turn.
     * @param hero verified identity
     * @param race catalogue attributes
     * @param saved approved position in the current level
     * @param memory private exploration
     * @param facing optional heading
     */
    public void enterAuthored(Hero hero,Race race,Location saved,Knowledge memory,Double facing) {
        if (saved==null || !level.equals(saved.level())) throw new IllegalArgumentException("Gebiet stimmt nicht überein.");
        enter(hero,race,saved,memory,facing,true);
    }

    /** @param hero verified identity
     * @param race catalogue attributes
     * @param saved desired position
     * @param memory private exploration
     * @param facing optional heading
     * @param exact whether admission already reserved the precise position */
    private void enter(Hero hero,Race race,Location saved,Knowledge memory,Double facing,boolean exact) {
        if (facing!=null && (!Double.isFinite(facing) || facing<0 || facing>=360)) {
            throw new IllegalArgumentException("Ungültige Blickrichtung.");
        }
        if (sealed()) throw new IllegalArgumentException("Gebiet gesperrt.");
        if (walkers.containsKey(hero.id())) throw new IllegalStateException("Figur bereits aktiv.");
        load();
        refill();
        double radius = race.radiusCm()/100.0;
        var spawn=exact?saved.point():landing(race,saved,terrainFor(hero.id()));
        if (encounterEntryBlocked(hero.id(),spawn,radius,false)) throw new IllegalArgumentException("Gebiet gesperrt.");
        var walker = new Walker(hero,spawn,radius,race,memory);
        if (facing!=null) walker.setHeading(facing);
        if (!hero.vocation().isBlank()) walker.family=Gear.Profession.valueOf(org.jadv.protocol.model.Vocation.require(hero.vocation()).family());
        try { memory.observe(walker.getGeometry(),spawn,walker.eyes.sight()); }
        catch (RuntimeException failed) {
            memory.release();
            throw failed;
        }
        walkers.put(hero.id(),walker);
        locate(hero.id(),spawn);
        joined(hero.id(),team.apply(hero.id()));
    }

    /**
     * @param owner verified account
     * @param hero confirmed character
     */
    public void delete(UUID owner,UUID hero) {
        if (walkers.containsKey(hero)) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
        load();
        reconcile();
        var remaining=new LinkedHashMap<>(stock.pieces());
        remaining.values().removeIf(item -> hero.toString().equals(item.owner()));
        var next=new ItemStock(stock.spawns(),remaining,stock.vacant());
        store.delete(owner,hero,next);
        publishStock(next);
    }

    /**
     * Keeps a disputed revival reserved even after the last connection was interrupted.
     * @return whether the simulation must reconcile a pending life transition
     */
    public boolean pendingRevival() { return pendingRevival!=null; }

    /**
     * Counts resident exploration without refreshing observations or reading evicted pages.
     * @return total across both controlling visitors and provisional arrivals
     */
    public int residentPages() {
        return walkers.values().stream().mapToInt(w->w.knowledge.resident()).sum();
    }

    /** @return visitor count without allocating a checkpoint */
    public int population() { return walkers.size(); }

    /** @param id character to check
     * @return whether this world currently controls the actor */
    public boolean present(UUID id) { return walkers.containsKey(id); }

    /** @param id character released for a local journey */
    public void detach(UUID id) {
        withdrawService(id);
        var gone=walkers.remove(id);
        gone.stop();
        status.accept(id,null);
        for (var npc:alerted) {
            npc.getThreat().forget(gone);
            if (npc instanceof ResidentNpc) npc.getCombat().end(ticks,gone);
        }
        gone.getTraining().getWarrior().withdraw();
        radiating.remove(gone);
        var bond=gone.getTraining().getPaladin().getBond();
        if (bond!=null) bond.unlink(gone);
        gone.getSpells().cancel();
        removeSpirit(gone);
        wounds.removeIf(wound->wound.enemy==gone);
        wounds.replaceAll(wound->wound.owner!=null && wound.owner.responsible()==gone
                ?new Wound(null,wound.enemy,wound.pulse,wound.left,wound.due,wound.period):wound);
        flames.removeIf(flame->flame.caster==gone);
        blessings.removeIf(blessing->blessing.target==gone || blessing.owner==gone && !(blessing.target instanceof Walker));
        blessings.replaceAll(blessing->blessing.owner==gone
                ?new Blessing((Walker)blessing.target,blessing.target,null,Damage.scale(blessing.power,gone.getPower()),
                        blessing.remaining,blessing.due,true):blessing);
        shelterEscapes.remove(id);
        forgetTarget(gone);
        if (patrol!=null) patrol.getCombat().end(ticks,gone);
        if (smith!=null) smith.getCombat().end(ticks,gone);
        if (smith!=null) smith.getCharacter().withdraw(id);
        watching.remove(id);
        fighting.remove(id);
        members.remove(id);
        signatures.remove(id);
        observers.remove(id);
        gone.release();
        gone.knowledge.release();
        geometry.getRegions().object(gone.getPosition(),gone.optics);
    }

    /**
     * Publish membership after a confirmed arrival or before committed removal.
     * Prepared bodies have no right to publish a transition.
     * @param id verified visitor
     * @param present true on takeover, false on departure
     */
    public void membership(UUID id,boolean present) {
        var point=walkers.get(id).getPosition();
        moved(id,present?null:point,present?point:null,true);
    }

    /** @param id verified departing character */
    public void leave(UUID id) {
        store.departed(id);
        detach(id);
    }

    /** @param id disconnected or transferred character */
    public void stop(UUID id) {
        withdrawService(id);
        // A pending revival in this instance must never delay local cancellation.
        var walker=walkers.get(id);
        walker.getSpells().cancel();
        walker.getBook().cancel();
        walker.getActions().cancel();
        walker.stop();
    }

    /** Stop the route at its accepted source position and show the destination refusal privately.
     * @param hero controlling visitor who remained here
     * @param reason verified feedback for the refused transfer */
    public void travelRefused(UUID hero,String reason) {
        var walker=walkers.get(hero);
        if (walker==null) return;
        walker.stop();
        walker.notice=reason;
    }

    /** Stop a refused route and restore its previous accepted source point if the segment is still free.
     * @param hero verified traveller still in the original visit
     * @param prior source point immediately before entering the trigger
     * @param reason verified refusal to display privately */
    public void travelRefused(UUID hero,Point prior,String reason) {
        var walker=walkers.get(hero);
        if (walker==null) return;
        travelRefused(hero,reason);
        if (!walker.alive() || prior==null || prior.equals(walker.getPosition())) return;
        try {
            if (walker.navigation(obstacles(walker)).clearMove(walker.getPosition(),prior)) relocateWalker(walker,prior);
        } catch (ChunkMap.Unavailable pending) { /* The current source position is already confirmed safe. */ }
    }

    /** @param actor current visitor
     * @return authoritative position for permission checks */
    public Point point(UUID actor) { reconcileRevival(); return walkers.get(actor).getPosition(); }

    /** Resolve just one named group member without constructing a private frame.
     * @param viewer current party member
     * @param target other member in this instance
     * @return current location only on personal identification, or null */
    public Point identified(UUID viewer,UUID target) {
        reconcileRevival();
        var self=walkers.get(viewer);
        var other=walkers.get(target);
        return other==self || self.eyes.identifies(self.getGeometry(),self.getPosition(),other,apparent(other,self.getPosition()),ticks)
                ?other.getPosition():null;
    }

    /** Issue a new follow order and discard any prior motion.
     * @param id verified follower
     * @param target freshly permitted point in this world
     * @param gap desired minimum separation in metres
     * @return whether the controller may keep this order active */
    public boolean follow(UUID id,Point target,double gap) {
        var w=walkers.get(id);
        w.getActions().move();
        w.stop();
        w.tracking=true;
        return track(id,target,gap);
    }

    /** Refresh a permitted target without restoring a cancelled order or its wait budget.
     * @param id verified follower
     * @param target freshly permitted point in this world
     * @param gap desired minimum separation in metres
     * @return whether this follow order remains active */
    public boolean track(UUID id,Point target,double gap) {
        var w=walkers.get(id);
        if (!w.tracking) return false;
        if (!w.alive()) { w.stop(); return false; }
        if (Navigation.distance(w.getPosition(),target)<=gap) {
            w.arrive();
            return true;
        }
        if (target.equals(w.getTarget()) && gap==w.followGap && w.travelling()) return true;
        if (w.pending!=null && w.pending.equals(RouteSearch.ahead(w.getPosition(),target))) {
            w.setTarget(target);
            return true;
        }
        if (patrol==null || !patrol.blocks(w) || !patrol.getPosition().equals(w.avoiding)) w.avoiding=null;
        w.prepare(w.avoiding!=null?w.plan():w.chart(),target,gap);
        if (!w.travelling() && w.avoiding!=null && !w.exhausted) {
            w.avoiding=null;
            w.prepare(w.chart(),target,gap);
        }
        if (!w.travelling()) { w.blocked(); return false; }
        w.setTarget(target);
        w.followGap=gap;
        return true;
    }

    /** @return snapshot of all positions for a single checkpoint */
    public Map<UUID,Location> locations() {
        reconcileRevival();
        var result = new LinkedHashMap<UUID,Location>();
        walkers.forEach((id,w) -> result.put(id,new Location(level,w.getPosition())));
        return result;
    }

    /** Identify server-only booking keys before writing a direct inventory command.
     * @param request client request ID
     * @return whether the prefix belongs to a server transaction */
    private static boolean internalRequest(String request) {
        int split=request.indexOf('-');
        return split>0 && switch (request.substring(0,split)) {
            case "swap","cart","forge","job","death","skill","delivery","outfit","claim" -> true;
            default -> false;
        };
    }

    /**
     * @param id verified identity
     * @param command player intention
     */
    public void command(UUID id,Command command) {
        command(id, command, -1);
    }

    /** @param id verified character
     * @param command player intention
     * @param expected private inventory revision or -1 for a legacy client */
    public void command(UUID id, Command command, long expected) {
        command(id,command,expected,null);
    }

    /** Execute with a detached receipt check. The transaction still checks the original key under lock.
     * @param id verified character
     * @param command player intention
     * @param expected private inventory revision or -1
     * @param checked prior receipt, empty for an unused key, null for synchronous storage
     * @throws IllegalArgumentException on an invalid intention */
    public void command(UUID id,Command command,long expected,java.util.Optional<InventoryReceipt> checked) {
        var w = walkers.get(id);
        if (!w.alive()) throw new IllegalArgumentException("Figur ist tot");
        if (w.getTraining().has("Zeitgewinn",ticks)) throw new IllegalArgumentException("Zeitgewinn aktiv");
        if (command.requestId().isBlank() || command.requestId().length()>120 ||
                !Double.isFinite(command.x()) || !Double.isFinite(command.y())) {
            throw new IllegalArgumentException("Ungültige Eingabe.");
        }
        boolean inventory = Set.of("take", "equip", "unequip").contains(command.op());
        if (inventory && internalRequest(command.requestId()))
            throw new IllegalArgumentException("Interne Vorgangs-ID.");
        if (w.pickup != null && command.requestId().equals(w.pickup.requestId())) {
            if (!command.equals(w.pickup) || expected != w.expected)
                throw new IllegalArgumentException("Vorgangs-ID bereits anders verwendet.");
            return;
        }
        if (inventory && w.getTraining().getRogue().getArt()!=null) throw new IllegalArgumentException("Technik vorbereitet");
        if (inventory) {
            var order = new InventoryOrder(id, command.requestId(), command.op(), command.item(), expected);
            try {
                publishStock(store.reconcile(stock));
                var prior = checked==null?store.prior(order):checked.orElse(null);
                if (prior==null && w.delivered!=null && w.delivered.order().request().equals(order.request()))
                    prior=w.delivered;
                if (prior != null) {
                    w.notice = prior.match(order).message();
                    w.reply = order.request();
                    return;
                }
            } catch (IllegalStateException unavailable) {
                w.notice = "Speicher nicht verfügbar. Beleg prüfen.";
                w.reply = order.request();
                return;
            }
        } else if (command.requestId().equals(w.reply)) return;
        String feedback = "";
        switch (command.op()) {
            case "take" -> {
                w.getActions().move();
                w.stop();
                var item=stock.pieces().get(command.item());
                if (item==null || item.position()==null || !view(id).ground().containsKey(command.item())) feedback="Bereits aufgenommen oder außer Sicht";
                else {
                    w.pickup=command;
                    w.rank=++pickups;
                    w.expected=expected;
                    w.setTarget(item.position());
                    w.prepare(w.chart(),w.getTarget(),Game.REACH);
                    collect(id,w);
                    return;
                }
            }
            case "equip","unequip" -> {
                var item=stock.pieces().get(command.item());
                boolean equip="equip".equals(command.op());
                if (item==null || !id.toString().equals(item.owner())) feedback="Gegenstand nicht verfügbar";
                else if (equip && !w.trained(item)) feedback=w.equipmentRefusal(item);
                else if (item.lot()!=null && !item.typeId().equals("arrow") || Craft.inserted(item) || Custody.stored(item)) feedback="Nicht anlegbar";
                else if ((w.getActions().busy() || retained(id)) && !w.committing) {
                    if (!Set.of("main","off","ammo").containsAll(Gear.slots(item))) feedback="Im Kampf gesperrt";
                    else feedback=w.switchWeapon(()->command(id,command,expected,checked));
                }
                else try {
                    var next=equip ? w.character.equip(stock,item,store.limits(stock,item.owner()),false,wearer(w.getHero()))
                            : stock.wear(item,false);
                    feedback=change(next,id,command,expected,equip ? "Angelegt" : "Abgelegt");
                } catch (IllegalArgumentException denied) {
                    feedback=denied.getMessage();
                }
            }
            case "move" -> {
                w.getActions().move();
                var goal = new Point(command.x(),command.y());
                w.stop();
                w.prepare(w.chart(),goal,0);
                if (w.travelling()) {
                    w.setTarget(goal);
                    w.ownMovement=true;
                }
                else if (!w.getPosition().equals(goal)) feedback=w.failure("Ziel nicht erreichbar");
            }
            case "flee" -> {
                if (encounterRecallBlocked(id) || !policy.protectedAt(w.getPosition()))
                    throw new IllegalArgumentException("Flucht nur im Schutzbereich");
                abandon(id);
                stop(id);
                if (patrol!=null) patrol.getThreat().forget(w);
                if (smith!=null) smith.getThreat().forget(w);
                feedback="Geflohen";
            }
            case "passive","defensive" -> w.getCombat().stance(ticks,Combat.Stance.valueOf(command.op().toUpperCase(java.util.Locale.ROOT)));
            case "sprint" -> {
                w.getTraining().getRogue().reveal();
                w.sprint=w.getBook().available("Ausdauer")>0;
                w.gait="run";
            }
            case "fireball","beam","circle","chain","summon" -> {
                var body=command.op().equals("summon")?w:w.resolve(command.item());
                if (body==null) throw new IllegalArgumentException("Ziel nicht freigegeben");
                if (w.getTraining().job().equals("MAGE") || w.getTraining().job().equals("PRIEST") || w.getTraining().job().equals("PALADIN")) throw new IllegalArgumentException("Rang auswählen");
                var spell=switch (command.op()) {
                    case "summon" -> new Spells.Definition("Erlernt/Geist/1","arcane",Spells.Shape.SPIRIT,0,1,200,1,0,0,1,true);
                    case "beam" -> new Spells.Definition("Erlernt/Strahl/1","arcane",Spells.Shape.BOLT,0,10,20,1,25,0,12,true);
                    case "circle" -> new Spells.Definition("Erlernt/Feuerkreis/1","fire",Spells.Shape.CIRCLE,8,1,1,10,25,4,12,true);
                    case "chain" -> new Spells.Definition("Erlernt/Kettenblitz/1","lightning",Spells.Shape.CHAIN,0,1,1,5,25,8,20,true);
                    default -> new Spells.Definition("Erlernt/Feuerball/1","fire",Spells.Shape.BOLT,8,1,1,1,25,0,20,true);
                };
                w.getSpells().start(UUID.fromString(command.requestId()),spell,body,ticks,clock.millis());
                if (body!=w) { offensive(w); engage(w,body); }
                w.spellKey=command.item();
                w.spellShape=spell.shape();
            }
            case "stop" -> {
                w.getActions().cancel();
                w.stop();
            }
            case "cancel" -> {
                if (w.getTraining().getWarrior().getCharge()!=null) w.stop();
                if (w.getTraining().getRogue().getArt()!=null) {
                    w.getTraining().getRogue().setArt(null);
                    w.getBook().cancel();
                }
                w.getSpells().cancel();
                w.getActions().cancel();
                w.animate("idle",ticks,false);
            }
            case "walk","run" -> {
                w.sprint=false;
                w.gait=command.op();
                w.animate(w.gait,ticks,true);
            }
            case "attack","once","block" -> {
                if (w.getTraining().getWarrior().guard()) throw new IllegalArgumentException("Deckung aktiv");
                if (w.getSpells().active() || w.getSpells().recovering(ticks)) throw new IllegalArgumentException("Zauber läuft");
                if (!command.op().equals("block") && command.item()!=null && !command.item().isBlank()) {
                    Body body=w.resolve(command.item());
                    var ordinary=w.ordinaryWeapon();
                    if (body==null) feedback="Ziel nicht freigegeben";
                    else if (ordinary.weapon()==null) feedback=ordinary.refusal();
                    else if (!w.getActions().request(ticks,new Actions.Order(body,Long.parseLong(command.item()),command.op().equals("attack"))))
                        feedback="Noch nicht bereit";
                    else {
                        w.getTraining().getRogue().reveal();
                        offensive(w);
                        w.pickup=null;
                        w.strike(id,true,ordinary);
                    }
                } else {
                    w.animate(command.op(),ticks,true);
                    w.gestureUntil=ticks+14;
                    w.log(command.op().equals("block")?"Block":"Angriff");
                }
            }
            default -> throw new IllegalArgumentException("Unbekannte Aktion.");
        }
        if (feedback!=null) {
            w.notice=feedback;
            w.reply=command.requestId();
        }
    }

    /**
     * @param next complete candidate
     * @param id verified owner
     * @param command original intention
     * @param expected private inventory revision
     * @param notice success text
     * @return feedback without leaking private state, null until asynchronous delivery
     */
    private String change(ItemStock next,UUID id,Command command,long expected,String notice) {
        try {
            Packing.verify(stock,next,id.toString(),store.limits(next,id.toString()));
            var order = new InventoryOrder(id, command.requestId(), command.op(), command.item(), expected);
            var actor=walkers.get(id);
            var prior=actor.reply;
            long now=clock.millis();
            if (store.defer(next,order,now,notice,(receipt,reason)->{
                if (walkers.get(id)!=actor) return;
                if (receipt!=null) actor.delivered=receipt;
                if (receipt!=null && command.op().equals("take"))
                    walkers.values().forEach(w->w.eyes.forget(command.item()));
                if (actor.reply.equals(prior)) {
                    actor.reply=order.request();
                    actor.notice=receipt==null?reason:receipt.message();
                }
            })) return null;
            next=store.bind(next,command);
            if (!store.transfer(next, order, now, notice)) {
                publishStock(store.load());
                var replay = store.prior(order);
                return replay == null ? "Bereits verarbeitet" : replay.message();
            }
            if (command.op().equals("take")) walkers.values().forEach(w->w.eyes.forget(command.item()));
            publishStock(next);
            return notice;
        } catch (IllegalArgumentException conflict) {
            return conflict.getMessage();
        } catch (IllegalStateException unavailable) {
            return "Bestätigung fehlt. Beleg prüfen.";
        }
    }

    /**
     * @param id claimant
     * @param w walker approaching an offer
     */
    private void collect(UUID id,Walker w) {
        var command=w.pickup;
        var item=stock.pieces().get(command.item());
        if (item==null || item.position()==null || !view(id).ground().containsKey(command.item())) w.notice="Bereits aufgenommen oder außer Sicht";
        else if (w.navigation(List.of()).reached(w.getPosition(),item.position(),Game.REACH)) {
            try {
                long now=clock.millis();
                if (!Custody.available(item,id.toString(),now)) w.notice="Geschützt oder abgelaufen";
                else {
                    var feedback=change(stock.take(item,id.toString(),now),id,command,w.expected,"Aufgenommen");
                    if (feedback==null) {
                        w.pickup=null;
                        w.stop();
                        return;
                    }
                    w.notice=feedback;
                }
            } catch (IllegalArgumentException full) {
                w.notice="Inventar voll";
            }
        } else if (!w.travelling()) w.notice=w.failure("Ziel nicht erreichbar");
        else return;
        w.reply=command.requestId();
        w.stop();
    }

    /**
     * @param walker moving player
     * @return currently active blockers, excluding all other players
     */
    private List<Body> obstacles(Walker walker) {
        if (population.isEmpty()) return patrol!=null && patrol.blocks(walker) ? List.of(patrol) : List.of();
        var blockers=new java.util.ArrayList<Body>();
        if (patrol!=null && patrol.blocks(walker)) blockers.add(patrol);
        for (var npc:residents) if (npc instanceof ResidentNpc && npc.blocks(walker)) blockers.add(npc);
        return blockers;
    }

    /** @return whether the living patrol blocks a proposed route or arrival */
    private boolean blockingPatrol() { return patrol!=null && patrol.alive() && patrol.blocksPlayers(); }

    /** @return animation time in simulation steps */
    public long step() { return ticks; }

    /** Moves each player by one 50 ms step, without checking other player bodies. */
    public void tick() { tick(true); }

    /** @param hero verified character
     * @return immutable server stock for a private projection */
    public ItemStock inventoryState(UUID hero) {
        if (!walkers.containsKey(hero)) throw new IllegalArgumentException("Keine aktive Figur");
        reconcile();
        return stock;
    }

    /** @param order intent bound to a private revision
     * @param action verified verb
     * @param id item key
     * @param target optional bag or merge key
     * @param amount requested units
     * @param consent loss confirmation
     * @param combat server combat status
     * @return receipt notice after storage
     * @throws IllegalArgumentException on an invalid, stale or unavailable order
     * @throws IllegalStateException on a busy or unavailable store */
    public String manage(InventoryOrder order,String action,String id,String target,int amount,Custody.Consent consent,boolean combat) {
        UUID hero=order.hero();
        if (!living(hero)) throw new IllegalArgumentException("Figur ist tot");
        var original=inventoryState(hero);
        boolean valid=action.equals("toggle") ? target.isEmpty() && amount==1 && consent==Custody.Consent.NONE
                : ItemOrder.accepts(action,consent.name(),target,amount);
        if (!valid || !order.action().equals("manage") || order.expected()<0 || id.equals(target)
                || !order.item().equals(String.join("/",action,id,target,""+amount,consent.name())))
            throw new IllegalArgumentException("Ungültiger Auftrag");
        var prior=store.prior(order);
        if (prior!=null) return prior.match(order).message();
        var item=original.pieces().get(id);
        var owner=hero.toString();
        if (item==null || !owner.equals(item.owner()) || Craft.inserted(item)
                || Custody.stored(item) && !action.equals("fetch") || Custody.trading(item))
            throw new IllegalArgumentException("Stück nicht verfügbar");
        var walker=walkers.get(hero);
        if (walker.getTraining().getRogue().getArt()!=null) throw new IllegalArgumentException("Technik vorbereitet");
        if (action.equals("toggle") && !item.equipped() && !walker.trained(item))
            throw new IllegalArgumentException(walker.equipmentRefusal(item));
        if (action.equals("toggle") && !walker.committing && (combat || walker.getActions().busy())) {
            if (!Set.of("main","off","ammo").containsAll(Gear.slots(item)))
                throw new IllegalArgumentException("Im Kampf gesperrt");
            return walker.switchWeapon(()->walker.notice=manage(order,action,id,target,amount,consent,true));
        }
        var limits=store.limits(original,owner);
        var next=switch (action) {
            case "toggle" -> {
                if (Custody.stored(item) || item.lot()!=null && !item.typeId().equals("arrow")) throw new IllegalArgumentException("Nicht anlegbar");
                if (item.equipped()) {
                    if (combat && !Set.of("main","off","ammo").containsAll(Gear.slots(item)))
                        throw new IllegalArgumentException("Im Kampf gesperrt");
                    yield original.wear(item,false);
                }
                yield store.bind(walker.character.equip(original,item,limits,combat,wearer(hero)),
                        new Command("equip",order.request(),id,0,0));
            }
            case "move" -> Gear.move(original,owner,id,target.isEmpty()?null:target,limits);
            case "split" -> Packing.transfer(original,id,owner,owner,amount,limits);
            case "merge" -> Packing.merge(original,owner,id,target,amount,limits);
            case "store","fetch" -> Custody.bank(original,hero,id,action.equals("store"),bankAccess(hero),
                    combat,Custody.PLACES,limits);
            case "drop" -> drop(hero,id,consent);
            case "destroy" -> Custody.destroy(original,hero,id,consent);
            case "lock" -> {
                var old=item.guard();
                var pieces=new LinkedHashMap<>(original.pieces());
                boolean locked=old==null || !old.locked();
                boolean quest=old!=null && old.quest();
                pieces.put(id,item.guarded(locked || quest ? new Custody.Guard(locked,quest,false,null) : null));
                yield new ItemStock(original.spawns(),pieces,original.vacant());
            }
            default -> throw new IllegalArgumentException("Aktion unbekannt");
        };
        Packing.verify(original,next,owner,store.limits(next,owner));
        if (store.transfer(next,order,clock.millis(),"Bestätigt")) publishStock(next);
        else publishStock(store.load());
        return "Bestätigt";
    }

    /** Refresh a possibly committed inventory before any retry. */
    public void reconcile() {
        reconcileRevival();
        if (stock != null) publishStock(store.reconcile(stock));
    }

    /** @param durable whether scheduled transfers may run */
    public void tick(boolean durable) { tick(durable,()->{}); }

    /** @param durable whether storage is available
     * @param beforeMotion refresh permissions after expiring effects */
    public void tick(boolean durable,Runnable beforeMotion) {
        tick(durable,beforeMotion,()->{},ignored->{});
    }

    /** Logical milliseconds per active step, independent of scheduler lag. */
    public static final int STEP_MILLIS = TurnPhase.STEP_MILLIS;

    /**
     * Run one serial turn with the admission cutoff already established.
     * @param durable storage is usable
     * @param beforeMotion refresh follow permissions
     * @param intentions accepted inputs for this step
     * @param phase observer for intentions, motion and effect resolution
     */
    public void tick(boolean durable,Runnable beforeMotion,Runnable intentions,java.util.function.Consumer<TurnPhase> phase) {
        tick(durable,false,beforeMotion,intentions,phase);
    }

    /**
     * Run a turn with an explicit one-step budget for speculative terrain reads.
     * @param durable storage is usable
     * @param prepareAhead allow adjacent pages to be prepared when storage is usable
     * @param beforeMotion refresh follow permissions
     * @param intentions accepted inputs for this step
     * @param phase observer for intentions, motion and effect resolution
     */
    public void tick(boolean durable,boolean prepareAhead,Runnable beforeMotion,Runnable intentions,
                     java.util.function.Consumer<TurnPhase> phase) {
        advance(1,durable,prepareAhead,beforeMotion,intentions,phase);
    }

    /** Test the same rules on a coarser clock. Only movement may take intermediate collision samples.
     * @param quanta elapsed 50 ms units, one for live play
     * @param durable storage available
     * @param prepareAhead allow optional terrain preloading
     * @param beforeMotion current NPC and group decisions
     * @param intentions accepted input batch
     * @param phase current stage
     * @throws IllegalArgumentException outside the two measured intervals */
    public void advance(int quanta,boolean durable,boolean prepareAhead,Runnable beforeMotion,Runnable intentions,
                 java.util.function.Consumer<TurnPhase> phase) {
        if (quanta!=1 && quanta!=2) throw new IllegalArgumentException("Schrittdauer");
        reconcileRevival();
        ticks+=quanta;
        for (var npc:alerted) npc.recover(homeRecovery,ticks,clock.millis());
        // A confirmed landing can expire while combat or an empty region suspends the patrol.
        if (patrol!=null) patrol.finishLanding(ticks);
        geometry.getRegions().advance(ticks);
        for (var w:walkers.values()) geometry.getRegions().require(w.getPosition());
        for (var npc:alerted) if (npc.returning() || !walkers.isEmpty()) geometry.getRegions().require(npc.getPosition());
        recalls.expire(clock.millis());
        for (var placed:encounters) placed.recalls.expire(clock.millis());
        if (!respawns.isEmpty()) respawn();
        noteResidentDefeats();
        if (!coordinatedPopulation) refreshPopulationDeadlines();
        maintainPopulation();
        prepareEncounters();
        advanceSummons();
        if (durable && stock!=null && !walkers.isEmpty()) refill();
        store.effects(clock.millis(),java.util.Collections.unmodifiableSet(walkers.keySet()));
        if (walkers.isEmpty()) {
            for (var npc:List.copyOf(alerted)) if (npc.returning()) {
                prepareResponse(npc);
                for (int part=0;part<quanta;part++) moveOpponent(npc);
            }
            if (encounterOngoing()) applyEffects(durable);
            return;
        }
        walkers.values().forEach(w -> w.setBefore(w.getPosition()));
        for (var entry : walkers.entrySet()) {
            var w=entry.getValue();
            refreshLife(w);
            int effective=store.vision(entry.getKey(),w.baseVision);
            if (effective!=w.currentVision) {
                w.eyes.revise(effective);
                w.currentVision=effective;
                w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
            }
        }
        phase.accept(TurnPhase.INTENTIONS);
        intentions.run();
        beforeMotion.run();
        prepareResidents();
        for (var npc:List.copyOf(alerted)) prepareResponse(npc);
        phase.accept(TurnPhase.MOTION);
        for (int part=0;part<quanta;part++) {
            if (part>0) walkers.values().forEach(w->w.setBefore(w.getPosition()));
            motion(durable,prepareAhead);
        }
        phase.accept(TurnPhase.EFFECTS);
        applyEffects(durable);
    }

    /** Even a resident that lets others pass must be clear when the dragon becomes solid.
     * @return active walkers plus possible NPC overlaps on each landing attempt */
    private java.util.Collection<? extends Body> patrolContacts() {
        if (!patrol.landingDue(ticks) || residents.isEmpty()) return walkers.values();
        var nearby=inhabitants.within(patrol.getPosition(),patrol.getRadius()+largestResident);
        if (nearby.isEmpty()) return walkers.values();
        var bodies=new java.util.ArrayList<Body>(walkers.values());
        bodies.addAll(nearby);
        return bodies;
    }

    /** Advance swept bodies by at most 50 ms without a second input or effect decision.
     * @param durable allow pickups
     * @param prepareAhead permit speculative terrain reads */
    private void motion(boolean durable,boolean prepareAhead) {
        if (patrol!=null) {
            var activity=geometry.getRegions().activity(patrol.getPosition());
            if (patrol.alive() && !patrol.getThreat().busy()
                    && (activity==Regions.Activity.ACTIVE || activity==Regions.Activity.READY)) {
                var previous=patrol.getPosition();
                patrol.step(ticks,patrolContacts(),(goal,speed,blockers)->{
                    for (var npc:residents) if (npc.blocks(patrol) && !blockers.contains(npc)) blockers.add(npc);
                    var result=moveNpc(patrol,NpcGoal.exact("patrol",goal),speed,blockers);
                    return patrol.getPosition().equals(goal) || result==NpcMove.CORRECTED;
                });
                geometry.getRegions().relocate(previous,patrol.getPosition(),Perception.DRAGON);
            }
        }
        moveWalkers(durable,durable && prepareAhead);
        enforceSettlement();
        for (var w:walkers.values()) moveSpirit(w);
        for (var slot:population.values()) if (slot.body!=null) slot.body.setBefore(slot.body.getPosition());
        for (var npc:List.copyOf(alerted)) moveOpponent(npc);
        moveResidents();
        enforceSettlement();
    }

    /**
     * Resolve movement and update spatial membership before checking attacks.
     * @param durable permits pickup at the destination
     * @param prepareAhead allow speculative reads after a successful move
     */
    private void moveWalkers(boolean durable,boolean prepareAhead) {
        java.util.ArrayList<Walker> arrived=null;
        for (var entry : walkers.entrySet()) {
            var w=entry.getValue();
            if (!durable && w.pickup != null) {
                w.reply = w.pickup.requestId();
                w.notice = "Aufnahme abgebrochen. Speicherung unterbrochen.";
                w.stop();
            }
            if (ticks<w.gestureUntil) continue;
            if (w.gestureUntil!=0) {
                w.gestureUntil=0;
                w.animate("idle",ticks,false);
            }
            if (w.pending!=null) {
                try (var reads=geometry.begin(w.motion)) {
                    // Pin the immediate footprint across deferred loads. Only the
                    // subsequent personal observation may authorise a new path.
                    w.factor();
                    w.navigation(List.of()).clearMove(w.getPosition(),w.pending);
                    w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
                    reads.resume();
                } catch (ChunkMap.Unavailable loading) { continue; }
                w.pending=null;
                w.prepare(w.chart(),w.getTarget(),w.pickup==null?w.followGap:Game.REACH);
                if (w.getPath().isEmpty()) { w.blocked(); continue; }
            }
            if (w.getPath().isEmpty()) continue;
            if (w.knowledge.outdated(w.getGeometry())) w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
            if (w.checked!=w.getPath().getFirst() || w.planned!=w.knowledge.barriers()) {
                var planner=w.chart();
                if (!planner.canMove(w.getPosition(),w.getPath().getFirst()) && (!w.replan(planner) || w.pending!=null)) continue;
                w.checked=w.getPath().getFirst();
                w.planned=w.knowledge.barriers();
                w.knowledge.watch(w.getPosition(),w.checked,w.getRadius());
            }
            String owner=entry.getKey().toString();
            var load=stock==null?Inventory.Loadout.EMPTY:stock.loadout(owner);
            Integer strength=load.timed().isEmpty()?store.stableStrength(stock,entry.getKey()):null;
            if (strength==null || !strength.equals(w.strength) || w.weighed.get()!=stock) {
                w.burden=store.limits(stock,owner).load(load.grams());
                w.strength=strength;
                w.weighed=new java.lang.ref.WeakReference<>(stock);
            }
            if (w.burden==Packing.Load.IMMOBILE) {
                w.stop();
                w.notice="Zu schwer";
                continue;
            }
            if (w.burden==Packing.Load.HEAVY) {
                w.sprint=false;
                w.gait="walk";
            }
            if (w.getActions().phase()!=Actions.Phase.WINDUP) w.animate(w.gait,ticks,false);
            double speed=w.burden.speed(w.gait.equals("run"));
            int sprint=w.sprint?Math.min(250,w.getBook().available("Ausdauer")):0;
            double pace=w.getTraining().getWarrior().getCharge()!=null?12:speed*(1+sprint/500.0)*(w.getTraining().getWarrior().guard()?.5:w.getTraining().getRogue().isSneaking()?.7:1);
            boolean advanced,temporary;
            try (var reads=geometry.begin(w.motion)) {
                pace*=w.factor();
                if (w.followGap>0) {
                    double remaining=Navigation.distance(w.getPosition(),w.getTarget())-w.followGap;
                    if (remaining<=1e-8) { w.arrive(); continue; }
                    pace=Math.min(pace,remaining*Body.HZ);
                }
                var blockers=obstacles(w);
                advanced=w.travel(pace,blockers);
                temporary=!advanced && !blockers.isEmpty() && w.navigation(List.of()).clearMove(w.getPosition(),w.endpoint(pace));
            } catch (ChunkMap.Unavailable pending) {
                // No placement or stamina change. Keep the order and retry the same segment.
                continue;
            }
            if (!advanced) {
                w.impeded(temporary);
                continue;
            }
            w.waited=w.retries=0;
            if (!w.getPosition().equals(w.getBefore())) {
                if (ownSteps!=null && w.ownMovement) ownSteps.add(new OwnStep(w.getHero(),w.getBefore(),w.getPosition()));
                if (sprint>0) {
                    double step=pace/Body.HZ;
                    int spent=(int)Math.round(sprint*Math.min(1,Navigation.distance(w.getPosition(),w.getBefore())/step));
                    w.getBook().charge("Ausdauer",spent,clock.millis());
                    if (w.getBook().available("Ausdauer")==0) w.sprint=false;
                }
                geometry.ahead(w.getBefore(),w.getPosition(),prepareAhead);
                moved(entry.getKey(),w.getBefore(),w.getPosition(),false);
                locate(entry.getKey(),w.getPosition());
                checkOffer(entry.getKey());
            }
            if (w.checked==w.getPath().peekFirst()) w.knowledge.watch(w.getPosition(),w.checked,w.getRadius());
            if (ticks%2==0 || w.getPath().isEmpty()) w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
            if (w.getPath().isEmpty() && w.section==w.getPath() && Navigation.distance(w.getPosition(),w.getTarget())>w.followGap)
                w.replan(w.chart());
            if (durable && w.pickup!=null) {
                if (arrived==null) arrived=new java.util.ArrayList<>();
                arrived.add(w);
            } else if (!w.travelling()) w.arrive();
        }
        if (arrived!=null) {
            arrived.sort(java.util.Comparator.comparingLong(w->w.rank));
            for (var w:arrived) if (w.pickup!=null) collect(w.getHero(),w);
        }
    }

    /**
     * Resolve all effects at their proper instant before deciding death.
     * @param durable permits changes with a persistent outcome
     */
    private void applyEffects(boolean durable) {
        walkers.forEach((id,w)->{
            if (!durable && w.getActions().phase()==Actions.Phase.SWITCH) {
                w.getActions().cancel();
                w.notice="Wechsel abgebrochen";
            } else if (w.getActions().busy()) w.strike(id,durable,w.ordinaryWeapon());
        });
        for (var w:walkers.values()) {
            if (w.getSpells().active()) {
                if (!durable) w.getSpells().cancel();
                else cast(w);
            }
            var summoned=(Spirit)w.getSpells().companion(ticks);
            if (summoned!=w.spirit) {
                removeSpirit(w);
                if (summoned!=null) {
                    w.spirit=summoned;
                    residents.add(summoned);
                    admit(summoned);
                }
            }
        }
        if (!wounds.isEmpty()) wounds();
        for (var w:walkers.values()) if (w.getTraining().job().equals("ROGUE")) rogueStep(w,durable);
        if (!blessings.isEmpty()) pulses();
        if (!flames.isEmpty()) flames();
        for (var encounter:encounters) if (encounter.fight.status()==Encounter.Status.ACTIVE)
            encounter.assets.pulse(ticks,this::encounterPulse);
        for (var w:walkers.values()) {
            var prayer=w.getTraining().getPrayer();
            if (prayer.getCooldown()>0 && !w.getSpells().active()) {
                if (prayer.getStarted()>0) w.getBook().deadline(prayer.getAction(),prayer.getStarted()+prayer.getCooldown());
                prayer.clearCooldown();
            }
            if (w.spirit!=null) spirit(w);
            var state=w.getTraining();
            w.getBook().expireGifts(clock.millis());
            if (state.getResting()>=0) {
                if (retained(w.getHero()) || !w.alive() || !w.getPosition().equals(w.getBefore())) state.setResting(-1);
                else if (ticks>=state.getResting()+100) {
                    w.getBook().adjust("Ausdauer",w.getBook().maximum("Ausdauer")/5,clock.millis());
                    state.setResting(-1);
                }
            }
            maintain(w);
        }
        for (var npc:List.copyOf(alerted)) respond(npc);
        settleCombat();
    }

    /** Resolve simultaneous effects before informing observers or advancing combat clocks. */
    private void settleCombat() {
        credits=health.finish(ticks,clock.millis(),policy);
        participation();
        fallen();
        noteSummonDefeats();
        resolveEncounter();
        finishDefeated();
        noteHuntingKills();
        noteResidentDefeats();
        settleShelterEscapes();
        refreshPopulationDeadlines();
        for (var credit:credits) if (credit.amount()>0) {
            if (credit.attached() && credit.target() instanceof Walker walker && walker.alive())
                walker.getCombat().followUp(ticks);
            inform(credit);
            if (credit.kind().equals("damage")) {
                Training.of(credit.target()).getRogue().reveal();
                if (credit.target() instanceof ResidentNpc resident && resident.alive()) resident.struck(ticks);
            }
            if (credit.kind().equals("damage") && Training.of(credit.target()).getPrayer().getAction().equals("Gebet"))
                credit.target().getSpells().cancel();
            if (Training.of(credit.target()).job().equals("WARRIOR") && credit.target()!=credit.source()) {
                if (credit.kind().equals("damage") && credit.source() instanceof Npc)
                    Training.of(credit.target()).getWarrior().taken(ticks,credit.amount(),100);
                if (credit.kind().equals("absorb")) Training.of(credit.target()).getWarrior().taken(ticks,credit.amount(),50);
            }
            String kind=switch (credit.kind()) {
                case "heal" -> "Heilung";
                case "absorb" -> "Schild";
                case "redirect" -> "Übernahme";
                default -> "Schaden";
            };
            String message=kind+" "+(credit.amount()+Damage.ONE/2)/Damage.ONE;
            if (credit.source() instanceof Walker w && (!credit.attached() || credit.source()!=credit.target()))
                w.log(message+" · bewirkt");
            if (credit.target() instanceof Walker w) w.log(message+" · erhalten");
        }
        if (patrol!=null && encounter.status()!=Encounter.Status.ACTIVE && alerted.contains(patrol)
                && patrol.alive() && !patrol.getThreat().busy()) {
            patrol.animate("idle",ticks,false);
            patrol.getBook().adjust("Leben",patrol.getBook().maximum("Leben"),clock.millis());
            alerted.remove(patrol);
        }
        if (smith!=null && alerted.contains(smith) && smith.alive() && !smith.getThreat().busy()) {
            smith.getActions().cancel();
            smith.getPath().clear();
            clearHostile(smith);
            attempts.remove(smith);
            smith.animate("idle",ticks,false);
            smith.getBook().adjust("Leben",smith.getBook().maximum("Leben"),clock.millis());
            alerted.remove(smith);
            called=false;
        }
        for (var credit:credits) if (credit.amount()>0 && !credit.kind().equals("damage")) {
            combatSupport(credit.source(),credit.target());
            credit.source().getCombat().assist(ticks,credit.target().getCombat(),enemy->policy.settlementAllows(credit.source(),enemy));
        }
        for (var w:walkers.values()) {
            w.getCombat().step(ticks);
            if (w.getCombat().session()==null && w.getBook().primary().equals("Energie")) w.getBook().adjust("Kombopunkte",-5000,clock.millis());
            observe(w);
            status.accept(w.getHero(),w.getCombat().session());
        }
        if (patrol!=null) patrol.getCombat().step(ticks);
        if (smith!=null) {
            smith.getCombat().step(ticks);
        }
        if (smith!=null || !serviceOffers.isEmpty()) for (var id:walkers.keySet()) checkOffer(id);
        for (var slot:population.values()) if (slot.body!=null) slot.body.getCombat().step(ticks);
    }

    /** Revoke only the affected visitor's terms when a prior admission becomes stale.
     * @param id current visitor */
    private void checkOffer(UUID id) {
        if (smith!=null && smith.getCharacter().offered(id)
                && (!canSpeak(id) || retained(id) || smith.getCombat().session()!=null)) smith.getCharacter().withdraw(id);
        var offer=serviceOffers.get(id);
        if (offer!=null && offer.merchant()!=serviceBody(id,offer.reference(),"MERCHANT",3)) withdrawService(id);
    }

    /** @param guard observing NPC
     * @param hero local player
     * @return individual perception for the guard's decision */
    public boolean detects(Npc guard,UUID hero) {
        var target=walkers.get(hero);
        return target!=null && mayAcquireTarget(guard,target) && sees(guard,target);
    }

    /** @param attacker actor considering a new hostile target
     * @param target potential target or their companion
     * @return whether arrival protection permits this new ordinary target selection */
    public boolean mayAcquireTarget(Npc attacker,Body target) {
        if (attacker==patrol && lockBoss) return true;
        var hero=target.responsible().getHero();
        return hero==null || !arrivalQuiet(hero);
    }

    /** @param observer current NPC
     * @param other combat participant
     * @return own line of sight without inspecting a hidden actor's current public label */
    private boolean sees(Npc observer,Body other) {
        return policy.allows(observer,other) && appearance(observer,other);
    }

    /** @param observer pursuing NPC
     * @param other potential opponent
     * @return whether a pursuit outside protected ground is still visible */
    private boolean tracks(Npc observer,Body other) {
        return policy.tracks(observer,other) && appearance(observer,other);
    }

    /** Compare visible shapes independently of permission to attack.
     * @param observer observing resident
     * @param other subject at the scene
     * @return whether the observer can distinguish the subject's appearance */
    private boolean appearance(Npc observer,Body other) {
        return detail(observer,other).ordinal()>=Sight.Detail.APPEARANCE.ordinal();
    }

    /** Check visual identification even when the victim has just died.
     * @param observer living witness
     * @param other subject at the scene
     * @return exact detail available for combat or personal identification */
    private Sight.Detail detail(Npc observer,Body other) {
        var size=other instanceof Walker w?apparent(w,observer.getPosition()):other==patrol?Perception.DRAGON:GUARD;
        return observer.getVision().detail(geometry,observer.getPosition(),other.getPosition(),size,false);
    }

    /** Collect active channel claims before arbitration.
     * @return non-interruptible workshop channels reserved before this turn's proposals */
    public Set<Events.Area> smithChannels() {
        if (smith==null) return Set.of();
        var result=java.util.EnumSet.noneOf(Events.Area.class);
        if (smith.getActions().busy()) result.add(Events.Area.COMBAT);
        if (smith.getSpells().active()) result.add(Events.Area.CASTING);
        if (!smith.getPath().isEmpty()) result.add(Events.Area.MOVEMENT);
        return result;
    }

    /** Current phase belongs to the incarnation and changes only after successful equipping. */
    private int smithPhase;
    /** One audible alarm per encounter. */
    private boolean called;

    /**
     * Revalidate a proposal in the owning simulation before publishing its consequences.
     * @param actor intended incarnation
     * @param command approved, typed action
     * @return committed fact, or null for a stale or illegal proposal
     */
    public Events.Fact perform(UUID actor,Events.Action command) {
        if (smith==null || !smith.getCharacter().accepts(new CharacterId(actor))) return null;
        if (command instanceof Events.Serve sale) {
            var visitor=sale.visitor();
            return canSpeak(visitor) && !retained(visitor) && smith.getCombat().session()==null
                    && !smith.getThreat().busy()?new Events.Served(visitor):null;
        }
        if (!smith.getThreat().busy()) return null;
        if (command instanceof Events.Help help) {
            var owner=walkers.get(help.attacker());
            if (called || owner==null) return null;
            Body source=smith.getThreat().amount(owner)>0?owner:owner.spirit;
            if (source==null || !source.alive() || smith.getThreat().amount(source)<=0) return null;
            called=true;
            return new Events.Heard(callGuards(smith,source));
        }
        if (command instanceof Events.Switch change && change.phase()==smithPhase+1 && change.phase()==1) {
            for (var item:smith.getCharacter().getInventory().loadout(smith.equipment()).carried())
                if (item.typeId().equals(change.weapon()) && !item.equipped()) {
                    try {
                        int strength=equipSmith(item);
                        smithPhase=change.phase();
                        return new Events.Armed(strength);
                    } catch (IllegalArgumentException refused) { return null; }
                }
        }
        return null;
    }

    /**
     * Deliver a single sound to the local spatial candidates. Perception is checked individually.
     * @param npc resident under attack
     * @param source verified assailant
     * @return distinct neighbours reached
     */
    private int callGuards(Npc npc,Body source) {
        var neighbours=new java.util.ArrayList<>(inhabitants.within(npc.getPosition(),24));
        if (patrol!=null) neighbours.add(patrol);
        int heard=Threat.signal(npc,source,neighbours,(other,actor)->other!=smith && !(other instanceof Spirit)
                && !(other instanceof ResidentNpc) && !other.quiet(ticks) && mayAcquireTarget(other,actor) && sees(other,actor),ticks,2);
        for (var other:neighbours) if (other.getThreat().busy()) alerted.add(other);
        return heard;
    }

    /** Callback for an isolated combat trial to observe actual successful recruitments. */
    @lombok.Getter @lombok.Setter
    private java.util.function.BiConsumer<ResidentNpc,ResidentNpc> packRecruitment=(caller,helper)->{};

    /** @param actor admitted participant
     * @return whether the ordinary attack channel is still pursuing a living target */
    public boolean pursuingAttack(UUID actor) {
        var target=walkers.get(actor).getActions().target();
        return target!=null && target.alive();
    }

    /** Recruit at most the configured number of eligible local wolves in a single call.
     * @param caller wolf that began its own encounter
     * @param target exact, currently permitted opponent
     */
    private void callPack(ResidentNpc caller,Body target) {
        if (!caller.callPack()) return;
        var kind=caller.getPlacement().kind();
        inhabitants.within(caller.getPosition(),kind.callRadius()).stream()
                .filter(ResidentNpc.class::isInstance).map(ResidentNpc.class::cast)
                .filter(other->other!=caller && encounterOf(other)==null && other.availableForPack() && !other.quiet(ticks) && !other.getCombat().active(ticks) && !other.getTraining().has("Verwandlung",ticks)
                        && Navigation.distance(other.getPlacement().home(),target.getPosition())<=other.getPlacement().kind().chase()
                        && mayAcquireTarget(other,target) && sees(other,target))
                .sorted(java.util.Comparator.<ResidentNpc>comparingDouble(other->Navigation.distance(caller.getPosition(),other.getPosition()))
                        .thenComparing(other->other.getPlacement().placement()).thenComparingInt(other->other.getPlacement().slot()))
                .limit(kind.helpers()).forEach(helper->{
                    helper.recruited();
                    helper.getThreat().add(target,Damage.ONE,ticks);
                    alerted.add(helper);
                    packRecruitment.accept(caller,helper);
                });
    }

    /** @param credit confirmed support or damage */
    private void inform(Settlement.Credit credit) {
        Body source=credit.source(),target=credit.target();
        if (source.returning() || target.returning() || credit.attached() && source==target) return;
        if (credit.kind().equals("damage") && !policy.settlementAllows(source,target)) return;
        if (credit.kind().equals("damage") && target instanceof Npc npc && npc.alive()) {
            npc.getTraining().end("Verwandlung");
            boolean first=npc.getThreat().amount(source)==0;
            threaten(npc,npc instanceof ResidentNpc?source.responsible():source,credit.type().equals("holy") && Training.of(source).path().equals("Beschützer")
                    ?credit.amount()*5/4:credit.amount());
            alerted.add(npc);
            if (first && !(npc instanceof ResidentNpc) && (npc!=smith || !store.scriptedSmith())) callGuards(npc,source);
        } else if (credit.kind().equals("damage") && target instanceof Walker w && source instanceof Npc enemy
                && (enemy==patrol || enemy instanceof ResidentNpc)
                && w.getCombat().defensive() && !w.getActions().busy() && !w.getSpells().active() && w.alive()) {
            var actor=npcView(w,enemy,Set.of());
            if (actor!=null && actor.attitude()<0) w.getActions().request(ticks,new Actions.Order(enemy,actor.reference(),true));
        } else if (!credit.kind().equals("damage")) {
            var informed=alerted.stream().filter(n->n.getThreat().amount(target)>0 && sees(n,source)).toList();
            long amount=credit.kind().equals("redirect")?Math.multiplyExact(credit.amount(),2):credit.amount();
            Threat.support(source,amount,informed,ticks);
        }
    }

    /** Select new ordinary targets only for proactive authored residents with a clear, allowed observation. */
    private void prepareResidents() {
        for (var slot:population.values()) if (slot.encounter==null || slot.encounter.fight.status()==Encounter.Status.ACTIVE)
            prepareResident(slot.body);
        summoned.keySet().forEach(this::prepareResident);
    }

    /** @param npc available resident or generated opponent using the same ordinary combat profile */
    private void prepareResident(ResidentNpc npc) {
        if (npc==null || !npc.alive() || npc.getThreat().busy() || npc.quiet(ticks) || !npc.proactive()) return;
        var kind=npc.getPlacement().kind();
        var target=members.within(npc.getPosition(),kind.aggroRange()).stream().map(walkers::get)
                .filter(w->Navigation.distance(w.getPosition(),npc.getPlacement().home())<=kind.chase()
                        && mayAcquireTarget(npc,w) && sees(npc,w))
                .min(java.util.Comparator.comparingDouble(w->Navigation.distance(npc.getPosition(),w.getPosition()))).orElse(null);
        if (target==null) return;
        npc.getThreat().add(target,Damage.ONE,ticks);
        alerted.add(npc);
        callPack(npc,target);
    }

    /** Apply ordinary motion using the same body collision checks as a pursuit. */
    private void moveResidents() {
        for (var slot:population.values()) moveResident(slot.body);
        summoned.keySet().forEach(this::moveResident);
    }

    /** @param npc resident with a possible normal roaming step */
    private void moveResident(ResidentNpc npc) {
        if (npc==null || !npc.alive() || npc.isEncounterPreparing() || npc.getThreat().busy() || npc.getPlacement().kind().roam()==0) return;
        var goal=npc.wander(ticks);
        if (goal==null) return;
        var previous=npc.getPosition();
        var result=moveNpc(npc,NpcGoal.exact("wander",goal),npc.getCombatStats().walking(),residentObstacles(npc));
        npc.animate(npc.getPosition().equals(previous)?"idle":"walk",ticks,false);
        if (npc.getPosition().equals(goal) || result==NpcMove.CORRECTED || result==NpcMove.UNPLACEABLE) {
            npc.clearRoute();
            npc.animate("idle",ticks,false);
        }
        relocateNpc(npc,previous);
    }

    /** @param moving authored NPC @return currently solid bodies for this movement */
    private List<Body> residentObstacles(ResidentNpc moving) {
        var blockers=new java.util.ArrayList<Body>();
        if (patrol!=null && patrol.blocks(moving)) blockers.add(patrol);
        for (var walker:walkers.values()) if (moving.blocks(walker)) blockers.add(walker);
        for (var other:residents) if (other.blocks(moving)) blockers.add(other);
        return blockers;
    }

    /**
     * Select a target or return path before movement.
     * @param npc active combatant
     */
    private void prepareResponse(Npc npc) {
        npc.setBefore(npc.getPosition());
        if (!npc.alive() || !npc.getThreat().busy()) {
            // Living named opponents reset only after this step's outstanding hits settle.
            if (!npc.alive() || npc!=smith && npc!=patrol) alerted.remove(npc);
            return;
        }
        if (npc.returning()) {
            if (npc.getPosition().equals(npc.getThreat().home())) finishReturn(npc);
            return;
        }
        if (npc.getTraining().has("Verwandlung",ticks)) return;
        var route=new Navigation(npc.getGeometry(),npc.getRadius(),List.of());
        double chase=npc.pursuitRadius();
        double contactReach=npc instanceof ResidentNpc?2*chase:60;
        var target=npc.getThreat().choose(ticks,b->tracks(npc,b),b->route.reached(npc.getPosition(),b.getPosition(),contactReach),
                b->mayAcquireTarget(npc,b),chase);
        if (npc.returning()) return;
        if (npc.getThreat().isReturning()) {
            if (npc.getPath().isEmpty()) npc.setPath(npc.navigation(List.of()).route(npc.getPosition(),npc.getThreat().home(),0));
            if (npc.getPath().isEmpty()) {
                npc.getThreat().setReturning(false);
                if (npc instanceof ResidentNpc resident && Navigation.distance(npc.getPosition(),npc.getThreat().home())<=1e-8)
                    resident.returned();
                return;
            }
        } else if (target==null) {
            npc.getActions().cancel();
            npc.getPath().clear();
            return;
        } else {
            if (npc.getTraining().has("Entwaffnen",ticks)) return;
            if (!npc.getActions().busy()) npc.getActions().request(ticks,new Actions.Order(target,0,false));
        }
    }

    /**
     * Advance previously prepared paths before adjudicating any attacks.
     * @param npc alerted opponent
     */
    private void moveOpponent(Npc npc) {
        if (!npc.alive() || !npc.getThreat().busy() || npc.getTraining().has("Verwandlung",ticks)
                || !npc.getThreat().isReturning() && npc.getTraining().has("Entwaffnen",ticks)) return;
        var enemy=npc.getActions().target();
        NpcGoal goal;
        if (npc.getThreat().isReturning()) {
            var home=npc.getThreat().home();
            goal=new NpcGoal("return",home,home,0,home,p->Navigation.distance(p,home)<Navigation.distance(npc.getPosition(),home));
        }
        else if (npc.getActions().phase()==Actions.Phase.APPROACH && enemy!=null && tracks(npc,enemy)) {
            var weapon=npcWeapon(npc);
            if (npc.getActions().reaches(enemy,weapon)) { npc.unblocked(); return; }
            double reach=npc.getRadius()+enemy.getRadius()+weapon.reach();
            var preferred=nearSide(npc.getPosition(),enemy.getPosition(),reach*.9);
            goal=new NpcGoal("chase",enemy,enemy.getPosition(),reach,preferred,p->
                    Navigation.distance(p,npc.getThreat().home())<=npc.pursuitRadius()
                            && policy.settlementAllows(p,enemy.getPosition()) && npc.getActions().reaches(p,enemy,weapon));
            if (npc.getTarget()!=null && !npc.getTarget().equals(enemy.getPosition()) && ticks%5==0) npc.clearRoute();
        } else { npc.unblocked(); return; }
        List<Body> obstacles=npc instanceof ResidentNpc resident?residentObstacles(resident)
                :npc.blocksPlayers()?List.copyOf(walkers.values()):List.of();
        double speed=npc.getTraining().has("Kniesehnenhieb",ticks)?1.5:npc.getTraining().has("Fesseltritt",ticks)?1.8
                :npc.getTraining().has("Eis",ticks)?1.95:npc.getTraining().has("Frost",ticks)?2.25:3;
        if (npc instanceof ResidentNpc resident) speed*=resident.getCombatStats().running()/3;
        var previous=npc.getPosition();
        var result=moveNpc(npc,goal,speed,obstacles);
        if (!npc.getPosition().equals(previous)) npc.animate("run",ticks,false);
        if (npc.returning() && npc.getPosition().equals(goal.destination())) finishReturn(npc);
        else if (result==NpcMove.UNPLACEABLE && !npc.getThreat().isReturning() && enemy!=null) npc.getThreat().forget(enemy);
        relocateNpc(npc,previous);
    }

    /** A stable movement intent can outlive a path or a moving target's position.
     * @param kind movement category for diagnostics
     * @param key stable identity of the ongoing movement order
     * @param destination current position of the desired objective
     * @param reach permitted ordinary approach distance from the objective
     * @param preferred first candidate for a possible correction
     * @param usable additional constraints on correction points */
    private record NpcGoal(String kind,Object key,Point destination,double reach,Point preferred,
                           java.util.function.Predicate<Point> usable) {
        /** @param kind movement category @param destination fixed waypoint
         * @return ordinary movement to an exact point with a nearby correction allowed */
        static NpcGoal exact(String kind,Point destination) {
            return new NpcGoal(kind,destination,destination,0,destination,point->true);
        }
    }

    /** Outcome of an attempted autonomous movement step. */
    private enum NpcMove {
        /** Uncorrected movement, including a retry or intentional stop. */
        NORMAL,
        /** Authoritative correction to a validated position. */
        CORRECTED,
        /** Actual obstruction with no legal correction point. */
        UNPLACEABLE
    }

    /** Count only physical attempts, keeping pending terrain and intentional pauses outside the recovery timer.
     * @param npc moving body
     * @param goal current movement intent
     * @param speed units per second before applying the ground surface
     * @param blockers other bodies that can block this NPC
     * @return actual correction outcome */
    private NpcMove moveNpc(Npc npc,NpcGoal goal,double speed,List<Body> blockers) {
        if (npc.getTraining().has("Frostkreis",ticks) || npc.getTraining().has("Verwandlung",ticks)) return NpcMove.NORMAL;
        try {
            double pace=speed*npc.factor();
            if (pace<=0 || npc.getPosition().equals(goal.destination())) { npc.unblocked(); return NpcMove.NORMAL; }
            var terrain=npc.navigation(List.of());
            if (npc.getPath().isEmpty()) {
                npc.setTarget(goal.destination());
                npc.setPath(terrain.route(npc.getPosition(),goal.destination(),goal.reach()));
                if (npc.getPath().isEmpty()) npc.getPath().add(goal.destination());
            }
            var previous=npc.getPosition();
            if (npc.travel(pace,blockers)) {
                if (!npc.getPosition().equals(previous)) npc.unblocked();
                return NpcMove.NORMAL;
            }
            var occupied=npc.navigation(blockers);
            var detour=occupied.route(previous,goal.destination(),goal.reach());
            if (!detour.isEmpty()) npc.setPath(detour);
            if (!npc.obstructed(goal.kind(),goal.key(),homeRecovery.blockedSteps())) return NpcMove.NORMAL;
            long terrainRevision=geometry.baseVersion();
            var candidate=terrain.correction(previous,goal.preferred(),occupied,policy.settlement(),goal.usable());
            if (candidate==null && geometry.baseVersion()!=terrainRevision) return NpcMove.NORMAL;
            npc.unblocked();
            var id=npc.getCharacter().getId().value();
            if (candidate==null) {
                npcCorrections.record(ticks,previous,goal.kind(),"unplaceable",id);
                return NpcMove.UNPLACEABLE;
            }
            npc.correct(candidate);
            npcCorrections.record(ticks,previous,goal.kind(),id);
            return NpcMove.CORRECTED;
        } catch (ChunkMap.Unavailable pending) { return NpcMove.NORMAL; }
    }

    /** @param from initial position @param goal objective position @param gap desired clearance
     * @return point facing the approaching body at the requested clearance */
    private static Point nearSide(Point from,Point goal,double gap) {
        double distance=Navigation.distance(from,goal);
        if (distance==0) return goal;
        return new Point(goal.x()+(from.x()-goal.x())*gap/distance,goal.y()+(from.y()-goal.y())*gap/distance);
    }

    /** Update spatial queries before observation and effects.
     * @param npc moving body
     * @param previous position before the accepted step */
    private void relocateNpc(Npc npc,Point previous) {
        if (npc.getPosition().equals(previous)) return;
        if (npc!=patrol) inhabitants.put(npc,npc.getPosition());
        geometry.getRegions().relocate(previous,npc.getPosition(),npc==patrol?Perception.DRAGON:GUARD);
        geometry.getRegions().require(npc.getPosition());
    }

    /**
     * Recheck target visibility and weapon reach after movement.
     * @param npc alerted opponent
     */
    private void respond(Npc npc) {
        if (!npc.alive() || !npc.getThreat().busy() || npc.getThreat().isReturning() || !npc.getActions().busy()
                || npc.getTraining().has("Verwandlung",ticks) || npc.getTraining().has("Entwaffnen",ticks)) return;
        var weapon=npcWeapon(npc);
        var hit=npc.getActions().stepAutonomous(ticks,weapon,o->tracks(npc,o.body()),
                target->policy.settlementAllows(npc,target));
        if (hit!=null) {
            engage(npc,hit);
            engage(hit,npc);
            var result=defend(npc,hit);
            health.hit(npc,hit,result,npc.drain());
        }
    }

    /** @param npc engaged body @return weapon shared by approach and contact resolution */
    private Actions.Weapon npcWeapon(Npc npc) {
        return npc instanceof ResidentNpc resident?resident.weapon()
                :new Actions.Weapon(npc==patrol?"bite":"hand",npc==patrol?3:1,
                AnimalAppearance.WINDUP_STEPS,AnimalAppearance.RECOVERY_STEPS,npc==patrol?36:30,0);
    }

    /** @param owner controlling participant */
    private void removeSpirit(Walker owner) {
        if (owner.spirit==null) return;
        residents.remove(owner.spirit);
        withdraw(owner.spirit);
        forgetTarget(owner.spirit);
        for (var npc:List.copyOf(alerted)) npc.getThreat().forget(owner.spirit);
        owner.getTraining().getMage().setOrder("");
        owner.spirit=null;
    }

    /** @param actor subject
     * @param point observer
     * @return individual apparent size without revealing who noticed the subject */
    private Sight.Target apparent(Walker actor,Point point) {
        int factor=actor.getTraining().getRogue().factor(Navigation.distance(actor.getPosition(),point),ticks);
        if (factor==1000) return actor.optics;
        return new Sight.Target((int)(actor.getHeight()*1000),Math.max(1,actor.visibility*factor/1000));
    }

    /** @param w actor
     * @param slot equipped position
     * @return exact usable instance or null */
    private ItemInstance hand(Walker w,String slot) {
        for (var item:w.character.getInventory().loadout(stock).worn())
            if (Gear.slots(item).contains(slot) && (item.craft()==null || item.craft().intact())) return item;
        return null;
    }

    /** @param w source
     * @param key exact request
     * @param material material or weapon key
     * @param next proposed possessions
     * @return first durable transfer */
    private boolean use(Walker w,UUID key,String material,ItemStock next) {
        var order=new InventoryOrder(w.getHero(),"skill-"+key,"manage",material,-1);
        if (store.prior(order)!=null || !store.transfer(next,order,clock.millis(),"Verbraucht")) {
            publishStock(store.load());
            return false;
        }
        publishStock(next);
        return true;
    }

    /** @param w rogue
     * @param request original invocation
     * @param art exact action
     * @param enemy currently authorised target
     * @param reference observation
     * @param ground trap location
     * @param extra allow additional hostiles
     * @return feedback without an observer list */
    private String trick(Walker w,UUID request,Training.Art art,Npc enemy,String reference,Point ground,boolean extra) {
        var state=w.getTraining();
        var r=state.getRogue();
        var name=art.scope();
        long now=clock.millis();
        if (state.ready()>ticks || w.getBook().pending()!=null || w.getSpells().active())
            throw new IllegalArgumentException("Technik gesperrt");
        Runnable pay=()->state.pay(art,request,ticks,now);
        switch (name) {
            case "Köcher nachladen" -> { pay.run(); r.setReload(!r.isReload()); }
            case "Schleichen" -> {
                if (retained(w.getHero())) throw new IllegalArgumentException("Im Kampf");
                pay.run();
                w.sprint=false;
                r.setSneaking(!r.isSneaking());
            }
            case "Konzentration" -> { pay.run(); w.getBook().adjust("Energie",40000,now); }
            case "Konzentrationsübung" -> { pay.run(); state.begin(name,ticks,200); }
            case "Erholung" -> {
                if (retained(w.getHero())) throw new IllegalArgumentException("Im Kampf");
                pay.run();
                state.setResting(ticks);
            }
            case "Fluchtsprung" -> {
                double h=Math.toRadians(w.getHeading());
                Point dest=w.getPosition();
                var nav=w.navigation(obstacles(w));
                for (int i=1;i<=50;i++) {
                    var p=new Point(w.getPosition().x()-i*Math.sin(h)/10,w.getPosition().y()+i*Math.cos(h)/10);
                    if (!nav.canMove(w.getPosition(),p)) break;
                    dest=p;
                }
                if (dest.equals(w.getPosition())) throw new IllegalArgumentException("Kein Platz");
                pay.run();
                w.stop();
                moved(w.getHero(),w.getPosition(),dest,false);
                w.relocate(dest);
                locate(w.getHero(),dest);
                w.knowledge.observe(w.getGeometry(),dest,w.eyes.sight());
            }
            case "Rauchbombe" -> { pay.run(); state.begin(name,ticks,60); }
            case "Waldläufermarke" -> {
                if (!near(w,enemy,35)) throw new IllegalArgumentException("Ziel prüfen");
                pay.run();
                w.arrivalQuiet=null;
                r.setMarked(enemy);
                if (enemy instanceof ResidentNpc) released(w,enemy);
                state.begin(name,ticks,state.getLevel()>=50?360:240);
            }
            case "Giftklinge" -> { pay.run(); state.begin(name,ticks,state.getLevel()>=50?240:160); }
            case "Giftauftrag" -> {
                var blade=hand(w,"main");
                var dose=w.character.getInventory().loadout(stock).carried().stream().filter(i->i.typeId().equals("poison")).findFirst().orElseThrow(
                                ()->new IllegalArgumentException("Giftdosis fehlt"));
                if (blade==null || w.getBook().available("Energie")<10000) throw new IllegalArgumentException("Klinge oder Energie fehlt");
                state.checkPayment(art,ticks,now);
                var next=Rogue.coat(stock,w.getHero(),blade,dose,now);
                if (!use(w,request,dose.id(),next)) return "Bereits ausgeführt";
                pay.run();
            }
            case "Schlingenfalle" -> {
                if (!ground(w,ground,5) || !policy.settlementAllows(w.getPosition(),ground)
                        || !w.navigation(obstacles(w)).canMove(ground,ground))
                    throw new IllegalArgumentException("Kein Boden");
                pay.run();
                w.arrivalQuiet=null;
                r.setTrap(ground);
                r.setArmed(ticks+20);
            }
            default -> {
                if (!near(w,enemy,r.reach(name)) || name.equals("Riposte") && !state.has("Parade",ticks)
                        || name.equals("Finte") && enemy.getThreat().amount(w)==0)
                    throw new IllegalArgumentException("Ziel prüfen");
                if (name.equals("Finte")) { pay.run(); enemy.getThreat().feint(w); w.arrivalQuiet=null; break; }
                var weapon=hand(w,"main");
                if (weapon==null || Rogue.ranged(name)!=weapon.typeId().equals("bow")
                        || name.equals("Hinterhalt") && (!r.isSneaking() && !state.has("Rauchbombe",ticks)
                        || !Set.of("dagger","sword").contains(weapon.typeId())))
                    throw new IllegalArgumentException("Waffe und Haltung prüfen");
                var ammo=Rogue.ranged(name)?ammunition(w):null;
                if (Rogue.ranged(name) && ammo==null) throw new IllegalArgumentException("Pfeile fehlen");
                r.reserve(art,request,ticks,now);
                w.arrivalQuiet=null;
                r.setAmmo(ammo==null?null:ammo.id());
                r.setWeapon(weapon.id());
                r.setReference(reference);
                r.setExtra(extra);
            }
        }
        return name;
    }

    /** @param w owner
     * @return selected ammunition, or matching quiver stock after explicit opt-in */
    private ItemInstance ammunition(Walker w) {
        var r=w.getTraining().getRogue();
        var stack=hand(w,"ammo");
        if (stack!=null) {
            r.setChoice(stack.lot());
            return stack;
        }
        if (!r.isReload() || r.getChoice()==null) return null;
        return w.character.getInventory().loadout(stock).carried().stream().filter(i->i.typeId().equals("arrow")
                && Gear.inside(i) && stock.pieces().get(i.place()).typeId().equals("quiver")
                && i.lot().edition()==r.getChoice().edition() && i.lot().properties().equals(r.getChoice().properties()))
                .min(java.util.Comparator.comparing(ItemInstance::id)).orElse(null);
    }

    /** @param w source
     * @param durable storage available */
    private void rogueStep(Walker w,boolean durable) {
        var state=w.getTraining();
        var r=state.getRogue();
        if (r.getTrap()!=null && ticks>=r.getArmed()) {
            if (ticks>=r.getArmed()+600) r.setTrap(null);
            else for (var enemy:fieldTargets(w,r.getTrap(),1.5,true)) if (policy.allows(w,enemy)
                    && policy.settlementAllows(r.getTrap(),enemy.getPosition())
                    && Navigation.distance(r.getTrap(),enemy.getPosition())<=1.5
                    && new Navigation(geometry,0,List.of()).reached(r.getTrap(),enemy.getPosition(),1.5)) {
                enemy.getTraining().begin("Frostkreis",ticks,60);
                r.setTrap(null);
                break;
            }
        }
        if (r.getArt()==null) return;
        var cast=w.getBook().pending();
        if (cast==null) { r.setArt(null); return; }
        var name=r.getArt().scope();
        var target=(Npc)w.resolve(r.getReference());
        var blade=hand(w,"main");
        if (!durable || !w.alive() || blade==null || !blade.id().equals(r.getWeapon()) || !near(w,target,r.reach(name))
                || name.equals("Gezielter Schuss") && !w.getPosition().equals(r.origin())
                || name.equals("Hinterhalt") && (sees(target,w) || !r.isSneaking() && !state.has("Rauchbombe",ticks))) {
            r.setArt(null);
            w.getBook().cancel();
            w.log("Technik abgebrochen");
            return;
        }
        if (cast.release()>ticks) return;
        if ((r.getAmmo()!=null || coated(blade)) && !store.reserveCost()) return;
        r.setArt(null);
        w.setHeading(Math.toDegrees(Math.atan2(target.getPosition().x()-w.getPosition().x(),w.getPosition().y()-target.getPosition().y())));
        var victims=List.of(target);
        if (r.getAmmo()!=null) {
            var ammo=ammunition(w);
            if (ammo==null || !ammo.id().equals(r.getAmmo())) { w.getBook().cancel(); return; }
            if (name.equals("Pfeilfächer")) victims=sweep(w,target,20,30,r.isExtra(),Math.min(3,ammo.units()));
            try {
                if (!use(w,cast.request(),ammo.id(),Rogue.consume(stock,w.getHero(),ammo.id(),victims.size()))) {
                    w.getBook().cancel();
                    return;
                }
            } catch (IllegalStateException | IllegalArgumentException problem) {
                w.getBook().cancel();
                w.log("Munition nicht bestätigt");
                return;
            }
        }
        if (w.getBook().release(ticks,clock.millis())==null) return;
        r.reveal();
        offensive(w);
        if (name.equals("Riposte")) state.end("Parade");
        if (name.equals("Tritt")) {
            if (target instanceof ResidentNpc) released(w,target);
            if (target.getSpells().active()) target.getSpells().interrupt(target.getSpells().casting(),ticks+40);
            target.getActions().cancel();
        } else if (name.equals("Fesseltritt")) {
            if (target instanceof ResidentNpc) released(w,target);
            target.getTraining().begin(name,ticks,80);
        }
        else for (var victim:victims) {
            released(w,victim);
            engage(w,victim);
            engage(victim,w);
            long power=(draw(w,victim,"power/"+name).nextInt(12,19)*10000L+state.stats().get(1)*5000L)*r.ratio(name,victim,ticks)/10000;
            if (name.equals("Blutung")) { wound(w,victim,"bleed",power/6,6,20); continue; }
            var part=new Damage.Part("slash",0,0,power,true,true,true);
            var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,victim.behind(w));
            var hit=damage(w,victim,attack,defence(victim),name,(k,v)->v);
            int points=switch (name) {
                case "Hinterhalt" -> 2;
                case "Riposte" -> state.getLevel()>=50?2:1;
                case "Schneller Schnitt","Gezielter Schuss" -> 1;
                default -> 0;
            };
            contact(w,victim,blade,hit,points);
        }
    }

    /** Detect a possible binding cost before attack release.
     * @param blade currently wielded weapon or null
     * @return true if a successful strike may need a coating charge */
    private boolean coated(ItemInstance blade) {
        return blade!=null && blade.craft()!=null && blade.craft().coating()!=null
                && blade.craft().coating().until()>clock.millis();
    }

    /** @param w owner
     * @param enemy originally struck recipient
     * @param blade exact instance
     * @param hit independently defended weapon contact
     * @param points builder gain */
    private void contact(Walker w,Npc enemy,ItemInstance blade,Damage.Hit hit,int points) {
        health.contact(w,enemy,hit,w.drain(),()->{
            if (blade!=null) practiceWeapon(w,enemy,blade.typeId());
            if (points>0) w.getBook().adjust("Kombopunkte",points*1000,clock.millis());
            if (blade==null) return;
            var current=stock.pieces().get(blade.id());
            var next=Rogue.trigger(stock,current,clock.millis());
            if (next==stock) return;
            try {
                if (!use(w,UUID.randomUUID(),blade.id(),next)) return;
            } catch (IllegalStateException | IllegalArgumentException failure) {
                w.log("Giftladung nicht bestätigt");
                return;
            }
            long power=30000L+1000L*w.getTraining().stats().get(1);
            if (w.getTraining().has("Giftklinge",ticks)) {
                power=power*15/10;
                w.getTraining().end("Giftklinge");
            }
            wound(w,enemy,"poison",power,4,40);
        });
    }

    /** @param source immutable caster identity for refresh matching
     * @param type damage category
     * @param power fixed damage per pulse
     * @param level caster's level at application
     * @param ordinary whether the original caster was ordinary wildlife
     * @param factor outgoing power at application */
    private record AppliedPulse(UUID source,String type,long power,int level,boolean ordinary,int factor) {}

    /** @param owner exact original source while still present, null once detached
     * @param enemy recipient
     * @param pulse fixed damage definition after a committed application
     * @param left pulses remaining
     * @param due next tick
     * @param period simulation steps */
    private record Wound(Body owner,Body enemy,AppliedPulse pulse,int left,long due,int period) {}
    /** Personal pulses cannot trigger weapons. */
    private final List<Wound> wounds=new java.util.ArrayList<>();

    /** @param w source
     * @param target original receiver
     * @param type damage category
     * @param power per pulse
     * @param count pulses
     * @param period interval */
    private void wound(Walker w,Npc target,String type,long power,int count,int period) {
        wound((Body)w,target,type,power,count,period);
    }

    /** @param source original authorised attacker or effect owner @param target original receiver
     * @param type damage category @param power per pulse @param count pulses @param period interval in steps */
    public void wound(Body source,Body target,String type,long power,int count,int period) {
        if (source instanceof ResidentNpc npc && !currentResident(npc)
                || target instanceof ResidentNpc recipient && !currentResident(recipient)) return;
        long due=ticks+period;
        var responsible=source.responsible();
        UUID owner=responsible instanceof Npc npc?npc.getCharacter().getId().value():responsible.getHero();
        var pulse=new AppliedPulse(owner,type,power,Math.max(1,source.combatLevel()),source instanceof ResidentNpc,source.getPower());
        for (var old:List.copyOf(wounds)) if (java.util.Objects.equals(old.pulse.source,owner) && old.enemy==target
                && old.pulse.type.equals(type)) {
            due=old.due;
            wounds.remove(old);
        }
        wounds.add(new Wound(source,target,pulse,count,due,period));
    }

    /** Release applied damage without a new target grant, weapon callback or spatial pursuit. */
    private void wounds() {
        for (var wound:List.copyOf(wounds)) {
            var target=wound.enemy;
            if (!target.alive() || target.returning()) { wounds.remove(wound); continue; }
            if (ticks<wound.due) continue;
            if (policy.personalResidual(target)) {
                var pulse=wound.pulse;
                var source=localEffectSource(wound.owner)?wound.owner:target;
                var part=new Damage.Part(pulse.type,0,0,pulse.power,false,false,false);
                var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,false);
                boolean ordinary=pulse.ordinary || target instanceof ResidentNpc;
                int levelFactor=combatLevels!=null && ordinary
                        ?combatLevels.basisPoints(pulse.level,Math.max(1,target.combatLevel())):Damage.ONE;
                var hit=Damage.resolve(attack,target.getDefence(),draw(source,target,"magic/"+pulse.type),Damage.ONE,levelFactor,
                        (kind,value)->value);
                health.attached(source,target,hit,pulse.factor);
            }
            wounds.remove(wound);
            if (wound.left>1) wounds.add(new Wound(wound.owner,target,wound.pulse,wound.left-1,
                    ticks+wound.period,wound.period));
        }
    }

    /** @param source possible original actor @return current source relationship without resolving a replacement */
    private boolean localEffectSource(Body source) {
        if (source==null || !source.alive() || source.returning()) return false;
        var owner=source.responsible();
        if (owner instanceof Walker walker) return walkers.get(walker.getHero())==walker;
        return owner==patrol || owner instanceof Npc npc && residents.contains(npc);
    }

    /** Validated server effect authority. */
    @FunctionalInterface public interface Cleanser {
        /** @param id verified recipient
         * @param magic curse or magic category
         * @param apply consume effect
         * @return valid candidate exists */
        boolean remove(UUID id,boolean magic,boolean apply);
    }

    /** Defaults to no dispellable effects. */
    private Cleanser cleanse=(id,magic,apply)->false;

    /** @param authority server effect owner */
    public void cleanser(Cleanser authority) { cleanse=authority; }

    /** Battle resurrection authority for this instance. */
    private final Recalls recalls=new Recalls();

    /** @param allowed deployment encounter rule */
    public void recalls(boolean allowed) {
        recalls.setEnabled(allowed);
        for (var placed:encounters) placed.recalls.setEnabled(allowed);
    }

    /** @param fight current encounter @param authority offers and consumption for this encounter */
    private record Rescue(Encounter fight,Recalls authority) {}

    /** @param id prepared attempt @return only the authority for that attempt or null */
    private Rescue rescue(UUID id) {
        if (id==null) return null;
        if (id.equals(encounter.id())) return new Rescue(encounter,recalls);
        for (var placed:encounters) if (id.equals(placed.fight.id())) return new Rescue(placed.fight,placed.recalls);
        return null;
    }

    /** @param member fallen member @param id personal offer @return matching current attempt authority or null */
    private Rescue rescueOffer(Walker member,UUID id) {
        if (validRecallOffer(member,recalls.ticket(id),encounter,recalls)) return new Rescue(encounter,recalls);
        for (var placed:encounters) if (validRecallOffer(member,placed.recalls.ticket(id),placed.fight,placed.recalls))
            return new Rescue(placed.fight,placed.recalls);
        return null;
    }

    /** @param member fallen member @param ticket original offer, if issued by this fight
     * @param fight prospective binding @param authority corresponding attempt-local ledger
     * @return whether the offer still belongs to the exact authorized membership */
    private boolean validRecallOffer(Walker member,Recalls.Ticket ticket,Encounter fight,Recalls authority) {
        return ticket!=null && ticket.until()>clock.millis() && ticket.group().equals(team.apply(member.getHero()))
                && fight.includes(member.getHero()) && withinFight(fight,member.getPosition())
                && authority.available(ticket.group(),ticket.attempt(),fight);
    }

    /** @param fight current encounter @param position candidate @return whether the body remains inside its scope */
    private boolean withinFight(Encounter fight,Point position) {
        if (fight==encounter) return true;
        for (var placed:encounters) if (placed.fight==fight)
            return placed.plan.scope()!=EncounterPlan.Scope.AREA_WHILE_ACTIVE || affected(placed,position);
        return false;
    }

    /** @param caster local priest @param dead original death recipient @param rescue matching attempt
     * @param group original group @return whether both can take part in this internal rescue */
    private boolean validRecall(Walker caster,Walker dead,Rescue rescue,UUID group) {
        if (rescue==null || group==null) return false;
        var fight=rescue.fight;
        return caster.alive() && rescue.authority.available(group,fight.id(),fight)
                && fight.includes(caster.getHero()) && fight.includes(dead.getHero())
                && group.equals(team.apply(caster.getHero())) && group.equals(team.apply(dead.getHero()))
                && withinFight(fight,caster.getPosition()) && withinFight(fight,dead.getPosition())
                && dead.getBook().getLife().space(clock.millis()) && member(caster,dead,Prayer.range("Rückruf"));
    }

    /** @param caster original priest @param dead exact death recipient @param group original group
     * @return actual shared encounter available to the prayer */
    private UUID recallAttempt(Walker caster,Walker dead,UUID group) {
        if (validRecall(caster,dead,new Rescue(encounter,recalls),group)) return encounter.id();
        for (var placed:encounters) if (validRecall(caster,dead,new Rescue(placed.fight,placed.recalls),group)) return placed.fight.id();
        return null;
    }

    /** @param w dead member
     * @param id personal offer
     * @return permission checked before the atomic location transaction */
    private boolean mayAccept(Walker w,UUID id) {
        return rescueOffer(w,id)!=null;
    }

    /** @param owner origin
     * @param target original receiver or null for a ground circle
     * @param point fixed centre
     * @param power fixed value
     * @param remaining steps left
     * @param due release step
     * @param personalPower whether a carried renewal already accounts for the departed caster's power */
    private record Blessing(Walker owner,Body target,Point point,long power,int remaining,long due,boolean personalPower) {
        /** @param owner caster @param target recipient @param point ground centre
         * @param power nominal value @param remaining pulses @param due next pulse */
        Blessing(Walker owner,Body target,Point point,long power,int remaining,long due) {
            this(owner,target,point,power,remaining,due,false);
        }
    }

    /** Personal renewals and marks, plus ground circles. */
    private final List<Blessing> blessings=new java.util.ArrayList<>();

    /** @param w original caster
     * @param other potential member
     * @param range permitted range
     * @return visible member in this instance */
    private boolean member(Walker w,Walker other,double range) {
        return w==other || walkers.get(other.getHero())==other && policy.allies().test(w.getHero(),other.getHero())
                && near(w,other,range) && w.eyes.actor(w.getGeometry(),w.getPosition(),other,other.optics,ticks,Set.of())!=null;
    }

    /** @param w caster
     * @param centre selection origin
     * @param radius around the origin
     * @param max recipients
     * @param skip primary target or null
     * @return stable lowest relative health, then distance */
    private List<Walker> recipients(Walker w,Point centre,double radius,int max,Walker skip) {
        return recipients(w,centre,radius,max,skip,false);
    }

    /** Find eligible healing targets from the selected origin.
     * @param w caster
     * @param centre selection origin
     * @param radius around the origin
     * @param max recipients
     * @param skip excluded primary target
     * @param ground whether only the fixed centre supplies line of effect
     * @return eligible members in order of need and proximity */
    private List<Walker> recipients(Walker w,Point centre,double radius,int max,Walker skip,boolean ground) {
        var reach=new Navigation(geometry,0,List.of());
        return walkers.values().stream().filter(p->p!=skip && p.alive()
                && (ground ? p==w || policy.allies().test(w.getHero(),p.getHero()) : member(w,p,radius+Navigation.distance(w.getPosition(),centre)))
                && reach.reached(centre,p.getPosition(),radius))
                .sorted(java.util.Comparator.comparingDouble((Walker p)->(double)p.getBook().amount("Leben")/p.getBook().maximum("Leben"))
                        .thenComparingDouble(p->Navigation.distance(centre,p.getPosition()))).limit(max).toList();
    }

    /** Only active local aura sources. */
    private final Set<Walker> radiating=new java.util.LinkedHashSet<>();

    /** @param actor beneficiary
     * @param kind exact aura suffix
     * @return strongest single contribution */
    private boolean aura(Body actor,String kind) {
        if (actor.getHero()==null || !actor.alive()) return false;
        for (var w:radiating) if (w.alive() && w.getTraining().getPaladin().getAura().endsWith(kind)
                && (actor==w || policy.allies().test(w.getHero(),actor.getHero()) && near(w,actor,15))) return true;
        return false;
    }

    /** @param id verified hero
     * @return natural mana recovery multiplier */
    public int manaRecovery(UUID id) {
        var w=walkers.get(id);
        return 10000+(aura(w,"Zuversicht")?1000:0)+(w.getTraining().getPaladin().blessed("Segen der Weisheit",clock.millis())?1500:0);
    }

    /** @param w attacking actor
     * @param weapon physical weapon component
     * @return additive bonuses in basis points */
    private int directFactor(Body w,boolean weapon) {
        return 10000+(aura(w,"Eifers")?500:0)+(weapon && Training.of(w).getPaladin().blessed("Segen der Kraft",clock.millis())?500:0);
    }

    /** @param w verified caster
     * @return visible recipients only */
    private String holyStatus(Walker w) {
        var p=w.getTraining().getPaladin();
        var list=new java.util.ArrayList<String>();
        if (!p.getAura().isEmpty()) {
            list.add(p.getAura());
            for (var a:walkers.values()) if (a.alive() && member(w,a,15)) list.add(a.getName());
        }
        if (p.getBond() instanceof Walker a && member(w,a,15)) {
            list.add("Schutzbund "+a.getName());
            if (a.getLinks().stream().anyMatch(l->l.protector()!=w && l.share()>(w.getTraining().has("Schutzgelöbnis",ticks)?4500:3000)))
                list.add("Stärkere Übernahme");
        }
        for (var gift:w.getBook().gifts()) if (gift.until()>clock.millis())
            list.add(gift.kind()+" "+Math.ceilDiv(gift.until()-clock.millis(),1000)+" s");
        if (w.getTraining().getWarrior().guard()) list.add("Deckung");
        return String.join(" · ",list);
    }

    /** @param w paladin
     * @param request operation
     * @param art learned choice
     * @param enemy original hostile recipient
     * @param reference private observation
     * @param friendly original ally name
     * @param extra optional secondary targets
     * @param ground original ground selection for a prayer
     * @return private confirmation */
    private String holy(Walker w,UUID request,Training.Art art,Npc enemy,String reference,String friendly,boolean extra,Point ground) {
        var s=w.getTraining();
        var p=s.getPaladin();
        var name=art.scope();
        long now=clock.millis();
        Runnable pay=()->s.pay(art,request,ticks,now);
        if (name.startsWith("Aura ")) {
            if (p.getAura().equals(name)) { radiating.remove(w); p.setAura(""); s.remember(request,name); }
            else {
                if (ticks<p.getChange()) throw new IllegalArgumentException("Aura gesperrt");
                pay.run();
                p.setChange(ticks+100);
                radiating.add(w);
                p.setAura(name);
            }
        } else if (Set.of("Heiliger Hieb","Urteil","Herausforderung").contains(name)) {
            boolean judge=name.equals("Urteil"),taunt=name.equals("Herausforderung");
            var weapon=hand(w,"main");
            if (!near(w,enemy,taunt?20:judge?18:1.5) || !judge && !taunt && (weapon==null || s.getWarrior().guard()))
                throw new IllegalArgumentException("Ziel oder Hauptwaffe prüfen");
            pay.run();
            offensive(w);
            w.setHeading(Math.toDegrees(Math.atan2(enemy.getPosition().x()-w.getPosition().x(),w.getPosition().y()-enemy.getPosition().y())));
            if (taunt) {
                provoke(w,enemy);
                return name;
            }
            released(w,enemy);
            engage(w,enemy);
            engage(enemy,w);
            boolean bonus=!judge && p.getMarked()==enemy && s.has("Urteilsmarke",ticks);
            var attack=p.strike(name,judge?"":weapon.typeId(),enemy.behind(w),bonus);
            var hit=damage(w,enemy,attack,defence(enemy),name,(kind,value)->Damage.scale(value,directFactor(w,!kind.equals("holy"))
                    +(kind.equals("holy") && s.path().equals("Richter")?1000:0)));
            if (hit.total()>0 && s.path().equals("Richter") && s.getLevel()>=15) {
                if (judge) { p.setMarked(enemy); s.begin("Urteilsmarke",ticks,s.getLevel()>=50?200:120); }
                else if (bonus) p.setMarked(null);
            }
            health.hit(w,enemy,hit,0);
        } else if (name.equals("Weihe")) {
            pay.run();
            w.arrivalQuiet=null;
            p.setGround(w.getPosition());
            p.setDue(ticks+20);
            p.setExtra(extra);
            s.begin(name,ticks,161);
        } else if (name.equals("Schutzgelöbnis")) {
            if (!s.has("Schutzbund",ticks) || p.getBond()==null || !p.getBond().alive() || !near(w,p.getBond(),15)
                    || !policy.allies().test(w.getHero(),p.getBond().getHero())) throw new IllegalArgumentException("Kein Schutzbund");
            pay.run();
            s.begin(name,ticks,s.getLevel()>=50?160:120);
            combatSupport(w,p.getBond());
        } else if (name.equals("Zuflucht des Lichts")) {
            pay.run();
            s.begin(name,ticks,120);
        } else if (name.startsWith("Segen ") || Set.of("Schutzbund","Lichtbrücke","Opfer des Lichts").contains(name)) {
            boolean gift=name.startsWith("Segen ");
            var target=ally(w,friendly,gift?20:name.equals("Opfer des Lichts")?12:15);
            if (target==null || target==w && !gift) throw new IllegalArgumentException("Gruppenmitglied wählen");
            int cost=Math.ceilDiv(w.getBook().maximum("Leben")*15,100);
            if (name.equals("Opfer des Lichts") && w.getBook().amount("Leben")<cost+1000)
                throw new IllegalArgumentException("Zu wenig Leben");
            pay.run();
            if (gift) {
                target.getBook().bless(w.getHero(),new Abilities.Gift(name,now+300000));
                combatSupport(w,target);
            }
            else if (name.equals("Schutzbund")) {
                if (p.getBond()!=null) p.getBond().unlink(w);
                p.setBond(target);
                p.setSince(ticks);
                s.begin(name,ticks,160);
                combatSupport(w,target);
            }
            else if (name.equals("Lichtbrücke")) {
                p.setBridge(target);
                s.begin(name,ticks,200);
                combatSupport(w,target);
            }
            else { w.getBook().adjust("Leben",-cost,now); health.heal(w,target,cost*20L); }
        } else return pray(w,request,art,enemy,reference,friendly,ground);
        w.log(name);
        return name;
    }

    /** @param w paladin after movement, before damage */
    private void maintainHoly(Walker w) {
        var s=w.getTraining();
        var p=s.getPaladin();
        if (!w.alive()) { radiating.remove(w); p.setAura(""); p.setBridge(null); p.setGround(null); }
        if (s.getWarrior().guard() && !wears(w,"shield")) s.getWarrior().guard(ticks,false);
        if (p.getBridge()!=null && (!s.has("Lichtbrücke",ticks) || walkers.get(p.getBridge().getHero())!=p.getBridge()
                || !p.getBridge().alive() || !policy.allies().test(w.getHero(),p.getBridge().getHero()))) p.setBridge(null);
        if (p.getBond()!=null) {
            var b=p.getBond();
            b.unlink(w);
            if (!s.has("Schutzbund",ticks) || !w.alive() || !b.alive() || walkers.get(b.getHero())!=b
                    || !policy.allies().test(w.getHero(),b.getHero())) p.setBond(null);
            else if (near(w,b,15)) b.protect(new Settlement.Link(w,s.has("Schutzgelöbnis",ticks)?4500:3000,p.getSince()));
        }
        if (p.pulseDue(ticks)) {
            for (var npc:fieldTargets(w,p.getGround(),4,p.isExtra())) if (policy.allows(w,npc)
                    && policy.settlementAllows(p.getGround(),npc.getPosition())
                    && new Navigation(geometry,0,List.of()).reached(p.getGround(),npc.getPosition(),4))
                magicHit(w,npc,"holy",30000L+2000L*s.stats().get(4),false);
        }
    }

    /** @param w verified caster
     * @param request original invocation
     * @param art exact selection
     * @param enemy harmful target
     * @param reference private observation
     * @param friendly selected member
     * @param ground optional circle
     * @return preparation status */
    private String pray(Walker w,UUID request,Training.Art art,Npc enemy,String reference,String friendly,Point ground) {
        var state=w.getTraining();
        var name=art.scope();
        if (state.ready()>ticks || state.has("Zeitgewinn",ticks)) throw new IllegalArgumentException("Technik gesperrt");
        if (name.equals("Konzentrationsübung") || name.equals("Erholung")) {
            if (name.equals("Erholung") && retained(w.getHero())) throw new IllegalArgumentException("Kampf läuft");
            state.pay(art,request,ticks,clock.millis());
            if (name.equals("Erholung")) state.setResting(ticks);
            else state.begin(name,ticks,200);
            return name;
        }
        Body target=Prayer.harmful(name)?enemy:w;
        if (!Prayer.harmful(name) && !friendly.isEmpty() && !Set.of("Heilkreis","Zuflucht","Gruppenheilung","Gebet").contains(name))
            target=walkers.values().stream().filter(p->p.getName().equals(friendly)).findFirst().orElse(null);
        if (target==null || w.getBook().pending()!=null || w.getSpells().active()) throw new IllegalArgumentException("Ziel oder Vorbereitung prüfen");
        var prayer=state.getPrayer();
        var group=team.apply(w.getHero());
        var attempt=name.equals("Rückruf") && target instanceof Walker dead?recallAttempt(w,dead,group):null;
        prayer.prepare(name,target,reference,ground,group,attempt);
        if (!validPrayer(w)) throw new IllegalArgumentException("Voraussetzung für Gebet fehlt");
        prayer.start(request,art,target,ticks,clock.millis());
        if (target instanceof Npc) offensive(w);
        return name;
    }

    /** @param w caster
     * @return original target still eligible at this step */
    private boolean validPrayer(Walker w) {
        var p=w.getTraining().getPrayer();
        String name=p.getAction();
        if (Prayer.harmful(name)) return w.resolve(p.getReference())==p.getTarget() && near(w,p.getTarget(),Prayer.range(name));
        if (!(p.getTarget() instanceof Walker target) || !member(w,target,p.reach())) return false;
        if (Prayer.raises(name)) {
            if (!target.getBook().getLife().space(clock.millis()) || !target.getBook().getLife().saved().death().equals(p.getDeath())) return false;
            if (name.equals("Wiederbelebung")) return !encounterRecallBlocked(target.getHero()) && !retained(w.getHero()) && target.getCombat().session()==null;
            return validRecall(w,target,rescue(p.getAttempt()),p.getGroup());
        }
        return target.alive() && switch (name) {
            case "Heilkreis" -> ground(w,p.getGround(),20);
            case "Reinigung","Bann" -> cleanse.remove(target.getHero(),name.equals("Bann"),false);
            case "Rettungsgebet" -> !target.isRescue();
            default -> true;
        };
    }

    /** @param w caster
     * @param target chosen member
     * @param group exclusive shield group
     * @param units whole capacity
     * @param duration ticks */
    private void protect(Walker w,Body target,int group,int units,int duration) {
        target.getWards().removeIf(a->a.getEnd()<=ticks || a.getLeft()==0);
        if (target.getWards().stream().anyMatch(a->a.getPriority()==group && (a.getLeft()>units*10000L ||
                a.getLeft()==units*10000L && a.getEnd()>=ticks+duration))) return;
        target.getWards().removeIf(a->a.getPriority()==group);
        target.getWards().add(new Settlement.Ward(w,group,ticks+duration,Set.of(),units));
        combatSupport(w,target);
    }

    /** @param w source
     * @param target original target or null for a circle
     * @param power fixed grant
     * @param count pulses */
    private void bless(Walker w,Body target,long power,int count) {
        long due=ticks+(target instanceof Npc?40:20);
        for (var old:List.copyOf(blessings)) if (old.owner==w && old.target==target) {
            due=old.due;
            blessings.remove(old);
        }
        blessings.add(new Blessing(w,target,w.getTraining().getPrayer().getGround(),power,count,due));
    }

    /** Once per scheduled renewal, mark or circle. */
    private void pulses() {
        for (var b:List.copyOf(blessings)) {
            var w=b.owner;
            var target=b.target;
            if (walkers.get(w.getHero())!=w && !(target instanceof Walker) || target!=null && (!target.alive()
                    || target.getHero()!=null && walkers.get(target.getHero())!=target)) { blessings.remove(b); continue; }
            if (ticks<b.due) continue;
            if (target==null) for (var p:recipients(w,b.point,4,5,null,true)) health.heal(w,p,b.power);
            else if (target instanceof Npc npc) magicHit(w,npc,"shadow",b.power,false);
            else if (b.personalPower) health.personalHeal(target,b.power);
            else health.heal(w,target,b.power);
            blessings.remove(b);
            if (b.remaining>1) blessings.add(new Blessing(w,target,b.point,b.power,b.remaining-1,
                    ticks+(target instanceof Npc?40:20),b.personalPower));
        }
    }

    /** @param w priest whose reservation has just committed */
    private void deliver(Walker w) {
        var p=w.getTraining().getPrayer();
        p.markStarted(clock.millis());
        var t=p.getTarget();
        int wisdom=w.getTraining().stats().get(4),intellect=w.getTraining().stats().get(3);
        boolean master=w.combatLevel()>=50;
        int shadow=w.getTraining().path().equals("Schattenpriester")?11000:10000;
        if (w.getTraining().core(p.getAction()))
            w.getTraining().end("Konzentrationsübung");
        switch (p.getAction()) {
            case "Rückruf","Wiederbelebung" -> {
                boolean battle=p.getAction().equals("Rückruf");
                var offer=offer(t.getHero(),w.getName(),battle?Revival.Route.RECALL:Revival.Route.PRAYER);
                if (battle) rescue(p.getAttempt()).authority.offer(offer.id(),new Recalls.Ticket(p.getGroup(),p.getAttempt(),offer.until()));
            }
            case "Erneuerung" -> bless(w,t,50000L+2000L*wisdom,6);
            case "Heilkreis" -> bless(w,null,30000L+2000L*wisdom,8);
            case "Gebet" -> w.getBook().adjust("Mana",w.getBook().maximum("Mana")/20,clock.millis());
            case "Schattenmal" -> {
                if (t instanceof ResidentNpc) released(w,t);
                bless(w,t,Damage.scale(50000L+1500L*(intellect+wisdom),shadow),4);
            }
            case "Lichtfunke" -> magicHit(w,(Npc)t,"holy",draw(w,t,p.getAction()).nextInt(12,19)*10000L+3000L*(intellect+wisdom),true);
            case "Stille" -> {
                if (t instanceof ResidentNpc) released(w,t);
                t.getSpells().interrupt("",ticks+40);
            }
            case "Reinigung","Bann" -> { if (cleanse.remove(t.getHero(),p.getAction().equals("Bann"),true)) combatSupport(w,t); }
            case "Rettungsgebet" -> { t.setRescue(true); Training.of(t).begin(p.getAction(),ticks,120); combatSupport(w,t); }
            case "Schutzwort" -> protect(w,t,20,(20+2*wisdom)*(w.getTraining().path().equals("Bewahrer")?115:100)/100,160);
            case "Zuflucht" -> recipients(w,w.getPosition(),10,4,null).forEach(a->protect(w,a,21,15+wisdom,master?160:120));
            case "Gruppenheilung" -> recipients(w,w.getPosition(),15,5,null).forEach(a->health.heal(w,a,150000L+6000L*wisdom));
            case "Heilwelle" -> {
                health.heal(w,t,p.direct());
                for (var a:recipients(w,t.getPosition(),8,master?3:2,(Walker)t))
                    if (a.getBook().amount("Leben")<a.getBook().maximum("Leben")) health.heal(w,a,p.direct()*6/10);
            }
            case "Seelenband" -> {
                var part=new Damage.Part("shadow",0,0,Damage.scale(90000L+2000L*(wisdom+intellect),shadow),false,false,false);
                var attack=new Damage.Attack(List.of(part),0,false,0,10000,0,0,false);
                var damage=damage(w,t,attack,t.getDefence(),p.getAction(),(k,v)->v);
                released(w,t);
                engage(w,t);
                engage(t,w);
                var injured=recipients(w,w.getPosition(),15,1,null).getFirst();
                health.soul(w,t,damage,injured,master?4000:3000);
            }
            default -> health.heal(w,t,p.direct());
        }
        w.log(p.getAction()+" · ausgelöst");
    }

    /** @param caster source of an already released effect
     * @param victim original body or null for a field
     * @param centre fixed field centre or null for burning
     * @param power fixed pulse
     * @param step next release
     * @param left remaining pulses
     * @param extra include other hostiles */
    private record Flame(Walker caster,Npc victim,Point centre,long power,long step,int left,boolean extra) {}

    /** Released flames independent of current specialisation. */
    private final List<Flame> flames=new java.util.ArrayList<>();

    /** A flower uses the same visibility scale as loose objects. */
    private static final Sight.Target QUEST_FLOWER=new Sight.Target(240,110);

    /** @param id verified personal observer
     * @param point authoritative site position
     * @return true for a site in the actor's current personal visibility */
    public boolean questSiteVisible(UUID id,Point point) {
        var actor=walkers.get(id);
        return actor!=null && actor.alive() && actor.eyes.sight().detail(actor.getGeometry(),actor.getPosition(),point,QUEST_FLOWER,false)
                .compareTo(Sight.Detail.APPEARANCE)>=0;
    }

    /** @param id verified collector
     * @param point authoritative site position
     * @return true while within pickup distance and present on the same side of an obstacle */
    public boolean questSiteReachable(UUID id,Point point) {
        var actor=walkers.get(id);
        return questSiteVisible(id,point) && new Navigation(actor.getGeometry(),0,List.of()).reached(actor.getPosition(),point,Game.REACH);
    }

    /** @param id collector
     * @param request original client action echoed after durable quest progress */
    public void questSiteCollected(UUID id,String request) {
        var actor=walkers.get(id);
        actor.notice="Blume gesammelt · Questfortschritt bestätigt";
        actor.reply=request;
    }

    /** @param w caster
     * @param target proposed ground
     * @param reach permitted radius
     * @return currently visible point */
    private boolean ground(Walker w,Point target,int reach) {
        return target!=null && target.x()>=0 && target.y()>=0 && target.x()<geometry.width() && target.y()<geometry.height()
                && Navigation.distance(w.getPosition(),target)<=reach
                && w.eyes.sight().sees(w.getGeometry(),w.getPosition(),(int)target.x(),(int)target.y());
    }

    /** @param w caster
     * @param id request
     * @param art authorised spell
     * @param target live enemy
     * @param reference observation
     * @param extra include additional hostiles
     * @param point ground target
     * @return confirmed preparation */
    private String magic(Walker w,UUID id,Training.Art art,Npc target,String reference,boolean extra,Point point) {
        var state=w.getTraining();
        var mage=state.getMage();
        var name=art.scope();
        if (state.has("Zeitgewinn",ticks) || state.ready()>ticks || w.getActions().interval(ticks)>0) throw new IllegalArgumentException("Zauber gesperrt");
        int reach=mage.range(name);
        if (reach>0 && !near(w,target,reach)) throw new IllegalArgumentException("Ziel oder Reichweite prüfen");
        if (name.startsWith("Geist ")) {
            if (w.getSpells().companion(ticks)==null) throw new IllegalArgumentException("Kein Geist");
            mage.setOrder(name);
            mage.setEnemy(reference);
            state.remember(id,name);
            if (name.equals("Geist greift an")) w.arrivalQuiet=null;
            return name;
        }
        if (name.equals("Konzentrationsübung") || name.equals("Erholung")) {
            if (name.equals("Erholung") && retained(w.getHero())) throw new IllegalArgumentException("Kampf läuft");
            state.pay(art,id,ticks,clock.millis());
            if (name.equals("Erholung")) state.setResting(ticks);
            else state.begin(name,ticks,200);
            return name;
        }
        if (name.equals("Blinzeln") && (!ground(w,point,8) || !w.navigation(obstacles(w)).canMove(w.getPosition(),point))
                || name.equals("Flammenfeld") && (!ground(w,point,20) || !policy.settlementAllows(w.getPosition(),point))
                || name.equals("Zauberstab") && !wears(w,"wand")
                || name.equals("Flammenstoß") && flames.stream().noneMatch(f->f.victim==target)
                || name.equals("Gegenzauber") && target.getSpells().casting().isEmpty()
                || name.equals("Elementargeist") && !w.navigation(obstacles(w)).canMove(w.getPosition(),w.getPosition()))
            throw new IllegalArgumentException("Voraussetzung für Zauber fehlt");
        mage.start(id,art,reach>0?target:w,ticks,clock.millis());
        mage.setKey(reference);
        mage.setGround(point);
        mage.setExtra(extra);
        if (reach>0) offensive(w);
        else if (name.equals("Flammenfeld") || name.equals("Frostkreis")) w.arrivalQuiet=null;
        w.log(name);
        return name;
    }

    /** @param w caster
     * @param name exact school action
     * @param target independently checked target */
    private void impulse(Walker w,String name,Npc target) {
        var mage=w.getTraining().getMage();
        var power=mage.power(name,draw(w,target,name));
        if (name.equals("Eislanze") && (target.getTraining().has("Frost",ticks) || target.getTraining().has("Eis",ticks)))
            power=power*125/100;
        boolean frost=w.getTraining().path().equals("Frostmagier");
        boolean immune=target.getDefence().immune().contains("slow");
        if (frost && immune && name.equals("Frostpfeil")) power=power*110/100;
        var result=magicHit(w,target,Mage.school(name),power,true);
        if (result.total()<=0) return;
        if (name.equals("Frostpfeil") && !immune) target.getTraining().begin(frost?"Eis":"Frost",ticks,80);
        if (Mage.fireball(name) && w.getTraining().path().equals("Feuermagier")) {
            flames.removeIf(f->f.caster==w && f.victim==target);
            long raw=result.parts().getFirst().raw();
            flames.add(new Flame(w,target,null,raw/15,ticks+40,w.combatLevel()>=50?4:3,false));
        }
    }

    /** @param source caster or companion
     * @param recipient approved target
     * @param type resistance key
     * @param power fixed damage
     * @param direct direct hit breaks control
     * @return mitigated damage */
    private Damage.Hit magicHit(Body source,Npc recipient,String type,long power,boolean direct) {
        var part=new Damage.Part(type,0,0,power,false,false,direct);
        var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,false);
        if (policy.settlementAllows(source,recipient)) {
            if (direct || !(recipient instanceof ResidentNpc)) released(source,recipient);
            engage(source.responsible(),recipient);
            engage(recipient,source);
        }
        var hit=damage(source,recipient,attack,recipient.getDefence(),"magic/"+type,
                (kind,value)->direct?Damage.scale(value,directFactor(source,false)):value);
        if (direct && hit.total()>0) recipient.getTraining().end("Frostkreis");
        if (direct) health.hit(source,recipient,hit,0);
        else health.residual(source,recipient,hit);
        return hit;
    }

    /** @param w controlling mage
     * @param recipient original validated target */
    private void releaseMagic(Walker w,Body recipient) {
        var state=w.getTraining();
        var mage=state.getMage();
        var name=mage.action();
        mage.setPaid(mage.getPaid()+1);
        if (state.core(name))
            state.end("Konzentrationsübung");
        var target=recipient instanceof Npc n?n:null;
        switch (name) {
            case "Meditation" -> w.getBook().adjust("Mana",w.getBook().maximum("Mana")/20,clock.millis());
            case "Zeitgewinn" -> { w.stop(); state.begin(name,ticks,60); }
            case "Blinzeln" -> {
                w.stop();
                moved(w.getHero(),w.getPosition(),mage.getGround(),true);
                w.relocate(mage.getGround());
                enforceSettlement();
                locate(w.getHero(),w.getPosition());
                w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
            }
            case "Barriere" -> protect(w,w,1,30+state.stats().get(3),160);
            case "Flammenfeld" -> flames.add(new Flame(w,null,mage.getGround(),mage.power(name,draw(w,null,name)),ticks+20,6,mage.isExtra()));
            case "Frostkreis" -> sweep(w,null,5,180,mage.isExtra(),5).forEach(n->{
                if (n instanceof ResidentNpc) released(w,n);
                n.getTraining().begin(name,ticks,60);
            });
            case "Verwandlung" -> {
                if (target instanceof ResidentNpc) released(w,target);
                if (!target.getDefence().immune().contains("control")) {
                    target.getActions().cancel();
                    target.getTraining().begin(name,ticks,160);
                }
            }
            case "Magie lösen" -> {
                if (target instanceof ResidentNpc) released(w,target);
                target.getWards().stream().filter(a->a.getPriority()==1)
                        .max(java.util.Comparator.comparingInt(a->a.getPriority())).ifPresent(target.getWards()::remove);
            }
            case "Gegenzauber" -> {
                if (target instanceof ResidentNpc) released(w,target);
                target.getSpells().interrupt(target.getSpells().casting(),ticks+60);
            }
            case "Flammenstoß" -> sweep(w,null,28,180,mage.isExtra(),8).stream()
                    .filter(n->n!=target && near(target,n,3)).limit(3).forEach(n->impulse(w,name,n));
            case "Arkane Welle" -> {
                w.setHeading(Math.toDegrees(Math.atan2(target.getPosition().x()-w.getPosition().x(),w.getPosition().y()-target.getPosition().y())));
                sweep(w,target,10,45,mage.isExtra(),state.getLevel()>=50?6:4).forEach(n->impulse(w,name,n));
            }
            default -> {
                impulse(w,name,target);
                if (name.equals("Arkanstrahl") && mage.getPaid()==3 && state.path().equals("Arkanist"))
                    w.getBook().adjust("Mana",6000,clock.millis());
            }
        }
        w.log(name+" · ausgelöst");
    }

    /** @param w mage
     * @param recipient originally authorised target
     * @return whether the spell is still permitted */
    private boolean permitsMagic(Walker w,Body recipient) {
        var mage=w.getTraining().getMage();
        String name=mage.action();
        if (recipient!=w && (w.resolve(mage.getKey())!=recipient || !near(w,recipient,mage.range(name)))) return false;
        return switch (name) {
            case "Blinzeln" -> ground(w,mage.getGround(),8) && w.navigation(obstacles(w)).canMove(w.getPosition(),mage.getGround());
            case "Flammenfeld" -> ground(w,mage.getGround(),20) && policy.settlementAllows(w.getPosition(),mage.getGround());
            case "Elementargeist" -> w.navigation(obstacles(w)).canMove(w.getPosition(),w.getPosition());
            case "Zauberstab" -> wears(w,"wand");
            case "Gegenzauber" -> !recipient.getSpells().casting().isEmpty();
            default -> true;
        };
    }

    /**
     * Follow the owner and publish the new position before combat.
     * @param w controlling mage
     */
    private void moveSpirit(Walker w) {
        var spirit=w.spirit;
        var mage=w.getTraining().getMage();
        if (spirit==null || mage.getOrder().equals("Geist hält inne")) return;
        if (w.getSpells().companion(ticks)!=spirit) return;
        if (Navigation.distance(spirit.getPosition(),w.getPosition())<=2) { spirit.clearRoute(); spirit.unblocked(); return; }
        var previous=spirit.getPosition();
        spirit.setBefore(previous);
        if (spirit.getTarget()!=null && !spirit.getTarget().equals(w.getPosition()) && ticks%5==0) spirit.clearRoute();
        moveNpc(spirit,new NpcGoal("follow",w,w.getPosition(),1,nearSide(spirit.getPosition(),w.getPosition(),1),
                point->Navigation.distance(point,w.getPosition())<=2),5,obstacles(w));
        relocateNpc(spirit,previous);
    }

    /**
     * Resolve the companion attack against current positions.
     * @param w controlling mage after the movement phase
     */
    private void spirit(Walker w) {
        var spirit=w.spirit;
        var mage=w.getTraining().getMage();
        if (mage.getNext()>ticks || mage.getOrder().equals("Geist folgt") || mage.getOrder().equals("Geist hält inne")) return;
        var target=mage.getOrder().equals("Geist greift an")?w.resolve(mage.getEnemy()):w.getActions().target();
        if (target==null && mage.getOrder().equals("Geist greift an")) {
            mage.setEnemy("");
            mage.setOrder("Geist folgt");
        }
        if (target instanceof Npc npc && policy.allows(spirit,target) && near(spirit,target,15)
                && w.eyes.actor(w.getGeometry(),w.getPosition(),npc,npc==patrol?Perception.DRAGON:GUARD,ticks,Set.of())!=null) {
            magicHit(spirit,npc,"arcane",60000,true);
            mage.setNext(ticks+40);
        }
    }

    /** Each field uses its original point. Burning refreshes only the source's own timer. */
    private void flames() {
        for (var fire:List.copyOf(flames)) {
            var w=fire.caster;
            if (walkers.get(w.getHero())!=w || fire.victim!=null && !fire.victim.alive()) { flames.remove(fire); continue; }
            if (ticks<fire.step) continue;
            if (fire.victim!=null) {
                if (policy.residual(w,fire.victim)) magicHit(w,fire.victim,"fire",fire.power,false);
            } else fieldTargets(w,fire.centre,3,fire.extra).stream()
                    .filter(n->policy.allows(w,n))
                    .filter(n->policy.settlementAllows(fire.centre,n.getPosition()))
                    .filter(n->Navigation.distance(n.getPosition(),fire.centre)<=3)
                    .filter(n->new Navigation(geometry,0,List.of()).reached(fire.centre,n.getPosition(),3))
                    .limit(5).forEach(n->magicHit(w,n,"fire",fire.power,false));
            flames.remove(fire);
            if (fire.left>1) flames.add(new Flame(w,fire.victim,fire.centre,fire.power,ticks+(fire.victim==null?20:40),
                    fire.left-1,fire.extra));
        }
    }

    /** @param caster character with a server-selected spell definition */
    private void cast(Walker caster) {
        if (caster.getTraining().job().equals("PRIEST") || caster.getTraining().job().equals("PALADIN")) {
            for (var released:caster.getSpells().step(ticks,clock.millis(),List.of(),(s,t)->validPrayer(caster)))
                deliver(caster);
            return;
        }
        if (caster.getTraining().job().equals("MAGE")) {
            for (var released:caster.getSpells().step(ticks,clock.millis(),List.of(),(s,t)->permitsMagic(caster,t)))
                releaseMagic(caster,released.recipient());
            return;
        }
        var candidates=new java.util.ArrayList<Body>(residents);
        if (patrol!=null) candidates.add(patrol);
        var released=caster.getSpells().step(ticks,clock.millis(),candidates,
                (source,recipient)->switch (caster.spellShape) {
                    case SPIRIT -> source==recipient;
                    case BOLT -> caster.resolve(caster.spellKey)==recipient;
                    case CIRCLE,CHAIN -> recipient==patrol && policy.allows(caster,recipient) && caster.eyes.actor(caster.getGeometry(),caster.getPosition(),patrol,
                            Perception.DRAGON,ticks,Set.of())!=null;
                });
        for (var effect:released) {
            var part=new Damage.Part(effect.school(),0,0,effect.power(),false,false,true);
            var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,false);
            var result=damage(caster,effect.recipient(),attack,effect.recipient().getDefence(),"spell/"+effect.school(),(kind,value)->value);
            released(caster,effect.recipient());
            engage(caster,effect.recipient());
            engage(effect.recipient(),caster);
            health.hit(caster,effect.recipient(),result,0);
            caster.notice="Zauberwert "+result.rounded();
        }
    }

    /** @param id controlled visitor
     * @return available stamina in thousandths */
    public int stamina(UUID id) { return abilities(id).available("Ausdauer"); }

    /** @param id verified hero
     * @return current personal resources */
    public Abilities abilities(UUID id) { reconcileRevival(); return walkers.get(id).getBook(); }

    /** @param id verified hero
     * @param book restored personal state */
    public void abilities(UUID id,Abilities book) {
        walkers.get(id).setBook(book);
        refreshLife(walkers.get(id));
    }

    /**
     * Access dirty pages without observing or reloading a cold page.
     * @param id verified active character
     * @return current private exploration
     */
    public Knowledge memory(UUID id) { return walkers.get(id).knowledge; }

    /**
     * @param id verified active character
     * @return private exploration for checkpointing and presentation
     */
    public Knowledge knowledge(UUID id) {
        var w=walkers.get(id);
        if (w.knowledge.outdated(w.getGeometry())) w.knowledge.observe(w.getGeometry(),w.getPosition(),w.eyes.sight());
        return w.knowledge;
    }

    /**
     * Install an already validated and committed local landing, including after a lost reply.
     * @param id target with the same controlling visit
     * @param point authoritative destination
     */
    public void land(UUID id,Point point) {
        var walker=walkers.get(id);
        walker.getActions().move();
        walker.stop();
        relocateWalker(walker,point);
        enforceSettlement();
        checkOffer(id);
        walker.notice="Versetzt";
    }

    /** Publish a confirmed discontinuity without touching a prepared spell or attack.
     * @param walker original living visitor
     * @param point prevalidated authoritative position */
    private void relocateWalker(Walker walker,Point point) {
        for (var observer:walkers.values())
            if (observer==walker || observer.eyes.displayed(walker)) observer.discontinuity++;
        moved(walker.getHero(),walker.getPosition(),point,true);
        walker.relocate(point);
        locate(walker.getHero(),point);
        walker.knowledge.arrive(walker.getGeometry(),point,walker.eyes.sight());
    }

    /** Detect teleports affecting already disclosed positions, including short jumps.
     * @param id observer in this instance
     * @return local display generation only */
    public long discontinuity(UUID id) { return walkers.get(id).discontinuity; }

    /**
     * @param kind public tool category
     * @param key technical reference, never an account key
     * @param label visible name or type
     * @param position absolute location
     * @param seconds remaining refill time, negative when inapplicable
     */
    public record Entry(String kind,String key,String label,Point position,long seconds) {}

    /**
     * @param action privileged operation
     * @param key verified entity key or site
     * @param point requested placement if applicable
     * @param type proposed catalogue entry
     * @param persist atomic storage boundary supplied by the session authority
     * @return affected key, including a new piece ID when created
     */
    public String intervene(String action,String key,Point point,String type,
                            java.util.function.Consumer<Intervention> persist) {
        if (action.equals("teleport")) {
            UUID id=UUID.fromString(key);
            var walker=walkers.get(id);
            if (walker==null || !walker.navigation(obstacles(walker)).canMove(point,point))
                throw new IllegalArgumentException("Ungültiges Teleportziel.");
            persist.accept(new Intervention(action,key,walker.getPosition(),point,"","",null));
            land(id,point);
            return key;
        }
        if (action.equals("relocate")) {
            if (patrol==null || !key.equals("dragon") || !patrol.navigation(List.of()).canMove(point,point)
                    || walkers.values().stream().anyMatch(w->Navigation.distance(w.getPosition(),point)<w.getRadius()+patrol.getRadius()))
                throw new IllegalArgumentException("Ungültiger NPC-Standort.");
            persist.accept(new Intervention(action,key,patrol.getPosition(),point,"","",null));
            geometry.getRegions().relocate(patrol.getPosition(),point,Perception.DRAGON);
            patrol.relocate(point,ticks);
            return key;
        }
        var pieces=new LinkedHashMap<>(stock.pieces());
        var vacant=new LinkedHashMap<>(stock.vacant());
        ItemInstance old=null,created=null;
        switch (action) {
            case "createItem" -> created=ItemInstance.create(type,point,null);
            case "moveItem","changeItem","removeItem" -> {
                old=pieces.remove(key);
                if (old==null || old.position()==null) throw new IllegalArgumentException("Kein Bodenstück.");
                if (Custody.floor(old)!=null && !action.equals("moveItem"))
                    throw new IllegalArgumentException("Dauerhafte Ablage");
                if (action.equals("removeItem")) {
                    if (old.spawnId()!=null) vacant.put(old.spawnId(),0L);
                } else {
                    if (action.equals("changeItem") && old.spawnId()!=null)
                        throw new IllegalArgumentException("Nur freie Stücke können den Typ wechseln.");
                    if (old.craft()!=null && action.equals("changeItem"))
                        throw new IllegalArgumentException("Variante kann nicht umgewandelt werden");
                    created=new ItemInstance(key,action.equals("changeItem")?type:old.typeId(),
                            action.equals("moveItem")?point:old.position(),old.spawnId(),null,false,old.lot(),null,old.craft(),old.guard());
                }
            }
            case "refill" -> {
                if (vacant.remove(key)==null) throw new IllegalArgumentException("Keine freie Fundstelle.");
                var site=stock.spawns().get(key);
                created=ItemInstance.create(site.typeId(),site.position(),key);
            }
            default -> throw new IllegalArgumentException("Unbekannter Magierauftrag.");
        }
        if (created!=null) {
            if (!new Navigation(geometry,0,List.of()).canMove(created.position(),created.position()))
                throw new IllegalArgumentException("Ungültiger Ablageort.");
            pieces.put(created.id(),created);
        }
        var next=new ItemStock(stock.spawns(),pieces,vacant);
        String affected=action.equals("createItem")?created.id():key;
        persist.accept(new Intervention(action,affected,old==null?null:old.position(),created==null?null:created.position(),
                old==null?"":old.typeId(),created==null?"":created.typeId(),next));
        publishStock(next);
        for (var w:walkers.values()) {
            w.eyes.forget(affected);
            if (w.pickup!=null && affected.equals(w.pickup.item())) {
                w.reply=w.pickup.requestId();
                w.notice="Gegenstand nicht verfügbar";
                w.stop();
            }
        }
        return created==null?key:created.id();
    }

    /** @return privileged instance inventory without personal possessions */
    public List<Entry> inspect() {
        var entries=new java.util.ArrayList<Entry>();
        walkers.forEach((id,w)->entries.add(new Entry("player",id.toString(),w.getName(),w.getPosition(),-1)));
        if (patrol!=null) entries.add(new Entry("npc","dragon",patrol.getName(),patrol.getPosition(),-1));
        for (var npc:residents) entries.add(new Entry("npc",npc instanceof ResidentNpc?npc.getCharacter().getId().value().toString():npc.getName(),
                npc.getName(),npc.getPosition(),-1));
        if (beacon!=null) entries.add(new Entry("light","beacon","Leuchtfeuer",beacon,-1));
        for (var item:stock.pieces().values()) if (item.position()!=null)
            entries.add(new Entry("item",item.id(),item.typeId(),item.position(),-1));
        long now=clock.millis();
        stock.spawns().forEach((key,site)->{
            Long due=stock.vacant().get(key);
            entries.add(new Entry(due==null?"spawn":"vacant",key,site.typeId(),site.position(),
                    due==null || due==0?-1:Math.max(0,(due-now+999)/1000)));
        });
        int i=0;
        for (var shape:geometry.obstacles())
            entries.add(new Entry("fixture","fixed-"+(++i),shape.kind(),new Point(shape.x(),shape.y()),-1));
        entries.sort(java.util.Comparator.comparing(Entry::kind).thenComparing(Entry::key));
        return List.copyOf(entries);
    }

    /** @return authoritative map for projection */
    public Editions terrain() { return geometry; }

    /**
     * Validate all fields together under the same lock as a simulation step.
     * @param target layer
     * @param base observed revision
     * @param cells local fields
     * @param restore optional revision to reverse
     * @param author acting account
     * @param description reason for the edit
     * @param persist durable writer, null for preflight
     * @return compared fields
     */
    public Editions.Revision edit(GroundDraft.Target target,int base,List<GroundDraft.Cell> cells,int restore,
                                  UUID author,String description,java.util.function.Consumer<Editions.Revision> persist) {
        load();
        var revision=geometry.prepare(target,base,cells,restore,author,clock.millis(),description);
        var preview=geometry.preview(revision);
        boolean live=target==GroundDraft.Target.INSTANCE;
        if (live) {
            for (var d:revision.changes()) for (var w:walkers.values()) {
                double dx=w.getPosition().x()-Math.clamp(w.getPosition().x(),d.x(),d.x()+1);
                double dy=w.getPosition().y()-Math.clamp(w.getPosition().y(),d.y(),d.y()+1);
                if (dx*dx+dy*dy<=w.getRadius()*w.getRadius())
                    throw new IllegalArgumentException("Spieler auf Feld "+d.x()+"/"+d.y());
            }
            for (var npc:residents) check(preview,npc.getPosition(),npc.getRadius(),"NPC");
            if (patrol!=null) {
                check(preview,patrol.getPosition(),patrol.getRadius(),"NPC");
                check(preview,patrol.home(),patrol.getRadius(),"Patrouille");
            }
            if (smith!=null) check(preview,smith.getThreat().home(),smith.getRadius(),"Dorfschmied");
            for (var item:stock.pieces().values()) if (item.position()!=null)
                check(preview,item.position(),0,"Bodenstück");
        } else {
            if (patrol!=null) check(preview,dragonStart,patrol.getRadius(),"NPC-Start");
            for (var item:stock.pieces().values()) if (Custody.floor(item)!=null)
                check(preview,item.position(),0,"Dauerhaftes Bodenstück");
        }
        check(preview,start,.43,"Start");
        for (var site:stock.spawns().values()) check(preview,site.position(),0,"Fundstelle");
        if (persist!=null) {
            persist.accept(revision);
            geometry.publish(revision);
        }
        return revision;
    }

    /**
     * @param map candidate geometry
     * @param point required position
     * @param radius ground clearance
     * @param role actor or item category
     */
    private static void check(Terrain map,Point point,double radius,String role) {
        if (!new Navigation(map,radius,List.of()).canMove(point,point))
            throw new IllegalArgumentException(role+" wäre blockiert.");
    }

    /** @return durable world name */
    public String level() { return level; }

    /**
     * @param centre query origin
     * @param range inclusive range
     * @return player identities from the authoritative index
     */
    public List<UUID> within(Point centre,double range) { return members.within(centre,range); }

    /**
     * @param id recipient
     * @return public actors and private command result
     */
    public Frame view(UUID id) {
        reconcileRevival();
        return project(id,null,Set.of());
    }

    /** Reuse unchanged object permissions for a single verified visit.
     * @param id verified viewer
     * @param issued last accepted sender marker, null for a full evaluation
     * @return the current authorised rows or an unchanged proof with fresh feedback */
    public Updates.Observation observation(UUID id,Updates.Mark issued) {
        return observation(id,issued,List.of());
    }

    /** Verify each source independently. Never propagate a borrowed observation through
     * another group member or use their cursor to acknowledge our own messages.
     * @param id verified viewer
     * @param issued last published object identity, absent on a required rebuild
     * @param donors newly authorised members of this instance
     * @return permitted rows and an identity bound to this exact set of donors */
    public Updates.Observation observation(UUID id,Updates.Mark issued,List<UUID> donors) {
        return observation(id,issued,donors,Set.of());
    }

    /** Project independently granted quest needs only onto the viewer's own identified rows.
     * @param id verified viewer @param issued last published permission identity
     * @param donors independent borrowed views @param suppliers exact needed blueprint IDs from this viewer's quests
     * @return permitted observations or proof that the prior rows remain valid */
    public Updates.Observation observation(UUID id,Updates.Mark issued,List<UUID> donors,Set<UUID> suppliers) {
        reconcileRevival();
        var self=walkers.get(id);
        var audience=self.audience;
        var grants=donors.isEmpty()?List.<Updates.Mark>of():donors.stream().map(this::source).toList();
        if (grants.equals(self.donors) && suppliers.equals(self.questSuppliers) && audience.current(issued,geometry,self,self.eyes,policy,ticks)) {
            var feedback=new Frame(++self.viewNumber,List.of(),Map.of(),Map.of(),Set.of(),
                    self.gait,self.notice,self.reply);
            return new Updates.Observation(feedback,audience.advance(),true,false);
        }
        boolean expired=audience.expired(geometry.getRegions().getChanges(),issued);
        audience.clear();
        var frame=combine(id,project(id,audience,suppliers),donors);
        self.donors=grants;
        self.questSuppliers=Set.copyOf(suppliers);
        return new Updates.Observation(frame,audience.finish(geometry,self,self.eyes),false,expired);
    }

    /** Refresh a donor's own sightings only. The donor's active connection may be stalled.
     * @param id currently authorised source
     * @return unique identity of the checked local observation */
    private Updates.Mark source(UUID id) {
        var donor=walkers.get(id);
        var proof=donor.sharing;
        if (proof.current(proof.mark(),geometry,donor,donor.eyes,policy,ticks)) return proof.mark();
        proof.clear();
        project(id,proof,Set.of());
        return proof.finish(geometry,donor,donor.eyes);
    }

    /** Stationary ground rows depend on their rays and loose pieces, never on a neighbour's gait.
     * @param eye original observer position
     * @param sight original eyesight
     * @param serial last checked world change
     * @param lines blocking geometry stamp
     * @param aliases revision of visible ground identities
     * @param ground released locations
     * @param types permitted types
     * @param grades base grades of identified pieces
     * @param loose actual identities retained only for the perception filter */
    private record Floor(Point eye,Sight sight,long serial,long lines,long aliases,Map<String,Point> ground,
                         Map<String,String> types,Map<String,ItemGrade> grades,Set<String> loose) {}

    /** Read indexed ground only when its proof is no longer sufficient.
     * @param self authorised observer
     * @param reuse allow a stationary observation
     * @return current permitted loose pieces */
    private Floor floor(Walker self,boolean reuse) {
        var prior=self.floor;
        var changes=geometry.getRegions().getChanges();
        if (reuse && prior!=null && prior.sight==self.eyes.sight() && prior.eye.equals(self.getPosition())
                && prior.lines>=0 && prior.lines==self.eyes.getGroundLines().stamp(self.getGeometry())
                && prior.aliases==self.eyes.groundAliases()
                && !changes.affects(prior.serial,self.getPosition(),self.eyes.sight(),self.eyes.itemRange(),true)) {
            if (prior.serial==changes.serial()) return prior;
            return self.floor=new Floor(prior.eye,prior.sight,changes.serial(),prior.lines,prior.aliases,
                    prior.ground,prior.types,prior.grades,prior.loose);
        }
        var ground=new LinkedHashMap<String,Point>();
        var types=new LinkedHashMap<String,String>();
        var grades=new LinkedHashMap<String,ItemGrade>();
        self.eyes.begin(self.getGeometry(),self.getPosition(),true);
        var local=itemsNear(self);
        candidatesTested+=local.size()+(beacon==null?0:1);
        var loose=new HashSet<String>();
        for (var item:local) {
            if (ground.size()>=ItemStock.MAX_GROUND) break;
            if (self.eyes.ground(self.getGeometry(),self.getPosition(),item,item.position(),ticks,ground,types,grades)) loose.add(item.id());
        }
        if (beacon!=null) self.eyes.ground(self.getGeometry(),self.getPosition(),null,beacon,ticks,ground,types,grades);
        self.eyes.getGroundLines().finish();
        var floor=new Floor(self.getPosition(),self.eyes.sight(),changes.serial(),self.eyes.getGroundLines().stamp(self.getGeometry()),
                self.eyes.groundAliases(),
                Map.copyOf(ground),Map.copyOf(types),Map.copyOf(grades),Set.copyOf(loose));
        if (reuse) self.floor=floor;
        return floor;
    }

    /** Collect the complete authorised reference, optionally registering personal dependencies.
     * @param id authorised visitor
     * @param audience current dependency collector or null for an independent full search
     * @param suppliers verified sources still needed by that personal viewer
     * @return the permitted projection */
    private Frame project(UUID id,Audience audience,Set<UUID> suppliers) {
        var self=walkers.get(id);
        self.eyes.begin(self.getGeometry(),self.getPosition(),false);
        var floor=floor(self,audience!=null);
        var ground=floor.ground;
        var types=new LinkedHashMap<>(floor.types);
        var carried=new HashSet<String>();
        var amounts=new LinkedHashMap<String,Integer>();
        var personal=loadout(id).carried();
        candidatesTested+=personal.size();
        for (var item:personal) {
            if (Craft.inserted(item)) continue;
            if (!item.equipped()) carried.add(item.id());
            types.put(item.id(),item.typeId());
            if (item.lot()!=null) amounts.put(item.id(),item.units());
        }
        var actors=new java.util.ArrayList<org.jadv.protocol.message.Actor>();
        var candidates=signatures.candidates(self.getPosition(),self.eyes.sight());
        if (!candidates.contains(id)) candidates.add(id);
        var nearby=new HashSet<Body>();
        var inhabitants=residentsNear(self);
        candidatesTested+=candidates.size()+inhabitants.size()+1;
        for (var key:candidates) {
            var w=walkers.get(key);
            nearby.add(w);
            var worn=loadout(key).worn();
            if (w!=self) candidatesTested+=worn.size();
            var equipment=new LinkedHashMap<String,String>();
            var slots=new LinkedHashMap<String,String>();
            var gearGrades=new LinkedHashMap<String,ItemGrade>();
            for (var item:worn) {
                var type=Game.ACCOUNT_TYPES.get(item.typeId());
                if ("bag".equals(type.modelId())) {
                    if (w==self) equipment.put(item.id(),item.typeId());
                    continue;
                }
                var places=Gear.slots(item);
                String handle=w==self?item.id():"worn-"+item.typeId();
                if (w!=self && "dagger".equals(item.typeId())) handle+="-"+places.getFirst();
                equipment.put(handle,item.typeId());
                if (Actor.GRADE_MODELS.contains(item.typeId())) gearGrades.put(handle,item.grade());
                for (String place:places) if (Actor.VISUAL_SLOTS.contains(place)) slots.put(place,handle);
            }
            var actor=w==self?w.ownView(ticks,equipment.keySet(),slots,gearGrades):
                    self.eyes.actor(self.getGeometry(),self.getPosition(),w,apparent(w,self.getPosition()),ticks,equipment.keySet(),slots,gearGrades);
            if (audience!=null) audience.watch(w,self,w.optics,self.eyes,actor,ticks);
            if (actor!=null) {
                actors.add(actor);
                if (w!=self) for (String item:actor.equipped()) types.put(item,equipment.get(item));
            }
        }
        for (var npc:inhabitants) {
            nearby.add(npc);
            var npcGear=npc.worn();
            var view=npcView(self,npc,npcGear.keySet());
            if (audience!=null) audience.watch(npc,self,GUARD,self.eyes,view,ticks);
            if (view!=null) {
                boolean needed=view.inspection()!=null && view.reference()>0 && !suppliers.isEmpty()
                        && npc instanceof ResidentNpc resident && !resident.isEncounterSummon()
                        && resident.getPlacement().kind().reward()!=null && suppliers.contains(resident.getPlacement().kind().blueprint());
                actors.add(needed?view.withQuestSupplier(true):view);
                for (String piece:view.equipped()) types.put(piece,npcGear.get(piece));
            }
        }
        self.eyes.retain(nearby,floor.loose);
        if (patrol!=null) {
            var dragon=npcView(self,patrol,Set.of());
            if (audience!=null) audience.watch(patrol,self,Perception.DRAGON,self.eyes,dragon,ticks);
            if (dragon!=null) actors.add(dragon);
        }
        self.eyes.getLines().finish();
        visible+=actors.size()+ground.size();
        return new Frame(++self.viewNumber,actors,ground,types,carried,self.gait,self.notice,self.reply,amounts,floor.grades);
    }

    /** Merge freshly verified group observations by body, never by label or position.
     * @param id recipient
     * @param own current personal observations
     * @param donors authorised observers in this instance
     * @return augmented frame with display-only aliases */
    public Frame borrow(UUID id,Frame own,List<UUID> donors) {
        for (var donor:donors) view(donor);
        return combine(id,own,donors);
    }

    /** Combine only observations rechecked by the caller in this writer turn.
     * @param id approved recipient
     * @param own own unaugmented observations
     * @param donors verified sources in stable order
     * @return display rows with no borrowed interaction rights */
    private Frame combine(UUID id,Frame own,List<UUID> donors) {
        var eyes=walkers.get(id).eyes;
        var shared=new java.util.LinkedHashSet<Npc>();
        for (var donor:donors) walkers.get(donor).eyes.share(shared);
        var actors=eyes.combine(own.actors(),shared,ticks);
        if (actors==own.actors()) return own;
        return new Frame(own.revision(),actors,own.ground(),own.types(),own.inventory(),
                own.gait(),own.notice(),own.replyId(),own.amounts(),own.groundGrades());
    }

    /** @param id verified owner
     * @param job class family
     * @param level current level
     * @param path trained direction
     * @param stats base attributes */
    public void train(UUID id,String job,int level,String path,List<Integer> stats) {
        var w=walkers.get(id);
        if (w.family==null || !w.family.name().equals(job)) throw new IllegalArgumentException("Falsche Ausbildung");
        w.getTraining().load(job,level,path,stats);
    }

    /** @param id active owner
     * @param practice verified skills in tenths */
    public void mastery(UUID id,Map<String,Integer> practice) {
        var walker=walkers.get(id);
        walker.practiceMastery=Map.copyOf(practice);
        walker.getTraining().getRogue().setStealth(practice.getOrDefault("Schleichen",0)/10);
        walker.getTraining().setHealing(practice.getOrDefault("Heilkunst",0)/10);
        walker.getTraining().getMage().setFire(practice.getOrDefault("Feuer",0)/10);
    }

    /** @param id verified owner of the current view
     * @return the confirmed skill of the equipped ordinary weapon, or an empty string when unavailable */
    public String weaponMastery(UUID id) {
        if (weaponPractice==null) return "";
        var walker=walkers.get(id);
        var held=walker.ordinaryHand();
        if (held==null) return "";
        String skill=WeaponPractice.skill(held.typeId());
        if (skill==null) return "";
        int tenths=walker.practiceMastery.getOrDefault(skill,0);
        return skill+" "+tenths/10+","+tenths%10;
    }

    /** @param name exact title
     * @param scope cooldown
     * @param cost visible currency */
    public record Technique(String name,String scope,String cost) {}

    /** @param id authenticated character
     * @return own unlocked techniques */
    public List<Technique> training(UUID id) {
        var school=walkers.get(id).getTraining();
        return school.arts().stream().map(a->new Technique(a.title(),a.scope(),school.cost(a,ticks)+" "+a.pool())).toList();
    }

    /** @param id authenticated character
     * @return personal stance */
    public String posture(UUID id) {
        var school=walkers.get(id).getTraining();
        if (school.job().equals("PALADIN")) return holyStatus((Walker)school.getOwner());
        if (school.job().equals("ROGUE")) {
            var w=(Walker)school.getOwner();
            var blade=hand(w,"main");
            var poison=blade==null || blade.craft()==null?null:blade.craft().coating();
            var ammo=ammunition(w);
            return (school.getRogue().isSneaking()?"Schleichen":"Sichtbar")+(school.has("Rauchbombe",ticks)?" · Rauch":"")
                    +" · Pfeile "+(ammo==null?0:ammo.units())+(school.getRogue().isReload()?" · Nachladen":"")
                    +" · Gift "+(poison!=null && poison.until()>clock.millis()?poison.charges():0);
        }
        if (school.job().equals("PRIEST")) {
            var w=(Walker)school.getOwner();
            var rows=new java.util.ArrayList<String>();
            for (var other:recipients(w,w.getPosition(),25,5,null)) {
                long shield=other.getWards().stream().filter(a->a.getEnd()>ticks).mapToLong(a->a.getLeft()).sum();
                long count=blessings.stream().filter(b->b.owner==w && b.target==other).mapToLong(b->b.remaining).sum();
                rows.add(other.getName()+" · Leben "+other.getBook().amount("Leben")/1000+" / "+other.getBook().maximum("Leben")/1000
                        +" · Schutz "+shield/Damage.ONE+" · Erneuerung "+count
                        +(cleanse.remove(other.getHero(),false,false)?" · Reinigung":"")+(cleanse.remove(other.getHero(),true,false)?" · Bann":""));
            }
            return String.join("\n",rows);
        }
        if (school.job().equals("MAGE")) {
            var w=school.getOwner();
            var details=new java.util.ArrayList<String>();
            for (String key:List.of("fire","frost","arcane")) {
                String label=key.equals("fire")?"Feuer":key.equals("frost")?"Frost":"Arkan";
                long left=w.getSpells().locked(key,ticks);
                if (left>0) details.add(label+" gesperrt "+left+" ms");
                if (w.getSpells().casting().equals(key)) details.add(label+" · Vorbereitung "+school.getMage().action());
            }
            for (var ward:w.getWards()) if (ward.getSource()==w && ward.getEnd()>ticks && ward.getLeft()>0)
                details.add("Barriere "+ward.getLeft()/Damage.ONE+" · "+Math.ceilDiv(ward.getEnd()-ticks,20)+" s");
            var spirit=w.getSpells().companion(ticks);
            if (spirit!=null) details.add("Geist "+Math.ceilDiv(w.getSpells().getCompanionEnd()-ticks,20)+" s · "+school.getMage().getOrder());
            return String.join("\n",details);
        }
        if (!school.job().equals("WARRIOR")) return "";
        return school.getWarrior().getStance()+(school.getWarrior().guard()?" · Deckung":"");
    }

    /** @param id authenticated character
     * @return relative stamina regeneration */
    public int recovery(UUID id) {
        var school=walkers.get(id).getTraining();
        return (school.getWarrior().guard()?2500:10000)*(100+(school.has("Durchhalteruf",ticks)?15:0)+(aura(school.getOwner(),"Zuversicht")?10:0))/100;
    }

    /** @param actor origin
     * @param key authorised equipment type
     * @return usable equipped instance */
    private boolean wears(Body actor,String key) {
        return stock!=null && stock.loadout(actor.getHero().toString()).worn().stream().anyMatch(p->p.typeId().equals(key)
                && (p.craft()==null || p.craft().intact()));
    }

    /** @param w origin
     * @param other visible target
     * @param limit allowed range
     * @return unobstructed target */
    private boolean near(Body w,Body other,double limit) {
        return other!=null && Navigation.distance(w.getPosition(),other.getPosition())<=limit
                && w.getActions().reaches(other,new Actions.Weapon("",limit,0,1,1,0));
    }

    /** @param w caster
     * @param name visible ally
     * @param radius cast radius
     * @return living party member or null */
    private Walker ally(Walker w,String name,double radius) {
        if (name.equals(w.getName()) || name.isEmpty()) return w;
        for (var friend:walkers.values()) if (friend.getName().equals(name) && friend.alive() && near(w,friend,radius)
                && policy.allies().test(w.getHero(),friend.getHero())
                && w.eyes.actor(w.getGeometry(),w.getPosition(),friend,friend.optics,ticks,Set.of())!=null) return friend;
        return null;
    }

    /** @param w source
     * @param main explicitly selected enemy
     * @param reach radius
     * @param angle half arc
     * @param extra include other hostile enemies
     * @param count maximum
     * @return currently visible targets, primary first */
    private List<Npc> sweep(Walker w,Npc main,double reach,int angle,boolean extra,int count) {
        var result=new java.util.ArrayList<Npc>();
        var area=new Actions.Weapon("",reach,0,1,1,angle);
        if (main!=null) result.add(main);
        for (var n:opponents(w)) {
            if (n==null || n==main || !policy.allows(w,n) || !w.getActions().secondary(n,area)) continue;
            var view=npcView(w,n,Set.of());
            if (view!=null && view.attitude()!=0 && (n.getThreat().amount(w)>0 || extra && view.attitude()<0)) result.add(n);
        }
        result.sort(java.util.Comparator.comparingDouble(n->n==main?-1:Navigation.distance(w.getPosition(),n.getPosition())));
        return result.stream().limit(count).toList();
    }

    /** @param viewer personal observer
     * @param npc exact local incarnation
     * @param worn equipment eligible for release
     * @return the observer's current allowed NPC view, or null when hidden */
    private Actor npcView(Walker viewer,Npc npc,Set<String> worn) {
        if (npc instanceof ResidentNpc resident) return viewer.eyes.resident(viewer.getGeometry(),viewer,resident,GUARD,ticks,worn,policy);
        return viewer.eyes.actor(viewer.getGeometry(),viewer.getPosition(),npc,npc==patrol?Perception.DRAGON:GUARD,ticks,worn);
    }

    /** Select opponents at the stationary effect, independently of the caster's current view.
     * @param caster source of the effect
     * @param centre original ground point
     * @param range maximum radius
     * @param extra include hostile opponents without personal threat
     * @return candidates in stable order before geometry and protection checks */
    private List<Npc> fieldTargets(Walker caster,Point centre,double range,boolean extra) {
        var result=new java.util.ArrayList<Npc>();
        if (patrol!=null && (extra || patrol.getThreat().amount(caster)>0)) result.add(patrol);
        if (smith!=null && smith.getThreat().amount(caster)>0) result.add(smith);
        for (var npc:inhabitants.within(centre,range)) {
            if (npc instanceof ResidentNpc resident && resident.attitude(caster)<0
                    && (extra || npc.getThreat().amount(caster)>0)) result.add(npc);
        }
        return result;
    }

    /** @param viewer current visitor @return local candidates for a fresh personal targeting check */
    private List<Npc> opponents(Walker viewer) {
        var candidates=new java.util.ArrayList<Npc>();
        if (patrol!=null) candidates.add(patrol);
        if (smith!=null) candidates.add(smith);
        if (!population.isEmpty()) for (var npc:residentsNear(viewer)) {
            if (npc instanceof ResidentNpc resident && !resident.getPlacement().kind().protectedBody()) candidates.add(resident);
        }
        return candidates;
    }

    /** Check the bounded acceptance history of this incarnation without retrying the technique.
     * @param id verified actor
     * @param request original invocation
     * @param name exact technique title
     * @return whether the invocation was accepted, even if its preparation was interrupted later
     */
    public boolean acceptedTechnique(UUID id,UUID request,String name) {
        return name.equals(walkers.get(id).getTraining().previous(request));
    }

    /** @param id verified actor
     * @param request unique invocation
     * @param name selected action
     * @param reference private harmful target reference
     * @param friendly selected ally label
     * @param extra explicit additional hostile targets
     * @return personal confirmation */
    public String technique(UUID id,UUID request,String name,String reference,String friendly,boolean extra) {
        return technique(id,request,name,reference,friendly,extra,null);
    }

    /** @param id verified owner
     * @param request invocation
     * @param name exact choice
     * @param reference hostile observation
     * @param friendly ally name
     * @param extra explicit additional targets
     * @param point optional ground aim
     * @return accepted action */
    public String technique(UUID id,UUID request,String name,String reference,String friendly,boolean extra,Point point) {
        var w=walkers.get(id);
        var school=w.getTraining();
        var prior=school.previous(request);
        if (prior!=null) {
            if (!prior.equals(name)) throw new IllegalArgumentException("Abweichende Technik");
            return "Bereits ausgeführt";
        }
        var art=school.requireArt(name);
        if (!w.alive() || school.getWarrior().getCharge()!=null || w.getActions().phase()==Actions.Phase.SWITCH) throw new IllegalArgumentException("Technik gesperrt");
        var target=(Npc)w.resolve(reference);
        long now=clock.millis();
        if (school.job().equals("PALADIN") && !name.equals("Deckung") && !name.equals("Schildstoß"))
            return holy(w,request,art,target,reference,friendly,extra,point);
        if (school.job().equals("ROGUE")) return trick(w,request,art,target,reference,point,extra);
        if (school.job().equals("PRIEST")) return pray(w,request,art,target,reference,friendly,point);
        if (school.job().equals("MAGE")) return magic(w,request,art,target,reference,extra,point);
        var fighter=school.getWarrior();
        Runnable pay=()->school.pay(art,request,ticks,now);
        switch (name) {
            case "Defensiv","Offensiv","Ausgeglichen" -> {
                if (fighter.getChange()>ticks || fighter.getStance().equals(name)) throw new IllegalArgumentException("Haltung gesperrt");
                pay.run();
                fighter.setChange(ticks+20);
                fighter.setStance(name);
            }
            case "Deckung" -> {
                if (!wears(w,"shield")) throw new IllegalArgumentException("Schild fehlt");
                pay.run();
                w.getActions().cancel();
                fighter.guard(ticks,!fighter.guard());
            }
            case "Kampfschrei" -> { pay.run(); fighter.gain(20000,ticks,false); }
            case "Zweite Luft" -> { pay.run(); fighter.setPulses(5); fighter.setPulse(ticks+20); }
            case "Abfangen","Bewachen" -> {
                boolean intercept=name.equals("Abfangen");
                var other=ally(w,friendly,intercept?15:10);
                if (other==null || other==w || other.getTraining().getWarrior().getWatched()==w || other.getTraining().getWarrior().getIntercept()==w)
                    throw new IllegalArgumentException("Kein Schutz möglich");
                pay.run();
                if (intercept) { fighter.setIntercept(other); school.begin(name,ticks,160); }
                else fighter.setWatched(fighter.getWatched()==other?null:other);
                if (intercept || fighter.getWatched()==other) combatSupport(w,other);
            }
            case "Schlachtruf","Verteidigungsruf","Durchhalteruf" -> {
                pay.run();
                fighter.setCry(name);
                fighter.setAllies(walkers.values().stream().filter(b->b.alive() && (b==w ||
                        policy.allies().test(id,b.getHero()) && near(w,b,20))).map(b->(Body)b).toList());
                school.begin("Ruf",ticks,2400);
                fighter.getAllies().forEach(ally->combatSupport(w,ally));
            }
            case "Schildwall","Raserei","Schmerz ignorieren","Meisterparade","Unaufhaltsam","Kampfrausch",
                    "Unüberwindbar","Unbeugsamkeit","Letztes Aufgebot" -> {
                if (name.equals("Schildwall") && !wears(w,"shield")) throw new IllegalArgumentException("Schild fehlt");
                pay.run();
                int seconds=switch (name) {
                    case "Schildwall" -> fighter.wallSeconds();
                    case "Raserei" -> fighter.frenzySeconds();
                    case "Schmerz ignorieren","Unaufhaltsam" -> 5;
                    case "Meisterparade" -> 1;
                    case "Unüberwindbar","Unbeugsamkeit" -> 4;
                    default -> 10;
                };
                if (name.equals("Letztes Aufgebot")) {
                    int life=50+10*school.stats().get(2);
                    w.getBook().maximum("Leben",life*120/100,retained(id));
                }
                school.begin(name,ticks,seconds*20);
            }
            default -> warriorAttack(w,target,art,extra,pay);
        }
        w.log(name);
        return name;
    }

    /** @param w origin
     * @param target authorised main target
     * @param art learned technique
     * @param extra optional secondary enemies
     * @param pay final cost check */
    private void warriorAttack(Walker w,Npc target,Training.Art art,boolean extra,Runnable pay) {
        var name=art.title();
        var school=w.getTraining();
        var fighter=school.getWarrior();
        var weapon=w.weapon();
        if (target==null || fighter.guard() || fighter.getCharge()!=null || w.getActions().phase()==Actions.Phase.WINDUP)
            throw new IllegalArgumentException("Ziel oder Haltung prüfen");
        boolean charge=name.equals("Sturmangriff");
        boolean shout=name.equals("Herausforderungsruf");
        boolean taunt=name.equals("Provokation") || shout;
        double range=switch (name) {
            case "Provokation","Schwachstelle erkennen" -> 20;
            case "Herausforderungsruf" -> 8;
            case "Sturmangriff" -> 18;
            case "Bodenerschütterung" -> 4;
            case "Klingenwirbel" -> 3;
            default -> 0;
        };
        if (range==0?!w.getActions().reaches(target,weapon):!near(w,target,range))
            throw new IllegalArgumentException("Außer Reichweite");
        if (name.equals("Schildstoß") && !wears(w,"shield") || name.equals("Gegenangriff") && !school.has("Konter",ticks)
                || name.equals("Hinrichten") && (long)target.getBook().amount("Leben")*5>target.getBook().maximum("Leben")
                || name.equals("Doppelschlag") && !dualWielding(w))
            throw new IllegalArgumentException("Voraussetzung fehlt");
        if (charge) {
            if (Navigation.distance(w.getPosition(),target.getPosition())<4 || target.getAltitude()>w.getHeight()+weapon.reach())
                throw new IllegalArgumentException("Kein Sturmweg");
            var route=new RouteSearch(w.plan()).plan(w.getPosition(),target.getPosition(),w.getRadius()+target.getRadius()+weapon.reach());
            if (route.outcome()!=RouteSearch.Outcome.GOAL || route.points().isEmpty())
                throw new IllegalArgumentException("Kein Weg");
            pay.run();
            w.getActions().cancel();
            w.stop();
            w.setTarget(target.getPosition());
            w.setPath(route.points());
            fighter.setCharge(target);
            fighter.setArrival(ticks+40);
        } else pay.run();
        offensive(w);
        if (charge) return;
        w.setHeading(Math.toDegrees(Math.atan2(target.getPosition().x()-w.getPosition().x(),w.getPosition().y()-target.getPosition().y())));
        if (name.equals("Schwachstelle erkennen")) { school.begin(name,ticks,200); fighter.setWeak(target); return; }
        int arc=switch (name) {
            case "Weiter Hieb" -> 60;
            case "Speerstoß" -> 10;
            case "Herausforderungsruf","Klingenwirbel","Rundumschlag","Bodenerschütterung" -> 180;
            default -> 0;
        };
        for (var enemy:sweep(w,target,range==0?weapon.reach():range,arc,extra,arc==180?8:3)) {
            if (taunt) provoke(w,enemy);
            else weaponStrike(w,enemy,name);
        }
    }

    /** A successful taunt is one hostile contribution, independent of damage.
     * @param actor verified warrior or paladin
     * @param enemy permitted opponent */
    private void provoke(Walker actor,Npc enemy) {
        if (!enemy.getThreat().provoke(actor,ticks,60)) return;
        released(actor,enemy);
        engage(actor,enemy);
        engage(enemy,actor);
        alerted.add(enemy);
        if (countsForVictory(enemy)) hostile(enemy,actor,"taunt",1);
    }

    /** @param w warrior
     * @return whether both hands hold distinct usable weapons */
    private boolean dualWielding(Walker w) {
        var main=hand(w,"main");
        var off=hand(w,"off");
        var weapons=Set.of("sword","mace","dagger");
        return main!=null && off!=null && !main.id().equals(off.id())
                && weapons.contains(main.typeId()) && weapons.contains(off.typeId());
    }

    /** @param w warrior
     * @param target opponent
     * @param name authorised attack */
    private void weaponStrike(Walker w,Npc target,String name) {
        var held=w.weapon();
        var school=w.getTraining();
        var fighter=school.getWarrior();
        int ratio=switch (name) {
            case "Schwerer Schlag" -> 150;
            case "Wuchtschlag" -> 175;
            case "Hinrichten" -> 300;
            case "Gegenangriff" -> fighter.trained("Verteidiger",35)?150:130;
            case "Sturmangriff" -> 75;
            case "Schildstoß" -> 60;
            case "Rundumschlag" -> 80;
            case "Präzisionsschlag" -> 140;
            case "Verwüstung" -> 220;
            case "Klingenwirbel" -> 110;
            default -> 100;
        };
        String type=held.key().isEmpty()?"":stock.pieces().get(held.key()).typeId();
        int strength=store.limits(stock,w.getHero().toString()).strength();
        var secondary=name.equals("Doppelschlag")?hand(w,"off"):null;
        int chance=name.equals("Präzisionsschlag")?fighter.precision():500;
        // ratio is a percentage. Offence and the resulting scale are both in basis points.
        int factor=ratio*fighter.offence(ticks,target)/100;
        factor=factor*(directFactor(w,true)+(school.has("Schlachtruf",ticks)?1000:0))/10000;
        if (!Set.of("Schwerer Schlag","Wuchtschlag","Hinrichten","Gegenangriff","Doppelschlag").contains(name))
            factor=factor*40/held.interval();
        released(w,target);
        engage(w,target);
        engage(target,w);
        for (int i=0;i<(secondary==null?1:2);i++) {
            String weapon=i==0?type:secondary.typeId();
            var attack=Damage.melee(weapon,strength,school.stats().get(1),target.behind(w));
            var hit=new Damage.Attack(attack.parts(),0,i==1,chance,15000,0,0,attack.rear());
            int scale=factor;
            var result=damage(w,target,hit,defence(target),name+"/"+i,(kind,value)->Damage.scale(value,scale));
            weaponContact(w,target,name.equals("Schildstoß")?"":weapon,result);
            if (result.total()==0) continue;
            switch (name) {
                case "Sturmangriff" -> fighter.gain(15000,ticks,false);
                case "Schildstoß" -> {
                    if (target.getSpells().active()) target.getSpells().interrupt(target.getSpells().casting(),ticks+60);
                    target.getActions().cancel();
                }
                case "Gegenangriff" -> school.end("Konter");
                case "Rüstungsspalter" -> target.getTraining().begin(name,ticks,160);
                case "Entwaffnen" -> { target.getActions().cancel(); target.getTraining().begin(name,ticks,60); }
                case "Kniesehnenhieb" -> target.getTraining().begin(name,ticks,80);
                case "Verwüstung" -> school.begin(name,ticks,60);
                default -> { }
            }
        }
    }

    /** @param actor affected combatant
     * @return effective defences before this strike */
    private Damage.Defence defence(Body actor) {
        var base=actor.getDefence();
        var school=Training.of(actor);
        var odds=base.chances();
        int parry=school.getWarrior().trained("Waffenmeister",10) || school.path().equals("Duellant")?500:0;
        int equippedArmour=actor instanceof Walker wearer?wholeWorn(wearer,"armor"):0;
        int equippedBlock=actor instanceof Walker wearer?wornValue(wearer,"blockChance").movePointRight(2)
                .min(java.math.BigDecimal.valueOf(10000L)).intValue():0;
        long armour=((long)base.armour()+equippedArmour)*(school.has("Rüstungsspalter",ticks)?85:100)/100;
        armour=armour*(100+(school.has("Verteidigungsruf",ticks)?10:0)+(aura(actor,"Standhaftigkeit")?10:0))/100;
        return new Damage.Defence(new Damage.Chances(odds.dodge(),Math.min(10000,odds.parry()+parry),
                Math.min(10000,odds.block()+equippedBlock)),
                (int)Math.min(armour,Integer.MAX_VALUE),base.percent(),base.flat(),base.immune(),base.resistance(),
                base.protection(),base.reduction());
    }

    /** @param wearer active fighter @param effect direct value consumed by combat
     * @return whole effect within the simulation's integer range */
    private int wholeWorn(Walker wearer,String effect) {
        return wornValue(wearer,effect).min(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)).intValue();
    }

    /** @param npc attacker
     * @param hit defender
     * @return one adjudicated attack */
    private Damage.Hit defend(Npc npc,Body hit) {
        var training=Training.of(hit);
        var fighter=training.getWarrior();
        int strength=npc==patrol?40:10;
        if (!npc.equipment().pieces().isEmpty())
            strength+=store.limits(npc.equipment(),npc.getCharacter().getId().value().toString()).strength()-10;
        var attack=npc.melee(strength,hit.behind(npc));
        var defence=defence(hit);
        var result=damage(npc,hit,attack,defence,"defend",(k,v)->Damage.scale(v,training.has("Zeitgewinn",ticks)?3000:fighter.incoming(ticks)));
        if (result.reaction()==Damage.Reaction.PARRY && training.path().equals("Duellant"))
            training.begin("Parade",ticks,40);
        if (!training.job().equals("WARRIOR") && !training.job().equals("PALADIN")) return result;
        boolean parry=!attack.rear() && training.has("Meisterparade",ticks);
        if (parry || result.parts().isEmpty()) {
            var part=attack.parts().getFirst();
            long nominal=(part.min()+part.max())*5000L+part.bonus();
            fighter.taken(ticks,nominal,parry || result.reaction()==Damage.Reaction.PARRY?75:50);
            if (parry) {
                training.end("Meisterparade");
                return new Damage.Hit(Damage.Reaction.PARRY,false,List.of(),0);
            }
            return result;
        }
        var part=result.parts().getFirst();
        if (!fighter.guard() || attack.rear() || defence.immune().contains(part.type())) {
            fighter.taken(ticks,part.blocked(),100);
            return result;
        }
        long potential=Damage.scale(part.raw(),ticks<fighter.perfect()?10000:5000);
        long prevented=fighter.block(ticks,potential,clock.millis());
        fighter.taken(ticks,prevented,100);
        long after=part.raw()-prevented;
        after=Damage.armoured(after,defence.armour());
        after=Damage.scale(Damage.scale(after,10000-defence.resist(part.type())),fighter.incoming(ticks));
        return new Damage.Hit(Damage.Reaction.BLOCK,result.critical(),
                List.of(new Damage.Portion(part.type(),part.raw(),prevented,after)),after);
    }

    /** @param w active owner */
    private void maintain(Walker w) {
        var school=w.getTraining();
        var fighter=school.getWarrior();
        if (school.tracked("Rettungsgebet") && !school.has("Rettungsgebet",ticks)) {
            w.setRescue(false);
            school.end("Rettungsgebet");
        }
        if (school.job().equals("PALADIN")) { maintainHoly(w); return; }
        if (!school.job().equals("WARRIOR")) return;
        fighter.withdraw();
        if (!w.alive()) return;
        if ((fighter.guard() || school.has("Schildwall",ticks)) && !wears(w,"shield")) {
            fighter.guard(ticks,false);
            school.end("Schildwall");
        }
        if (school.tracked("Letztes Aufgebot") && !school.has("Letztes Aufgebot",ticks)) {
            w.getBook().maximum("Leben",50+10*school.stats().get(2),retained(w.getHero()));
            school.end("Letztes Aufgebot");
        }
        if (!school.has("Abfangen",ticks)) fighter.setIntercept(null);
        if (!school.has("Ruf",ticks)) fighter.setAllies(List.of());
        else fighter.setAllies(fighter.getAllies().stream().filter(friend->walkers.get(friend.getHero())==friend).toList());
        for (var friend:fighter.getAllies()) if (friend.alive() && (friend==w || policy.allies().test(w.getHero(),friend.getHero())))
            Training.of(friend).begin(fighter.getCry(),ticks,1);
        for (var target:new Body[]{fighter.getWatched(),fighter.getIntercept()}) {
            if (target==null || fighter.protects(target)) continue;
            if (!target.alive() || walkers.get(target.getHero())!=target || !policy.allies().test(w.getHero(),target.getHero())) {
                if (fighter.getWatched()==target) fighter.setWatched(null);
                if (fighter.getIntercept()==target) fighter.setIntercept(null);
                continue;
            }
            if (!near(w,target,10)) continue;
            int share=target==fighter.getIntercept()?(fighter.trained("Verteidiger",30)?5000:4000):1000;
            fighter.protect(target,share,ticks);
        }
        if (fighter.getPulses()>0 && ticks>=fighter.getPulse()) {
            health.heal(w,w,w.getBook().maximum("Leben")*10L/25);
            fighter.setPulses(fighter.getPulses()-1);
            fighter.setPulse(fighter.getPulse()+20);
        }
        if (fighter.getCharge() instanceof Npc enemy) {
            if (!policy.allows(w,enemy) || ticks>=fighter.getArrival() || !near(w,enemy,18)) {
                w.getPath().clear();
                fighter.setCharge(null);
            } else if (w.getActions().reaches(enemy,w.weapon())) {
                w.getPath().clear();
                fighter.setCharge(null);
                weaponStrike(w,enemy,"Sturmangriff");
            }
        }
    }

    /** @param npc affected enemy
     * @param source threat creator
     * @param amount actual credited points */
    private void threaten(Npc npc,Body source,long amount) {
        long value=Damage.scale(amount,Training.of(source).getWarrior().threat());
        for (var link:source.getLinks()) if (Training.of(link.protector()).getWarrior().getWatched()==source) {
            long moved=value/5;
            npc.getThreat().add(link.protector(),moved,ticks);
            value-=moved;
            break;
        }
        npc.getThreat().add(source,value,ticks);
    }

    /** Motion state that survives reconnect but never a logout. */
    private final class Walker extends TrainedBody {
        /** {@inheritDoc} */
        @Override protected Spirit summon(String name) { return new Spirit(this,name); }

        /** Composed player identity and equipment controller. */
        final GameCharacter character;
        /** Confirmed cosmetic form for this occupant. */
        private final BodyForm form;
        /** Permanent class used for released appearance. */
        private final String vocation;
        /** Most recent confirmed personal skill values in tenths. */
        private Map<String,Integer> practiceMastery=Map.of();
        /** Tick of the last queued effective exercise with each exact weapon family. */
        private final Map<String,Long> weaponPracticeSteps=new HashMap<>();

        /** @return confirmed cosmetic form independent of this body's rules */
        @Override protected BodyForm form() { return form; }

        /** @return stored class appearance even when the character changes equipment */
        @Override protected String vocation() { return vocation; }

        /** Revision for the cached movement penalty. */
        private java.lang.ref.WeakReference<ItemStock> weighed=new java.lang.ref.WeakReference<>(null);
        /** Last base strength or null while equipment effects may expire. */
        private Integer strength;
        /** Mobility for the current possessions. */
        private Packing.Load burden;

        /** Private ordering even for immediate updates within the same simulation tick. */
        long viewNumber;
        /** Fixed terrain only. */
        final Knowledge knowledge;
        /** Dependencies of this visitor's last object projection. */
        final Audience audience=new Audience();
        /** Non-transitive NPC observations, independent of the issuing cursor. */
        final Audience sharing=new Audience();
        /** Last permitted source identities in group order, never their inventory or paths. */
        private List<Updates.Mark> donors=List.of();
        /** Need set under the last personally issued actor comparison. */
        private Set<UUID> questSuppliers=Set.of();
        /** Only approved loose items, independent of moving players. */
        private Floor floor;

        /** Discard private projection dependencies at departure or retirement. */
        void release() {
            audience.clear();
            sharing.clear();
            donors=List.of();
            floor=null;
            eyes.release();
        }
        /** Private visibility history. */
        final Perception eyes;
        /** Monotonic display discontinuity, distinct from command authority. */
        long discontinuity;
        /** Unmodified observer strength. */
        final int baseVision;
        /** Strength of the current visibility cache. */
        int currentVision;
        /** Public dimensions for other observers. */
        final Sight.Target optics;
        /** Unmodified personal visibility. */
        final int visibility;
        /** Endpoint of the last verified planned segment. */
        Point checked;
        /** Barrier generation at the last planning decision. */
        long planned;
        /** A near footprint still waiting for a personal observation, never a waypoint. */
        Point pending;
        /** Identity of the unfinished section. Combat may replace the queue. */
        java.util.Deque<Point> section;
        /** Active steps spent waiting for a body to clear. */
        int waited;
        /** Replanning attempts since the last movement. */
        int retries;
        /** Distinguish a work limit from a known obstruction. */
        boolean exhausted;
        /** Claim waiting for arrival. */
        Command pickup;
        /** Unchanged during the approach, including a retry of the same request. */
        long rank;
        /** After a detour, keep visible blockers in plans for a moving leader. */
        Point avoiding;
        /** A projection may refresh this order only until terminal cancellation. */
        boolean tracking;
        /** The active route belongs to the visitor's explicit movement order. */
        boolean ownMovement;
        /** Live arrival grant, bound to this admitted body. */
        ArrivalQuiet arrivalQuiet;
        /** Separation for a follow order, including replanning after discovery. */
        double followGap;
        /** Expected revision retained while approaching the target. */
        long expected;
        /** Private line numbers never count another player's events. */
        long event;
        /** Disconnect-safe bounded log for the current placement. */
        final java.util.Deque<Line> history=new java.util.ArrayDeque<>();

        /** @param text approved message */
        void log(String text) {
            if (history.size()>=64) history.removeFirst();
            history.addLast(new Line(++event,text));
        }

        /** Personal grant bound to the current directed spell. */
        String spellKey="";
        /** Explicit recipient rule for this cast. */
        Spells.Shape spellShape;
        /** Last indexed temporary creature. */
        Spirit spirit;
        /** True only inside the final revalidation of a switch. */
        boolean committing;

        /** @param apply command with original private revision
         * @return preliminary status, never a transfer receipt */
        String switchWeapon(Runnable apply) {
            boolean started=getActions().change(ticks,()->{
                committing=true;
                try { apply.run(); }
                catch (IllegalStateException | IllegalArgumentException failure) { notice="Wechsel abgebrochen"; }
                finally { committing=false; }
            });
            return started?"Waffenwechsel vorbereitet":"Noch nicht bereit";
        }

        /** Permanent class training. */
        Gear.Profession family;

        /** @param item proposed gear
         * @return class-appropriate item */
        boolean trained(ItemInstance item) {
            return Gear.trained(family,item.typeId()) && Gear.requirements(new Gear.Wearer(family,
                    Math.max(1,getTraining().getLevel()),primaryAttribute(getHero(),item)),item).isEmpty();
        }

        /** @param item refused equipment @return specific missing requirement */
        String equipmentRefusal(ItemInstance item) {
            if (!Gear.trained(family,item.typeId())) return "Klasse ungeeignet";
            if (Math.max(1,getTraining().getLevel())<Gear.minimumLevel(item)) return "Stufe "+Gear.minimumLevel(item)+" erforderlich";
            return Gear.requirements(wearer(getHero()),item);
        }

        /** Explicit sprint until exhaustion or a different pace. */
        boolean sprint;

        /** Pair the actual opponent with its freshly verified reference.
         * @param body currently identified opponent
         * @param reference fresh actor reference for this viewer */
        private record Selection(Body body,long reference) {}

        /** Look up an opponent only while this observer can identify it.
         * @param key decimal actor reference
         * @return the same still identified NPC or null */
        Body resolve(String key) {
            var result=selection(key);
            return result==null?null:result.body;
        }

        /** Refresh visibility before accepting a client target reference.
         * @param key decimal actor reference
         * @return revalidated actor and its current reference or null */
        private Selection selection(String key) {
            return selection(key,false);
        }

        /** @param key personal actor reference @param inspectPreparing permit read-only named preparation details
         * @return currently authorized action or inspection target */
        private Selection selection(String key,boolean inspectPreparing) {
            if (key==null || key.isBlank() || key.equals("0")) return null;
            for (var candidate:opponents(this)) {
                boolean preparation=inspectPreparing && candidate.isEncounterPreparing();
                if (!preparation && !policy.allows(this,candidate)) continue;
                var actor=npcView(this,candidate,Set.of());
                if (actor!=null && (actor.harmfulTarget() || preparation && actor.inspection()!=null)
                        && key.equals(Long.toString(actor.reference())))
                    return new Selection(candidate,actor.reference());
            }
            return null;
        }

        /** Read the effective main hand again before advancing the swing.
         * @return current weapon definition with instance binding */
        Actions.Weapon weapon() {
            return Actions.melee(stock==null?null:hand(this,"main"));
        }

        /** The ordinary weapon and its currently admitted material, or a private refusal.
         * @param item exact worn instance or null for a fist
         * @param weapon currently usable timing and cost
         * @param refusal local feedback if the equipment cannot be used
         */
        private record Ordinary(ItemInstance item,Actions.Weapon weapon,String refusal) {}

        /** @return exact occupied main hand, or the dagger when only the off hand is armed */
        private ItemInstance ordinaryHand() {
            if (stock==null) return null;
            ItemInstance off=null;
            for (var item:character.getInventory().loadout(stock).worn()) {
                var slots=Gear.slots(item);
                if (slots.contains("main")) return item;
                if (slots.contains("off") && item.typeId().equals("dagger")) off=item;
            }
            return off;
        }

        /** @return ordinary weapon, distinguishing unarmed from broken or unsupported equipment */
        private Ordinary ordinaryWeapon() {
            var item=ordinaryHand();
            if (item!=null && (!trained(item) || item.craft()!=null && !item.craft().intact()))
                return new Ordinary(item,null,"Waffe nicht verwendbar");
            boolean bow=item!=null && item.typeId().equals("bow");
            var ammo=bow?ammunition(this):null;
            if (bow && ammo==null) return new Ordinary(item,null,"Pfeile fehlen");
            var weapon=Actions.ordinary(item,ammo==null?null:ammo.id());
            return new Ordinary(item,weapon,weapon==null?"Waffe nicht verwendbar":"");
        }

        /** Commit one matching arrow before booking its associated contact.
         * @param stack validated exact stack for this windup
         * @return true only on the first confirmed consumption
         */
        private boolean launchArrow(String stack) {
            try {
                return use(this,UUID.randomUUID(),stack,Rogue.consume(stock,getHero(),stack,1));
            } catch (IllegalStateException | IllegalArgumentException refused) {
                return false;
            }
        }

        /** @param id character with a pending attack @param durable storage is usable
         * @param ordinary current authoritative equipment and cost
         */
        void strike(UUID id,boolean durable,Ordinary ordinary) {
            var phase=getActions().phase();
            var held=ordinary.weapon();
            var main=ordinary.item();
            String ammo=held==null?null:held.ammunition();
            boolean rogue=getTraining().job().equals("ROGUE");
            var other=rogue && ammo==null && stock!=null?hand(this,"off"):null;
            if (ammo!=null && !durable && phase==Actions.Phase.WINDUP && getActions().remaining(ticks)==0) {
                getActions().cancel();
                animate(getPath().isEmpty()?"idle":gait,ticks,false);
                notice="Pfeilverbrauch nicht bestätigt";
                return;
            }
            boolean cost=ammo!=null || rogue && (coated(main) || coated(other));
            var hit=getActions().step(ticks,held,o->resolve(Long.toString(o.ref()))==o.body(),this::plan,
                    target->true,()->!cost || store.reserveCost());
            if (getActions().phase()==Actions.Phase.WINDUP && phase!=Actions.Phase.WINDUP
                    && !(getActions().target() instanceof ResidentNpc)) engage(this,getActions().target());
            if (hit!=null && ammo!=null && !launchArrow(ammo)) {
                getActions().cancel();
                notice="Pfeilverbrauch nicht bestätigt";
                log(notice);
            } else if (hit!=null) {
                released(this,hit);
                engage(this,hit);
                engage(hit,this);
                String type=main==null?"":main.typeId();
                int strength=(int)Math.min(Integer.MAX_VALUE,(stock==null?10L:store.limits(stock,id.toString()).strength())
                        +wholeWorn(this,"strength"));
                int dexterity=(int)Math.min(Integer.MAX_VALUE,(long)getTraining().stats().get(1)+wholeWorn(this,"dexterity"));
                int intellect=(int)Math.min(Integer.MAX_VALUE,(long)getTraining().stats().get(3)+wholeWorn(this,"intellect"));
                var attack=Damage.ordinary(type,strength,dexterity,intellect,hit.behind(this));
                var result=damage(this,hit,attack,defence(hit),"attack",weaponBudget(this,main),(kind,value)->Damage.scale(
                        Damage.scale(value,getTraining().getWarrior().offence(ticks,hit)),
                        (getTraining().has("Schlachtruf",ticks)?1000:0)+directFactor(this,!kind.equals("arcane"))));
                if (result.total()>0) getTraining().getWarrior().gain(held.interval()*250,ticks,false);
                if (rogue && ammo==null && hit instanceof Npc npc) {
                    contact(this,npc,main,result,0);
                    if (other!=null && !other.id().equals(held.key()) && other.typeId().equals("dagger")
                            && ticks>=getTraining().getRogue().getSecondary()) {
                        var side=Damage.melee("dagger",strength,dexterity,hit.behind(this));
                        var off=new Damage.Attack(side.parts(),0,true,500,15000,0,0,side.rear());
                        contact(this,npc,other,damage(this,hit,off,defence(hit),"secondary",
                                weaponBudget(this,other),(kind,value)->value),0);
                        getTraining().getRogue().setSecondary(ticks+20);
                    }
                } else weaponContact(this,hit,type,result);
                String label=switch (type) {
                    case "staff" -> "Stabschlag · ";
                    case "wand" -> "Arkanimpuls · ";
                    case "bow" -> "Bogenschuss · ";
                    default -> "";
                };
                notice=label+"Trefferwert "+result.rounded()+(result.critical()?" · kritisch":"");
                log(notice);
            } else if (phase==Actions.Phase.WINDUP && getActions().phase()==Actions.Phase.RECOVERY) notice="Ziel außer Reichweite";
            else if (held==null && (phase==Actions.Phase.APPROACH || phase==Actions.Phase.WINDUP)) notice=ordinary.refusal();
            if (!getActions().busy() || getActions().phase()==Actions.Phase.FREE) animate(getPath().isEmpty()?"idle":gait,ticks,false);
        }

        /** Base geometry reserved across retries of the current segment. */
        final ChunkMap.Motion motion=new ChunkMap.Motion();
        /** Selected gait. */
        String gait="walk";
        /** Current personal feedback. */
        String notice="";
        /** Last processed intention. */
        String reply="";
        /** Last settled direct transfer, including a delivery after an earlier negative receipt check. */
        InventoryReceipt delivered;
        /** End of an attack or block. */
        long gestureUntil;

        /**
         * Creates the private body and observation state for one stay.
         * @param player verified character and name
         * @param position validated spawn
         * @param radius footprint in metres
         * @param race server attributes
         * @param memory personal exploration
         */
        Walker(Hero player,Point position,double radius,Race race,Knowledge memory) {
            super(Party.this.terrainFor(player.id()),player.name(),position,radius);
            form=player.form();
            vocation=player.vocation();
            setHero(player.id());
            character=GameCharacter.player(getHero(),this);
            setHeight(race.heightCm()/100.0);
            baseVision=currentVision=race.vision();
            eyes=new Perception(currentVision);
            knowledge=memory;
            visibility=race.visibility();
            optics=new Sight.Target(race.heightCm()*10,race.visibility());
        }

        /** Create a terrain-only planner.
         * @return personal terrain without a prediction about moving actors */
        Navigation chart() {
            return new Navigation(knowledge.routeMap(getGeometry()),getRadius(),List.of(),SettlementProtection.NONE,Party.this::encounterMovement);
        }

        @Override public Navigation navigation(java.util.Collection<Body> actors) {
            return encounters.isEmpty()?super.navigation(actors):navigation(actors,SettlementProtection.NONE,Party.this::encounterMovement);
        }

        /** @return a fresh planner using only this character's current knowledge */
        Navigation plan() {
            var known=knowledge.routeMap(getGeometry());
            var bodies=blockingPatrol() && eyes.sight().detail(getGeometry(),getPosition(),patrol.getPosition(),
                    Perception.DRAGON,false)!=Sight.Detail.HIDDEN
                    ?List.of(new org.jadv.protocol.terrain.Obstacle("npc",patrol.getPosition().x(),patrol.getPosition().y(),patrol.getRadius()))
                    :List.<org.jadv.protocol.terrain.Obstacle>of();
            return new Navigation(known,getRadius(),bodies,SettlementProtection.NONE,Party.this::encounterMovement);
        }

        /** Test for an outstanding travel order.
         * @return whether the order has a section or awaits a local page */
        boolean travelling() { return !getPath().isEmpty() || pending!=null; }

        /** Store only a checked prefix, preserving the original click.
         * @param planner current personal chart
         * @param goal intent
         * @param reach permitted separation */
        void prepare(Navigation planner,Point goal,double reach) {
            long start=System.nanoTime();
            try {
                var result=new RouteSearch(planner).plan(getPosition(),goal,reach);
                setPath(result.points());
                section=result.outcome()==RouteSearch.Outcome.SECTION?getPath():null;
                exhausted=result.outcome()==RouteSearch.Outcome.BUDGET;
                pending=null;
                if (Party.this.geometry.deferred() && getPath().isEmpty() && result.outcome()!=RouteSearch.Outcome.GOAL) {
                    var near=RouteSearch.ahead(getPosition(),goal);
                    if (planner.frontier(getPosition(),near) && !planner.canMove(getPosition(),near)) pending=near;
                }
                nodes+=result.nodes();
                probes+=result.probes();
                if (exhausted) limits++;
            } finally { Navigation.paths.record(System.nanoTime()-start); }
        }

        /** Report search limits without revealing hidden ground.
         * @param blocked ordinary feedback
         * @return neutral feedback when no conclusion was reached */
        String failure(String blocked) {
            return exhausted?"Suchgrenze erreicht":blocked;
        }

        /** Recheck a moving obstacle on every active tick. A failed detour
         * may keep the original attempt alive for one more checked step.
         * @param temporary the same move would be legal without the other body */
        void impeded(boolean temporary) {
            if (getTraining().getWarrior().getCharge()!=null || getTarget()==null) { blocked(); return; }
            if (temporary && waited<5) {
                waited++;
                waits++;
                animate("idle",ticks,false);
                return;
            }
            if (retries>=2) { blocked(); return; }
            retries++;
            avoiding=null;
            detours++;
            knowledge.observe(getGeometry(),getPosition(),eyes.sight());
            var prior=getPath();
            var unfinished=section;
            prepare(plan(),getTarget(),pickup==null?followGap:Game.REACH);
            checked=null;
            if (!getPath().isEmpty()) {
                if (tracking && temporary && patrol!=null) avoiding=patrol.getPosition();
                return;
            }
            if (!temporary || retries>=2 || exhausted) { blocked(); return; }
            setPath(prior);
            section=unfinished;
        }

        /**
         * @param planner knowledge after a discovery
         * @return whether the original goal is still reachable
         */
        boolean replan(Navigation planner) {
            if (getTraining().getWarrior().getCharge()!=null || getTarget()==null) {
                getTraining().getWarrior().setCharge(null);
                blocked();
                return false;
            }
            prepare(planner,getTarget(),pickup==null?followGap:Game.REACH);
            if (travelling()) return true;
            blocked();
            return false;
        }

        /** Cancel an obstructed trip without describing hidden terrain. */
        void blocked() {
            notice=failure("Weg blockiert");
            stop();
        }

        /** Combat must also release any unfinished personal section or page retry. */
        @Override public void clearRoute() { stop(); }

        /** Cancels all pending movement. */
        void stop() {
            tracking=false;
            getTraining().getWarrior().setCharge(null);
            arrive();
        }

        /** Normal arrival keeps the strike for combat maintenance. */
        void arrive() {
            ownMovement=false;
            motion.reset();
            knowledge.watch(null,null,0);
            checked=null;
            waited=retries=0;
            exhausted=false;
            section=null;
            avoiding=null;
            pending=null;
            if (pickup!=null) reply=pickup.requestId();
            pickup=null;
            followGap=0;
            setTarget(null);
            getPath().clear();
            gestureUntil=0;
            animate("idle",ticks,false);
        }
    }

    /** Ambient human dimensions. */
    private static final Sight.Target GUARD=new Sight.Target(1800,100);
    /** Live meadow resident or null outside the account meadow. */
    private Npc smith;
    /** Farmer assigned only in the inhabited meadow. */
    private Npc farmer;
    /** Local speaker identity is discarded with the level. */
    private final UUID farmerId=UUID.randomUUID();

    /** @param id verified owner
     * @return incarnation for an available conversation or null */
    public UUID farmer(UUID id) {
        var w=walkers.get(id);
        return farmer!=null && w!=null && farmer.alive() && living(id) && !retained(id)
                && farmer.getCombat().session()==null && near(w,farmer,3)
                && w.eyes.actor(w.getGeometry(),w.getPosition(),farmer,GUARD,ticks,Set.of())!=null?farmerId:null;
    }

    /** @param id verified owner
     * @return enforce the workshop radius without revealing obstructed terrain */
    public boolean station(UUID id) {
        return canSpeak(id) && living(id) && !retained(id) && near(walkers.get(id),smith,2);
    }

    /**
     * Identifies the current merchant independently of its public display name.
     * @return the active incarnation or null if the level has no smith
     */
    public CharacterId smithId() { return smith==null?null:smith.getCharacter().getId(); }

    /**
     * Rechecks both sides of a local market interaction.
     * @param id verified visitor
     * @return identity and revision to bind to the proposed price
     * @throws IllegalArgumentException when either side cannot trade
     */
    public GameCharacter.Counter counter(UUID id) {
        if (!canSpeak(id) || !living(id) || retained(id))
            throw new IllegalArgumentException("Beim Dorfschmied außerhalb des Kampfes handeln");
        return smith.getCharacter().counter(id);
    }

    /**
     * Prevent a scheduled pickup from overlapping a new payment.
     * @param id verified visitor
     * @return true while walking to collect a piece or switching equipment
     */
    public boolean collecting(UUID id) {
        var walker=walkers.get(id);
        return walker.pickup!=null || walker.getActions().busy();
    }

    /** @param id verified owner starting a public interaction */
    public void reveal(UUID id) { walkers.get(id).getTraining().getRogue().reveal(); }

    /** @param id active visitor
     * @return whether the smith is visible and within unobstructed conversation range */
    public boolean canSpeak(UUID id) {
        var w=walkers.get(id);
        return smith!=null && smith.alive() && w!=null && w.alive() && w.navigation(List.of()).reached(w.getPosition(),smith.getPosition(),store.smithRange())
                && w.eyes.identifies(w.getGeometry(),w.getPosition(),smith,GUARD,ticks);
    }

    /** @param id verified owner @return whether the local warehouse is available to this visitor */
    public boolean bankAccess(UUID id) {
        if (canSpeak(id)) return true;
        var walker=walkers.get(id);
        if (walker==null || !walker.alive() || retained(id)) return false;
        var route=new Navigation(walker.getGeometry(),0,List.of());
        for (var body:inhabitants.within(walker.getPosition(),2)) {
            if (body instanceof ResidentNpc resident && resident.alive()
                    && resident.getPlacement().kind().role().equals("STOREKEEPER")
                    && route.reached(walker.getPosition(),resident.getPosition(),2)
                    && walker.eyes.identifies(walker.getGeometry(),walker.getPosition(),resident,GUARD,ticks))
                return true;
        }
        return false;
    }

    /** Publish an additional resident.
     * @param npc resident entering this simulation */
    private void admit(Npc npc) {
        largestResident=Math.max(largestResident,npc.getRadius());
        inhabitants.put(npc,npc.getPosition());
        geometry.getRegions().object(npc.getPosition(),GUARD);
    }

    /** Retire a resident.
     * @param npc resident leaving this simulation */
    private void withdraw(Npc npc) {
        inhabitants.remove(npc);
        geometry.getRegions().object(npc.getPosition(),GUARD);
    }

    /** Resident bodies indexed for local observation, including visible recent defeats. */
    private final List<Npc> residents=new java.util.ArrayList<>();
    /** Cumulative candidate and disclosed object counts across personal views. */
    private long candidatesTested,visible;

    /** Per-activation route work and temporary blocking, without positions. */
    private long nodes,probes,waits,detours,limits;

    /** @return process and instance measurements without object identities */
    public String report() {
        return "Kandidaten "+candidatesTested+" Sichtbar "+visible+" Sichtlinien "+Sight.rays.sum()
                +" NPC "+((patrol==null?0:1)+residents.size())+" Stücke "+(stock==null?0:stock.pieces().size())+"\n"
                +geometry.report()+"\n"+Navigation.paths.report("Wege")
                +"Wegknoten "+nodes+" Prüfungen "+probes+" Warteschritte "+waits+" Umplanungen "+detours+" Suchgrenzen "+limits+"\n"
                +corrections().stream().map(row->"NPC-Korrektur "+row.windowStart()+" s ("+row.x()+", "+row.y()+") "
                        +row.movement()+" "+row.outcome()+" "+row.count()+" Ereignisse, "+row.actors()+" NPC\n")
                .collect(java.util.stream.Collectors.joining());
    }

    /**
     * @param self current observer
     * @return stationary NPC candidates
     */
    private List<Npc> residentsNear(Walker self) {
        return inhabitants.within(self.getPosition(),Math.nextUp(1.04*Math.sqrt(self.eyes.sight().limit(GUARD))));
    }

    /**
     * @param self current observer
     * @return ground candidates in the original stable order
     */
    private java.util.Collection<ItemInstance> itemsNear(Walker self) {
        var result=new java.util.ArrayList<ItemInstance>();
        for (var key:groundIndex.within(self.getPosition(),self.eyes.itemRange())) result.add(stock.pieces().get(key));
        if (result.size()>ItemStock.MAX_GROUND) {
            result.sort(java.util.Comparator.comparingDouble((ItemInstance item)->
                    Navigation.distance(self.getPosition(),item.position())).thenComparing(ItemInstance::id));
        }
        return result;
    }

    /** Look up this owner without traversing unrelated private inventories.
     * @param id admitted player
     * @return current confirmed personal load */
    private Inventory.Loadout loadout(UUID id) {
        return stock==null?Inventory.Loadout.EMPTY:stock.loadout(id.toString());
    }

    /** Publish membership changes together with their confirmed stock revision.
     * @param confirmed reconciled or newly committed stock */
    private void publishStock(ItemStock confirmed) {
        if (confirmed==stock) return;
        var indexed=stock;
        stock=confirmed;
        if (stock==null || indexed==null) for (var walker:walkers.values()) walker.audience.clear();
        else walkers.forEach((id,walker)->{
            var owner=id.toString();
            if (!indexed.loadout(owner).carried().equals(stock.loadout(owner).carried()))
                walker.audience.clear();
            if (!indexed.loadout(owner).worn().equals(stock.loadout(owner).worn()))
                geometry.getRegions().object(walker.getPosition(),walker.optics);
        });
        if (indexed!=null) for (var old:indexed.pieces().values()) {
            if (old.position()==null) continue;
            var next=stock==null?null:stock.pieces().get(old.id());
            if (old.equals(next)) continue;
            geometry.getRegions().object(old.position(),null);
            if (next==null || next.position()==null) groundIndex.remove(old.id());
        }
        if (stock!=null) for (var item:stock.pieces().values()) {
            if (item.position()!=null && (indexed==null || !item.equals(indexed.pieces().get(item.id())))) {
                groundIndex.put(item.id(),item.position());
                geometry.getRegions().object(item.position(),null);
            }
        }
    }

    /** Upper bound on resident radii in metres for the centre-based landing query. */
    private double largestResident;
    /** Index of nonblocking residents. */
    private final SpatialIndex<Npc> inhabitants;
    /** Nearby loose equipment only. */
    private final SpatialIndex<String> groundIndex;
}
