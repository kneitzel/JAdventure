package org.jadv.server.simulation;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.simulation.model.CharacterId;
import de.jadventure.world.simulation.model.TurnPhase;
import de.jadventure.world.terrain.Editions;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.HeroStarts;
import org.jadv.server.character.Attributes;
import org.jadv.server.character.Classes;
import org.jadv.server.character.Progress;
import org.jadv.server.cluster.AreaStore;
import org.jadv.server.content.Frontier;
import org.jadv.server.content.Releases;
import org.jadv.server.content.Scenarios;
import org.jadv.server.content.Village;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.content.projection.AuthoredLoot;
import org.jadv.server.content.projection.AuthoredMarket;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.AuthoredActivation;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.content.release.WorldActivation;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.inventory.InventoryWrite;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.quest.CookDialogue;
import org.jadv.server.reward.model.Loot;
import org.jadv.server.reward.MilestoneLoot;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.InstanceDirectory.Activation;
import org.jadv.server.simulation.InstanceDirectory.Destination;
import org.jadv.server.simulation.InstanceDirectory.LevelId;
import org.jadv.server.simulation.InstanceDirectory.Stay;
import org.jadv.server.social.Groups;
import org.jadv.server.social.Justice;
import org.jadv.server.social.Tactics;
import org.jadv.server.trade.LocalSupply;
import org.jadv.server.trade.Market;
import org.jadv.server.travel.DoorService;
import org.jadv.server.travel.Journeys;
import org.jadv.server.travel.Milestones;
import org.jadv.server.travel.OwnEntries;
import org.jadv.server.travel.Passages;
import org.jadv.server.travel.Positions;
import org.jadv.server.travel.PrivateRuns;
import org.jadv.server.travel.RunLifetime;
import org.jboss.logging.Logger;

/** Owns level lifetimes. Independent steps share the lifecycle fence, joint operations exclude them. */
public final class Worlds {
    /** Operational diagnostics without world payloads or connection settings. */
    private static final Logger LOG=Logger.getLogger(Worlds.class);
    /** Confirmed reward dispatch. */
    java.util.function.BiConsumer<UUID,String> reward=(id,text)->{};

    /** @return confirmed reward dispatch */
    public java.util.function.BiConsumer<UUID,String> reward() { return reward; }

    /** @param value confirmed reward dispatch */
    public void onReward(java.util.function.BiConsumer<UUID,String> value) { reward=value; }
    /** Invalidate only the personal view of a recipient whose quest holdings might have changed. */
    java.util.function.Consumer<UUID> questProgress=id->{};

    /** @param value invalidate only the personal view of a recipient whose quest holdings might have changed */
    public void onQuestProgress(java.util.function.Consumer<UUID> value) { questProgress=value; }

    /** Committed victories awaiting live stat refresh and individual notifications. */
    private final java.util.Map<UUID,java.util.ArrayDeque<Rewards.Share>> delivery=new java.util.HashMap<>();

    /** @param area loaded simulation
     * @param now real time */
    private void publish(LevelSimulation area,long now) {
        var party=area.party;
        if (area.stages!=null) {
            var connected=active.entrySet().stream().filter(entry->entry.getValue()==area && groups.connected(entry.getKey()))
                    .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
            milestones.arrivals(area.stages,party,connected,now);
        }
        while (party.practice()!=null) {
            var point=party.practice();
            try {
                var state=accounts.zoneStore().transaction(c->Progress.read(c,point.actor())==null?null:
                        Progress.award(c,point.actor(),point.cause(),new Progress.Grant(0,Progress.DEFAULT,point.skill(),point.limit())).state());
                if (state!=null && active.containsKey(point.actor())) active.get(point.actor()).party.mastery(point.actor(),state.practice());
            } catch (java.sql.SQLException failure) { throw new IllegalStateException("Lernpunkt nicht gesichert",failure); }
            party.learned();
        }
        while (party.offence()!=null) {
            try { accounts.zoneStore().transaction(c->Justice.report(c,party.offence())); }
            catch (java.sql.SQLException failure) { throw new IllegalStateException("Vorfall nicht gesichert",failure); }
            party.reported();
        }
        while (party.victory()!=null) {
            var fight=party.victory();
            var attempt=fight.attempt();
            var pending=delivery.computeIfAbsent(attempt,key->{
                Rewards.Booking booking;
                if (fight.resident()!=null) {
                    var table=area.loot.get(fight.resident().lootTable());
                    if (table==null) throw new IllegalStateException("Freigegebene Beutetabelle fehlt.");
                    booking=accounts.getRewards().bookAuthored(fight,now,table);
                } else {
                    booking=milestones.victory(area.stages,party,fight,now);
                    if (booking==null) booking=accounts.getRewards().book(fight,now,area.boss);
                }
                // The queue proves delivery is outstanding even if the first commit response was lost.
                return new java.util.ArrayDeque<>(booking.result().shares());
            });
            while (!pending.isEmpty()) {
                var row=pending.getFirst();
                var activeArea=active.get(row.hero());
                if (activeArea!=null) {
                    var growth=accounts.getClasses().read(row.hero());
                    if (growth!=null) {
                        accounts.getClasses().apply(activeArea.party,row.hero(),growth);
                        growth.resize(activeArea.party.abilities(row.hero()),groups.fighting(row.hero()));
                        accounts.getPossessions().strength(row.hero(),growth.stats().getFirst());
                    }
                    if (fight.resident()!=null && row.hasClaims() && groups.connected(row.hero()) && activeArea.party.living(row.hero())) {
                        accounts.getRewards().autoCollect(row.hero(),attempt,now);
                        if (!row.questFinds().isEmpty()) questProgress.accept(row.hero());
                    }
                }
                String pieces=row.hasClaims()?" · "+(fight.resident()==null?row.claims().size()+" Stück":row.itemNames()):"";
                reward.accept(row.hero(),"Belohnung · "+row.copper()+" Kupfer · "+row.xp()+" Erfahrung"+pieces);
                pending.removeFirst();
            }
            party.delivered(attempt);
            delivery.remove(attempt);
        }
    }

    /** Group notification, bound by the session owner. */
    java.util.function.BiConsumer<UUID,String> message=(id,text)->{};

    /** @param value group notification, bound by the session owner */
    public void onMessage(java.util.function.BiConsumer<UUID,String> value) { message=value; }

    /** @param id verified recipient
     * @param offer exact offer for this life
     * @return true on first recovery */
    public boolean revive(UUID id,UUID offer) {
        return party(id).revive(id,offer,(where,state)->accounts.getPossessions().life(id,where,state,clock.millis()),
                ()->offer.equals(accounts.getSkills().load(id,clock.millis()).life().saved().accepted()));
    }

    /** Delay departure and ordinary checkpoints until the death transaction has settled.
     * @param id current character
     * @return true for an active, unconfirmed death */
    public boolean dying(UUID id) {
        var current=active.get(id);
        return current!=null && current.party.abilities(id).life().phase()==de.jadventure.world.combat.model.Revival.Phase.DYING;
    }

    /** Confirm death before allowing departure.
     * @param id actor awaiting a death checkpoint
     * @throws IllegalStateException while a ledger operation is pending or unavailable */
    public void settle(UUID id) {
        var current=area(id);
        var book=current.party.abilities(id);
        if (book.life().phase()!=de.jadventure.world.combat.model.Revival.Phase.DYING) return;
        if (bookings!=null) bookings.requireLedger();
        current.tactics.cancel(id);
        accounts.getPossessions().life(id,location(id),book.save(clock.millis(),false),clock.millis());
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
     * @param visit durable arrival identifier
     * @param fresh uncommitted run created for this landing
     * @param voluntary ordinary departure through a physical exit */
    private record Transfer(UUID id,UUID request,LevelSimulation origin,LevelSimulation target,UUID visit,boolean fresh,
                            boolean voluntary) {}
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
    public void deferLanding(UUID id,UUID visit,UUID event,Runnable apply) {
        landing=new Landing(id,visit,event,apply);
    }
    /** Throttle probes from all callers while the two instances are reserved. */
    private long nextProbe;

    /** Resolve the reservation before releasing either side for use. A failed read leaves it intact. */
    private void resolveTransfer() {
        if (landing!=null) {
            var pending=landing;
            try {
                if (accounts.getPossessions().landed(pending.id,pending.visit,pending.event)) pending.apply.run();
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
        try { receipt=accounts.getJourneys().prior(trip.id,trip.request); }
        catch (IllegalStateException unavailable) { throw new Journeys.Unconfirmed(unavailable); }
        if (receipt==null) reject(trip);
        else arrive(trip,receipt);
        uncertain=null;
    }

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
     * @param stages shared canonical stage projection of a private map
     * @param doors ordinary opening scope for this activation
     * @param authored released custom map or null for a built-in level
     * @param run durable private identity or null for a public route
     * @param content active authoring definition pinned to this simulation, when present
     * @param loot current personal loot for the area's residents and pending defeats
     */
    public record LevelSimulation(Activation activation,Party party,Tactics tactics,Loot.Table boss,LocalStore store,
                           LevelLoop loop,GameEvents events,TurnMetrics phases,LocalSupply local,MapReleases.Edition authored,PrivateRuns.Run run,
                           DoorService.Room doors,Milestones.State stages,AuthoredStartup.Level content,Map<UUID,AuthoredLoot.Table> loot) {
        /** @return private exploration partition or the current public map */
        public String namespace() { return run==null?party.level():"@"+run.id(); }

        /** Refresh incarnation-specific prerequisites after an administrative change.
         * @param assignment deployed key
         * @param block disable the binding or restore it after review
         * @throws IllegalArgumentException if the assignment is unavailable */
        public void suspend(String assignment,boolean block) {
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
        public java.util.function.BooleanSupplier request(UUID actor,Market.Preview preview) {
            if (preview.contact()!=null && preview.contact().authored()!=null) {
                var previous=preview.contact().authored();
                var current=party.serviceContact(actor,previous.reference(),"MERCHANT");
                if (!previous.service().equals(current)) throw new IllegalArgumentException("Handel unterbrochen");
                var counter=party.merchantCounter(actor,previous.reference());
                if (!counter.equals(preview.contact().counter())) throw new IllegalArgumentException("Handel unterbrochen");
                return counter::valid;
            }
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
            phases.start(TurnPhase.DEADLINES);
            events.begin(party.step()+1,now);
            boolean prepareAhead=durable && loop.preload(party.step()+1);
            store.elapsed=(party.step()+1)*Party.STEP_MILLIS;
            store.repo.advance(now,actors,store.elapsed);
            ScopedValue.where(store.repo.getTurnTime(),now).run(()->party.tick(durable,prepareAhead,()->{
                if (party.smithId()!=null) events.occupied(party.smithId().value(),party.smithChannels());
                events.decide();
                tactics.step();
            },intentions,phase->{
                phases.start(phase);
                events.phase(phase);
            }));
            if (actors.isEmpty()) events.decide();
            phases.start(TurnPhase.COMPLETION);
            events.phase(TurnPhase.COMPLETION);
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
    /** Released authored worlds share the account booking store. */
    /** Scoped door and key settlement for released maps. */
    @lombok.Getter
    private final DoorService doors;
    /** Durable stage authority and reconstruction. */
    @lombok.Getter
    private final Milestones milestones;
    @lombok.Getter
    private final MapReleases maps;
    /** Durable private map routing, independent of local activations. */
    @lombok.Getter
    private final PrivateRuns runs;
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
    public Worlds(Accounts accounts,Groups groups,Clock clock,int capacity,double gap) {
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
    public Worlds(Accounts accounts,Groups groups,Clock clock,int capacity,double gap,java.util.function.LongSupplier monotonic) {
        this.monotonic=monotonic;
        this.accounts=accounts;
        maps=new MapReleases(accounts.zoneStore());
        doors=new DoorService(accounts);
        milestones=new Milestones(accounts.zoneStore(),MilestoneLoot::earn,PrivateRuns::complete);
        runs=new PrivateRuns(accounts.zoneStore());

        directory=new InstanceDirectory(accounts.getGameplay().idleSeconds());
        groups.onAdmission((actor,group)->areas.values().forEach(area->area.party.joined(actor,group)));
        this.groups=groups;
        this.clock=clock;
        this.capacity=capacity;
        this.gap=gap;
        if (capacity<1 || !(gap>=1 && gap<=10)) throw new IllegalArgumentException("Levelkonfiguration");
    }

    /** @param level stable key
     * @param closed ongoing locked encounter */
    public void lock(String level,boolean closed) {
        if (closed) locked.add(level);
        else locked.remove(level);
        for (var area:areas.values()) if (area.party.level().equals(level)) vacant(area);
    }

    /** @param change original realm intervention
     * @return complete ledger including distant floor items */
    public de.jadventure.world.simulation.Intervention complete(de.jadventure.world.simulation.Intervention change) {
        if (change.next()==null) return change;
        var store=load(localLevel()).store;
        return new de.jadventure.world.simulation.Intervention(change.action(),change.key(),change.before(),change.after(),
                change.previous(),change.type(),store.combine(change.next()));
    }

    /** Checked levels compiled from the active database package. */
    private AuthoredStartup startup;

    /** @return current authored assignment catalogue, or null in an original realm */
    public AuthoredStartup authoredStartup() { return startup; }

    /** @param actor verified customer
     * @param stay controlling visit
     * @param reference positive personal merchant observation
     * @return revocable contact with the current effective authored shop */
    public Market.Contact merchant(UUID actor,Stay stay,long reference) {
        var area=area(actor);
        var service=area.party.serviceContact(actor,reference,"MERCHANT");
        if (service==null || area.content==null || startup==null) throw new IllegalArgumentException("Händler nicht erreichbar.");
        var merchant=startup.market().merchant(area.party.level(),service.placement());
        if (merchant==null) throw new IllegalArgumentException("Händler nicht erreichbar.");
        return new Market.Contact(stay,area.party.merchantCounter(actor,reference),
                new AuthoredMarket.Visit(merchant,service,reference,area.party.wearer(actor)));
    }
    /** @return whether the installed realm supports authored ordinary reward preferences */
    public boolean authoredRewards() { return startup!=null && !startup.loot().tables().isEmpty(); }
    /** Established only by the live server lifecycle after acquiring the database writer. */
    private boolean authoredWriter;
    /** A confirmation needs the next exclusive durable turn to activate immediate groups. */
    private boolean releaseRefresh;
    /** A provisional retry is delayed until this time. */
    private long releaseRetryAt;
    /** Optional deterministic source for private scenario and acceptance runs. */
    private Long populationSeed;

    /** @param seed repeatable actor choices before any level opens */
    public void populationSeed(long seed) { populationSeed=seed; }

    /**
     * Opens the authored edition at the common restart boundary before clients enter.
     * @throws IllegalStateException if the durable active edition cannot be read
     */
    public void restartAuthored() {
        if (!authoredWriter && WorldContentImport.REALM.equals(accounts.level())) {
            try {
                startup=readAuthored();
                startup=AuthoredActivation.advance(accounts.zoneStore(),WorldActivation.Point.RESTART,null,List.of());
                authoredWriter=true;
            } catch (SQLException failure) {
                throw new IllegalStateException("Aktive Weltfassung nach Neustart nicht bestätigt.",failure);
            }
        }
    }

    /** Captures the pre-upgrade race starts before activating any new edition.
     * @return the active projection used to establish existing entitlements
     * @throws SQLException if the current edition or the backfill cannot be confirmed */
    private AuthoredStartup readAuthored() throws SQLException {
        return accounts.zoneStore().transaction(connection -> {
            WorldReleases.lockRealm(connection);
            var current=AuthoredActivation.projection(WorldContentStore.load(connection));
            HeroStarts.backfill(connection,current);
            return current;
        });
    }

    /** Signals confirmed immediate changes under the session's exclusive coordination. */
    public void releasesConfirmed() {
        releaseRefresh=true;
        releaseRetryAt=0;
    }

    /**
     * Refresh the active authored projection at a real lifecycle boundary.
     * @param point current world event
     * @param key world route being loaded, or null for the scheduled immediate pass
     * @throws SQLException when confirmation of the active edition fails
     */
    private void refreshRelease(WorldActivation.Point point,String key) throws SQLException {
        refreshRelease(point,key,Set.of());
    }

    /** @param point actual lifecycle event
     * @param key world route at the event
     * @param spawning blueprint identities to be instantiated
     * @throws SQLException when confirmation of the active edition fails */
    private void refreshRelease(WorldActivation.Point point,String key,Set<UUID> spawning) throws SQLException {
        if (authoredWriter) {
            var next=AuthoredActivation.advance(accounts.zoneStore(),point,key,
                    levels().stream().map(area->area.party.level()).toList(),startup,spawning);
            adoptAuthored(next);
        }
    }

    /** @param next already confirmed immutable catalogue */
    private void adoptAuthored(AuthoredStartup next) {
        if (next!=startup) for (var area:levels()) {
            area.loot.keySet().retainAll(area.party.lootTablesInUse());
            area.loot.replaceAll((id,old)->next.loot().tables().getOrDefault(id,old));
        }
        startup=next;
    }

    /** @param contact exact, newly opened reachable dialogue
     * @return the site's confirmed authored dialogue edition
     * @throws IllegalStateException if the corresponding release cannot be read safely */
    public AuthoredDialogue.Stop openCook(CookDialogue.Contact contact) {
        if (startup==null) return null;
        var key=contact.site();
        var previous=startup.dialogues().stop(key.level(),key.placement());
        if (previous==null || !authoredWriter) return previous;
        try {
            var next=AuthoredActivation.advanceDialogue(accounts.zoneStore(),previous,
                    levels().stream().map(area->area.party.level()).toList(),startup);
            adoptAuthored(next);
            return startup.dialogues().stop(key.level(),key.placement());
        } catch (SQLException failure) { throw new IllegalStateException("Kochdialog nicht freigegeben.",failure); }
    }

    /**
     * @param failure store failure before any new projection was installed
     * @return whether a later attempt can present the same confirmed change
     */
    private static boolean retryRelease(SQLException failure) {
        String state=failure.getSQLState();
        return failure instanceof SQLTransientException || state!=null
                && (state.startsWith("40") || state.equals("HYT00") || state.equals("55P03"));
    }

    /**
     * @param key stable level key being initialized for the first time in this activation
     * @return fresh projection for that level, or the last valid edition after a storage interruption
     */
    private AuthoredStartup.Level loadAuthored(String key,boolean privateRoute) {
        try {
            refreshRelease(WorldActivation.Point.NEXT_LEVEL_LOAD,key);
            var available=authoredLevel(key,privateRoute);
            if (available!=null) refreshForSpawns(key,available.population());
        } catch (SQLException failure) {
            LOG.warnf("Weltfassung für %s nicht aktiviert (SQLState %s).",key,failure.getSQLState());
        }
        var selected=authoredLevel(key,privateRoute);
        if (selected==null) throw new IllegalArgumentException("Unbekanntes Gebiet.");
        return selected;
    }

    /** Look up authored data through the public directory or the directory reserved for bound runs. */
    private AuthoredStartup.Level authoredLevel(String key,boolean privateRoute) {
        return privateRoute?startup.privateLevel(key):startup.level(key);
    }

    /** Retain a pinned simulation only for its exact route, including the private run identity. */
    private boolean knownAuthored(String key,PrivateRuns.Run run) {
        return authoredLevel(key,run!=null)!=null || areas.values().stream().anyMatch(area->key.equals(area.party.level())
                && java.util.Objects.equals(area.run,run));
    }

    /** Select the local projection without changing the configured account realm.
     * @return original realm in standalone mode or the assigned simulation */
    private String localLevel() {
        var fence=accounts.zoneStore().fence();
        return fence==null?(startup==null?accounts.level():startup.defaultKey())
                :AreaStore.Mapping.route(fence.getZone()).level().key();
    }

    /** Local run recovery is deferred until the database has migrated and acquired its writer. */
    private boolean recoveredRuns;

    /** Prepare standalone authority once, before admitting players or sweeping existing runs. */
    private void recoverRuns() {
        if (!recoveredRuns && accounts.zoneStore().configured() && accounts.zoneStore().fence()==null) {
            runs.recover();
            doors.recover();
            recoveredRuns=true;
        }
    }

    /** Verified before loading the single fixed zone. Standalone games use bundled data. */
    AreaStore.Edition edition;

    /** @param value verified before loading the single fixed zone. Standalone games use bundled data */
    public void useEdition(AreaStore.Edition value) { edition=value; }

    /** @param key stable level
     * @return existing instance or new simulation from its definition */
    public LevelSimulation load(String key) { return load(key,null,false); }

    /** @param key stable map
     * @param run resolved private identity
     * @param fresh admission has not committed this new run
     * @return the selected activation, built from the current released edition */
    private LevelSimulation load(String key,PrivateRuns.Run run,boolean fresh) {
        return load(key,run,fresh,null);
    }

    /** @param key stable map
     * @param run resolved private identity
     * @param fresh admission has not committed this new run
     * @param birth original point if the authored level has no separate default
     * @return the selected activation */
    private LevelSimulation load(String key,PrivateRuns.Run run,boolean fresh,Point birth) {
        recoverRuns();
        resolveTransfer();
        var fence=accounts.zoneStore().fence();
        boolean imported=startup!=null;
        if (imported && (run!=null && !run.map().equals(key) || !knownAuthored(key,run)))
            throw new IllegalArgumentException("Unbekanntes Gebiet.");
        var authored = !imported && fence == null && !MapReleases.builtIn(key) ? maps.latest(key) : null;
        if (!imported && authored == null && !MapReleases.builtIn(key)) throw new IllegalArgumentException("Unbekanntes Gebiet.");
        if (authored!=null && authored.privateMap()!=(run!=null))
            throw new IllegalArgumentException("Instanzbindung erforderlich.");
        var definition=new LevelId(key,1);
        if (fence!=null && !fence.getClock().valid()) throw new IllegalStateException("Zuständigkeit abgelaufen.");
        var route=fence==null?new Destination(definition,run==null?"public":MapReleases.runPrefix(run.id()))
                :AreaStore.Mapping.route(fence.getZone());
        if (!definition.equals(route.level()))
            throw new IllegalArgumentException("Bitte am Server für "+key+" anmelden.");
        var address=directory.acquire(route,fence==null?null:fence.getOwner(),run==null?null:run.id(),activation->{
            String level=activation.destination().level().key();
            String ground=run!=null?"@"+run.id():fence==null?level:fence.getZone();
            String sites=authored==null?null:run==null?MapReleases.sitePrefix(level):MapReleases.runPrefix(run.id());
            var pack=Releases.active(accounts.zoneStore());
            var events=accounts.getPossessions().getEvents().activation();
            var workshop=Village.prepare(events,pack);
            var store=new LocalStore(accounts.getPossessions(),ground,accounts.level().equals(ground),sites,clock,workshop);
            store.bookings=bookings;
            if (authored!=null && run==null) {
                maps.prepareStock(authored);
                accounts.getPossessions().invalidate();
            } else if (authored!=null && !fresh) {
                maps.preparePrivateStock(authored,run.id());
                accounts.getPossessions().invalidate();
            }
            Party party;
            AuthoredStartup.Level content=null;
            if (imported) {
                content=loadAuthored(level,run!=null);
                var start=content.start()==null?birth:content.start();
                if (start==null) throw new IllegalArgumentException("Kein zulässiger Eintrittspunkt.");
                var terrain=content.newTerrain();
                if (content.start()==null && !Navigation.supportsPlacement(terrain,start,org.jadv.protocol.message.Game.PLAYER_RADIUS))
                    throw new IllegalArgumentException("Kein zulässiger Eintrittspunkt.");
                party=new Party(clock,store,level,terrain,start,null,null,
                        content.revival()==null?start:content.revival());
                var budget=startup.itemBudget();
                party.ordinaryBudget(budget==null?ItemBudget.fromProfile(null):budget);
                var combatLevels=startup.combatLevels();
                if (combatLevels!=null) party.combatLevels(combatLevels);
                party.weaponPractice(startup.weaponPractice());
                party.homeRecovery(startup.homeRecovery());
                party.spawnDemand(startup.spawnDemand());
                configureProtection(party,content);
                party.ownSteps(content.hasPassages());
                var draws=populationSeed==null?new java.util.Random():new java.util.Random(populationSeed^level.hashCode());
                party.inhabitants(content.population(),draws);
                party.coordinatePopulation();
                party.encounters(content.encounters());
                if (run!=null) party.encounterRun(run.id());
            } else if (authored!=null) {
                party=new Party(clock,store,level,authored.definition().collisionMap(),
                        authored.arrival(),authored.definition().starts().get("Drache"));
            } else {
                party=party(level,store);
            }
            party.participation(groups::identity,accounts.getGameplay().openLoot(),groups::connected);
            party.boss(Frontier.ID.equals(level) && accounts.getGameplay().boss());
            party.cleanser((id,magic,apply)->accounts.getPossessions().effects(id,clock.millis()).dispel(magic,apply));
            Point exit = authored == null ? Frontier.ROAD : authored.arrival();
            party.rules(p->!imported && Math.hypot(p.x()-exit.x(),p.y()-exit.y())<=1,
                    groups::allies,false,groups::combat);
            var boss=pack.revision()==0?Loot.BOSS:Scenarios.table(pack.scenario().values());
            events.initialize(activation,pack.revision(),party::perform);
            events.routing((from,to)->groups.allies(from,to) && groups.connected(from) && groups.connected(to)
                    ?stays.get(to):null);
            // The first activation cannot wait on a remote owner's ledger lock.
            if (fence!=null && (accounts.getPossessions().pending() || accounts.getPossessions().snapshot()==null))
                accounts.getPossessions().arrival();
            var loot=new HashMap<UUID,AuthoredLoot.Table>();
            if (content!=null) {
                rememberLoot(loot,content.population());
                Double radius=startup.loot().partyRadius();
                party.rewardProximity(reward->{
                    var table=loot.get(reward.lootTable());
                    return table!=null && table.groupProximity()?radius:null;
                });
            }
            party.prepare();
            var doorRoom=DoorService.room(authored,run==null?null:run.id());
            doors.restore(doorRoom,party,null);
            var stages=milestones.activate(authored,run,party);
            workshop.configure(party);
            var tactics=new Tactics(groups,clock,party,accounts.getPossessions(),gap,this::instance);
            if (party.smithId()!=null) accounts.getDialogue().bind(party.smithId(),workshop.eligible());
            areas.put(activation,new LevelSimulation(activation,party,tactics,boss,store,
                    new LevelLoop(monotonic),events,new TurnMetrics(),new LocalSupply(),authored,run,doorRoom,stages,content,loot));
        });
        var result=areas.get(address);
        if (result==null) throw new IllegalStateException("Aktivierung beendet.");
        directory.observe(address,eligible(result),clock.millis());
        return result;
    }

    /** @param party new level simulation
     * @param level pinned authoring projection */
    private static void configureProtection(Party party,AuthoredStartup.Level level) {
        if (!level.hasProtection()) return;
        party.settlementProtection(new SettlementProtection() {
            @Override public boolean contains(Point point) { return level.protectedAt(point); }
            @Override public boolean crosses(Point from,Point to,double radius) {
                return level.protectedSegment(from,to,radius);
            }
        });
    }

    /** Set on starting the live service, including for newly loaded destinations. */
    private Ledger bookings;

    /** Connect the asynchronous inventory writer before accepting live input.
     * @param owner shared reservations and durable completions */
    public void start(Ledger owner) {
        if (startup==null && WorldContentImport.REALM.equals(accounts.level())) {
            try {
                startup=readAuthored();
            } catch (SQLException failure) {
                throw new IllegalStateException("Startzuordnungen nicht lesbar.",failure);
            }
        }
        recoverRuns();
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
        if (accounts.zoneStore().fence()==null) {
            if (!level.equals(Frontier.ID)) return new Party(clock,store);
            try { data=AreaStore.Edition.released(level); }
            catch (java.sql.SQLException missing) { throw new IllegalStateException(missing); }
        }
        if (data==null || !data.zone().equals(level)) throw new IllegalStateException("Gebietsfassung fehlt.");
        var terrain=level.equals(Frontier.ID)?Frontier.create():
                de.jadventure.world.level.model.LevelDefinition.meadow(de.jadventure.world.inventory.ItemSpawn.defaults()).collisionMap();
        return new Party(clock,store,level,terrain,data.start(),data.dragon(),data.beacon());
    }

    /** Locate a current character without admitting a new actor or resolving a transfer.
     * @param id verified character
     * @return existing party, or null without an active instance */
    public Party instance(UUID id) {
        var area=active.get(id);
        return area==null?null:area.party;
    }

    /** @param a first participant
     * @param b second participant
     * @return mutual eligibility */
    public boolean partners(UUID a,UUID b) {
        return groups.connected(a) && groups.connected(b) && active.containsKey(a) && active.get(a)==active.get(b)
                && active.get(a).party.partners(a,b);
    }

    /**
     * Resolve an input address without changing either side of an uncertain transfer.
     * @param id authenticated character
     * @return current destination for an input
     * @throws Journeys.Unconfirmed when the previous journey has not settled
     */
    public LevelSimulation route(UUID id) {
        if (uncertain!=null || landing!=null) throw new Journeys.Unconfirmed(null);
        return area(id);
    }

    /**
     * Resolve immutable routing data without admitting a new activation.
     * @param activation address captured before a possible external wait
     * @return the corresponding writer
     * @throws SecurityException after retirement
     */
    public LevelLoop writer(Activation activation) {
        var current=areas.get(activation);
        if (current==null) throw new SecurityException("Aufenthalt beendet.");
        return current.loop;
    }

    /** @param id verified active character
     * @return controlling instance */
    public LevelSimulation area(UUID id) {
        resolveTransfer();
        var current=active.get(id);
        if (current==null) throw new IllegalArgumentException("Keine aktive Figur.");
        return current;
    }

    /** @param id active character
     * @return current party with latest stock */
    public Party party(UUID id) {
        var result=area(id).party;
        result.reconcile();
        return result;
    }

    /** Flush pending confirmed actions before abandoning the instance. */
    public void finish() {
        resolveTransfer();
        for (var area:areas.values()) publish(area,clock.millis());
    }

    /** Optional admission pressure must never delay a booked landing. */
    public enum Entry {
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
    private LevelSimulation admit(String level,Entry entry) { return admit(level,entry,null,false); }

    /** @param level stable destination
     * @param entry local safety stage
     * @param run allowed private run or null
     * @param fresh staging flag for a new run
     * @return verified local landing target */
    private LevelSimulation admit(String level,Entry entry,PrivateRuns.Run run,boolean fresh) {
        return admit(level,entry,run,fresh,null);
    }

    /** @param level stable destination
     * @param entry local safety stage
     * @param run allowed private run or null
     * @param fresh whether the run is staged for its first entrance
     * @param birth stored original point in this level, when available
     * @return verified local landing target */
    private LevelSimulation admit(String level,Entry entry,PrivateRuns.Run run,boolean fresh,Point birth) {
        if (locked.contains(level)) throw new IllegalArgumentException("Gebiet gesperrt.");
        var target=load(level,run,fresh,birth);
        target.loop.checkEntry(entry);
        if (target.party.sealed()) throw new IllegalArgumentException("Gebiet gesperrt.");
        if (run==null && target.party.population()>=capacity) throw new IllegalArgumentException("Gebiet voll.");
        return target;
    }

    /** Apply class resources and carrying strength on entry.
     * @param id admitted character
     * @param skills loaded resources
     * @param growth permanent or provisional class values */
    public void entryStats(UUID id,de.jadventure.world.combat.model.Abilities skills,Progress.State growth) {
        growth.resize(skills,false);
        accounts.getPossessions().strength(id,growth.stats().getFirst());
    }

    /** @param hero verified character
     * @param race server attributes */
    public void enter(Hero hero,Race race) { enter(hero,race,Entry.NEW); }

    /** Attach a new visitor or the winner of a booked passage.
     * @param hero verified character
     * @param race server attributes
     * @param entry admission stage
     * @throws IllegalStateException on duplicate control, unavailable storage or a safety stop
     * @throws IllegalArgumentException on a locked or full level or excess load */
    public void enter(Hero hero,Race race,Entry entry) {
        recoverRuns();
        if (active.containsKey(hero.id())) throw new IllegalStateException("Figur bereits aktiv.");
        var saved=accounts.getPositions().load(hero.id());
        String key=accounts.level();
        PrivateRuns.Run run=null;
        HeroStarts.Start birth=null;
        if (startup!=null) {
            if (saved!=null && startup.level(saved.level())==null) {
                runs.recoverReturn(hero.id(),clock.millis());
                saved=accounts.getPositions().load(hero.id());
            }
            var starts=new HeroStarts(accounts.zoneStore());
            birth=starts.load(hero.id());
            if (birth==null) {
                var assigned=startup.start(race.id(),hero.vocation());
                birth=new HeroStarts.Start(assigned.key(),assigned.start(),assigned.facing());
            }
            if (saved!=null && startup.privateLevel(saved.level())!=null) {
                var binding=runs.bound(hero.id(),saved.level());
                if (binding!=null) run=binding.run();
            }
            if (saved!=null && (!knownAuthored(saved.level(),run) || !birth.level().equals(saved.level())
                    && !accounts.getJourneys().visited(hero.id(),saved.level())
                    && !saved.level().equals(starts.previousLevel(hero.id())))) {
                saved=null;
                run=null;
            }
            key=saved==null?birth.level():saved.level();
        } else {
            if (saved!=null && accounts.zoneStore().fence()==null && !MapReleases.builtIn(saved.level())) {
                runs.recoverReturn(hero.id(),clock.millis());
                saved=accounts.getPositions().load(hero.id());
            }
            if (saved!=null && !key.equals(saved.level()) && accounts.getJourneys().visited(hero.id(),saved.level())) {
                var authored=accounts.zoneStore().fence()==null?maps.latest(saved.level()):null;
                if (MapReleases.builtIn(saved.level()) || authored!=null && !authored.privateMap()) key=saved.level();
                else if (authored!=null) {
                    var binding=runs.bound(hero.id(),saved.level());
                    if (binding!=null) {
                        key=saved.level();
                        run=binding.run();
                    }
                }
            }
        }
        Point seed=null;
        if (birth!=null) seed=birth.level().equals(key)?birth.point():saved.point();
        var area=admit(key,entry,run,false,seed);
        Double facing=null;
        if (area.loop.held()) throw new IllegalStateException("Instanz pausiert.");
        if (birth!=null && saved==null) {
            area.party.requireAuthoredStart(race,birth.point());
            saved=new Party.Location(key,birth.point());
            facing=birth.facing();
        }
        if (accounts.zoneStore().fence()!=null && entry==Entry.NEW) accounts.getPossessions().arrival();
        var skills=accounts.getSkills().load(hero.id(),clock.millis());
        var growth=hero.vocation().isEmpty()?null:accounts.getClasses().read(hero.id());
        var path=growth==null?null:accounts.getClasses().learned(hero.id());
        if (growth!=null) growth.resize(skills,false);
        boolean fallen=skills.amount("Leben")==0;
        if (fallen && bookings!=null) bookings.requireLedger();
        if (birth!=null) {
            Point recovery=area.content.revival();
            Point levelStart=area.content.start();
            if (levelStart==null && birth.level().equals(key)) levelStart=birth.point();
            Point point=fallen?(recovery==null?levelStart:recovery):saved.point();
            if (!fallen && facing==null && area.party.authoredLanding(race,point))
                facing=new OwnEntries(accounts.zoneStore()).heading(hero.id(),saved);
            if (!fallen && !area.party.authoredLanding(race,point)) {
                var original=birth.level().equals(key) && !birth.point().equals(levelStart)?birth.point():null;
                if (area.party.authoredLanding(race,original) &&
                        (!area.party.authoredLanding(race,recovery) || distance(point,original)<distance(point,recovery)))
                    point=original;
                else point=area.party.authoredLanding(race,recovery)?recovery:levelStart;
            }
            area.party.requireAuthoredStart(race,point);
            saved=new Party.Location(key,point);
            requireEncounterEntry(area,hero.id(),point,race);
        }
        var memory=startup==null ? accounts.getPositions().exploration(hero.id(),area.namespace())
                : accounts.getPositions().authoredExploration(hero.id(),area.namespace(),area.party.terrain().palette());
        // Check a possible restored private landing before acquiring its authoritative seat.
        if (run!=null) area.party.landing(race,fallen?null:saved);
        var claim=accounts.getPositions().claim(hero.id(),accounts.getPossessions(),clock.millis(),run,
                accounts.zoneStore().fence()==null?null:key);
        var visit=claim.visit();
        try {
            var arrival=claim.arrival();
            var effects=arrival==null || arrival.personalEffects()==null?null:Party.PersonalEffects.decode(arrival.personalEffects());
            attach(area,hero,race,fallen && birth==null?null:saved,memory,fallen?null:facing,birth!=null);
            area.party.abilities(hero.id(),skills);
            if (growth!=null) {
                Classes.train(area.party,hero.id(),growth,path);
                accounts.getPossessions().strength(hero.id(),growth.stats().getFirst());
            }
            occupy(hero.id(),area,visit);
            if (fallen) revive(hero.id(),skills.life().saved().death());
            else if (arrival!=null) arrivePaid(hero.id(),arrival,effects);
        } catch (RuntimeException failure) {
            if (run!=null) {
                try { runs.presence(hero.id(),visit,null,clock.millis()); }
                catch (RuntimeException unavailable) { failure.addSuppressed(unavailable); }
            }
            accounts.getPossessions().unbind(hero.id());
            active.remove(hero.id());
            stays.remove(hero.id());
            arrivals.remove(hero.id());
            accounts.getPossessions().forgetStrength(hero.id());
            if (area.party.present(hero.id())) detach(area,hero.id(),false);
            throw failure;
        }
    }

    /** @param first origin
     * @param second candidate
     * @return geometric distance for comparing explicitly admitted recovery points */
    private static double distance(Point first,Point second) {
        return Math.hypot(first.x()-second.x(),first.y()-second.y());
    }

    /**
     * Install an already persisted authority, including on recovery of a lost travel response.
     * @param id character
     * @param area new local writer
     * @param visit durable visit
     */
    private void occupy(UUID id,LevelSimulation area,UUID visit) {
        active.put(id,area);
        accounts.getPossessions().bind(id,area.events,area.store.elapsed);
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
    public String arrival(UUID id) {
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
    public Stay stay(UUID id) {
        area(id);
        return stays.get(id);
    }

    /** Check whether a connected member can currently share observations.
     * Called with the session monitor held across visit changes.
     * @param viewer active observer
     * @param source prospective contributor
     * @return source stay or null when absent or in another activation */
    public Stay contributor(UUID viewer,UUID source) {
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
    private void attach(LevelSimulation target,Hero hero,Race race,Party.Location location,de.jadventure.world.perception.Knowledge memory) {
        attach(target,hero,race,location,memory,null,false);
    }

    /**
     * Attaches a visitor at their verified initial or saved position.
     * @param target staged or controlling simulation
     * @param hero verified character
     * @param race dimensions
     * @param location previous or authored position
     * @param memory personal exploration
     * @param facing orientation for a new authored arrival, if supplied
     * @param exact whether admission has approved the precise position
     */
    private void attach(LevelSimulation target,Hero hero,Race race,Party.Location location,
                        de.jadventure.world.perception.Knowledge memory,Double facing,boolean exact) {
        target.store.admit(hero.id());
        directory.observe(target.activation,false,clock.millis());
        try {
            doors.restore(target.doors,target.party,hero.id());
            if (exact) target.party.enterAuthored(hero,race,location,memory,facing);
            else target.party.enter(hero,race,location,memory,facing);
        } catch (RuntimeException failure) {
            if (target.party.present(hero.id())) target.party.detach(hero.id());
            forget(target,hero.id());
            throw failure;
        }
    }

    /** Check the selected landing before taking durable ownership of an authored or paid arrival. */
    private static void requireEncounterEntry(LevelSimulation target,UUID hero,Point point,Race race) {
        if (target.party.encounterEntryBlocked(hero,point,race.radiusCm()/100.0,false))
            throw new IllegalArgumentException("Gebiet gesperrt.");
    }

    /**
     * Drops references to a departing inventory without touching durable ownership.
     * @param area simulation being left
     * @param id departing character
     */
    private void forget(LevelSimulation area,UUID id) {
        accounts.getMarket().forget(id);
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
    public void delete(UUID owner,UUID id) {
        if (active.containsKey(id)) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
        var area=load(localLevel());
        if (accounts.zoneStore().fence()!=null) accounts.getPossessions().load();
        area.store.admit(id);
        try {
            area.party.delete(owner,id);
        } finally {
            forget(area,id);
        }
    }

    /** @param id authenticated character
     * @return current level and position */
    public Party.Location location(UUID id) {
        var world=area(id).party;
        return new Party.Location(world.level(),world.point(id));
    }

    /** Count residents under the session monitor without triggering reconciliation.
     * @return all occupied places */
    public int population() { return stays.size(); }

    /**
     * Read current stays under exclusive access, resolving any uncertain handoff first.
     * @return read-only identity snapshot
     */
    public Map<UUID,Stay> visits() {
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
    public Positions.Snapshot capture(UUID actor,long revision,long motion,long now) {
        var world=route(actor).party;
        var memory=world.memory(actor);
        return new Positions.Snapshot(actor,stay(actor).visit(),revision,motion,location(actor),
                memory.changes(),accounts.getPossessions().snapshot(actor),world.abilities(actor).save(now,false),
                area(actor).namespace(),now,memory.doorChanges(),memory.personalChanges());
    }

    /**
     * Release only matching dirty pages for this arrival.
     * @param captured committed data
     */
    public void acknowledge(Positions.Snapshot captured) {
        var id=captured.actor();
        var stay=stays.get(id);
        if (stay!=null && stay.visit().equals(captured.visit())) {
            var memory=active.get(id).party.memory(id);
            memory.saved(captured.pages(),captured.personal());
            memory.savedDoors(captured.doors());
        }
    }

    /** @return combined checkpoint with exactly one position per actor */
    public Map<UUID,Party.Location> locations() {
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
        return accounts.zoneStore().fence()==null && (uncertain==null || uncertain.origin!=area && uncertain.target!=area)
                && area.store.owners.isEmpty() && !accounts.getPossessions().pending()
                && party.practice()==null && party.offence()==null && party.victory()==null
                && !party.pendingRevival() && party.population()==0 && !party.encounterOngoing() && !locked.contains(party.level());
    }

    /** Stop on the controlling side even if another transfer cannot read its receipt.
     * @param id disconnected or leaving actor */
    public void stop(UUID id) {
        var current=active.get(id);
        current.tactics.cancel(id);
        current.party.stop(id);
    }

    /** @param id verified character exiting the game */
    public void leave(UUID id) {
        resolveTransfer();
        var current=active.get(id);
        presence(id,null);
        active.remove(id);
        current.party.membership(id,false);
        accounts.getPossessions().unbind(id);
        current.tactics.depart(id);
        stays.remove(id);
        arrivals.remove(id);
        detach(current,id,true);
        accounts.getPossessions().forgetStrength(id);
    }

    /** Synchronize the seat with the regular session's real reconnect deadline.
     * @param id verified active visitor
     * @param until reconnect deadline, maximum for connected, or null on departure */
    public void presence(UUID id,Long until) {
        var current=active.get(id);
        if (current==null || current.run==null) return;
        UUID visit=stays.get(id).visit();
        if (Long.valueOf(Long.MAX_VALUE).equals(until)) runs.resume(id,current.run,visit,clock.millis());
        else runs.presence(id,visit,until,clock.millis());
    }

    /** @param target stable destination
     * @param landing destination coordinates or null for the authored default */
    private record Portal(String target,Point landing,AuthoredStartup.Passage own) {
        /** @param target original travel destination
         * @param landing requested or default landing */
        Portal(String target,Point landing) { this(target,landing,null); }
    }

    /** The normal exit, the personal group-leaver return, or a terminal run order. */
    private enum Departure { ORDINARY, RETURN, FORCED }

    /** @param actor verified owner of an accepted walking segment
     * @param origin exact source stay which produced the segment
     * @param before last accepted position before entering the trigger
     * @param passage pinned authored exit */
    public record OwnCrossing(UUID actor,Stay origin,Point before,AuthoredStartup.Passage passage) {}

    /** @return at most one accepted own-motion crossing per character in this turn */
    public List<OwnCrossing> ownCrossings() {
        var result=new LinkedHashMap<UUID,OwnCrossing>();
        for (var area:levels()) {
            if (area.content==null || !area.content.hasPassages()) continue;
            for (var step:area.party.drainOwnSteps()) {
                if (active.get(step.hero())!=area || !area.party.living(step.hero())) continue;
                var exit=area.content.passage(step.from(),step.to());
                if (exit!=null) result.putIfAbsent(step.hero(),new OwnCrossing(step.hero(),stay(step.hero()),step.from(),exit));
            }
        }
        return List.copyOf(result.values());
    }

    /** @param hero verified traveller
     * @param race traveller dimensions
     * @param crossing accepted motion in the current authoritative source stay
     * @return the confirmed arrival */
    public Journeys.Result crossAuthored(Hero hero,Race race,OwnCrossing crossing) {
        var id=hero.id();
        if (!id.equals(crossing.actor()) || !stay(id).equals(crossing.origin()))
            throw new IllegalArgumentException("Abreiseort veraltet.");
        var exit=crossing.passage();
        return cross(hero,race,UUID.randomUUID(),location(id).level(),0,new Portal(exit.target(),exit.landing(),exit),Departure.ORDINARY);
    }

    /** Restore the source side only while the same living body still controls the triggering stay.
     * @param crossing exact rejected own entry
     * @param reason verified feedback for the departing actor */
    public void refuseOwnCrossing(OwnCrossing crossing,String reason) {
        var id=crossing.actor();
        var origin=active.get(id);
        if (origin!=null && crossing.origin().equals(stays.get(id)) && origin.party.living(id))
            origin.party.travelRefused(id,crossing.before(),reason);
    }

    /** @param hero verified traveller
     * @return whether the receipt of exactly this character's current journey remains unresolved */
    public boolean transferPending(UUID hero) { return uncertain!=null && uncertain.id.equals(hero); }

    /** @param hero verified visitor
     * @param shown stay that supplied the acknowledged view
     * @return whether the view still refers to this active body */
    public boolean arrivalReady(UUID hero,Stay shown) {
        var current=active.get(hero);
        if (current==null || !shown.equals(stays.get(hero)) || !current.party.present(hero)) return false;
        current.party.arrivalReady(hero);
        return true;
    }

    /** @param hero verified actor
     * @return the name of the current authored area, or empty outside authored content */
    public String authoredTitle(UUID hero) {
        var content=area(hero).content;
        return content==null?"":content.title();
    }

    /** @param id verified hero
     * @param source observed level
     * @return permitted destination */
    public String destination(UUID id,String source) {
        return portal(id, source).target;
    }

    /** Check the portal at preparation and again at the actual movement boundary.
     * @param id verified hero
     * @param source observed level
     * @return server-selected destination and arrival
     * @throws IllegalStateException when the map cannot run
     * @throws IllegalArgumentException outside a usable portal or on a closed map */
    private Portal portal(UUID id,String source) {
        var origin=area(id);
        var position=portalSource(id,source);
        if (accounts.zoneStore().fence() == null) {
            for (var entrance : maps.entrances(source)) {
                if (origin.party.portalReachable(id,entrance.point(),MapReleases.REACH))
                    return new Portal(entrance.map(), null);
            }
            if (origin.authored != null && origin.party.portalReachable(id,origin.authored.arrival(),MapReleases.REACH))
                return new Portal(origin.authored.source(),origin.authored.entrance());
        }
        if (MapReleases.builtIn(source) && MapReleases.near(position.point(), Frontier.ROAD, MapReleases.REACH))
            return new Portal(Frontier.ID.equals(source)?"drachenwiese":Frontier.ID,Frontier.ROAD);
        throw new IllegalArgumentException("Zum Übergang bei 17,5 / 15 gehen.");
    }

    /** @param id verified traveller
     * @param source expected origin
     * @return current safe departure location for an approved portal */
    private Party.Location portalSource(UUID id,String source) {
        var origin=area(id);
        if (origin.loop.blocked()) throw new IllegalStateException("Simulation pausiert.");
        var position=location(id);
        if (!origin.party.living(id) || !position.level().equals(source) || origin.party.sealed()
                || locked.contains(source)) throw new IllegalArgumentException("Abreiseort gesperrt.");
        return position;
    }

    /** Refuse a locked or unavailable zone before issuing a seat.
     * @throws IllegalArgumentException on capacity or entry restrictions
     * @throws IllegalStateException when the local simulation cannot accept work */
    public void checkEntry() { admit(localLevel(),Entry.NEW); }

    /** Check a real landing before recording arrival or a refund.
     * @param trip pending booking
     * @return permitted point on the local level
     * @throws IllegalArgumentException for a dead, present or inadmissible character
     * @throws IllegalStateException when no safe point is available */
    public Party.Location landing(Passages.Pending trip) {
        var zone=localLevel();
        var area=admit(zone,Entry.RESERVED);
        var hero=accounts.getHeroes().require(trip.user(),trip.hero());
        var race=accounts.getHeroes().races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
        if (active.containsKey(hero.id()) || accounts.getSkills().load(hero.id(),clock.millis()).amount("Leben")<=0)
            throw new IllegalArgumentException("Kein sicherer Eintritt.");
        // The exclusive owner retains this snapshot through settle and admission.
        accounts.getPossessions().arrival();
        var point=area.party.landing(race,new Party.Location(zone,Frontier.ROAD));
        requireEncounterEntry(area,hero.id(),point,race);
        return new Party.Location(zone,point);
    }

    /** Confirm dirty source state before either form of departure.
     * @param id departing character
     * @throws IllegalStateException on storage failure */
    private void saveDeparture(UUID id) {
        var departure=capture(id,0,0,clock.millis());
        accounts.getPositions().flush(List.of(departure));
        acknowledge(departure);
    }

    /** Book a paid crossing from this exact visit.
     * @param trip authenticated customer and seat
     * @throws Journeys.Unconfirmed on uncertain departure
     * @throws IllegalArgumentException on a stale visit or unpaid fare */
    public void depart(Passages.Departure trip) {
        var id=trip.ticket().hero();
        var source=party(id);
        saveDeparture(id);
        var effects=source.personalEffects(id);
        accounts.getJourneys().depart(trip,Frontier.ROAD,clock.millis(),stay(id).visit(),source.combatAftermath(id),effects.empty()?null:effects.encode());
    }

    /** Install only the still-current aftermath of this confirmed paid receipt.
     * @param hero verified traveller
     * @param receipt exact paid trip accepted by the reserve protocol
     * @param effects decoded personal effect clocks, absent on older trips */
    private void arrivePaid(UUID hero,Journeys.Result receipt,Party.PersonalEffects effects) {
        var party=party(hero);
        var state=receipt.aftermathAt(clock.millis());
        if (state!=null) party.arrivedWithAftermath(hero,state);
        if (effects!=null) party.arrivedWithPersonalEffects(hero,effects);
    }

    /** Remove the source body without emitting an offline save.
     * @param origin previous simulation
     * @param id traveller */
    private void detachSource(LevelSimulation origin,UUID id) {
        origin.party.membership(id,false);
        origin.tactics.depart(id);
        detach(origin,id,false);
        accounts.getPossessions().unbind(id);
    }

    /** Remove all local projections without creating another position save.
     * @param id character now in transit */
    public void withdraw(UUID id) {
        active.get(id).party.finishDeparture(id,true);
        var origin=active.remove(id);
        stays.remove(id);
        arrivals.remove(id);
        detachSource(origin,id);
        accounts.getPossessions().departed(id);
        accounts.getPossessions().forgetStrength(id);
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
    public Journeys.Result cross(Hero hero,Race race,UUID request,String source,long fare) {
        return cross(hero,race,request,source,fare,null,Departure.ORDINARY);
    }

    /** Use a server-approved alternate entrance or teleport with the same travel transaction.
     * The caller resolves the capability before calling. Client requests can only use the normal portal.
     * @param hero verified traveller
     * @param race travelling body
     * @param request durable request identity for this action
     * @param target server-selected destination map
     * @param landing server-selected point or default arrival
     * @param fare authorized price
     * @return original travel receipt */
    public Journeys.Result crossTo(Hero hero,Race race,UUID request,String target,Point landing,long fare) {
        if (accounts.zoneStore().fence()!=null) throw new IllegalStateException("Lokaler Übergang erforderlich.");
        return cross(hero,race,request,null,fare,new Portal(target,landing),Departure.RETURN);
    }

    /** @param hero verified traveller
     * @param race travelling body
     * @param request durable request key
     * @param source expected origin or null on server-authorized alternate travel
     * @param fare authorized price
     * @param alternate trusted entrance, absent for regular portals
     * @param departure ordinary route, special return or terminal departure
     * @return committed travel decision */
    private Journeys.Result cross(Hero hero,Race race,UUID request,String source,long fare,Portal alternate,Departure departure) {
        resolveTransfer();
        UUID id=hero.id();
        var previous=accounts.getJourneys().prior(id,request);
        if (previous!=null) {
            if (source!=null && !previous.from().equals(source) || previous.fare()!=fare
                    || alternate!=null && !previous.to().level().equals(alternate.target))
                throw new IllegalArgumentException("Abweichende Reise.");
            return previous;
        }
        var db=accounts.zoneStore();
        try { db.transaction(c->{ Maintenance.requireEntry(db,c); return null; }); }
        catch (java.sql.SQLException unavailable) { throw new IllegalStateException("Wartungsstand nicht bestätigt."); }
        var passage=alternate==null?portal(id,source):alternate;
        var origin=area(id);
        var from=alternate==null || departure==Departure.FORCED?location(id):portalSource(id,source==null?origin.party.level():source);
        if (departure==Departure.RETURN && origin.party.retained(id))
            throw new IllegalArgumentException("Für die Rückkehr das Kampfende abwarten.");
        if (departure==Departure.RETURN && origin.party.encounterRecallBlocked(id))
            throw new IllegalArgumentException("Abreiseort gesperrt.");
        if (from.level().equals(passage.target)) throw new IllegalArgumentException("Übergang benötigt ein anderes Zielgebiet.");
        saveDeparture(id);
        for (int attempt=1;;attempt++) {
            var edition=startup==null && accounts.zoneStore().fence()==null?maps.latest(passage.target):null;
            int seats=edition!=null && edition.privateMap()?edition.capacity(accounts.getGameplay().group())
                    :startup!=null && startup.privateLevel(passage.target)!=null?accounts.getGameplay().group():0;
            var plan=seats>0
                    ?runs.plan(id,passage.target,groups.identity(id),seats,clock.millis())
                    :null;
            try { return cross(hero,race,request,fare,passage,origin,from,plan,departure==Departure.ORDINARY); }
            catch (PrivateRuns.Changed changed) {
                if (attempt==3) throw changed;
            }
        }
    }

    /** @param id verified active visitor
     * @return whether the original group no longer authorizes this visitor */
    public boolean returnOffered(UUID id) {
        var current=active.get(id);
        return current!=null && current.run!=null && current.run.group()!=null
                && !current.run.group().equals(groups.identity(id));
    }

    /** @param hero verified traveller
     * @param race travelling body
     * @param request client action identity
     * @param source expected current map
     * @return the confirmed personal return */
    public Journeys.Result returnFrom(Hero hero,Race race,UUID request,String source) {
        UUID id=hero.id();
        var receipt=accounts.getJourneys().prior(id,request);
        if (receipt!=null) {
            if (!receipt.from().equals(source) || receipt.fare()!=0)
                throw new IllegalArgumentException("Abweichende Reise.");
            return receipt;
        }
        if (!returnOffered(id)) throw new IllegalArgumentException("Keine freiwillige Instanzrückkehr verfügbar.");
        var here=location(id);
        if (!here.level().equals(source)) throw new IllegalArgumentException("Abreiseort veraltet.");
        var binding=runs.bound(id,here.level());
        if (binding==null) throw new IllegalArgumentException("Instanz bereits beendet.");
        var entry=binding.entry();
        return cross(hero,race,request,source,0,new Portal(entry.level(),entry.point()),Departure.RETURN);
    }

    /** @param hero verified visitor of the ended run
     * @param race travelling body
     * @param order durable terminal return
     * @return true when the old visit was replaced */
    public boolean forceReturn(Hero hero,Race race,RunLifetime.Return order) {
        var current=active.get(hero.id());
        if (current==null || current.run==null || !current.run.id().equals(order.run())) return false;
        var target=order.target();
        cross(hero,race,order.request(),current.party.level(),0,new Portal(target.level(),target.point()),Departure.FORCED);
        runs.returned(order);
        return true;
    }

    /** Book a preflighted crossing with its binding only after checking the actual landing.
     * @param hero verified traveller
     * @param race travelling body
     * @param request durable request identity
     * @param fare authorized price
     * @param passage trusted portal
     * @param origin confirmed source
     * @param from individual verified departure position
     * @param plan candidate private destination, absent for public travel
     * @param voluntary ordinary confirmed exit from its source
     * @return committed travel decision */
    private Journeys.Result cross(Hero hero,Race race,UUID request,long fare,Portal passage,LevelSimulation origin,
                                  Party.Location from,PrivateRuns.Plan plan,boolean voluntary) {
        UUID id=hero.id();
        String key=passage.target;
        var target=admit(key,Entry.NEW,plan==null?null:plan.run(),plan!=null && plan.fresh(),
                startup==null?null:passage.landing);
        var trip=new Transfer(id,request,origin,target,UUID.randomUUID(),plan!=null && plan.fresh(),voluntary);
        Journeys.Result result;
        try {
            if (passage.own!=null) {
                if (target.content==null) throw new IllegalArgumentException("Unbekanntes Zielgebiet.");
                target.party.requireAuthoredStart(race,passage.landing);
                requireEncounterEntry(target,id,passage.landing,race);
            }
            var memory=target.content==null?accounts.getPositions().exploration(id,target.namespace())
                    :accounts.getPositions().authoredExploration(id,target.namespace(),target.party.terrain().palette());
            Point landing=passage.landing==null?target.authored.arrival():passage.landing;
            attach(target,hero,race,new Party.Location(key,landing),memory,
                    passage.own==null?null:passage.own.facing(),passage.own!=null);
            if (!hero.vocation().isEmpty()) accounts.getClasses().apply(target.party,id,accounts.getClasses().read(id));
            var next=new Party.Location(key,target.party.point(id));
            var privateTravel=origin.run==null && plan==null?null:new Journeys.PrivateTravel(plan,target.authored,
                    plan!=null && target.content!=null?startup.fingerprint():null,from,origin.run==null?null:origin.run.id());
            result=passage.own==null
                    ?accounts.getJourneys().book(id,request,from.level(),next,fare,clock.millis(),stay(id).visit(),trip.visit,privateTravel)
                    :accounts.getJourneys().bookOwnEntry(id,request,from.level(),next,clock.millis(),stay(id).visit(),trip.visit,
                            new Journeys.OwnEntry(passage.own.facing(),target.content.quiet()),privateTravel);
        } catch (Journeys.Unconfirmed failure) {
            uncertain=trip;
            nextProbe=clock.millis()+1000;
            throw failure;
        } catch (RuntimeException failed) {
            reject(trip);
            throw failed;
        }
        arrive(trip,result);
        return result;
    }

    /** @param trip landing whose confirmation failed */
    private void reject(Transfer trip) {
        if (trip.target.party.present(trip.id)) detach(trip.target,trip.id,false);
        if (trip.fresh) directory.discard(trip.target.activation,()->eligible(trip.target),()->release(trip.target));
    }

    /** Install the confirmed destination and release the old body.
     * @param trip confirmed transfer, including a recovered commit */
    private void arrive(Transfer trip,Journeys.Result receipt) {
        var id=trip.id;
        var origin=trip.origin;
        var target=trip.target;
        var skills=origin.party.abilities(id);
        var departure=origin.party.finishDeparture(id,trip.voluntary);
        if (trip.fresh) accounts.getPossessions().invalidate();
        skills.cancel();
        if (skills.primary().equals("Energie")) skills.adjust("Kombopunkte",-5000,clock.millis());
        target.party.abilities(id,skills);
        var arrival=receipt.ownEntry();
        if (arrival!=null && arrival.durationMillis()>0)
            target.party.arrivalQuiet(id,receipt.time(),arrival.waitMillis(),arrival.durationMillis());
        detachSource(origin,id);
        accounts.getPossessions().travel(id);
        occupy(id,target,trip.visit);
        target.party.arrivedFromFlight(id,departure);
        vacant(origin);
    }

    /**
     * Releases session-independent dialogue state together with its owner.
     * @param area retired simulation
     */
    private void release(LevelSimulation area) {
        doors.retire(area.doors);
        if (bookings!=null) bookings.retire(area.store.demand);
        area.store.workshop.bind(null);
        if (area.party.smithId()!=null) accounts.getDialogue().respawn();
        area.loop.close();
        area.party.retire();
        areas.remove(area.activation);
    }

    /** Read scheduling pressure for the fixed activation.
     * @return latest missed ticks */
    public int backlog() { return areas.values().iterator().next().loop().backlog(); }

    /**
     * Take an ordered snapshot for the scheduler.
     * @return published levels in stable activation order
     */
    public List<LevelSimulation> levels() {
        return areas.values().stream().sorted(java.util.Comparator.comparingLong(a->a.activation.generation())).toList();
    }

    /**
     * Recheck ownership at execution time.
     * @param area originally scheduled level
     * @return whether the simulation can still advance without resolving a transfer
     */
    public boolean owns(LevelSimulation area) {
        return areas.get(area.activation)==area && uncertain==null && landing==null && !area.loop.closed();
    }

    /**
     * Validate the original identity after an external wait.
     * @param id verified character
     * @param stay captured at admission
     * @return whether a late operation still belongs to the same visit
     */
    public boolean controls(UUID id,Stay stay) {
        return uncertain==null && landing==null && stay.equals(stays.get(id));
    }

    /**
     * Resolves pending transfers and retires only quiescent activations under exclusive coordination.
     * @param durable whether persistence is available
     */
    public void maintain(boolean durable) {
        if (!durable && (uncertain!=null || landing!=null)) return;
        resolveTransfer();
        long now=clock.millis();
        if (durable && releaseRefresh && now>=releaseRetryAt) {
            releaseRefresh=false;
            try {
                refreshRelease(WorldActivation.Point.IMMEDIATE,null);
            } catch (SQLException failure) {
                releaseRefresh=retryRelease(failure);
                releaseRetryAt=now+1000;
                LOG.warnf("Bestätigte Weltfassung nicht aktiviert (SQLState %s).",failure.getSQLState());
            }
        }
        if (durable && accounts.zoneStore().fence()==null) {
            recoverRuns();
            runs.advance(now);
            preparePopulationReplacements();
        }
        if (durable && accounts.getPossessions().pending()) accounts.getPossessions().reconcile(null);
        for (var area:levels()) {
            directory.observe(area.activation,eligible(area),now);
            if (durable) directory.retire(area.activation,now,()->eligible(area),()->release(area));
        }
    }

    /** Opens the durable spawn boundary before the simulation replaces a due incarnation. */
    private void preparePopulationReplacements() {
        if (startup==null) return;
        for (var area:levels()) {
            if (area.content==null) continue;
            area.party.refreshPopulationDeadlines();
            var due=area.party.populationDueSlots();
            if (due.isEmpty()) continue;
            String level=area.party.level();
            try {
                refreshForSpawns(level,due);
            } catch (SQLException failure) {
                LOG.warnf("Weltfassung für eine Wiederkehr in %s nicht bestätigt (SQLState %s).",level,failure.getSQLState());
                continue;
            }
            var projected=authoredLevel(level,area.run!=null);
            if (projected!=null) {
                area.loot.keySet().retainAll(area.party.lootTablesInUse());
                rememberLoot(area.loot,projected.population());
                area.party.updatePopulation(projected.population());
            }
        }
    }

    /** Keep removed tables available until the last affected resident and queued defeat retire.
     * @param tables area's personal reward tables
     * @param population effective slots entering the simulation */
    private void rememberLoot(Map<UUID,AuthoredLoot.Table> tables,List<de.jadventure.world.encounter.model.Population.Slot> population) {
        for (var slot:population) if (slot.kind().reward()!=null) {
            var key=slot.kind().reward().lootTable();
            tables.put(key,startup.loot().tables().get(key));
        }
    }

    /** @param level stable public route
     * @param population next authorized inhabitants
     * @throws SQLException when a changed blueprint cannot become active */
    private void refreshForSpawns(String level,List<de.jadventure.world.encounter.model.Population.Slot> population) throws SQLException {
        if (population.isEmpty()) return;
        var blueprints=population.stream().map(slot->slot.kind().blueprint())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        refreshRelease(WorldActivation.Point.NEXT_SPAWN,level,blueprints);
    }

    /**
     * Executes only the selected activation. Joint publication runs separately.
     * @param area active simulation
     * @param durable storage is usable
     * @param intentions ordered input phase
     */
    public void advance(LevelSimulation area,boolean durable,Runnable intentions) {
        long now=clock.millis();
        var actors=new java.util.TreeSet<UUID>();
        active.forEach((id,owner)->{ if (owner==area) actors.add(id); });
        long before=area.party.step();
        try {
            area.advance(durable,now,actors,intentions,()->{
                for (var id:actors) accounts.getSkills().step(area.party,id,now,durable,groups.fighting(id));
            });
        } finally { area.store.releaseCost(); }
        if (durable && area.party.step()>before) {
            var visitors=new HashMap<UUID,UUID>();
            for (var actor:actors) if (groups.connected(actor)) visitors.put(actor,stays.get(actor).visit());
            accounts.getMilestoneLoot().played(visitors,area.party.step(),(area.party.step()-before)*Party.STEP_MILLIS);
        }
    }

    /**
     * Applies shared rewards, life records and dialogue identity under exclusive coordination.
     * @param durable storage is usable
     */
    public void completeSteps(boolean durable) {
        for (var area:levels()) {
            while (!area.events.outgoing.isEmpty()) {
                var packet=area.events.outgoing.removeFirst();
                var target=areas.get(packet.target().activation());
                if (target!=null && !target.loop.closed()) target.events.receive(packet);
            }
            if (area.party.smithId()!=null) accounts.getDialogue().bind(area.party.smithId(),area.store.workshop.eligible());
            if (durable) publish(area,clock.millis());
        }
        if (durable) settleDeaths();
    }

    /** Independent deadline for the cross-level death pass. */
    private final Ledger.Demand deaths=new Ledger.Demand();

    /** Finish a previously deferred mandatory write even when the stale checkpoint has suspended play. */
    public void settleDeaths() {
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
    public void tick(boolean durable) {
        maintain(durable);
        if (uncertain!=null || landing!=null) return;
        for (var area:levels()) {
            area.phases.start(TurnPhase.INPUT);
            advance(area,durable,()->{});
        }
        completeSteps(durable);
    }

    /** @return process statistics without loading a new level */
    public String report() {
        return "Effekte "+active.keySet().stream().mapToInt(id->accounts.getPossessions().visible(id).size()).sum()
                +" Gruppenposition "+active.keySet().stream().filter(id->accounts.getPossessions().grant(id,"group.position")).count()+"\n"
                +"Gesamtbestand "+accounts.getPossessions().pieceCount()+"\n"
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
        /** Prefix of own authored sites, or null on built-in maps. */
        private final String sitePrefix;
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
         * @param sites namespaced authored sites or null for bundled stock
         * @param clock world clock between turns
         * @param workshop approved placement binding */
        LocalStore(Possessions repo,String level,boolean original,String sites,Clock clock,Village.Workshop workshop) {
            this.workshop=workshop;
            this.clock=clock;
            this.repo=repo;
            this.level=level;
            this.original=original;
            sitePrefix=sites;
        }

        @Override public String floor(String map) { return level; }

        /** @param item any ledger entry
         * @return owned piece or local ground */
        private boolean here(ItemInstance item) {
            if (item.owner()!=null) return owners.contains(item.owner());
            if (item.spawnId() != null) return siteHere(item.spawnId());
            return de.jadventure.world.inventory.Inventory.locate(item,original?level:"")
                    instanceof de.jadventure.world.inventory.Inventory.ItemLocation.Ground floor && level.equals(floor.level());
        }

        /** @param key durable ordinary site identifier
         * @return true for an authored site of this map or an original legacy site */
        private boolean siteHere(String key) {
            return sitePrefix == null ? original && !key.startsWith(MapReleases.SITE) && !key.startsWith(MapReleases.RUN) : key.startsWith(sitePrefix);
        }

        /** @param all shared ledger records by site
         * @param <T> site definition or deadline
         * @return sites of this activation */
        private <T> Map<String,T> localSites(Map<String,T> all) {
            var result = new HashMap<>(all);
            result.keySet().removeIf(key -> !siteHere(key));
            return result;
        }

        /** @param all shared ledger records by site
         * @param local proposed records in this activation
         * @param <T> site definition or deadline
         * @return updated shared sites including the other maps */
        private <T> Map<String,T> combinedSites(Map<String,T> all, Map<String,T> local) {
            var result = new HashMap<>(all);
            result.keySet().removeIf(this::siteHere);
            result.putAll(local);
            return result;
        }

        @Override public ItemStock load() { return reconcile(null); }

        @Override public ItemStock reconcile(ItemStock stock) {
            var current=repo.reconcile(stock);
            if (current!=full.get()) {
                var pieces=new HashMap<>(current.pieces());
                pieces.values().removeIf(item->!here(item));
                local=new ItemStock(localSites(current.spawns()),pieces,localSites(current.vacant()));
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
            return new ItemStock(combinedSites(full.spawns(),next.spawns()),pieces,combinedSites(full.vacant(),next.vacant()));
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
        private Ledger bookings;

        /** A pending cost is renewed only by this activation. */
        private final Ledger.Demand demand=new Ledger.Demand();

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

        @Override public boolean defer(ItemStock next,InventoryOrder order,long now,String message,
                                       java.util.function.BiConsumer<InventoryReceipt,String> completion) {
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

        @Override public InventoryReceipt prior(InventoryOrder order) { return repo.prior(order); }
        @Override public boolean transfer(ItemStock next,InventoryOrder order,long now,String notice) {
            synchronized (repo) {
                if (bookings!=null) bookings.requireLedger();
                var combined=combine(next);
                if (!repo.transfer(combined,order,now,notice)) return false;
                // Later contacts in the same writer turn use the just committed projection.
                local=next;
                full=new java.lang.ref.WeakReference<>(combined);
                return true;
            }
        }
        @Override public Integer stableStrength(ItemStock stock,UUID owner) {
            return stock!=local?null:repo.strength(owner);
        }
        @Override public Packing.Limits limits(ItemStock stock,String owner) {
            long now=repo.getTurnTime().isBound()?repo.getTurnTime().get():clock.millis();
            if (!owners.contains(owner)) return Attributes.limits(stock,owner,now,elapsed,elapsed);
            return repo.capacity(UUID.fromString(owner),now).limits(stock);
        }
        @Override public ItemStock bind(ItemStock next,Command cmd) { return repo.bind(next,cmd); }
        @Override public void departed(UUID id) { repo.departed(id); }
        @Override public int vision(UUID id,int base) { return repo.vision(id,base); }
        @Override public List<Point> residents() { return original?repo.residents():List.of(); }
        @Override public boolean observes(UUID actor,Class<? extends de.jadventure.world.simulation.Events.Fact> kind) {
            return workshop.dispatcher().observes(actor,kind);
        }
        @Override public void notice(UUID actor,de.jadventure.world.simulation.Events.Fact fact) {
            if (fact instanceof de.jadventure.world.simulation.Events.Crossing boundary) workshop.crossing(boundary);
            else if (observes(actor,fact.getClass())) workshop.dispatcher().post(fact,Set.of(actor));
        }
        @Override public boolean scriptedSmith() { return true; }
        @Override public List<String> smithGear() { return List.of("sword","shield","greatsword","ring"); }
        @Override public void smithSpawn(UUID actor) { workshop.bind(actor); }
        @Override public double smithRange() { return workshop.range(); }
        @Override public void smithEvent(UUID actor,de.jadventure.world.simulation.Events.Fact fact) { workshop.post(actor,fact); }
        @Override public boolean smith() { return "drachenwiese".equals(level); }
        @Override public List<Surface> surfaces() { return original?repo.surfaces():List.of(); }
        @Override public List<Editions.Revision> revisions() { return original?repo.revisions():List.of(); }
        @Override public Point patrolHome() { return original?repo.patrolHome():null; }
    }
}
