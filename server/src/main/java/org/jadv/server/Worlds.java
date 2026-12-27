package org.jadv.server;

import de.jadventure.world.GameCharacter.CharacterId;
import org.jadv.server.InstanceDirectory.Activation;
import org.jadv.server.InstanceDirectory.Destination;
import org.jadv.server.InstanceDirectory.LevelId;
import org.jadv.server.InstanceDirectory.Stay;
import de.jadventure.world.Editions;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import de.jadventure.world.Party;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Command;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Point;
import org.jadv.protocol.Race;
import org.jadv.protocol.Surface;

/** Owns level lifetimes. Independent steps share the lifecycle fence, joint operations exclude them. */
final class Worlds {
    /** Confirmed reward dispatch. */
    java.util.function.BiConsumer<UUID,String> reward=(id,text)->{};

    /** Committed victories awaiting live stat refresh and individual notifications. */
    private final java.util.Map<UUID,java.util.ArrayDeque<Rewards.Share>> delivery=new java.util.HashMap<>();

    /** @param area loaded simulation
     * @param now real time */
    private void publish(LevelSimulation area,long now) {
        var party=area.party;
        while (party.practice()!=null) {
            var point=party.practice();
            try {
                var state=accounts.database.transaction(c->Progress.read(c,point.actor())==null?null:
                        Progress.award(c,point.actor(),point.cause(),new Progress.Grant(0,Progress.DEFAULT,point.skill(),point.limit())).state());
                if (state!=null && active.containsKey(point.actor())) active.get(point.actor()).party.mastery(point.actor(),state.practice());
            } catch (java.sql.SQLException failure) { throw new IllegalStateException("Lernpunkt nicht gesichert",failure); }
            party.learned();
        }
        while (party.offence()!=null) {
            try { accounts.database.transaction(c->Justice.report(c,party.offence())); }
            catch (java.sql.SQLException failure) { throw new IllegalStateException("Vorfall nicht gesichert",failure); }
            party.reported();
        }
        while (party.victory()!=null) {
            var attempt=party.victory().attempt();
            var pending=delivery.computeIfAbsent(attempt,key->{
                var booking=accounts.rewards.book(party.victory(),now,area.boss);
                // The queue proves delivery is outstanding even if the first commit response was lost.
                return new java.util.ArrayDeque<>(booking.result().shares());
            });
            while (!pending.isEmpty()) {
                var row=pending.getFirst();
                var activeArea=active.get(row.hero());
                if (activeArea!=null) {
                    var growth=accounts.classes.read(row.hero());
                    if (growth!=null) {
                        accounts.classes.apply(activeArea.party,row.hero(),growth);
                        growth.resize(activeArea.party.abilities(row.hero()),groups.fighting(row.hero()));
                        accounts.possessions.strengths.put(row.hero(),growth.stats().getFirst());
                    }
                }
                reward.accept(row.hero(),"Belohnung · "+row.copper()+" Kupfer · "+row.xp()+" Erfahrung · "+row.claims().size()+" Stück");
                pending.removeFirst();
            }
            party.delivered(attempt);
            delivery.remove(attempt);
        }
    }

    /** Group notification, bound by the session owner. */
    java.util.function.BiConsumer<UUID,String> message=(id,text)->{};

    /** @param id verified recipient
     * @param offer exact offer for this life
     * @return true on first recovery */
    boolean revive(UUID id,UUID offer) {
        return party(id).revive(id,offer,(where,state)->accounts.possessions.life(id,where,state,clock.millis()),
                ()->offer.equals(accounts.skills.load(id,clock.millis()).life().saved().accepted()));
    }

    /** Delay departure and ordinary checkpoints until the death transaction has settled.
     * @param id current character
     * @return true for an active, unconfirmed death */
    boolean dying(UUID id) {
        var current=active.get(id);
        return current!=null && current.party.abilities(id).life().phase()==de.jadventure.world.Revival.Phase.DYING;
    }

    /** Confirm death before allowing departure.
     * @param id actor awaiting a death checkpoint
     * @throws IllegalStateException while a ledger operation is pending or unavailable */
    void settle(UUID id) {
        var current=area(id);
        var book=current.party.abilities(id);
        if (book.life().phase()!=de.jadventure.world.Revival.Phase.DYING) return;
        if (bookings!=null) bookings.requireLedger();
        current.tactics.cancel(id);
        accounts.possessions.life(id,location(id),book.save(clock.millis(),false),clock.millis());
        book.life().confirmed();
        var group=groups.view(id);
        if (group!=null) for (var member:group.members())
            if (member.connected() && !member.reserved()) message.accept(member.actor().id(),group.name(id)+" ist gefallen");
    }

    /** One provisional arrival under the session monitor. No simulation or checkpoint may pass it.
     * @param id travelling character
     * @param request durable receipt key
     * @param origin previous instance
     * @param target reserved destination
     * @param visit durable arrival identifier */
    private record Transfer(UUID id,UUID request,LevelSimulation origin,LevelSimulation target,UUID visit) {}
    /** Present only after both the booking response and the immediate receipt lookup failed. */
    private Transfer uncertain;
    /**
     * Deferred audit check. Until delivery no turn or departure can change the arrival.
     * @param id character
     * @param visit original visit
     * @param event intervention identifier
     * @param apply owner-only publication
     */
    private record Landing(UUID id,UUID visit,UUID event,Runnable apply) {}
    /** One outstanding movement decision under exclusive ownership. */
    private Landing landing;

    /**
     * Hold a local landing when neither transaction reply nor audit proof was available.
     * @param id target
     * @param visit validated arrival
     * @param event server-assigned key
     * @param apply install the already verified destination
     */
    void deferLanding(UUID id,UUID visit,UUID event,Runnable apply) {
        landing=new Landing(id,visit,event,apply);
    }
    /** Throttle probes from all callers while the two instances are reserved. */
    private long nextProbe;

    /** Resolve the reservation before releasing either side for use. A failed read leaves it intact. */
    private void resolveTransfer() {
        if (landing!=null) {
            var pending=landing;
            try {
                if (accounts.possessions.landed(pending.id,pending.visit,pending.event)) pending.apply.run();
                landing=null;
            } catch (java.sql.SQLException unavailable) {
                throw new Possessions.Unconfirmed(pending.event,unavailable);
            }
        }
        var trip=uncertain;
        if (trip==null) return;
        long now=clock.millis();
        if (now<nextProbe) throw new Journeys.Unconfirmed(null);
        nextProbe=now+1000;
        Journeys.Result receipt;
        try { receipt=accounts.journeys.prior(trip.id,trip.request); }
        catch (IllegalStateException unavailable) { throw new Journeys.Unconfirmed(unavailable); }
        if (receipt==null) detach(trip.target,trip.id,false);
        else arrive(trip);
        uncertain=null;
    }

    /** Common road linking the two initial maps. */
    static final Point ROAD=new Point(17.5,15);
    /**
     * Live state confined to the owner, never returned by the directory.
     * @param activation immutable routing address
     * @param party current simulation
     * @param tactics level-local routes and signals
     * @param boss loot bound when the level was loaded
     * @param loop ordered input, execution lock and local schedule
     * @param events private activation subscriptions and timers
     * @param phases local measurements in phase order
     * @param local non-renewing offer pools
     * @param store local inventory projection
     */
    record LevelSimulation(Activation activation,Party party,Tactics tactics,Loot.Table boss,LocalStore store,
                           LevelLoop loop,GameEvents events,TurnMetrics phases,LocalSupply local) {
        /** Refresh incarnation-specific prerequisites after an administrative change.
         * @param assignment deployed key
         * @param block disable the binding or restore it after review
         * @throws IllegalArgumentException if the assignment is unavailable */
        void suspend(String assignment,boolean block) {
            events.suspend(assignment,block);
            if (!block && Village.WORKSHOP.equals(assignment)) store.workshop.refresh();
        }

        /**
         * Validate the previous visitor-specific price before requesting an interaction channel.
         * @param actor local visitor
         * @param preview immutable personal offer
         * @return response of the upcoming simulation decision
         * @throws IllegalArgumentException when the visitor is no longer eligible
         */
        java.util.function.BooleanSupplier request(UUID actor,Market.Preview preview) {
            var counter=party.counter(actor);
            if (preview.contact()==null || !counter.equals(preview.contact().counter())
                    || !store.workshop.eligible().contains(preview.grade()))
                throw new IllegalArgumentException("Handel unterbrochen");
            return events.service(counter.seller().value(),actor);
        }

        /**
         * Runs one logical step while this activation owns its writer.
         * @param durable storage is usable
         * @param now sampled wall clock
         * @param actors local residents in stable order
         * @param intentions accepted batch
         * @param finish local skill work after simultaneous combat
         */
        void advance(boolean durable,long now,Set<UUID> actors,Runnable intentions,Runnable finish) {
            phases.start(Party.TurnPhase.DEADLINES);
            events.begin(party.step()+1,now);
            boolean prepareAhead=durable && loop.preload(party.step()+1);
            store.elapsed=(party.step()+1)*Party.STEP_MILLIS;
            store.repo.advance(now,actors,store.elapsed);
            ScopedValue.where(store.repo.turnTime,now).run(()->party.tick(durable,prepareAhead,()->{
                if (party.smithId()!=null) events.occupied(party.smithId().value(),party.smithChannels());
                events.decide();
                tactics.step();
            },intentions,phase->{
                phases.start(phase);
                events.phase(phase);
            }));
            if (actors.isEmpty()) events.decide();
            phases.start(Party.TurnPhase.COMPLETION);
            events.phase(Party.TurnPhase.COMPLETION);
            finish.run();
            phases.finish();
        }
    }

    /** Connected or session-reserved actors. */
    private final Map<UUID,LevelSimulation> active=new HashMap<>();
    /** Each controlling arrival, including a return to the same level, has a new identity. */
    private final Map<UUID,Stay> stays=new HashMap<>();
    /** Public wizard selections are separate from the durable writer tokens. */
    private final Map<UUID,UUID> arrivals=new HashMap<>();
    /** Only the simulation owner has access to these mutable objects. */
    private final Map<Activation,LevelSimulation> areas=new java.util.concurrent.ConcurrentHashMap<>();
    /** Coordinates one load and one release for a given admission route. */
    private final InstanceDirectory directory;
    /** Closed entrances and ongoing encounters. */
    private final Set<String> locked=new java.util.HashSet<>();
    /** Repository aggregate. */
    private final Accounts accounts;
    /** Process clock. */
    private final Clock clock;
    /** Cross-level social identity. */
    private final Groups groups;
    /** Maximum simultaneous controlling characters per level. */
    private final int capacity;
    /** Navigation gap in metres. */
    private final double gap;
    /** Monotonic time source shared by all independently anchored schedules. */
    private final java.util.function.LongSupplier monotonic;

    /** @param accounts server data
     * @param groups group controller
     * @param clock active server clock
     * @param capacity admitted actors per level
     * @param gap following distance */
    Worlds(Accounts accounts,Groups groups,Clock clock,int capacity,double gap) {
        this(accounts,groups,clock,capacity,gap,System::nanoTime);
    }

    /**
     * Prepare a directory with independent real and monotonic clocks.
     * @param accounts server data
     * @param groups group controller
     * @param clock real-time deadlines
     * @param capacity active characters
     * @param gap following distance
     * @param monotonic scheduling clock
     */
    Worlds(Accounts accounts,Groups groups,Clock clock,int capacity,double gap,java.util.function.LongSupplier monotonic) {
        this.monotonic=monotonic;
        this.accounts=accounts;
        directory=new InstanceDirectory(accounts.gameplay.idleSeconds());
        groups.admitted=(actor,group)->areas.values().forEach(area->area.party.joined(actor,group));
        this.groups=groups;
        this.clock=clock;
        this.capacity=capacity;
        this.gap=gap;
        if (capacity<1 || !(gap>=1 && gap<=10)) throw new IllegalArgumentException("Levelkonfiguration");
    }

    /** @param level stable key
     * @param closed ongoing locked encounter */
    void lock(String level,boolean closed) {
        if (closed) locked.add(level);
        else locked.remove(level);
        for (var area:areas.values()) if (area.party.level().equals(level)) vacant(area);
    }

    /** @param change original realm intervention
     * @return complete ledger including distant floor items */
    de.jadventure.world.Intervention complete(de.jadventure.world.Intervention change) {
        if (change.next()==null) return change;
        var store=load(localLevel()).store;
        return new de.jadventure.world.Intervention(change.action(),change.key(),change.before(),change.after(),
                change.previous(),change.type(),store.combine(change.next()));
    }

    /** Select the local projection without changing the configured account realm.
     * @return original realm in standalone mode or the assigned simulation */
    private String localLevel() {
        var fence=accounts.database.fence;
        return fence==null?accounts.level():AreaStore.Mapping.route(fence.zone).level().key();
    }

    /** Verified before loading the single fixed zone. Standalone games use bundled data. */
    AreaStore.Edition edition;

    /** @param key stable level
     * @return existing instance or new simulation from its definition */
    LevelSimulation load(String key) {
        resolveTransfer();
        if (!Set.of(Frontier.ID,"drachenwiese").contains(key)) throw new IllegalArgumentException("Unbekanntes Gebiet.");
        var definition=new LevelId(key,1);
        var fence=accounts.database.fence;
        if (fence!=null && !fence.clock.valid()) throw new IllegalStateException("Zuständigkeit abgelaufen.");
        var route=fence==null?new Destination(definition,"public"):AreaStore.Mapping.route(fence.zone);
        if (!definition.equals(route.level()))
            throw new IllegalArgumentException("Bitte am Server für "+key+" anmelden.");
        var address=directory.acquire(route,fence==null?null:fence.owner,activation->{
            String level=activation.destination().level().key();
            String ground=fence==null?level:fence.zone;
            var pack=Releases.active(accounts.database);
            var events=accounts.possessions.events.activation();
            var workshop=Village.prepare(events,pack);
            var store=new LocalStore(accounts.possessions,ground,accounts.level().equals(ground),clock,workshop);
            store.bookings=bookings;
            Party party=party(level,store);
            party.participation(groups::identity,accounts.gameplay.openLoot());
            party.boss(Frontier.ID.equals(level) && accounts.gameplay.boss());
            party.cleanser((id,magic,apply)->accounts.possessions.effects(id,clock.millis()).dispel(magic,apply));
            party.rules(p->Math.hypot(p.x()-ROAD.x(),p.y()-ROAD.y())<=1,groups::allies,false,groups::combat);
            var boss=pack.revision()==0?Loot.BOSS:Scenarios.table(pack.scenario().values());
            events.initialize(activation,pack.revision(),party::perform);
            events.routing((from,to)->groups.allies(from,to) && groups.connected(from) && groups.connected(to)
                    ?stays.get(to):null);
            // The first activation cannot wait on a remote owner's ledger lock.
            if (fence!=null && (accounts.possessions.pending() || accounts.possessions.snapshot()==null))
                accounts.possessions.arrival();
            party.prepare();
            workshop.configure(party);
            var tactics=new Tactics(groups,clock,party,accounts.possessions,gap,this::instance);
            if (party.smithId()!=null) accounts.dialogue.bind(party.smithId(),workshop.eligible());
            areas.put(activation,new LevelSimulation(activation,party,tactics,boss,store,
                    new LevelLoop(monotonic),events,new TurnMetrics(),new LocalSupply()));
        });
        var result=areas.get(address);
        if (result==null) throw new IllegalStateException("Aktivierung beendet.");
        directory.observe(address,eligible(result),clock.millis());
        return result;
    }

    /** Set on starting the live service, including for newly loaded destinations. */
    private Bookings bookings;

    /** Connect the asynchronous inventory writer before accepting live input.
     * @param owner shared reservations and durable completions */
    void start(Bookings owner) {
        bookings=owner;
        for (var level:levels()) level.store.bookings=owner;
    }

    /** Construct a simulation only from a supported edition.
     * @param level selected public template
     * @param store local economic projection
     * @return simulation for the required edition
     * @throws IllegalStateException when the selected release is missing */
    private Party party(String level,LocalStore store) {
        var data=edition;
        if (accounts.database.fence==null) {
            if (!level.equals(Frontier.ID)) return new Party(clock,store);
            try { data=AreaStore.Edition.released(level); }
            catch (java.sql.SQLException missing) { throw new IllegalStateException(missing); }
        }
        if (data==null || !data.zone().equals(level)) throw new IllegalStateException("Gebietsfassung fehlt.");
        var terrain=level.equals(Frontier.ID)?Frontier.create():
                de.jadventure.world.LevelDefinition.meadow(de.jadventure.world.ItemSpawn.defaults()).collisionMap();
        return new Party(clock,store,level,terrain,data.start(),data.dragon(),data.beacon());
    }

    /** Locate a group member without admitting a new actor.
     * @param id verified group member
     * @return existing instance without loading terrain or activating a character */
    private Party instance(UUID id) {
        var area=active.get(id);
        return area==null?null:area.party;
    }

    /** @param a first participant
     * @param b second participant
     * @return mutual eligibility */
    boolean partners(UUID a,UUID b) {
        return groups.connected(a) && groups.connected(b) && active.containsKey(a) && active.get(a)==active.get(b)
                && active.get(a).party.partners(a,b);
    }

    /**
     * Resolve an input address without changing either side of an uncertain transfer.
     * @param id authenticated character
     * @return current destination for an input
     * @throws Journeys.Unconfirmed when the previous journey has not settled
     */
    LevelSimulation route(UUID id) {
        if (uncertain!=null || landing!=null) throw new Journeys.Unconfirmed(null);
        return area(id);
    }

    /**
     * Resolve immutable routing data without admitting a new activation.
     * @param activation address captured before a possible external wait
     * @return the corresponding writer
     * @throws SecurityException after retirement
     */
    LevelLoop writer(Activation activation) {
        var current=areas.get(activation);
        if (current==null) throw new SecurityException("Aufenthalt beendet.");
        return current.loop;
    }

    /** @param id verified active character
     * @return controlling instance */
    LevelSimulation area(UUID id) {
        resolveTransfer();
        var current=active.get(id);
        if (current==null) throw new IllegalArgumentException("Keine aktive Figur.");
        return current;
    }

    /** @param id active character
     * @return current party with latest stock */
    Party party(UUID id) {
        var result=area(id).party;
        result.reconcile();
        return result;
    }

    /** Flush pending confirmed actions before abandoning the instance. */
    void finish() {
        resolveTransfer();
        for (var area:areas.values()) publish(area,clock.millis());
    }

    /** Optional admission pressure must never delay a booked landing. */
    enum Entry {
        /** A new request may retry. */
        NEW,
        /** Settle a reserved arrival or recovery while all safety checks still apply. */
        RESERVED
    }

    /** Apply both safety and admission rules before changing a character.
     * @param level verified destination
     * @param entry lifecycle stage
     * @return available instance
     * @throws IllegalStateException on a safety stop
     * @throws IllegalArgumentException on a locked or full level or excess load */
    private LevelSimulation admit(String level,Entry entry) {
        if (locked.contains(level)) throw new IllegalArgumentException("Gebiet gesperrt.");
        var target=load(level);
        target.loop.checkEntry(entry);
        if (target.party.sealed()) throw new IllegalArgumentException("Gebiet gesperrt.");
        if (target.party.population()>=capacity) throw new IllegalArgumentException("Gebiet voll.");
        return target;
    }

    /** Apply class resources and carrying strength on entry.
     * @param id admitted character
     * @param skills loaded resources
     * @param growth permanent or provisional class values */
    void entryStats(UUID id,de.jadventure.world.Abilities skills,Progress.State growth) {
        growth.resize(skills,false);
        accounts.possessions.strengths.put(id,growth.stats().getFirst());
    }

    /** @param hero verified character
     * @param race server attributes */
    void enter(Hero hero,Race race) { enter(hero,race,Entry.NEW); }

    /** Attach a new visitor or the winner of a booked passage.
     * @param hero verified character
     * @param race server attributes
     * @param entry admission stage
     * @throws IllegalStateException on duplicate control, unavailable storage or a safety stop
     * @throws IllegalArgumentException on a locked or full level or excess load */
    void enter(Hero hero,Race race,Entry entry) {
        if (active.containsKey(hero.id())) throw new IllegalStateException("Figur bereits aktiv.");
        var saved=accounts.positions.load(hero.id());
        String key=accounts.level();
        if (saved!=null && !key.equals(saved.level()) && Set.of(Frontier.ID,"drachenwiese").contains(saved.level())
                && accounts.journeys.visited(hero.id(),saved.level())) key=saved.level();
        var area=admit(key,entry);
        if (area.loop.held()) throw new IllegalStateException("Instanz pausiert.");
        if (accounts.database.fence!=null && entry==Entry.NEW) accounts.possessions.arrival();
        var skills=accounts.skills.load(hero.id(),clock.millis());
        var growth=hero.vocation().isEmpty()?null:accounts.classes.read(hero.id());
        var path=growth==null?null:accounts.classes.learned(hero.id());
        if (growth!=null) growth.resize(skills,false);
        boolean fallen=skills.amount("Leben")==0;
        if (fallen && bookings!=null) bookings.requireLedger();
        var visit=accounts.positions.claim(hero.id(),accounts.possessions,clock.millis());
        attach(area,hero,race,fallen?null:saved,accounts.positions.exploration(hero.id(),key));
        try {
            area.party.abilities(hero.id(),skills);
            if (growth!=null) {
                Classes.train(area.party,hero.id(),growth,path);
                accounts.possessions.strengths.put(hero.id(),growth.stats().getFirst());
            }
            occupy(hero.id(),area,visit);
            if (fallen) revive(hero.id(),skills.life().saved().death());
        } catch (RuntimeException failure) {
            accounts.possessions.unbind(hero.id());
            active.remove(hero.id());
            stays.remove(hero.id());
            arrivals.remove(hero.id());
            accounts.possessions.strengths.remove(hero.id());
            detach(area,hero.id(),false);
            throw failure;
        }
    }

    /**
     * Install an already persisted authority, including on recovery of a lost travel response.
     * @param id character
     * @param area new local writer
     * @param visit durable visit
     */
    private void occupy(UUID id,LevelSimulation area,UUID visit) {
        active.put(id,area);
        accounts.possessions.bind(id,area.events,area.store.elapsed);
        area.store.workshop.observe(id);
        area.party.membership(id,true);
        stays.put(id,new Stay(area.activation,new CharacterId(id),visit));
        arrivals.put(id,UUID.randomUUID());
        directory.observe(area.activation,false,clock.millis());
    }

    /**
     * Identify the selected arrival without revealing the writer token.
     * @param id verified active character
     * @return public selection valid only until departure
     * @throws IllegalArgumentException without a live arrival
     */
    String arrival(UUID id) {
        UUID value=arrivals.get(id);
        if (value==null) throw new IllegalArgumentException("Aufenthalt beendet.");
        return value.toString();
    }

    /**
     * Resolves the current incarnation of a visit, including any disputed arrival.
     * @param id authenticated character
     * @return current immutable stay key
     * @throws IllegalArgumentException without a controlling visit
     */
    Stay stay(UUID id) {
        area(id);
        return stays.get(id);
    }

    /** Check whether a connected member can currently share observations.
     * Called with the session monitor held across visit changes.
     * @param viewer active observer
     * @param source prospective contributor
     * @return source stay or null when absent or in another activation */
    Stay contributor(UUID viewer,UUID source) {
        var current=stays.get(viewer);
        var candidate=stays.get(source);
        return current!=null && candidate!=null && current.activation().equals(candidate.activation())?candidate:null;
    }

    /**
     * Reserves the inventory projection before preparing a body.
     * @param target staged or controlling simulation
     * @param hero verified character
     * @param race dimensions
     * @param location previous location or null
     * @param memory personal exploration
     * @throws RuntimeException on failed entry
     */
    private void attach(LevelSimulation target,Hero hero,Race race,Party.Location location,de.jadventure.world.Knowledge memory) {
        target.store.admit(hero.id());
        directory.observe(target.activation,false,clock.millis());
        try {
            target.party.enter(hero,race,location,memory);
        } catch (RuntimeException failure) {
            if (target.party.present(hero.id())) target.party.detach(hero.id());
            forget(target,hero.id());
            throw failure;
        }
    }

    /**
     * Drops references to a departing inventory without touching durable ownership.
     * @param area simulation being left
     * @param id departing character
     */
    private void forget(LevelSimulation area,UUID id) {
        accounts.market.forget(id);
        area.store.exclude(id);
        area.party.forgetInventory(id);
        vacant(area);
    }

    /**
     * Releases a staged arrival, previous body or complete visit.
     * @param area previous simulation
     * @param id departing player
     * @param offline whether the character clock must stop
     */
    private void detach(LevelSimulation area,UUID id,boolean offline) {
        if (offline) area.party.leave(id);
        else area.party.detach(id);
        forget(area,id);
    }

    /**
     * Deletes only the selected offline inventory and preserves every other owner.
     * @param owner verified account
     * @param id selected character
     * @throws IllegalArgumentException if still in use
     * @throws IllegalStateException on a pending delivery or storage failure
     */
    void delete(UUID owner,UUID id) {
        if (active.containsKey(id)) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
        var area=load(localLevel());
        if (accounts.database.fence!=null) accounts.possessions.load();
        area.store.admit(id);
        try {
            area.party.delete(owner,id);
        } finally {
            forget(area,id);
        }
    }

    /** @param id authenticated character
     * @return current level and position */
    Party.Location location(UUID id) {
        var world=area(id).party;
        return new Party.Location(world.level(),world.point(id));
    }

    /** Count residents under the session monitor without triggering reconciliation.
     * @return all occupied places */
    int population() { return stays.size(); }

    /**
     * Read current stays under exclusive access, resolving any uncertain handoff first.
     * @return read-only identity snapshot
     */
    Map<UUID,Stay> visits() {
        resolveTransfer();
        return Map.copyOf(stays);
    }

    /**
     * Capture one coherent snapshot without loading previously evicted pages.
     * @param actor admitted visitor
     * @param revision expected head revision, ignored on forced departure
     * @param motion sequence within this visit
     * @param now sampling time
     * @return detached state
     */
    Positions.Snapshot capture(UUID actor,long revision,long motion,long now) {
        var world=route(actor).party;
        return new Positions.Snapshot(actor,stay(actor).visit(),revision,motion,location(actor),
                world.memory(actor).changes(),accounts.possessions.snapshot(actor),world.abilities(actor).save(now,false));
    }

    /**
     * Release only matching dirty pages for this arrival.
     * @param captured committed data
     */
    void acknowledge(Positions.Snapshot captured) {
        var id=captured.actor();
        var stay=stays.get(id);
        if (stay!=null && stay.visit().equals(captured.visit()))
            active.get(id).party.memory(id).saved(captured.pages());
    }

    /** @return combined checkpoint with exactly one position per actor */
    Map<UUID,Party.Location> locations() {
        var result=new HashMap<UUID,Party.Location>();
        active.keySet().forEach(id->result.put(id,location(id)));
        return result;
    }

    /** @param source previous instance */
    private void vacant(LevelSimulation source) {
        directory.observe(source.activation,eligible(source),clock.millis());
    }

    /** @param area loaded instance
     * @return whether the full idle interval may run */
    private boolean eligible(LevelSimulation area) {
        var party=area.party;
        return accounts.database.fence==null && (uncertain==null || uncertain.origin!=area && uncertain.target!=area)
                && area.store.owners.isEmpty() && !accounts.possessions.pending()
                && party.practice()==null && party.offence()==null && party.victory()==null
                && !party.pendingRevival() && party.population()==0 && !party.sealed() && !locked.contains(party.level());
    }

    /** Stop on the controlling side even if another transfer cannot read its receipt.
     * @param id disconnected or leaving actor */
    void stop(UUID id) {
        var current=active.get(id);
        current.tactics.cancel(id);
        current.party.stop(id);
    }

    /** @param id verified character exiting the game */
    void leave(UUID id) {
        resolveTransfer();
        var current=active.remove(id);
        current.party.membership(id,false);
        accounts.possessions.unbind(id);
        current.tactics.depart(id);
        stays.remove(id);
        arrivals.remove(id);
        detach(current,id,true);
        accounts.possessions.strengths.remove(id);
    }

    /** Check the portal at preparation and again at the actual movement boundary.
     * @param id verified hero
     * @param source observed level
     * @return permitted destination
     * @throws IllegalStateException when the map cannot run
     * @throws IllegalArgumentException outside the portal, in combat or on a closed map */
    String destination(UUID id,String source) {
        var origin=area(id);
        if (origin.loop.blocked()) throw new IllegalStateException("Simulation pausiert.");
        var position=location(id);
        if (!origin.party.living(id) || !position.level().equals(source) || origin.party.sealed() || locked.contains(source) || groups.fighting(id)
                || Math.hypot(position.point().x()-ROAD.x(),position.point().y()-ROAD.y())>2)
            throw new IllegalArgumentException("Zum Übergang bei 17,5 / 15 gehen und Kampf beenden.");
        return Frontier.ID.equals(source)?"drachenwiese":Frontier.ID;
    }

    /** Refuse a locked or unavailable zone before issuing a seat.
     * @throws IllegalArgumentException on capacity or entry restrictions
     * @throws IllegalStateException when the local simulation cannot accept work */
    void checkEntry() { admit(localLevel(),Entry.NEW); }

    /** Check a real landing before recording arrival or a refund.
     * @param trip pending booking
     * @return permitted point on the local level
     * @throws IllegalArgumentException for a dead, present or inadmissible character
     * @throws IllegalStateException when no safe point is available */
    Party.Location landing(Passages.Pending trip) {
        var zone=localLevel();
        var area=admit(zone,Entry.RESERVED);
        var hero=accounts.heroes.require(trip.user(),trip.hero());
        var race=accounts.heroes.races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
        if (active.containsKey(hero.id()) || accounts.skills.load(hero.id(),clock.millis()).amount("Leben")<=0)
            throw new IllegalArgumentException("Kein sicherer Eintritt.");
        // The exclusive owner retains this snapshot through settle and admission.
        accounts.possessions.arrival();
        return new Party.Location(zone,area.party.landing(race,new Party.Location(zone,ROAD)));
    }

    /** Confirm dirty source state before either form of departure.
     * @param id departing character
     * @throws IllegalStateException on storage failure */
    private void saveDeparture(UUID id) {
        var departure=capture(id,0,0,clock.millis());
        accounts.positions.flush(List.of(departure));
        acknowledge(departure);
    }

    /** Book a paid crossing from this exact visit.
     * @param trip authenticated customer and seat
     * @throws Journeys.Unconfirmed on uncertain departure
     * @throws IllegalArgumentException on a stale visit or unpaid fare */
    void depart(Passages.Departure trip) {
        var id=trip.ticket().hero();
        saveDeparture(id);
        accounts.journeys.depart(trip,ROAD,clock.millis(),stay(id).visit());
    }

    /** Remove the source body without emitting an offline save.
     * @param origin previous simulation
     * @param id traveller */
    private void detachSource(LevelSimulation origin,UUID id) {
        origin.party.membership(id,false);
        origin.tactics.depart(id);
        origin.party.abandon(id);
        detach(origin,id,false);
        accounts.possessions.unbind(id);
    }

    /** Remove all local projections without creating another position save.
     * @param id character now in transit */
    void withdraw(UUID id) {
        var origin=active.remove(id);
        stays.remove(id);
        arrivals.remove(id);
        detachSource(origin,id);
        accounts.possessions.departed(id);
        accounts.possessions.strengths.remove(id);
    }

    /** @param hero authenticated actor
     * @param race verified actor dimensions
     * @param request original intention
     * @param source client-observed source
     * @param fare server-defined fee
     * @return immutable original trip result, also for a replay during maintenance
     * @throws IllegalStateException on a new journey during maintenance or missing storage
     * @throws IllegalArgumentException on conflicting or ineligible travel
     * @throws Journeys.Unconfirmed on a missing booking response */
    Journeys.Result cross(Hero hero,Race race,UUID request,String source,long fare) {
        resolveTransfer();
        UUID id=hero.id();
        var previous=accounts.journeys.prior(id,request);
        if (previous!=null) {
            if (!previous.from().equals(source) || previous.fare()!=fare) throw new IllegalArgumentException("Abweichende Reise.");
            return previous;
        }
        var db=accounts.database;
        try { db.transaction(c->{ Maintenance.requireEntry(db,c); return null; }); }
        catch (java.sql.SQLException unavailable) { throw new IllegalStateException("Wartungsstand nicht bestätigt."); }
        var key=destination(id,source);
        var origin=area(id);
        var target=admit(key,Entry.NEW);
        var memory=accounts.positions.exploration(id,key);
        saveDeparture(id);
        // Preflight under the session monitor. Only the source can receive actions until commit.
        attach(target,hero,race,new Party.Location(key,ROAD),memory);
        var trip=new Transfer(id,request,origin,target,UUID.randomUUID());
        Journeys.Result result;
        try {
            if (!hero.vocation().isEmpty()) accounts.classes.apply(target.party,id,accounts.classes.read(id));
            var next=new Party.Location(key,target.party.point(id));
            result=accounts.journeys.book(id,request,source,next,fare,clock.millis(),stay(id).visit(),trip.visit);
        } catch (Journeys.Unconfirmed failure) {
            uncertain=trip;
            nextProbe=clock.millis()+1000;
            throw failure;
        } catch (RuntimeException failed) {
            detach(target,id,false);
            throw failed;
        }
        arrive(trip);
        return result;
    }

    /** Install the confirmed destination and release the old body.
     * @param trip confirmed transfer, including a recovered commit */
    private void arrive(Transfer trip) {
        var id=trip.id;
        var origin=trip.origin;
        var target=trip.target;
        var skills=origin.party.abilities(id);
        skills.cancel();
        if (skills.primary().equals("Energie")) skills.adjust("Kombopunkte",-5000,clock.millis());
        target.party.abilities(id,skills);
        detachSource(origin,id);
        accounts.possessions.travel(id);
        occupy(id,target,trip.visit);
        vacant(origin);
    }

    /**
     * Releases session-independent dialogue state together with its owner.
     * @param area retired simulation
     */
    private void release(LevelSimulation area) {
        if (bookings!=null) bookings.retire(area.store.demand);
        area.store.workshop.bind(null);
        if (area.party.smithId()!=null) accounts.dialogue.respawn();
        area.loop.close();
        area.party.retire();
        areas.remove(area.activation);
    }

    /** Read scheduling pressure for the fixed activation.
     * @return latest missed ticks */
    int backlog() { return areas.values().iterator().next().loop().backlog(); }

    /**
     * Take an ordered snapshot for the scheduler.
     * @return published levels in stable activation order
     */
    List<LevelSimulation> levels() {
        return areas.values().stream().sorted(java.util.Comparator.comparingLong(a->a.activation.generation())).toList();
    }

    /**
     * Recheck ownership at execution time.
     * @param area originally scheduled level
     * @return whether the simulation can still advance without resolving a transfer
     */
    boolean owns(LevelSimulation area) {
        return areas.get(area.activation)==area && uncertain==null && landing==null && !area.loop.closed();
    }

    /**
     * Validate the original identity after an external wait.
     * @param id verified character
     * @param stay captured at admission
     * @return whether a late operation still belongs to the same visit
     */
    boolean controls(UUID id,Stay stay) {
        return uncertain==null && landing==null && stay.equals(stays.get(id));
    }

    /**
     * Resolves pending transfers and retires only quiescent activations under exclusive coordination.
     * @param durable whether persistence is available
     */
    void maintain(boolean durable) {
        if (!durable && (uncertain!=null || landing!=null)) return;
        resolveTransfer();
        long now=clock.millis();
        if (durable && accounts.possessions.pending()) accounts.possessions.reconcile(null);
        for (var area:levels()) {
            directory.observe(area.activation,eligible(area),now);
            if (durable) directory.retire(area.activation,now,()->eligible(area),()->release(area));
        }
    }

    /**
     * Executes only the selected activation. Joint publication runs separately.
     * @param area active simulation
     * @param durable storage is usable
     * @param intentions ordered input phase
     */
    void advance(LevelSimulation area,boolean durable,Runnable intentions) {
        long now=clock.millis();
        var actors=new java.util.TreeSet<UUID>();
        active.forEach((id,owner)->{ if (owner==area) actors.add(id); });
        try {
            area.advance(durable,now,actors,intentions,()->{
                for (var id:actors) accounts.skills.step(area.party,id,now,durable,groups.fighting(id));
            });
        } finally { area.store.releaseCost(); }
    }

    /**
     * Applies shared rewards, life records and dialogue identity under exclusive coordination.
     * @param durable storage is usable
     */
    void completeSteps(boolean durable) {
        for (var area:levels()) {
            while (!area.events.outgoing.isEmpty()) {
                var packet=area.events.outgoing.removeFirst();
                var target=areas.get(packet.target().activation());
                if (target!=null && !target.loop.closed()) target.events.receive(packet);
            }
            if (area.party.smithId()!=null) accounts.dialogue.bind(area.party.smithId(),area.store.workshop.eligible());
            if (durable) publish(area,clock.millis());
        }
        if (durable) settleDeaths();
    }

    /** Independent deadline for the cross-level death pass. */
    private final LedgerTurns.Demand deaths=new LedgerTurns.Demand();

    /** Finish a previously deferred mandatory write even when the stale checkpoint has suspended play. */
    void settleDeaths() {
        try {
            for (var id:active.keySet()) {
                if (!dying(id) || bookings!=null && !bookings.due(deaths)) continue;
                settle(id);
            }
        } finally {
            if (bookings!=null) bookings.finish(deaths);
        }
    }

    /**
     * Exercise one serial turn of every loaded level.
     * @param durable whether scheduled writes are available in the serial reference
     */
    void tick(boolean durable) {
        maintain(durable);
        if (uncertain!=null || landing!=null) return;
        for (var area:levels()) {
            area.phases.start(Party.TurnPhase.INPUT);
            advance(area,durable,()->{});
        }
        completeSteps(durable);
    }

    /** @return process statistics without loading a new level */
    String report() {
        return "Effekte "+active.keySet().stream().mapToInt(id->accounts.possessions.visible(id).size()).sum()
                +" Gruppenposition "+active.keySet().stream().filter(id->accounts.possessions.grant(id,"group.position")).count()+"\n"
                +"Gesamtbestand "+accounts.possessions.pieceCount()+"\n"
                +"Aktivierungen "+directory.size()+" Aufenthalte "+stays.size()+" Belege offen "+delivery.size()+"\n"
                +"Levelversionen "+areas.keySet().stream().map(a->a.destination().level()).distinct().count()
                +" Inventare "+areas.values().stream().mapToInt(a->a.store.owners.size()).sum()
                +" Reise offen "+(uncertain==null?0:1)+"\nVersetzung offen "+(landing==null?0:1)+"\n"
                +"Erkundungsseiten "+areas.values().stream().mapToInt(a->a.party.residentPages()).sum()
                +" "+directory.work()+"\n"
                +"Instanzen "+areas.size()+" Welt "+accounts.level()+" Bereiche "+
                areas.values().stream().mapToInt(a->a.party.terrain().resident()).sum()+"\n"+
                levels().stream().map(a->"Level "+a.party.level()+" Generation "+a.activation.generation()+"\n"
                        +a.loop.report()+a.phases.report()+a.events.report()+a.party.report()).collect(java.util.stream.Collectors.joining("\n"));
    }

    /** One shared transaction ledger with locally projected ground, stock and scenery. */
    private static final class LocalStore implements Party.Store {
        /** Persistent inventory authority. */
        private final Possessions repo;
        /** Ground namespace. */
        private final String level;
        /** Original realm owns historical spawn sites, edits and untagged placements. */
        private final boolean original;
        /** Only staged or resident actors contribute private inventory. */
        private final Set<String> owners=new java.util.HashSet<>();
        /** Identity guard without holding the common ledger across invalidation. */
        private java.lang.ref.WeakReference<ItemStock> full=new java.lang.ref.WeakReference<>(null);

        /**
         * Opens a local projection for a single arrival.
         * @param id character or reserved arrival
         * @throws IllegalStateException on duplicate admission
         */
        private void admit(UUID id) {
            if (!owners.add(id.toString())) throw new IllegalStateException("Figur bereits aktiv.");
            full.clear();
        }

        /**
         * Invalidates every cached owner reference immediately on departure.
         * @param id departing actor
         */
        private void exclude(UUID id) {
            owners.remove(id.toString());
            local=null;
            full.clear();
        }

        /** Deployment pinned to this activation. */
        private final Village.Workshop workshop;
        /** Cached local subset. */
        private ItemStock local;
        /** Wall time for equipment changes between steps. */
        private final Clock clock;
        /** Elapsed simulation time in milliseconds, also the local clock for NPCs without a visit. */
        private long elapsed;

        /** @param repo ledger
         * @param level stable key
         * @param original whether legacy stock belongs here
         * @param clock world clock between turns
         * @param workshop approved placement binding */
        LocalStore(Possessions repo,String level,boolean original,Clock clock,Village.Workshop workshop) {
            this.workshop=workshop;
            this.clock=clock;
            this.repo=repo;
            this.level=level;
            this.original=original;
        }

        /** @param item any ledger entry
         * @return owned piece or local ground */
        private boolean here(ItemInstance item) {
            if (item.owner()!=null) return owners.contains(item.owner());
            return de.jadventure.world.Inventory.locate(item,original?level:"")
                    instanceof de.jadventure.world.Inventory.ItemLocation.Ground floor && level.equals(floor.level());
        }

        @Override public ItemStock load() { return reconcile(null); }

        @Override public ItemStock reconcile(ItemStock stock) {
            var current=repo.reconcile(stock);
            if (current!=full.get()) {
                var pieces=new HashMap<>(current.pieces());
                pieces.values().removeIf(item->!here(item));
                local=new ItemStock(original?current.spawns():Map.of(),pieces,original?current.vacant():Map.of());
                full=new java.lang.ref.WeakReference<>(current);
            }
            return local;
        }

        /** @param next proposed local state
         * @return whole ledger including untouched distant placements */
        private ItemStock combine(ItemStock next) {
            var full=repo.reconcile(null);
            if (this.full.get()!=full) {
                // A disjoint commit can change the common revision without touching this projection.
                var expected=local;
                if (expected==null || !expected.equals(reconcile(null)))
                    throw new IllegalArgumentException("Bestand veraltet.");
            }
            var pieces=new HashMap<>(full.pieces());
            pieces.values().removeIf(this::here);
            next.pieces().forEach((id,item)->{
                if (!here(item) || pieces.putIfAbsent(id,item)!=null) throw new IllegalArgumentException("Ungültiger Ort.");
            });
            return new ItemStock(original?next.spawns():full.spawns(),pieces,original?next.vacant():full.vacant());
        }

        @Override public boolean commit(ItemStock next,UUID owner,String request) {
            synchronized (repo) {
                // A due vacancy is recomputed next turn. Never queue behind a live ledger lock here.
                if (owner==null && request==null && bookings!=null && !bookings.due(demand)) return false;
                return repo.commit(combine(next),owner,request);
            }
        }
        @Override public void delete(UUID owner,UUID id,ItemStock next) { repo.delete(owner,id,combine(next)); }
        /** Shared only after the live service has started. */
        private Bookings bookings;

        /** A pending cost is renewed only by this activation. */
        private final LedgerTurns.Demand demand=new LedgerTurns.Demand();

        /** Avoid a second reservation when several contacts settle on the same writer. */
        private boolean cost;

        @Override public boolean reserveCost() {
            if (cost || bookings==null) return true;
            cost=bookings.reserveCost(demand);
            return cost;
        }

        /** No admission can overtake a confirmed contact during this turn. */
        private void releaseCost() {
            if (bookings!=null) bookings.finish(demand);
            if (cost) {
                bookings.releaseCost();
                cost=false;
            }
        }

        @Override public boolean defer(ItemStock next,Party.Order order,long now,String message,
                                       java.util.function.BiConsumer<Party.Receipt,String> completion) {
            if (bookings==null) return false;
            synchronized (repo) {
                var proposed=combine(next);
                var state=repo.snapshot();
                ItemActions.permit(state,proposed,order,repo.dispatcher(order.hero()));
                var request=new InventoryWrite(state,proposed,order,now,message,repo.limits(proposed,order.hero().toString()));
                bookings.reserve(request,completion);
            }
            return true;
        }

        @Override public Party.Receipt prior(Party.Order order) { return repo.prior(order); }
        @Override public boolean transfer(ItemStock next,Party.Order order,long now,String notice) {
            synchronized (repo) {
                if (bookings!=null) bookings.requireLedger();
                return repo.transfer(combine(next),order,now,notice);
            }
        }
        @Override public Integer stableStrength(ItemStock stock,UUID owner) {
            return stock!=local?null:repo.strengths.getOrDefault(owner,10);
        }
        @Override public Packing.Limits limits(ItemStock stock,String owner) {
            long now=repo.turnTime.isBound()?repo.turnTime.get():clock.millis();
            if (!owners.contains(owner)) return Attributes.limits(stock,owner,now,elapsed,elapsed);
            return repo.capacity(UUID.fromString(owner),now).limits(stock);
        }
        @Override public ItemStock bind(ItemStock next,Command cmd) { return repo.bind(next,cmd); }
        @Override public void departed(UUID id) { repo.departed(id); }
        @Override public int vision(UUID id,int base) { return repo.vision(id,base); }
        @Override public List<Point> residents() { return original?repo.residents():List.of(); }
        @Override public boolean observes(UUID actor,Class<? extends de.jadventure.world.Events.Fact> kind) {
            return workshop.dispatcher().observes(actor,kind);
        }
        @Override public void notice(UUID actor,de.jadventure.world.Events.Fact fact) {
            if (fact instanceof de.jadventure.world.Events.Crossing boundary) workshop.crossing(boundary);
            else if (observes(actor,fact.getClass())) workshop.dispatcher().post(fact,Set.of(actor));
        }
        @Override public boolean scriptedSmith() { return true; }
        @Override public List<String> smithGear() { return List.of("sword","shield","greatsword","ring"); }
        @Override public void smithSpawn(UUID actor) { workshop.bind(actor); }
        @Override public double smithRange() { return workshop.range(); }
        @Override public void smithEvent(UUID actor,de.jadventure.world.Events.Fact fact) { workshop.post(actor,fact); }
        @Override public boolean smith() { return "drachenwiese".equals(level); }
        @Override public List<Surface> surfaces() { return original?repo.surfaces():List.of(); }
        @Override public List<Editions.Revision> revisions() { return original?repo.revisions():List.of(); }
        @Override public Point patrolHome() { return original?repo.patrolHome():null; }
    }
}
