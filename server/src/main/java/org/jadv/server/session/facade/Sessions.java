package org.jadv.server.session.facade;

import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.simulation.model.TurnPhase;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.booking.Bookings;
import org.jadv.server.booking.Checkpoints;
import org.jadv.server.booking.WriteQueue;
import org.jadv.server.character.Classes;
import org.jadv.server.character.Progress;
import org.jadv.server.cluster.AreaStore;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.Placement;
import org.jadv.server.cluster.Registry;
import org.jadv.server.cluster.Seats;
import org.jadv.server.cluster.SocialFeed;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.Frontier;
import org.jadv.server.content.Releases;
import org.jadv.server.content.Studio;
import org.jadv.server.content.projection.AuthoredDialogue;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.crafting.Workshop;
import org.jadv.server.crafting.Trades;
import org.jadv.server.inventory.Belongings;
import org.jadv.server.inventory.EquipmentComparison;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.operations.Monitor;
import org.jadv.server.operations.Operations;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.CookDialogue;
import org.jadv.server.quest.Delivery;
import org.jadv.server.quest.Objectives;
import org.jadv.server.quest.QuestBook;
import org.jadv.server.quest.QuestConclusion;
import org.jadv.server.quest.QuestGuidance;
import org.jadv.server.quest.QuestSites;
import org.jadv.server.quest.Quests;
import org.jadv.server.recovery.RecoveryInventory;
import org.jadv.server.recovery.RecoverySet;
import org.jadv.server.simulation.InstanceDirectory;
import org.jadv.server.simulation.LevelLoop;
import org.jadv.server.simulation.Movements;
import org.jadv.server.simulation.SimulationWorkers;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Chat;
import org.jadv.server.social.ChatAudit;
import org.jadv.server.social.Groups;
import org.jadv.server.social.Justice;
import org.jadv.server.trade.Dialogue;
import org.jadv.server.trade.Market;
import org.jadv.server.travel.Journeys;
import org.jadv.server.travel.Passages;
import org.jadv.server.travel.PrivateRuns;
import org.jadv.server.travel.RunLifetime;
import org.jadv.server.wizard.CorrectionExport;
import org.jadv.server.wizard.Editor;
import org.jadv.server.wizard.Inspector;
import org.jadv.server.wizard.WorldReleaseChannel;

import static org.jadv.protocol.extension.Wizard.*;

/** Single-process authority for web access and exclusive game control. */
@Singleton
public final class Sessions implements Operations.Owner, ClusterNode.Host {
    @Override public java.util.Set<String> monitoredRoutes() {
        var node = cluster;
        return node != null && node.primary() ? node.routes() : java.util.Set.of();
    }

    @Override public List<Worlds.LevelSimulation> activeLevels() { return worlds.levels(); }

    @Override public ClusterNode.Resident resident(Database store) {
        var child = new Sessions(new Accounts(store));
        return new ClusterNode.Resident(child, () -> child.start(this));
    }

    @Override public void attach(ClusterNode node) { cluster = node; }

    @Override public void install(AreaStore.Edition edition) { worlds.useEdition(edition); }

    @Override public LevelLoop activate(SocialFeed feed, String level) {
        groups.connect(feed);
        return worlds.load(level).loop();
    }

    @Override public Registry.Load initialPressure() { return pressure(0, 0, 0, 0); }

    /** Placement authority only for fixed deployments. */
    volatile ClusterNode cluster;

    /** @return placement authority only for fixed deployments */
    public ClusterNode cluster() { return cluster; }
    /** Legacy joint operations exclude local writers. A writer never asks for the session monitor. */
    private final java.util.concurrent.locks.ReentrantReadWriteLock ownership=
            new java.util.concurrent.locks.ReentrantReadWriteLock(true);
    /** Single outstanding play request per transport, including an optional receipt lookup. */
    private final java.util.Set<String> playingRequests=java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Bounded outstanding transport calls, including callers waiting for their writer. */
    private final Semaphore requestsInFlight=new Semaphore(512);
    /** Created only when the production clock starts. Direct callers retain the serial reference. */
    private volatile SimulationWorkers workers;
    /** Local target shares a bounded writer budget across purchases and checkpoints. */
    private final WriteQueue writes;
    /** Pending personal commitments survive transport loss. */
    private final Bookings bookings;
    /** Single capture and acknowledgement per visit. */
    private final Checkpoints checkpoints;
    /** A receipt read is independent of every live projection. */
    private final java.util.function.BiFunction<UUID,String,InventoryReceipt> receipts;
    /** Lifecycle lease released automatically even on exceptional returns. */
    @FunctionalInterface
    private interface Lease extends AutoCloseable {
        /** Release the exclusive lifecycle fence without a checked exception. */
        @Override void close();
    }

    /**
     * Lock in monitor-then-fence order. No local writer ever acquires the session monitor.
     * @return reentrant exclusive access for the current thread
     * @throws IllegalMonitorStateException if the session monitor has not been acquired
     */
    private Lease exclusive() {
        if (!Thread.holdsLock(this)) throw new IllegalMonitorStateException("Sitzungsmonitor fehlt.");
        var shared=ownership.writeLock();
        shared.lock();
        return shared::unlock;
    }

    /** Inventory operations requiring a transfer permit and healthy storage. */
    private static final java.util.Set<String> TRANSFER=java.util.Set.of("take","equip","unequip");
    /** Maximum simultaneous password checks, shared between both transports. */
    private static final int CHECKS=4;
    /** Bound outstanding login work before joining the fair queue. */
    private final Semaphore outstanding=new Semaphore(128);
    /** Timed acquisition respects queue order. Never wait under the session monitor. */
    private final Semaphore checks=new Semaphore(CHECKS,true);
    /** Limit queued inventory actions before they reach the simulation monitor. */
    private final Semaphore transfers = new Semaphore(32);
    /** @return admitted inventory requests, including waiters */
    int pendingTransfers() { return 32 - transfers.availablePermits(); }
    /** Server-owned account store. */
    private final Accounts accounts;
    /** Visit-scoped gathering and production share the same inventory authority. */
    private final Trades trades;
    /** One active unit per visitor. */
    private final Workshop workshop;
    /** Time source shared with expiry checks. */
    private final Clock clock;
    /** Group authority shares the world and session lifetime. */
    @lombok.Getter
    private final Groups groups;
    /** Administrative station for the current route. */
    @lombok.Getter
    private final Operations operations;
    /** Per-connection backlog without persistent identity labels. */
    @lombok.Getter
    private final Monitor.Network network=new Monitor.Network();
    /** Live messages on this process only. */
    private final Chat chat;
    /** UTC deadline for the next cleanup. */
    private long auditAt;
    /** Level authorities shared through the ownership fence. */
    @lombok.Getter
    private final Worlds worlds;
    /** Next scheduled checkpoint, in milliseconds. */
    private long checkpoint;
    /** First unsuccessful durability checkpoint, negative when healthy. */
    private volatile long failedSince = -1;
    /** Earliest retry time in UTC milliseconds. */
    private volatile long retryAt;
    /** Live bindings by opaque credential. */
    private final Map<String,Binding> bindings = new java.util.concurrent.ConcurrentHashMap<>();
    /** P63 permits twelve concurrent game logins, one owner and eleven offers. */
    private static final int MAX_OFFERS=11;
    /** Authenticated takeover offers referencing the exact prior session. */
    private final Map<String,Offer> offers = new HashMap<>();

    /**
     * @param accounts persistent repository
     */
    @Inject
    public Sessions(Accounts accounts) {
        this(accounts, Clock.systemUTC());
    }

    /**
     * @param accounts persistent repository
     * @param clock controlled time for tests
     */
    public Sessions(Accounts accounts, Clock clock) {
        this(accounts,clock,accounts.getPossessions()::receipt,System::nanoTime);
    }

    /**
     * Bind independent clocks and a replaceable receipt source.
     * @param accounts persistent repository
     * @param clock real-time clock
     * @param receipts independent lookup by actor and request
     * @param monotonic independent grid source in nanoseconds
     */
    public Sessions(Accounts accounts,Clock clock,java.util.function.BiFunction<UUID,String,InventoryReceipt> receipts,
             java.util.function.LongSupplier monotonic) {
        operations=new Operations(this,accounts.getDatabase());
        installation=RecoverySet.installation(accounts.getDatabase().getSettings());
        this.receipts=receipts;
        writes=new WriteQueue(256,Math.min(4,accounts.getDatabase().getCapacity()-1));
        bookings=new Bookings(accounts,writes,this::executing,ownership.writeLock());
        checkpoints=new Checkpoints(accounts.getPositions(),writes);
        this.accounts = accounts;
        trades=new Trades(accounts.getDatabase(),accounts.getPossessions());
        workshop=new Workshop(trades);
        this.clock = clock;
        groups=new Groups(clock,accounts.getGameplay().group());
        groups.coordinate(accounts.getDatabase());
        worlds=new Worlds(accounts,groups,clock,accounts.getGameplay().capacity(),accounts.getGameplay().distance(),monotonic);
        chat=new Chat(clock,groups,worlds::party,accounts.getAudit());
        worlds.onMessage(chat::system);
        worlds.onReward(chat::reward);
        worlds.onQuestProgress(hero->bindings.values().forEach(binding->{
            if (hero.equals(binding.selected)) binding.questGuidance=null;
        }));
        checkpoint = clock.millis()+10_000;
    }

    /**
     * Non-secret administration view.
     * @param id session key, distinct from credential
     * @param user account key
     * @param web web or game
     * @param paused game waiting for reconnect
     */
    public record View(UUID id, UUID user, boolean web, boolean paused) {}

    /**
     * Result of an authenticated request, never log the token.
     * @param token access credential or unconfirmed offer
     * @param offer confirmation still required
     * @param user account confirmed during admission, never sent on an offer
     * @param pending transfer replacing ordinary login, otherwise null
     */
    public record Access(String token, boolean offer, Accounts.User user,Passages.Pending pending) {
        @Override public String toString() { return "Access[redacted]"; }
    }

    /**
     * @param session exact predecessor
     * @param until expiry in epoch milliseconds
     */
    private record Offer(UUID session, long until) {}

    /** Last personal view delivered before an uncertain payment.
     * @param revision matching confirmed receipt sequence
     * @param carried private piece IDs and their types
     * @param amounts confirmed quantities */
    private record Bag(long revision,Map<String,String> carried,Map<String,Integer> amounts) {
        /** Never combine a previously carried ID with its new location.
         * @param view current simulation frame
         * @return whether the private contents still match their confirmed revision */
        boolean matches(org.jadv.protocol.message.Frame view) {
            if (!amounts.equals(view.amounts()) || !carried.keySet().equals(view.inventory())) return false;
            for (var item:carried.entrySet())
                if (!item.getValue().equals(view.types().get(item.getKey()))) return false;
            return true;
        }
    }

    /** Lifecycle writes under exclusive ownership. A visit writer also owns its projection. */
    private static final class Binding {
        /** Public administration identifier. */
        final UUID id = UUID.randomUUID();
        /** Controlling account. */
        final UUID user;
        /** True for an independent browser session. */
        final boolean web;
        /** Session-bound browser form proof. */
        final String form;
        /** Deadline for web inactivity or game reconnect. */
        long until = Long.MAX_VALUE;
        /** Internal reservation retained on reconnect, cleared on entering a different visit. */
        ClusterNode.Attempt passage;
        /** Server-verified selection, retained across transfers. */
        UUID selected;
        /** Invalidate queued moves after a confirmed intervention. */
        long motion;
        /** Private offer for this character. */
        Dialogue.Menu menu;
        /** Present only while controlling a character. */
        boolean playing;
        /** Origin of the last successfully projected terrain, valid until the next transfer. */
        InstanceDirectory.Stay windowStay;
        /** Controlling visit before an automatic return, retained while its receipt is uncertain. */
        InstanceDirectory.Stay returnSource;
        /** Controlling visit before a requested journey whose receipt still needs resolution. */
        InstanceDirectory.Stay journeySource;
        /** Public authored crossing whose receipt still needs resolution. */
        Worlds.OwnCrossing ownCrossing;
        /** A successful automatic return that the current transport still needs to install. */
        boolean relocated;
        /** Destination caption for a confirmed public crossing, absent for private run returns. */
        String relocationNotice="";
        /** Last projected inventory for this stay only, retained across delayed settlement. */
        Bag bag;
        /** Explicit rather than implicit special access. */
        boolean inspecting;
        /** Incomplete image, scoped to this activation. */
        java.io.ByteArrayOutputStream upload;
        /** Session-scoped data draft. */
        Studio studio;
        /** One authored-world release exchange, scoped to the current visit. */
        WorldReleaseChannel worldRelease;
        /** Frozen anonymous diagnostic pages belonging to this visit. */
        CorrectionExport correctionExport;
        /** One checked map publication proposal, valid only in this authoring session. */
        MapReleases.Draft mapDraft;
        /** Personal quest projection, cleared when the visit or binding changes. */
        private QuestSites.View siteView;
        /** Current authored conversation belongs to this visit and binding only. */
        private CookDialogue.Menu cookMenu;
        /** Pending journal abandonment belongs to this selected character, independent of local contact. */
        private QuestConclusion.Preview questAbandon;
        /** Cached quest symbols belong to this character and visit only. */
        private CookDialogue.Hints cookHints;
        /** Personal authored needs from the confirmed quest ledger. */
        private QuestGuidance.Cached questGuidance;
        /** The last complete frame had a personally identified cook. */
        private boolean cookSeen;
        /** Revoke any partially received content as well. */
        void disable() {
            siteView=null;
            cookMenu=null;
            questAbandon=null;
            cookHints=null;
            questGuidance=null;
            cookSeen=false;
            inspecting=false;
            upload=null;
            studio=null;
            correctionExport=null;
            discardWorldRelease();
            mapDraft=null;
        }
        /** Release an authoring preview when its visit or wizard authority ends. */
        void discardWorldRelease() {
            if (worldRelease!=null) worldRelease.close();
            worldRelease=null;
        }
        /** Menu hint only. Each privileged call still checks the account. */
        boolean wizard;
        /** Never accept a re-enabled account on a session invalidated in the meantime. */
        long authority;
        /** Increases even when editing permission is removed and restored between two parts. */
        long revoked;
        /** Check the shared role revision even when two remote changes arrived between responses.
         * @param current authoritative account
         * @throws SecurityException if this credential can no longer be trusted */
        void refresh(Accounts.User current) {
            if (!current.active() || current.invalidated()>authority || current.authority()<authority) throw expired();
            if (authority!=current.authority()) {
                if (wizard) {
                    disable();
                    revoked++;
                }
                authority=current.authority();
            }
            wizard=current.wizard();
        }
        /** Single-use character to which the confirmation dialog refers. */
        UUID deleting;
        /** Expiry of the pending deletion, in UTC milliseconds. */
        long deleteUntil;
        /** Stops any current movement. */
        Runnable stop = () -> {};
        /** Removes the current figure if one was bound. */
        Runnable release = () -> {};

        /**
         * @param user owner key
         * @param web independent browser session
         */
        Binding(UUID user, boolean web) {
            this.user = user;
            this.web = web;
            form=web?Passwords.token():"";
        }
    }

    /** Pending joint movement decisions, serialised only at the lifecycle boundary. */
    private final Movements movements=new Movements();
    /** A physical crossing settles after effects, while administrative movement keeps its existing priority. */
    private enum Movement { INTERVENTION, LOCAL_TRIP, PAID_TRIP }

    /**
     * Order a lifecycle decision within the accepted source turn.
     * @param token authenticated connection
     * @param kind source turn boundary used by the operation
     * @param operation lifecycle action checked again at execution
     * @param <T> private reply
     * @return confirmed outcome
     * @throws SecurityException on credential or visit replacement
     * @throws IllegalStateException on overload or shutdown
     */
    private <T> T movement(String token,Movement kind,java.util.function.Supplier<T> operation) {
        java.util.concurrent.FutureTask<T> reply;
        synchronized (this) {
            try (var lease=exclusive()) {
                var binding=bindings.get(token);
                if (stopping || binding==null || binding.web || binding.until!=Long.MAX_VALUE || !binding.playing)
                    throw expired();
                var id=binding.selected;
                requireRunning(id);
                var entry=new Admission(token,binding.id,worlds.stay(id),binding.motion);
                var area=worlds.route(id);
                var loop=area.loop();
                java.util.function.Supplier<T> checked=()->{
                    verify(entry);
                    return operation.get();
                };
                var party=area.party();
                boolean quietLegacy=kind==Movement.LOCAL_TRIP && area.content()==null && area.authored()==null
                        && area.run()==null && !party.retained(id) && party.personalEffects(id).empty();
                reply=kind==Movement.INTERVENTION || quietLegacy?movements.submit(loop,quietLegacy,checked)
                        :movements.submitCrossing(loop,binding.id,checked);
            }
        }
        return Movements.await(reply);
    }

    /**
     * Read movement admission without disclosing any target identifiers.
     * @return joint decisions waiting at the next cutoff
     */
    public synchronized int pendingMovements() { return movements.size(); }

    /**
     * @param token authenticated game credential
     * @param op character lifecycle operation
     * @param command character fields without any owner supplied by the caller
     * @return the confirmed list with current selection
     */
    public Roster roster(String token,String op,Roster command) {
        if (workers!=null && op.equals("journey"))
            return movement(token,Movement.LOCAL_TRIP,()->changeRoster(token,op,command,Worlds.Entry.NEW));
        if (op.equals("enter")) return enterWhenClear(token,command);
        return changeRoster(token,op,command,Worlds.Entry.NEW);
    }

    /**
     * Lets ongoing simulation move a blocking NPC between freshly authenticated entry attempts.
     * @param token authenticated game credential
     * @param command chosen character
     * @return roster after the confirmed entry
     * @throws Party.StartOccupied if the exact point does not clear within the wait
     */
    private Roster enterWhenClear(String token,Roster command) {
        long until=0;
        while (true) {
            try {
                return changeRoster(token,"enter",command,Worlds.Entry.NEW);
            } catch (Party.StartOccupied blocked) {
                long now=System.nanoTime();
                if (until==0) until=now+TimeUnit.MILLISECONDS.toNanos(500);
                long remaining=until-now;
                if (remaining<=0) throw blocked;
                try {
                    TimeUnit.NANOSECONDS.sleep(Math.min(remaining,TimeUnit.MILLISECONDS.toNanos(Party.STEP_MILLIS)));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw busy();
                }
            }
        }
    }

    /**
     * Apply the current roster request under exclusive ownership.
     * @param token authenticated game credential
     * @param op requested lifecycle change
     * @param command character selection
     * @param entry new request or already booked landing
     * @return confirmed roster
     * @throws IllegalArgumentException on invalid selection or departure
     * @throws IllegalStateException on unconfirmed storage
     */
    private synchronized Roster changeRoster(String token,String op,Roster command,Worlds.Entry entry) {
        try (var lease=exclusive()) {
            var account=user(token,false);
            UUID owner = account.id();
            var binding = bindings.get(token);
            binding.wizard=account.wizard();
            if (!op.equals("create") && command.form()!=null) throw new IllegalArgumentException("Körperform nur beim Erstellen wählen.");
            var heroes = accounts.getHeroes();
            if (checkpoints.paused() && java.util.Set.of("enter","create","delete").contains(op))
                throw new IllegalStateException("Speicherung unterbrochen.");
            if (!op.equals("roster")) {
                bookings.requireFree(binding.selected);
                if (binding.playing && worlds.dying(binding.selected)) throw busy();
                bookings.requireFree(command.selected());
            }
            if (op.equals("create") || op.equals("delete")) bookings.requireLedger();
            var pending=binding.deleting;
            binding.deleting=null;
            switch (op) {
                case "prepareDelete" -> {
                    if (binding.playing) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
                    var hero=heroes.require(owner,command.selected());
                    binding.deleting=hero.id();
                    binding.deleteUntil=clock.millis()+60_000;
                    return new Roster("","",hero.id(),heroes.list(owner),heroes.races(),accounts.level());
                }
                case "delete" -> {
                    if (binding.playing || pending==null || !pending.equals(command.selected()) ||
                            clock.millis()>=binding.deleteUntil) {
                        throw new IllegalArgumentException("Bitte Figur erneut auswählen und bestätigen.");
                    }
                    var hero=heroes.require(owner,pending);
                    if (!hero.name().equals(command.name())) throw new IllegalArgumentException("Figur nicht verfügbar.");
                    worlds.delete(owner,pending);
                    groups.exit(pending);
                    chat.forget(pending);
                    if (pending.equals(binding.selected)) binding.selected=null;
                }
                case "roster" -> { /* read only */ }
                case "create" -> {
                    if (binding.playing) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
                    org.jadv.protocol.model.Vocation.require(command.vocation());
                    var startup=worlds.authoredStartup();
                    if (startup==null && WorldContentImport.REALM.equals(accounts.level())) throw busy();
                    heroes.create(owner,command.name(),command.race(),command.vocation(),command.form(),startup);
                }
                case "select", "enter" -> {
                    var hero = heroes.require(owner,command.selected());
                    if (binding.playing && !hero.id().equals(binding.selected)) {
                        throw new IllegalArgumentException("Zuerst die Welt verlassen.");
                    }
                    if (op.equals("enter") && !binding.playing) {
                        boolean legacy=hero.vocation().isEmpty();
                        if (legacy) {
                            bookings.requireLedger();
                            org.jadv.protocol.model.Vocation.require(command.vocation());
                        }
                        var chosen=legacy?new org.jadv.protocol.model.Hero(hero.id(),hero.name(),hero.race(),command.vocation(),hero.form()):hero;
                        if (!command.vocation().isEmpty() && !chosen.vocation().equals(command.vocation()))
                            throw new IllegalArgumentException("Klasse dauerhaft festgelegt");
                        var races=heroes.races();
                        var race=races.stream().filter(r -> r.id().equals(hero.race())).findFirst().orElseThrow();
                        UUID id = hero.id();
                        var roster=heroes.list(owner).stream().map(h->h.id().equals(id)?chosen:h).toList();
                        if (!accepting() || accounts.getDatabase().fence()!=null &&
                                population()>=accounts.getGameplay().capacity()-seats.size(clock.millis())) throw busy();
                        if (entry==Worlds.Entry.NEW) requireEntry();
                        worlds.enter(chosen,race,entry);
                        Roster admitted;
                        try {
                            var party=worlds.area(id).party();
                            admitted=new Roster("","",id,roster,races,party.level(),"",heroes.getLimit());
                            if (legacy) {
                                var skills=party.abilities(id);
                                heroes.adopt(owner,hero,chosen.vocation(),(state,path)->{
                                    worlds.entryStats(id,skills,state);
                                    Classes.train(party,id,state,path);
                                });
                            }
                            groups.enter(chosen);
                            if (accounts.getDatabase().fence()!=null) {
                                var aftermath=party.combatAftermath(id);
                                if (aftermath.session()!=null) groups.combat(id,aftermath.session());
                            }
                        } catch (RuntimeException failure) {
                            worlds.leave(id);
                            groups.exit(id);
                            throw failure;
                        }
                        binding.selected=id;
                        binding.windowStay=null;
                        binding.bag=null;
                        binding.menu=null;
                        binding.playing=true;
                        binding.passage=null;
                        binding.stop=() -> {
                            cancelActivities(id);
                            chat.disconnect(id);
                            worlds.stop(id);
                        };
                        binding.release=() -> {
                            checkpoint(Map.of(id,worlds.location(id)));
                            cancelActivities(id);
                            chat.disconnect(id);
                            worlds.leave(id);
                        };
                        return admitted;
                    }
                    binding.selected=hero.id();
                }
                case "quote" -> {
                    if (cluster==null) throw expired();
                    crossing(token,command);
                    return Roster.EMPTY;
                }
                case "journey" -> {
                    if (cluster!=null) throw new IllegalArgumentException("Reisekosten bestätigen.");
                    if (!binding.playing || !binding.selected.equals(command.selected()) || failedSince>=0 || paused() || binding.inspecting) throw new IllegalArgumentException("Reise nicht möglich.");
                    var hero=heroes.require(owner,binding.selected);
                    var race=heroes.races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
                    var source=worlds.stay(binding.selected);
                    try {
                        if ("return".equals(command.vocation()))
                            worlds.returnFrom(hero,race,UUID.fromString(command.name()),command.race());
                        else worlds.cross(hero,race,UUID.fromString(command.name()),command.race(),0);
                    } catch (Journeys.Unconfirmed failure) {
                        binding.journeySource=source;
                        throw failure;
                    }
                    if (!worlds.stay(binding.selected).equals(source)) resetAfterTravel(binding);
                }
                case "leave" -> {
                    if (binding.playing) {
                        if (!worlds.party(binding.selected).canLeave(binding.selected))
                            throw new IllegalArgumentException("Zehn Sekunden ohne weitere Kampfhandlung abwarten.");
                        binding.release.run();
                        groups.exit(binding.selected);
                        binding.playing=false;
                        binding.bag=null;
                        binding.disable();
                        binding.stop=() -> {};
                        binding.release=() -> {};
                    }
                }
                default -> throw new IllegalArgumentException("Unbekannte Figurenaktion.");
            }
            return new Roster("","",binding.selected,heroes.list(owner),heroes.races(),
                    binding.playing?worlds.party(binding.selected).level():accounts.level(),"",heroes.getLimit());
        }
    }

    /** Verify the exact account, character and origin under exclusive access.
     * @param token current game credential
     * @param command proposed trip
     * @return validated destination
     * @throws SecurityException on lost authority
     * @throws IllegalStateException when a purchase or simulation is blocked
     * @throws IllegalArgumentException if the portal, character or account is ineligible */
    private String crossing(String token,Roster command) {
        var binding=bindings.get(token);
        var id=command.selected();
        if (binding==null || !binding.playing || !binding.selected.equals(id)) throw new IllegalArgumentException("Reise nicht möglich.");
        bookings.requireFree(id);
        user(token,false);
        if (binding.inspecting || !accepting() || failedSince>=0 || paused()) throw new IllegalArgumentException("Reise nicht möglich.");
        if (cluster==null) throw expired();
        if (bindings.values().stream().anyMatch(b->b!=binding && b.user.equals(binding.user)))
            throw new IllegalArgumentException("Zuerst weitere Sitzungen abmelden.");
        groups.refresh("");
        if (groups.identity(id)!=null) throw new IllegalArgumentException("Vor dem Serverwechsel die Gruppe verlassen.");
        return worlds.destination(id,command.race());
    }

    /** Confirm eligibility before taking a remote place, without holding locks during network I/O.
     * @param token game credential
     * @param command fare confirmation
     * @return uncharged plan bound to this visit
     * @throws IllegalArgumentException on an invalid journey, unavailable seat or insufficient credit
     * @throws IllegalStateException while another operation is unresolved or the target cannot be reached
     * @throws SecurityException on lost session authority */
    public Passages.Plan prepareTrip(String token,Roster command) {
        var request=UUID.fromString(command.name());
        String destination;
        InstanceDirectory.Stay source;
        ClusterNode.Attempt attempt;
        var id=command.selected();
        synchronized (this) {
            try (var lease=exclusive()) {
                destination=crossing(token,command);
                source=worlds.stay(id);
                accounts.getJourneys().checkFare(id,request);
                var binding=bindings.get(token);
                if (binding.passage==null) binding.passage=new ClusterNode.Attempt();
                attempt=binding.passage;
            }
        }
        var place=cluster.prepare(destination,null,attempt);
        var ticket=new Passages.Ticket(place,Passwords.token(),request,id);
        return new Passages.Plan(ticket,source);
    }

    /** Commit only after the client has contacted the intended public game endpoint.
     * @param token source credential
     * @param command approved trip
     * @param plan previously reserved seat
     * @param answer proof of reachability
     * @return one-use entry permit
     * @throws IllegalArgumentException on an invalid trip or price
     * @throws SecurityException when the visit or proof has changed
     * @throws Journeys.Unconfirmed on uncertain departure, stopping execution until recovery
     * @throws IllegalStateException on temporary admission or storage failure */
    public Passages.Ticket depart(String token,Roster command,Passages.Plan plan,String answer) {
        if (plan==null || !plan.accepts(answer)) throw expired();
        var ticket=plan.ticket();
        var id=ticket.hero();
        if (!id.equals(command.selected()) || !ticket.request().toString().equals(command.name())) throw expired();
        cluster.confirm(ticket.place());
        return movement(token,Movement.PAID_TRIP,()->{
            if (!ticket.destination().equals(crossing(token,command)) || !plan.source().equals(worlds.stay(id)))
                throw expired();
            var binding=bindings.get(token);
            try {
                worlds.depart(new Passages.Departure(ticket,binding.user,binding.id,token));
            } catch (Journeys.Unconfirmed uncertain) {
                accounts.getDatabase().fence().getClock().stop();
                throw uncertain;
            }
            try {
                bindings.remove(token);
                revoke(token,binding);
                offers.values().removeIf(o->o.session().equals(binding.id));
                resetAfterTravel(binding);
                worlds.withdraw(id);
                groups.exit(id);
                chat.disconnect(id);
                return ticket;
            } catch (RuntimeException failure) {
                accounts.getDatabase().fence().getClock().stop();
                throw failure;
            }
        });
    }

    /** Try recovery by the former session only during its independent reconnect window.
     * @param token previous credential
     * @return pending receipt or null */
    public Passages.Pending transit(String token) {
        return cluster==null?null:accounts.getPassages().find(token,true,clock.millis());
    }

    /** Replace a spent or unreachable ticket after login or verified session recovery.
     * @param trip authenticated pending passage
     * @param resume recovery with source token
     * @return fresh target proof */
    public Passages.Ticket redirect(Passages.Pending trip,boolean resume) {
        return accounts.getPassages().renew(trip,cluster.prepare(trip.destination(),trip,new ClusterNode.Attempt()),resume);
    }

    /** Gain control only after winning against any recovery at the origin.
     * @param proof opaque one-use credential
     * @param command exact journey and character
     * @return fresh session with no inherited projection
     * @throws SecurityException on an invalid permit or a competing return
     * @throws IllegalArgumentException when the landing is unsafe
     * @throws IllegalStateException when the booking or simulation is unavailable */
    public synchronized Handoff arrive(String proof,Roster command) {
        try (var lease=exclusive()) {
            if (cluster==null || !accepting() || paused() || failedSince>=0) throw expired();
            var trip=accounts.getPassages().find(proof,false,clock.millis());
            if (trip==null || !trip.hero().equals(command.selected()) || !trip.request().toString().equals(command.name())
                    || !seats.reserved(trip,clock.millis())) throw expired();
            var receipt=accounts.getJourneys().prior(trip.hero(),trip.request());
            if (receipt==null || !receipt.from().equals(trip.origin()) || !receipt.to().level().equals(trip.destination())) throw expired();
            if (receipt.personalEffects()!=null) Party.PersonalEffects.decode(receipt.personalEffects());
            accounts.getPassages().settle(trip,worlds.landing(trip),false,clock);
            seats.consume(trip);
            var token=Passwords.token();
            var binding=new Binding(trip.user(),false);
            bindings.put(token,binding);
            try {
                var user=accounts.get(trip.user());
                binding.authority=user.authority();
                return new Handoff(token,user,changeRoster(token,"enter",Roster.command("","",trip.hero()),Worlds.Entry.RESERVED));
            } catch (RuntimeException failure) {
                unbind(token,binding);
                throw failure;
            }
        }
    }

    /** Find overdue receipts outside the simulation lock.
     * @return bounded batch for this origin */
    public List<Passages.Pending> overdue() { return accounts.getPassages().due(clock.millis()); }

    /** Complete a safe recovery without creating a game session.
     * @param trip overdue source receipt
     * @throws SecurityException when the receipt changed
     * @throws IllegalArgumentException if the return is unsafe
     * @throws IllegalStateException if no landing or commit is available */
    public synchronized void repatriate(Passages.Pending trip) {
        try (var lease=exclusive()) {
            if (!accepting() || paused() || failedSince>=0 || population()+seats.size(clock.millis())>=accounts.getGameplay().capacity()) return;
            accounts.getPassages().settle(trip,worlds.landing(trip),true,clock);
        }
    }

    /** Invalidate level-local actions and camera history.
     * @param binding session leaving the source level or waiting for its receipt */
    private void resetAfterTravel(Binding binding) {
        binding.siteView=null;
        binding.cookMenu=null;
        binding.cookHints=null;
        binding.questGuidance=null;
        binding.cookSeen=false;
        binding.windowStay=null;
        binding.bag=null;
        binding.menu=null;
        cancelActivities(binding.selected);
    }

    /** @param token current peer credential
     * @return authorized new visit after an automatic return, or no transition */
    public synchronized Roster relocation(String token) {
        return relocationDetail(token).roster();
    }

    /** @param roster confirmed new visit, if it is ready for delivery
     * @param notice optional public destination caption */
    public record Relocation(Roster roster,String notice) {}

    /** @param token current peer credential
     * @return authorized new visit and optional destination caption */
    public synchronized Relocation relocationDetail(String token) {
        var binding=bindings.get(token);
        if (binding==null || !binding.relocated || !binding.playing || binding.until!=Long.MAX_VALUE)
            return new Relocation(Roster.EMPTY,"");
        var roster=new Roster("","",binding.selected,accounts.getHeroes().list(binding.user),accounts.getHeroes().races(),
                worlds.location(binding.selected).level(),"",accounts.getHeroes().getLimit());
        binding.relocated=false;
        var result=new Relocation(roster,binding.relocationNotice);
        binding.relocationNotice="";
        return result;
    }

    /** @param token owner of a view which the transport confirmed was applied
     * @return whether its active visit accepted the acknowledgement */
    public synchronized boolean arrivalReady(String token) {
        try (var lease=exclusive()) {
            var binding=bindings.get(token);
            return binding!=null && binding.playing && !binding.relocated && binding.ownCrossing==null
                    && binding.until==Long.MAX_VALUE && binding.windowStay!=null
                    && worlds.arrivalReady(binding.selected,binding.windowStay);
        }
    }

    /** Processes the last accepted own motion after effects, deaths and rewards have settled. */
    private void crossAuthoredEntries() {
        var crossings=worlds.ownCrossings();
        if (stopping || paused() || failedSince>=0) {
            for (var crossing:crossings) worlds.refuseOwnCrossing(crossing,"Gebietswechsel derzeit nicht möglich.");
            return;
        }
        var playing=new HashMap<UUID,Binding>();
        for (var binding:bindings.values()) {
            if (!binding.playing) continue;
            var id=binding.selected;
            if (binding.ownCrossing!=null) {
                if (!binding.ownCrossing.origin().equals(worlds.stay(id))) publishAuthoredEntry(binding);
                else if (!worlds.transferPending(id)) {
                    worlds.refuseOwnCrossing(binding.ownCrossing,"Gebietswechsel nicht bestätigt.");
                    binding.ownCrossing=null;
                }
            }
            if (!binding.relocated && binding.until==Long.MAX_VALUE)
                playing.put(id,binding);
        }
        boolean resolving=false;
        for (var crossing:crossings) {
            var id=crossing.actor();
            var binding=playing.get(id);
            if (resolving || binding==null || binding.ownCrossing!=null) {
                worlds.refuseOwnCrossing(crossing,"Gebietswechsel derzeit nicht möglich.");
                continue;
            }
            if (bookings.pending(id)) {
                worlds.refuseOwnCrossing(crossing,"Gebietswechsel bei laufender Speicherung nicht möglich.");
                continue;
            }
            var hero=accounts.getHeroes().require(binding.user,id);
            var race=accounts.getHeroes().races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
            binding.ownCrossing=crossing;
            try {
                worlds.crossAuthored(hero,race,crossing);
            } catch (Journeys.Unconfirmed unresolved) {
                resolving=true;
                continue;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                binding.ownCrossing=null;
                String reason=unavailable.getMessage();
                worlds.refuseOwnCrossing(crossing,reason==null?"Zielgebiet nicht erreichbar.":reason);
                continue;
            }
            publishAuthoredEntry(binding);
        }
    }

    /** @param binding owner of the confirmed destination visit */
    private void publishAuthoredEntry(Binding binding) {
        binding.ownCrossing=null;
        String title=worlds.authoredTitle(binding.selected);
        int kept=Math.min(120,title.codePointCount(0,title.length()));
        binding.relocationNotice=kept==0?"Gebiet gewechselt.":title.substring(0,title.offsetByCodePoints(0,kept));
        binding.relocated=binding.until==Long.MAX_VALUE;
        binding.disable();
        resetAfterTravel(binding);
        if (!binding.relocated) worlds.presence(binding.selected,binding.until==0?null:binding.until);
    }

    /** Return bodies from terminal runs under the same coordinator as regular journeys. */
    private void returnVisitors() {
        for (var binding:bindings.values()) {
            if (!binding.playing) continue;
            var id=binding.selected;
            if (binding.returnSource!=null && !binding.returnSource.equals(worlds.stay(id))) {
                returned(binding);
                continue;
            }
            var order=worlds.getRuns().pending(id);
            if (order==null) continue;
            if (paused() || bookings.pending(id)) continue;
            var hero=accounts.getHeroes().require(binding.user,id);
            var race=accounts.getHeroes().races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
            binding.returnSource=worlds.stay(id);
            try {
                if (worlds.forceReturn(hero,race,order)) returned(binding);
            } catch (IllegalArgumentException notYet) {
                // A temporarily closed or filled destination keeps its durable return for the next turn.
                binding.returnSource=null;
            }
        }
    }

    /** Publish only after a requested journey's uncertain receipt has resolved. */
    private void resolveRequestedJourneys() {
        for (var binding:bindings.values()) {
            if (!binding.playing || binding.journeySource==null) continue;
            if (!binding.journeySource.equals(worlds.stay(binding.selected))) {
                binding.journeySource=null;
                returned(binding);
            } else if (!worlds.transferPending(binding.selected)) binding.journeySource=null;
        }
    }

    /** @param binding completed automatic return */
    private void returned(Binding binding) {
        binding.returnSource=null;
        binding.relocationNotice="";
        resetAfterTravel(binding);
        binding.relocated=binding.until==Long.MAX_VALUE;
        if (!binding.relocated) worlds.presence(binding.selected,binding.until==0?null:binding.until);
    }

    /** End every outstanding local preparation.
     * @param id actor losing access to outstanding local interactions */
    private void cancelActivities(UUID id) {
        accounts.getAcademy().cancel(id);
        accounts.getTalks().cancel(id);
        workshop.cancel(id);
        trades.cancel(id);
        accounts.getExchange().cancel(id);
    }

    /**
     * @param token administrator web credential
     * @return read-only display fields for the account panel
     */
    public synchronized Map<UUID,List<String>> overview(String token) {
        admin(token);
        return accounts.getHeroes().overview();
    }

    /**
     * @param token current socket credential
     * @param updates projection cache of the requesting connection
     * @param request validated intention or frame request
     * @return current view for this binding only
     */
    public Play play(String token,AccountPacket request,org.jadv.protocol.sync.Updates updates) {
        var command = request.play() == null ? null : request.play().intention();
        boolean transfer=command!=null && TRANSFER.contains(command.op());
        if (transfer && !transfers.tryAcquire()) throw new IllegalStateException("Inventar ausgelastet.");
        try {
            if (!requestsInFlight.tryAcquire()) throw busy();
            try { return submit(token,request,updates); }
            finally { requestsInFlight.release(); }
        } finally {
            if (transfer) transfers.release();
        }
    }

    /**
     * Immutable admission captured before any external wait.
     * @param token controlling connection
     * @param session exact credential owner
     * @param stay controlling visit
     * @param motion last confirmed local teleport at admission
     */
    private record Admission(String token,UUID session,InstanceDirectory.Stay stay,long motion) {
        @Override public String toString() { return "Admission[redacted]"; }
    }

    /**
     * Reserve one response for the controlling visit.
     * @param token authenticated socket
     * @return the reserved visit
     * @throws SecurityException on a stale transport
     * @throws IllegalArgumentException without a playing character
     * @throws Journeys.Unconfirmed on unresolved travel
     * @throws IllegalStateException when the socket already has an outstanding request
     */
    private synchronized Admission reserve(String token) {
        var binding=bindings.get(token);
        if (stopping || !executing() || binding==null || binding.web || binding.until!=Long.MAX_VALUE) throw expired();
        if (binding.relocated || binding.returnSource!=null || binding.journeySource!=null || binding.ownCrossing!=null)
            throw new IllegalStateException("Gebietswechsel wird bestätigt.");
        if (!binding.playing) throw new IllegalArgumentException("Zuerst die Welt betreten.");
        worlds.route(binding.selected);
        var stay=worlds.stay(binding.selected);
        if (!playingRequests.add(token)) throw busy();
        return new Admission(token,binding.id,stay,binding.motion);
    }

    /**
     * Checks authority again at the actual point of use under the ownership fence.
     * @param entry original connection and activation
     * @return the live credential owner after checking the immutable address
     * @throws SecurityException if another visit or account now controls the character
     */
    private Binding verify(Admission entry) {
        var binding=bindings.get(entry.token);
        if (stopping || !executing() || binding==null || !binding.id.equals(entry.session) || binding.until!=Long.MAX_VALUE
                || !binding.playing || !worlds.controls(binding.selected,entry.stay)
                || worlds.writer(entry.stay.activation()).closed()) throw expired();
        return binding;
    }

    /**
     * Resolve the level under exclusive ownership before accepting a joint gameplay action.
     * @param id verified hero
     * @throws IllegalStateException on temporary or permanent suspension
     */
    private void requireRunning(UUID id) {
        requireRunning(id,true);
    }

    /** @param id verified hero @param needsTurn whether the operation depends on available game turns
     * @throws IllegalStateException on suspension or loss of the active level */
    private void requireRunning(UUID id,boolean needsTurn) {
        if (paused()) throw new IllegalStateException("Simulation pausiert.");
        var loop=worlds.route(id).loop();
        if (needsTurn ? loop.blocked() : loop.held() || loop.closed())
            throw new IllegalStateException("Simulation pausiert.");
    }

    /**
     * Read a receipt without holding an execution or lifecycle lock.
     * @param entry original visit
     * @param query requested receipt
     * @return committed result or null if no result exists
     */
    private InventoryReceipt lookup(Admission entry,String query) {
        if (query==null) return null;
        var id=entry.stay.character().value();
        var service=workers;
        if (service==null) return receipts.apply(id,query);
        return service.lookup(entry.token,()->{
            ownership.readLock().lock();
            try { verify(entry); }
            finally { ownership.readLock().unlock(); }
            return receipts.apply(id,query);
        });
    }

    /**
     * Submit one command or frame without holding the session monitor while waiting.
     * @param token current socket
     * @param request play or frame
     * @param updates connection-local projection baseline
     * @return a freshly authorised view
     * @throws SecurityException after revocation or travel
     * @throws IllegalArgumentException on malformed input
     * @throws IllegalStateException when paused, overloaded or unavailable
     */
    private Play submit(String token,AccountPacket request,org.jadv.protocol.sync.Updates updates) {
        var entry=reserve(token);
        try {
            String query=request.play()==null?null:request.play().query();
            if (query!=null && (!request.operation().equals("frame") || request.play().intention()!=null))
                throw new IllegalArgumentException("Nur Belegabfrage.");
            var service=workers;
            var receipt=lookup(entry,query);
            var command=request.play()==null?null:request.play().intention();
            var revision=request.play()==null?null:request.play().inventoryRevision();
            if (service==null) {
                synchronized (this) {
                    if ("play".equals(request.operation())) intention(entry,command,revision,null);
                    return project(entry,request,updates,receipt);
                }
            }
            var loop=worlds.writer(entry.stay.activation());
            if ("play".equals(request.operation())) {
                boolean transfer=command!=null && TRANSFER.contains(command.op());
                if (transfer && (command.requestId().isBlank() || command.requestId().length()>120))
                    throw new IllegalArgumentException("Ungültige Eingabe.");
                var checked=transfer?java.util.Optional.ofNullable(lookup(entry,command.requestId())):null;
                LevelLoop.Ticket input;
                ownership.readLock().lock();
                try {
                    verify(entry);
                    if (paused()) throw busy();
                    input=loop.accept(entry.session,()->intention(entry,command,revision,checked),this::executing);
                } finally { ownership.readLock().unlock(); }
                loop.await(input,8000);
                if (transfer) {
                    var job=bookings.inventory(entry.stay.character().value(),command.requestId());
                    if (job!=null) {
                        try { job.await(); }
                        finally {
                            synchronized (this) {
                                try (var lease=exclusive()) { bookings.collect(); }
                            }
                        }
                    }
                }
            }
            var actor=entry.stay.character().value();
            for (int attempt=0;attempt<3;attempt++) {
                var publish=bookings.pending(actor) || accounts.getPossessions().cached(actor)!=null?null:service.prepare(token,()->{
                    java.util.function.Supplier<Runnable> read;
                    ownership.readLock().lock();
                    try {
                        verify(entry);
                        read=accounts.getPossessions().prepareRevision(actor);
                    } finally { ownership.readLock().unlock(); }
                    return read.get();
                });
                var view=loop.view(()->{
                    ownership.readLock().lock();
                    try {
                        if (publish!=null) {
                            verify(entry);
                            publish.run();
                        }
                        return project(entry,request,updates,receipt);
                    }
                    finally { ownership.readLock().unlock(); }
                });
                if (view!=null) return view;
            }
            throw busy();
        } finally { playingRequests.remove(token); }
    }

    /**
     * Check current authority before applying an ordered intention.
     * @param entry original visit
     * @param command accepted intention, revalidated after deadlines
     * @param revision expected inventory version, absent for legacy clients
     * @param checked detached replay check for direct inventory commands, null otherwise
     * @throws SecurityException after a change of visit or connection
     * @throws IllegalArgumentException for an invalid intention
     * @throws IllegalStateException on suspension or rejected transfer
     */
    private void intention(Admission entry,org.jadv.protocol.message.Command command,Long revision,
                           java.util.Optional<InventoryReceipt> checked) {
        var binding=verify(entry);
        var level=worlds.route(binding.selected);
        if (paused()) throw new IllegalStateException("Simulation pausiert.");
        if (command==null) throw new IllegalArgumentException("Eingabe fehlt.");
        if (command.op().equals("open-door")) {
            if (failedSince>=0 || binding.motion!=entry.motion || command.item()==null)
                throw new IllegalArgumentException("Tür nicht erreichbar.");
            bookings.requireFree(binding.selected);
            bookings.requireLedger();
            worlds.getDoors().open(level.doors(),level.party(),binding.selected,UUID.fromString(command.requestId()),command.item(),
                    clock.millis(),worlds.getMilestones(),level.stages());
            return;
        }
        if (command.op().equals("gather")) {
            var authored=level.authored();
            if (authored==null || failedSince>=0 || binding.motion!=entry.motion || command.requestId().isBlank()
                    || command.requestId().length()>120) throw new IllegalArgumentException("Persönliche Fundstelle nicht verfügbar.");
            UUID run=level.run()==null?null:level.run().id();
            QuestSites.collect(accounts.getDatabase(),authored,run,binding.selected,UUID.fromString(command.item()),level.party(),clock.millis());
            binding.siteView=null;
            level.party().questSiteCollected(binding.selected,command.requestId());
            return;
        }
        if (java.util.Set.of("move","take","follow","attack","once","block").contains(command.op()) && binding.motion!=entry.motion)
            throw new IllegalArgumentException("Laufauftrag vor Versetzung.");
        if (TRANSFER.contains(command.op())) bookings.requireFree(binding.selected);
        if (failedSince>=0 && TRANSFER.contains(command.op()))
            throw new IllegalStateException("Besitzänderungen gesperrt.");
        if (java.util.Set.of("move","take","stop").contains(command.op())) level.tactics().cancel(binding.selected);
        level.party().command(binding.selected,command,revision==null?-1:revision,checked);
    }

    /** Reconcile a private ephemeral message at a lifecycle boundary.
     * @param request per-activation peer credentials
     * @param body live social envelope
     * @throws SecurityException unless still serving the route
     * @throws IllegalArgumentException if the envelope or membership fails validation
     * @throws IllegalStateException if the store cannot confirm the transaction */
    public synchronized void receive(Placement.Request request,com.google.protobuf.Struct body) {
        if (cluster==null || stopping || !executing()) throw expired();
        try (var lease=exclusive()) { groups.receive(request,body,chat); }
    }

    /** @param token authenticated account
     * @param request group action or poll
     * @return individual response */
    public synchronized com.google.protobuf.Struct social(String token,com.google.protobuf.Struct request) {
        try (var lease=exclusive()) {
            var binding=bindings.get(token);
            if (binding==null || binding.web || binding.until!=Long.MAX_VALUE || !binding.playing) throw expired();
            UUID id=binding.selected;
            String action=text(request,"action");
            if (!action.equals("stop")) requireRunning(id);
            groups.refresh(changesGroup(action) && request.containsFields("groupRevision")?text(request,"groupRevision"):"");
            if (java.util.Set.of("chat","ignore","unignore").contains(action)) {
                chat.send(id,request);
                request=data("action","read");
            }
            if (action.equals("invite") || action.equals("request")) {
                var receiver=groups.named(text(request,"name"));
                if (chat.muted(receiver.id(),groups.require(id).name()))
                    throw new IllegalArgumentException("Gruppenaktion nicht möglich.");
            }
            var result=worlds.area(id).tactics().act(id,request);
            if (action.equals("accept") || action.equals("leave"))
                chat.system(id,action.equals("leave")?"Gruppe verlassen.":"Gruppe aktualisiert.");
            if (cluster!=null) result=result.toBuilder().putAllFields(
                    data("groupRevision",Long.toString(groups.revision())).getFieldsMap()).build();
            return chat.deliver(id,result);
        }
    }

    /**
     * Resolve the interaction with competing triggers before the booking worker is allowed to allocate stock.
     * A missing preview can only replay a receipt or fail the worker's preview check.
     * @param entry original authenticated visit
     * @param key requested approval
     * @throws IllegalArgumentException on lost eligibility or an interrupted proposal
     * @throws IllegalStateException if the simulation cannot accept work
     */
    private void serve(Admission entry,UUID key) {
        var actor=entry.stay.character().value();
        var offer=accounts.getMarket().offered(actor,key);
        if (offer==null) return;
        var answer=new java.util.concurrent.atomic.AtomicReference<java.util.function.BooleanSupplier>();
        Runnable request=()->{
            verify(entry);
            var area=worlds.route(actor);
            answer.set(area.request(actor,offer));
        };
        if (workers==null) {
            synchronized (this) {
                try (var lease=exclusive()) {
                    request.run();
                    worlds.route(actor).events().decide();
                }
            }
        } else {
            var loop=worlds.writer(entry.stay.activation());
            var input=loop.accept(entry.session,request,this::executing);
            loop.await(input,8000);
        }
        if (!answer.get().getAsBoolean()) throw new IllegalArgumentException("Handel unterbrochen");
    }

    /**
     * Capture live contact under the owner fence and wait outside both simulation and session locks.
     * @param token authenticated socket
     * @param body immutable counter request
     * @return individual response after renewed authority check
     * @throws IllegalStateException on overload or storage failure
     * @throws IllegalArgumentException without eligible contact
     * @throws SecurityException on credential or stay replacement
     */
    private com.google.protobuf.Struct market(String token,com.google.protobuf.Struct body) {
        var entry=reserve(token);
        try {
            String mode=text(body,"mode");
            UUID key=mode.equals("confirm")?UUID.fromString(text(body,"key")):null;
            if (key!=null) serve(entry,key);
            WriteQueue.Job<Market.Outcome> job;
            synchronized (this) {
                try (var lease=exclusive()) {
                    var binding=verify(entry);
                    var actor=binding.selected;
                    Market.Contact contact=null;
                    var offered=key==null?null:accounts.getMarket().offered(actor,key);
                    if (!mode.equals("receipt") && (key==null || offered!=null)) {
                        requireRunning(actor);
                        if (failedSince>=0) throw new IllegalStateException("Besitz gesperrt.");
                        if (groups.fighting(actor) || accounts.getExchange().active(actor))
                            throw new IllegalArgumentException("Beim Dorfschmied außerhalb von Kampf und Tausch handeln");
                        var current=worlds.route(actor).party();
                        if (key!=null && current.collecting(actor))
                            throw new IllegalStateException("Zuerst die Aufnahme beenden.");
                        if (offered!=null && offered.contact()!=null && offered.contact().authored()!=null)
                            contact=worlds.merchant(actor,entry.stay,offered.contact().authored().reference());
                        else if (key==null && body.containsFields("reference")) {
                            String encoded=text(body,"reference");
                            long reference=Long.parseLong(encoded);
                            if (reference<=0 || !Long.toString(reference).equals(encoded)) throw new IllegalArgumentException("Händler nicht erreichbar.");
                            contact=worlds.merchant(actor,entry.stay,reference);
                        } else contact=new Market.Contact(entry.stay,current.counter(actor));
                        current.reveal(actor);
                    }
                    job=bookings.submit(actor,binding.user,body,clock.millis(),contact);
                }
            }
            var outcome=job.await();
            synchronized (this) {
                try (var lease=exclusive()) {
                    verify(entry);
                    return outcome.response();
                }
            }
        } finally {
            synchronized (this) {
                try (var lease=exclusive()) { bookings.collect(); }
                finally { playingRequests.remove(token); }
            }
        }
    }

    /** Route private tools and withhold inventory details until a pending order settles.
     * @param token active account session
     * @param body personal tool query
     * @return approved data only for the selected character
     * @throws IllegalStateException when the inventory is busy, unresolved or unavailable */
    public com.google.protobuf.Struct belongings(String token,com.google.protobuf.Struct body) {
        if (!transfers.tryAcquire()) throw new IllegalStateException("Inventar ausgelastet.");
        try {
            if ("market".equals(text(body,"action"))) return market(token,body);
            synchronized (this) {
                try (var lease=exclusive()) {
                    user(token,false);
                    var binding=bindings.get(token);
                    if (!binding.playing) throw new IllegalStateException("Besitz gesperrt.");
                    String action=text(body,"action");
                    if (action.equals("deliveryReceipt")) return Delivery.receipt(accounts,binding.selected,body);
                    if (action.equals("cook") && text(body,"mode").equals("receipt"))
                        return cook(binding,null,body);
                    if (action.equals("quest") && text(body,"mode").equals("receipt"))
                        return questConclusion(binding,body);
                    if (action.equals("mediateReceipt")) return mediationReceipt(binding.selected,body);
                    if (action.equals("farmer") && text(body,"mode").equals("receipt"))
                        return accounts.getTalks().respond(binding.selected,null,body,clock.millis());
                    if (!java.util.Set.of("journal","healer","battle","skills","skillReceipt","effects","career").contains(action))
                        bookings.requireFree(binding.selected);
                    if ((action.equals("workshop") || action.equals("occupation")) && text(body,"mode").equals("receipt"))
                        return workEcho(body,workshop.receipt(binding.selected,body));
                    boolean cancel=java.util.Set.of("exchange","workshop","occupation").contains(action)
                            && text(body,"mode").equals("cancel");
                    if (!cancel) requireRunning(binding.selected);
                    if (!cancel && !java.util.Set.of("journal","healer","battle","skills","skillReceipt","claimReceipt","effects","career",
                            "read","loot","filter","decline","cast","cook","groundComparison").contains(action)) bookings.requireLedger();
                    if (failedSince>=0) throw new IllegalStateException("Besitz gesperrt.");
                    var current=worlds.party(binding.selected);
                    if (action.equals("groundComparison")) {
                        String id=text(body,"item");
                        var item=org.jadv.protocol.message.ItemOrder.canonical(id)?current.comparableGround(binding.selected,id):null;
                        if (item==null) throw new IllegalArgumentException("Bodenfund nicht erkennbar.");
                        var owned=EquipmentComparison.owned(current.inventoryState(binding.selected),binding.selected);
                        return EquipmentComparison.display(data("item",id),current.wearer(binding.selected),item,null,
                                owned,current.comparisonBudget());
                    }
                    if (action.equals("skillReceipt")) return accounts.getSkills().receipt(current,binding.selected,body);
                    if (action.equals("cook")) return cook(binding,current,body);
                    if (action.equals("quest")) return questConclusion(binding,body);
                    if (action.equals("exchange")) {
                        accounts.getExchange().sweep(clock.millis(),worlds::partners);
                        UUID other=null;
                        if (text(body,"mode").equals("invite")) {
                            other=groups.named(text(body,"name")).id();
                            bookings.requireFree(other);
                            if (!worlds.partners(binding.selected,other)) throw new IllegalArgumentException("Tausch nicht möglich");
                        }
                        return accounts.getExchange().respond(binding.selected,other,body,clock.millis(),id->groups.require(id).name(),
                                current.wearer(binding.selected),current.comparisonBudget());
                    }
                    if (action.equals("journal")) {
                        try {
                            var room=worlds.route(binding.selected);
                            boolean available=QuestSites.flowerWalk(room.authored());
                            String mode=body.containsFields("mode")?text(body,"mode"):"";
                            boolean pin=mode.equals("pin");
                            long now=clock.millis();
                            var startup=worlds.authoredStartup();
                            if (mode.equals("stage-use")) worlds.getMilestones().use(room.stages(),current,binding.selected,text(body,"key"),now);
                            var journal=accounts.getDatabase().transaction(c->{
                                if (pin) {
                                    String run=text(body,"key");
                                    var setting=body.getFieldsMap().get("pinned");
                                    if (!org.jadv.protocol.message.ItemOrder.canonical(run) || setting==null || !setting.hasBoolValue())
                                        throw new IllegalArgumentException("Ungültige Anheftung.");
                                    QuestBook.pin(c,binding.selected,UUID.fromString(run),setting.getBoolValue(),now);
                                } else if (!mode.isEmpty() && !mode.equals("stage-use")) {
                                    if (!available || !current.living(binding.selected))
                                        throw new IllegalArgumentException("Blumenweg hier nicht verfügbar.");
                                    QuestSites.journal(c,binding.selected,mode,UUID.fromString(text(body,"key")));
                                    binding.siteView=null;
                                }
                                var book=QuestBook.read(c,binding.selected,now,body.containsFields("page")?index(body,"page"):0,
                                        startup==null?null:startup.dialogues());
                                var additions=book.toBuilder();
                                if (available) additions.putAllFields(data("flowerWalk",Quests.open(c,binding.selected,QuestSites.FLOWER_WALK)==null).getFieldsMap());
                                if (room.stages()!=null) additions.putAllFields(data("milestones",
                                        worlds.getMilestones().journal(room.stages(),current,binding.selected)).getFieldsMap());
                                return additions.build();
                            });
                            if (pin) binding.questGuidance=null;
                            return journal;
                        } catch (java.sql.SQLException failure) { throw new IllegalStateException("Questbuch nicht verfügbar",failure); }
                    }
                    if (action.equals("mediate")) {
                        if (current.farmer(binding.selected)==null) throw new IllegalArgumentException("Vermittler aufsuchen");
                        try {
                            String id=text(body,"id"), mode=text(body,"mode");
                            return accounts.getDatabase().transaction(c->data("state","done","key",id,"mode",mode,
                                    "message",Justice.settle(c,binding.selected,UUID.fromString(id),mode,clock.millis())));
                        } catch (java.sql.SQLException failure) { throw new IllegalStateException("Ausgleich nicht bestätigt",failure); }
                    }
                    if (action.equals("healer")) {
                        if (!current.living(binding.selected)) throw new IllegalArgumentException("Figur ist tot");
                        if (current.farmer(binding.selected)==null || groups.fighting(binding.selected))
                            throw new IllegalArgumentException("Heilplatz außerhalb des Kampfes aufsuchen");
                        var skills=current.abilities(binding.selected);
                        skills.adjust("Leben",skills.maximum("Leben")-skills.amount("Leben"),clock.millis());
                        return data("message","Am Heilplatz versorgt");
                    }
                    if (action.equals("delivery")) {
                        String story=text(body,"story");
                        if (!Delivery.contact(story,text(body,"mode"),current.farmer(binding.selected)!=null,
                                story.equals(Conversations.FARM) && current.station(binding.selected)))
                            throw new IllegalArgumentException("Ansprechpartner fehlt");
                        var result=Delivery.respond(accounts,binding.selected,body,clock.millis());
                        if (java.util.Set.of("coins","potion").contains(text(body,"mode")))
                            applyQuestGrowth(current,binding.selected,accounts.getClasses().read(binding.selected));
                        return result;
                    }
                    if (action.equals("farmer"))
                        return accounts.getTalks().respond(binding.selected,current.farmer(binding.selected),body,clock.millis(),
                                ()->Objectives.witnesses(binding.selected,groups,worlds));
                    if (action.equals("workshop") || action.equals("occupation")) {
                        String mode=text(body,"mode");
                        if (action.equals("workshop") && !mode.equals("cancel") && body.containsFields("reference")) {
                            UUID actor=binding.selected;
                            String encoded=text(body,"reference");
                            long reference=Long.parseLong(encoded);
                            if (reference<=0 || !Long.toString(reference).equals(encoded))
                                throw new IllegalArgumentException("Werkstatt nicht erreichbar.");
                            var contact=workshopContact(actor,current,reference);
                            if (contact==null || !mode.equals("menu") && !contact.station().toString().equals(text(body,"station")))
                                throw new IllegalArgumentException("Werkstatt außerhalb des Kampfes aufsuchen.");
                            return workEcho(body,workshop.improve(actor,body,clock.millis(),contact,
                                    current.primaryAttribute(actor,null)));
                        }
                        if (!mode.equals("cancel")) {
                            if (!current.station(binding.selected) || groups.fighting(binding.selected))
                                throw new IllegalArgumentException("Schmiede außerhalb des Kampfes aufsuchen");
                            String smith=current.smithId().value().toString();
                            if (body.containsFields("station") && !smith.equals(text(body,"station")))
                                throw new IllegalArgumentException("Werkstattangebot abgelaufen");
                            if (action.equals("occupation") && workshop.busy(binding.selected))
                                throw new IllegalArgumentException("Auftrag läuft");
                        }
                        var answer=action.equals("workshop")?workshop.respond(binding.selected,body,clock.millis())
                                :trades.respond(binding.selected,body,clock.millis());
                        var result=workEcho(body,answer);
                        return mode.equals("menu")
                                ?result.toBuilder().putAllFields(data("station",current.smithId().value().toString()).getFieldsMap()).build()
                                :result;
                    }
                    if (java.util.Set.of("trial","exercise","gearSave","gearApply").contains(action)) {
                        if (current.farmer(binding.selected)==null || groups.fighting(binding.selected))
                            throw new IllegalArgumentException("Ausbilder außerhalb des Kampfes aufsuchen");
                        return accounts.getAcademy().respond(binding.selected,groups.require(binding.selected).vocation(),body,clock.millis());
                    }
                    if (action.equals("career") || action.equals("specialise") || action.equals("allocate")) {
                        var reply=accounts.getClasses().respond(binding.selected,groups.require(binding.selected).vocation(),body,
                                groups.fighting(binding.selected) || !current.living(binding.selected));
                        if (action.equals("allocate") || action.equals("specialise")) {
                            var state=accounts.getClasses().read(binding.selected);
                            accounts.getClasses().apply(current,binding.selected,state);
                            state.resize(current.abilities(binding.selected),false);
                            accounts.getPossessions().strength(binding.selected,state.stats().getFirst());
                        }
                        return reply;
                    }
                    if (java.util.Set.of("loot","filter","collect","claimReceipt","lootPreference").contains(action)) {
                        if (action.equals("collect") && !current.living(binding.selected))
                            throw new IllegalArgumentException("Erst wiederbeleben");
                        UUID attempt=null;
                        String reference=body.containsFields("reference")?text(body,"reference"):"";
                        if (action.equals("loot") && !reference.isEmpty()) {
                            var corpse=current.lootCorpse(binding.selected,reference);
                            if (corpse==null) throw new IllegalArgumentException("Körper nicht erreichbar.");
                            attempt=corpse.attempt();
                        }
                        var reward=accounts.getRewards().respond(binding.selected,body,clock.millis(),worlds.authoredRewards(),attempt,
                                current.wearer(binding.selected),current.comparisonBudget());
                        if (action.equals("collect")) binding.questGuidance=null;
                        var active=current.rewardAttempts(binding.selected).stream()
                                .map(row->data("key",row.attempt().toString(),"enemy",row.enemy(),"eligible",row.eligible())).toList();
                        return reward.toBuilder().putAllFields(data("active",active).getFieldsMap()).build();
                    }
                    String decision="";
                    if (action.equals("revive") || action.equals("decline")) {
                        UUID key=UUID.fromString(text(body,"choice"));
                        if (action.equals("decline")) {
                            current.decline(binding.selected,key);
                            decision="declined";
                        } else decision=worlds.revive(binding.selected,key)?"revived":"already";
                    }
                    if (java.util.Set.of("battle","revive","decline").contains(action)) {
                        var after=worlds.party(binding.selected);
                        var view=after.battle(binding.selected,text(body,"reference"));
                        var lines=view.events().stream().map(row->org.jadv.protocol.extension.Wizard.data("sequence",""+row.sequence(),"line",row.message())).toList();
                        var offers=after.choices(binding.selected).stream().map(o->data("key",o.id().toString(),
                                "label",o.title()+" · "+o.point().x()+" / "+o.point().y()+" · "+o.terms(),
                                "declinable",o.route()!=de.jadventure.world.combat.model.Revival.Route.POINT)).toList();
                        return data("offers",offers,"status",view.status(),"target",view.target(),"reference",view.reference(),"lines",lines,
                                "decision",decision,"choice",decision.isEmpty()?"":text(body,"choice"));
                    }
                    if (!current.living(binding.selected) && !java.util.Set.of("read","effects","skills").contains(action))
                        throw new IllegalArgumentException("Figur ist tot");
                    if (java.util.Set.of("skills","cast").contains(text(body,"action")))
                        return accounts.getSkills().respond(worlds.party(binding.selected),binding.selected,body,clock.millis());
                    boolean fighting=groups.fighting(binding.selected);
                    var reply=Belongings.respond(current,accounts.getPossessions(),binding.selected,body,fighting);
                    if (action.equals("read") && !fighting && current.farmer(binding.selected)!=null) {
                        var outfits=accounts.getAcademy().outfits(binding.selected,groups.require(binding.selected).vocation(),
                                current.inventoryState(binding.selected));
                        return reply.toBuilder().putAllFields(outfits.getFieldsMap()).build();
                    }
                    return reply;
                }
            }
        } finally {
            transfers.release();
        }
    }

    /** Resolves the current authorized vendor without opening a market quote. */
    private Workshop.Contact workshopContact(UUID hero,Party party,long reference) {
        var startup=worlds.authoredStartup();
        if (startup==null || groups.fighting(hero)) return null;
        var service=party.serviceContact(hero,reference,"MERCHANT",2);
        if (service==null) return null;
        var merchant=startup.market().merchant(party.level(),service.placement());
        if (merchant==null || merchant.enchantments().isEmpty() || startup.itemBudget()==null) return null;
        return new Workshop.Contact(worlds.stay(hero),service.incarnation(),reference,startup.fingerprint(),startup.itemBudget(),
                merchant.enchantments());
    }

    private boolean atWorkshop(UUID hero,Workshop.Work work) {
        var party=worlds.party(hero);
        if (work.improvement()==null) return party.station(hero);
        var original=work.improvement().contact();
        return original.equals(workshopContact(hero,party,original.reference()));
    }

    /** Copy validated correlation fields separately from the reported work result.
     * @param request original workshop command
     * @param answer private committed or prepared outcome
     * @return response bound to its exact action, phase and job
     */
    private static com.google.protobuf.Struct workEcho(com.google.protobuf.Struct request,com.google.protobuf.Struct answer) {
        var result=answer.toBuilder();
        for (String field:List.of("action","mode","key","unit","recipe","item","reference","enchantment","gem","type","purpose")) {
            if (request.containsFields(field)) result.putFields(field,request.getFieldsOrThrow(field));
        }
        if (request.containsFields("reference") && request.containsFields("station") && !text(request,"mode").equals("menu"))
            result.putFields("station",request.getFieldsOrThrow("station"));
        return result.build();
    }

    /** Check whether the original remedy was applied, including after leaving the mediator.
     * @param hero authenticated character
     * @param body original incident and remedy
     * @return read-only exact result
     * @throws IllegalArgumentException if the incident or remedy is malformed
     * @throws IllegalStateException on a failed lookup
     */
    private com.google.protobuf.Struct mediationReceipt(UUID hero,com.google.protobuf.Struct body) {
        String id=text(body,"id"), mode=text(body,"mode");
        if (!java.util.Set.of("coins","deed").contains(mode)) throw new IllegalArgumentException("Ausgleich");
        try {
            boolean applied=accounts.getDatabase().transaction(c->Justice.receipt(c,hero,UUID.fromString(id),mode));
            return data("state",applied?"done":"absent","key",id,"mode",mode,
                    "message",applied?"Fahndung beendet. Ruf bleibt unverändert.":"Kein Beleg für diesen Ausgleich.");
        } catch (java.sql.SQLException failure) { throw new IllegalStateException("Ausgleichsbeleg nicht verfügbar",failure); }
    }

    /** @param token active game connection
     * @param body request to inspect or use an offer
     * @return private confirmation after commit */
    public synchronized com.google.protobuf.Struct dialogue(String token, com.google.protobuf.Struct body) {
        try (var lease=exclusive()) {
            user(token,false);
            var binding=bindings.get(token);
            bookings.requireFree(binding.selected);
            var prior=binding.menu;
            binding.menu=null;
            if (!binding.playing || failedSince>=0 || paused()) throw new IllegalStateException("Gespräch nicht möglich.");
            requireRunning(binding.selected);
            var current=worlds.party(binding.selected);
            if (!current.canSpeak(binding.selected)) throw new IllegalArgumentException("Näher zum Dorfschmied gehen.");
            current.reveal(binding.selected);
            var result=accounts.getDialogue().interact(binding.selected,prior,body,clock.millis());
            binding.menu=result.menu();
            return result.body();
        }
    }

    /** @param binding authenticated character and visit @param party actual world, absent for receipts
     * @param request private dialogue mode @return personally filtered original or new response */
    private com.google.protobuf.Struct cook(Binding binding,Party party,com.google.protobuf.Struct request) {
        CookDialogue.Contact contact=null;
        AuthoredDialogue.Stop offered=null;
        var hero=binding.selected;
        String mode=text(request,"mode");
        if (party!=null) {
            var menu=binding.cookMenu;
            if (mode.equals("confirm") && menu!=null && menu.selected().equals("deliver")
                    && menu.ticket().toString().equals(text(request,"key"))) bookings.requireLedger();
            long reference=Long.parseLong(text(request,"reference"));
            var live=party.serviceContact(hero,reference,"COOK");
            if (live!=null) {
                contact=new CookDialogue.Contact(worlds.stay(hero),new AuthoredDialogue.Site(party.level(),live.placement()),
                        live.incarnation());
                if (mode.equals("menu")) offered=worlds.openCook(contact);
                party.reveal(hero);
            }
        }
        var response=CookDialogue.respond(accounts.getDatabase(),hero,binding.cookMenu,contact,offered,request,clock.millis());
        binding.cookMenu=response.menu();
        if (mode.equals("confirm") || mode.equals("receipt") && text(response.body(),"state").equals("done")) {
            binding.cookHints=null;
            binding.questGuidance=null;
        }
        if (response.growth()!=null) applyQuestGrowth(party==null?worlds.instance(hero):party,hero,response.growth());
        var stage=response.menu();
        if (party!=null && "preview".equals(text(response.body(),"state")) && stage!=null && "deliver".equals(stage.selected())) {
            var rewards=stage.stage().definition().authored().items();
            if (!rewards.isEmpty()) {
                var wearer=party.wearer(hero);
                var owned=EquipmentComparison.owned(party.inventoryState(hero),hero);
                var rows=rewards.stream().filter(reward->reward.type()!=null).map(reward->{
                    var item=reward.piece(hero,1);
                    return EquipmentComparison.display(data("label",reward.name(),"count",reward.count(),
                            "quality",item.grade().number()),wearer,item,null,owned,party.comparisonBudget());
                }).toList();
                return response.body().toBuilder().putAllFields(data("rewardItems",rows).getFieldsMap()).build();
            }
        }
        return response.body();
    }

    /** @param binding authenticated character @param request exact private journal action
     * @return current preview or original durable result */
    private com.google.protobuf.Struct questConclusion(Binding binding,com.google.protobuf.Struct request) {
        var result=QuestConclusion.abandon(accounts.getDatabase(),binding.selected,binding.questAbandon,request,clock.millis());
        binding.questAbandon=result.preview();
        if (text(result.body(),"state").equals("done")) {
            binding.cookHints=null;
            binding.questGuidance=null;
        }
        return result.body();
    }

    /** @param party current owning simulation or null between visits @param hero verified reward recipient
     * @param growth durable class state after settlement, or null for a legacy character */
    private void applyQuestGrowth(Party party,UUID hero,Progress.State growth) {
        if (party==null || growth==null) return;
        accounts.getClasses().apply(party,hero,growth);
        growth.resize(party.abilities(hero),groups.fighting(hero));
        accounts.getPossessions().strength(hero,growth.stats().getFirst());
    }

    /** @param binding private cache owner @param party current visit @param startup active dialogue publication */
    private void readCookHints(Binding binding,Party party,AuthoredStartup startup) {
        binding.cookHints=CookDialogue.hints(accounts.getDatabase(),startup.dialogues(),party.level(),binding.selected,
                clock.millis(),binding.cookHints);
    }

    /** @param observer exact latest full personal frame @param party current owning simulation
     * @param hero verified viewer @param hints authorized personal marks by stable local placement
     * @return full frame with optional quest symbols on personally identified cooks only */
    private static org.jadv.protocol.sync.Updates.Observation cookHints(org.jadv.protocol.sync.Updates.Observation observer,
            Party party,UUID hero,Map<String,CookDialogue.Status> hints) {
        if (observer.steady() || hints.isEmpty()) return observer;
        var frame=observer.data();
        var actors=frame.actors().stream().map(actor->{
            if (actor.serviceRole()!=org.jadv.protocol.message.Actor.ServiceRole.COOK) return actor;
            var placement=party.visibleServicePlacement(hero,actor.reference(),"COOK");
            var status=placement==null?null:hints.get(placement);
            return status==null?actor:actor.withQuestHint(org.jadv.protocol.message.Actor.QuestHint.valueOf(status.name()));
        }).toList();
        var marked=new org.jadv.protocol.message.Frame(frame.revision(),actors,frame.ground(),frame.types(),frame.inventory(),
                frame.gait(),frame.notice(),frame.replyId(),frame.amounts(),frame.groundGrades(),frame.localOpenDoors());
        return new org.jadv.protocol.sync.Updates.Observation(marked,observer.mark(),false,observer.expired());
    }

    /**
     * Filter the current view for one visitor.
     * @param entry captured visit
     * @param request player input
     * @param updates private projection
     * @param receipt optional personal receipt read outside the writer
     * @return response within the simulation lock or null for a stale private counter
     * @throws IllegalStateException if pending settlement prevents a consistent inventory view
     */
    private Play project(Admission entry,AccountPacket request,org.jadv.protocol.sync.Updates updates,InventoryReceipt receipt) {
        var binding=verify(entry);
        var level=worlds.route(binding.selected);
        boolean waiting=bookings.pending(binding.selected);
        long revision=-1;
        if (!waiting) {
            var known=accounts.getPossessions().cached(binding.selected);
            if (known==null && workers!=null) return null;
            revision=known==null?accounts.getPossessions().revision(binding.selected):known;
        }
        var party=worlds.party(binding.selected);
        var tactics=level.tactics();
        boolean suspended=level.loop().paused() || paused();
        var centre=request.play()==null?null:request.play().camera();
        if (centre==null || !Frontier.ID.equals(party.level())) centre=party.point(binding.selected);
        var knowledge=party.knowledge(binding.selected);
        updates.movement(party.discontinuity(binding.selected));
        var display=Frontier.window(knowledge,centre);
        var window=tactics.terrain(binding.selected,display);
        var survey=tactics.survey(binding.selected,window,updates);
        long base=request.play()==null?0:request.play().base();
        var authored=level.authored();
        boolean personal=authored!=null && !authored.definition().personalSites().isEmpty();
        var startup=worlds.authoredStartup();
        var oldHints=binding.cookHints;
        boolean previouslySawCook=binding.cookSeen;
        boolean readHints=startup!=null && !waiting && failedSince<0;
        if (readHints && previouslySawCook) readCookHints(binding,party,startup);
        boolean changedHints=binding.cookHints!=null && (oldHints==null || !oldHints.states().equals(binding.cookHints.states()));
        var prior=personal || changedHints || waiting || binding.bag==null || binding.bag.revision!=revision
                ?null:updates.reusable(base,knowledge.replacements());
        boolean authoredGuidance=startup!=null && level.content()!=null && level.run()==null;
        if (authoredGuidance && !waiting && failedSince<0)
            binding.questGuidance=QuestGuidance.read(accounts.getDatabase(),binding.selected,clock.millis(),binding.questGuidance);
        var needs=authoredGuidance && binding.questGuidance!=null?binding.questGuidance.needs():QuestGuidance.EMPTY;
        var observation=tactics.project(binding.selected,prior,!suspended,needs.suppliers());
        if (!observation.steady()) binding.cookSeen=observation.data().actors().stream().anyMatch(
                actor->actor.serviceRole()==org.jadv.protocol.message.Actor.ServiceRole.COOK);
        if (readHints && binding.cookSeen && !previouslySawCook) readCookHints(binding,party,startup);
        if (binding.cookHints!=null) observation=cookHints(observation,party,binding.selected,binding.cookHints.states());
        if (personal) {
            binding.siteView=QuestSites.view(accounts.getDatabase(),authored,binding.selected,clock.millis(),binding.siteView);
            observation=QuestSites.project(observation,party,binding.selected,binding.siteView.offers());
        }
        var view=observation.data();
        if (waiting && (binding.bag==null || !binding.bag.matches(view))) throw busy();
        var announcement=maintenance;
        if (failedSince>=0 || suspended || waiting || announcement!=null) {
            String notice=suspended?"Simulation pausiert.":
                    failedSince>=0?"Speicherung unterbrochen.":waiting?bookings.notice(binding.selected):view.notice();
            if (announcement!=null) notice=announcement.notice(clock.millis())+(notice.isBlank()?"":" · "+notice);
            view=new org.jadv.protocol.message.Frame(view.revision(),view.actors(),view.ground(),view.types(),
                    view.inventory(),view.gait(),notice,view.replyId(),view.amounts(),view.groundGrades());
            observation=new org.jadv.protocol.sync.Updates.Observation(view,observation.mark(),observation.steady(),observation.expired());
        }
        var result=receipt==null ? null : Belongings.result(receipt);
        if (!waiting && !observation.steady()) {
            if (binding.bag==null || binding.bag.revision!=revision || !binding.bag.matches(view)) {
                var carried=new HashMap<String,String>();
                for (String id:view.inventory()) carried.put(id,view.types().get(id));
                binding.bag=new Bag(revision,Map.copyOf(carried),Map.copyOf(view.amounts()));
            }
        }
        var frame=updates.publish(observation,party.step(),base,survey,
                        request.play()==null?null:request.play().recall(),knowledge.replacements())
                .inventory(binding.bag.revision, null, result).returnEnabled(worlds.returnOffered(binding.selected));
        if (authoredGuidance && !needs.pinned().isEmpty()) frame=frame.guiding(
                QuestGuidance.map(startup,level.content(),party.point(binding.selected),knowledge,needs.pinned()));
        binding.windowStay=worlds.stay(binding.selected);
        return frame;
    }

    /**
     * @param token new game credential
     * @return current roster if resuming a world, empty otherwise
     */
    public synchronized Roster active(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.playing ? roster(token,"roster",Roster.EMPTY) : Roster.EMPTY;
    }

    /**
     * Include immediate checkpoint suspension and the ordinary storage outage deadline.
     * @return true while the simulation must stay paused
     */
    public boolean paused() {
        return !executing() || checkpoints.paused() || failedSince >= 0 && clock.millis() - failedSince >= 30_000;
    }

    /** At most one coalesced checkpoint per character. Retry once per second during an outage. */
    public synchronized void tick() {
        try (var lease=exclusive()) {
            maintain(true);
        }
    }

    /**
     * Coordinate recovery, expired preparations and checkpoints.
     * @param serial run the deterministic reference inline instead of coordinating independent levels
     */
    private void maintain(boolean serial) {
        bookings.collect();
        if (stopping) return;
        long now = clock.millis();
        try {
            if (failedSince >= 0) {
                if (paused()) accounts.getPossessions().pause(now);
                if (now >= retryAt) {
                    for (var id:worlds.locations().keySet()) worlds.party(id).reconcile();
                    groups.refresh("");
                    expire();
                    save();
                    checkpoint = now + 10_000;
                    failedSince = -1;
                } else {
                    if (serial && !paused()) {
                        worlds.tick(false);
                        crossAuthoredEntries();
                    }
                    movements.applyCrossings(false);
                    return;
                }
            }
            if (!serial && checkpoints.paused()) {
                worlds.settleDeaths();
                checkpoints.advance(worlds,now);
                movements.applyCrossings(false);
                return;
            }
            if (serial) worlds.tick(true);
            else {
                worlds.maintain(true);
                worlds.completeSteps(true);
            }
            resolveRequestedJourneys();
            movements.applyCrossings(true);
            if (accounts.getDatabase().fence()==null) {
                if (worlds.authoredStartup()!=null) crossAuthoredEntries();
                returnVisitors();
            }
            accounts.getExchange().sweep(now,worlds::partners);
            workshop.expire(now,(hero,work)->groups.connected(hero) && atWorkshop(hero,work));
            accounts.getAcademy().expire(now,hero->groups.connected(hero) && worlds.party(hero).farmer(hero)!=null);
            accounts.getTalks().expire(now,hero->groups.connected(hero)?worlds.party(hero).farmer(hero):null);
            trades.expire(now,hero->groups.connected(hero) && worlds.party(hero).station(hero));
            if (!serial) checkpoints.advance(worlds,now);
            else if (now >= checkpoint) {
                save();
                checkpoint = now + 10_000;
            }
        } catch (IllegalStateException failure) {
            deferStorage(failure,now);
        }
    }

    /**
     * @param token current controlling connection
     * @param body request with a required action
     * @return independent special response, never part of personal memory
     */
    public com.google.protobuf.Struct wizard(String token,com.google.protobuf.Struct body) {
        if (workers!=null && text(body,"action").equals("teleport"))
            return movement(token,Movement.INTERVENTION,()->intervene(token,body));
        return intervene(token,body);
    }

    /**
     * Verify the wizard again before applying an operation.
     * @param token controlling connection
     * @param body request
     * @return private result
     * @throws SecurityException after revocation
     * @throws IllegalArgumentException on stale target or missing permission
     * @throws IllegalStateException when the intervention cannot be confirmed
     */
    private synchronized com.google.protobuf.Struct intervene(String token,com.google.protobuf.Struct body) {
        try (var lease=exclusive()) {
            var account=user(token,false);
            var binding=bindings.get(token);
            if (failedSince >= 0 || checkpoints.paused()) throw new IllegalStateException("Speicherung unterbrochen.");
            if (!account.wizard() || !binding.playing) {
                binding.disable();
                throw new IllegalArgumentException("Magierzugriff verweigert.");
            }
            return Accounts.authorized(account,true,()->editWorld(body,account,binding));
        }
    }

    /** Execute a privileged command under the original wizard epoch.
     * @param body request
     * @param account authenticated wizard
     * @param binding controlled session
     * @return operation result
     * @throws IllegalArgumentException on invalid selection or disabled inspection
     * @throws Possessions.Unconfirmed if a landing awaits a durable receipt
     * @throws SecurityException after a change of authority */
    private com.google.protobuf.Struct editWorld(com.google.protobuf.Struct body,Accounts.User account,Binding binding) {
        var party=worlds.party(binding.selected);
        String action=org.jadv.protocol.extension.Wizard.text(body,"action");
        // Draft and report operations do not need a current turn. Confirmation still changes the live world.
        boolean needsTurn=switch (action) {
            case "world-release" -> text(body,"mode").equals("confirm");
            case "corrections-hourly" -> false;
            default -> true;
        };
        if (!action.equals("disable")) requireRunning(binding.selected,needsTurn);
        if (action.equals("disable") || action.equals("enable")) {
            binding.disable();
            binding.inspecting=action.equals("enable");
            return org.jadv.protocol.extension.Wizard.data("action",action,"level",party.level(),
                    "arrival",worlds.arrival(binding.selected),
                    "width",party.terrain().width(),"height",party.terrain().height());
        }
        if (!binding.inspecting) throw new IllegalArgumentException("Magiermodus ausgeschaltet.");
        if (action.equals("inspect") || action.equals("region")) return Inspector.read(party,worlds,action,body);
        if (action.equals("corrections-hourly")) {
            String visit=worlds.arrival(binding.selected);
            if (!body.containsFields("key") || text(body,"key").isEmpty())
                binding.correctionExport=CorrectionExport.capture(visit,party);
            if (binding.correctionExport==null) throw new IllegalArgumentException("Korrekturexport erneut starten.");
            var page=binding.correctionExport.page(visit,body);
            if (text(page,"next").isEmpty()) binding.correctionExport=null;
            return page;
        }
        if (action.equals("world-release")) {
            var database=accounts.getDatabase();
            if (!WorldContentImport.REALM.equals(database.getLevel()) || database.getSettings().getMode()!=ServerSettings.Mode.STANDALONE)
                throw new IllegalArgumentException("Weltfreigaben benötigen eine JAdventure-Welt auf dem Einzelserver.");
            String arrival=worlds.arrival(binding.selected);
            if (binding.worldRelease==null || !binding.worldRelease.matches(arrival)) {
                binding.discardWorldRelease();
                binding.worldRelease=new WorldReleaseChannel(arrival);
            }
            var result=binding.worldRelease.respond(database,account.id(),body);
            if (text(result,"mode").equals("confirmed")) worlds.releasesConfirmed();
            return result;
        }
        if (!party.level().equals(accounts.level())) throw new IllegalArgumentException("Bearbeitung nur im Startgebiet.");
        if (action.equals("studio")) {
            if (text(body,"mode").equals("discard")) {
                binding.studio=null;
                return data("message","Entwurf verworfen");
            }
            if (binding.studio==null) {
                var draft=new Studio(account.id());
                Releases.respond(accounts.getDatabase(),draft,data("mode","reload"),clock.millis());
                binding.studio=draft;
            }
            return Releases.respond(accounts.getDatabase(),binding.studio,body,clock.millis());
        }
        if (action.equals("upload")) {
            if (binding.upload==null) binding.upload=new java.io.ByteArrayOutputStream();
            return accounts.getTextures().accept(binding.upload,body,account.id(),clock.millis());
        }
        if (action.equals("define")) {
            if (!text(body,"texture").isEmpty()) accounts.getTextures().content(text(body,"texture"));
            return party.terrain().define(body,v->accounts.getPossessions().define(v,account.id(),clock.millis())).wire();
        }
        if (action.equals("palette")) {
            var types=party.terrain().palette();
            int offset=index(body,"offset");
            return data("total",types.size(),"rows",types.stream().skip(offset).limit(64)
                    .map(org.jadv.protocol.terrain.Surface::wire).toList());
        }
        if (action.startsWith("edit")) return Editor.command(party,action,body,account.id(),accounts.getPossessions());
        if (java.util.Set.of("createItem","moveItem","changeItem","removeItem","refill").contains(action))
            bookings.requireLedger();
        var point=switch (action) {
            case "teleport","relocate","createItem","moveItem" -> new org.jadv.protocol.terrain.Point(number(body,"x"),number(body,"y"));
            default -> null;
        };
        String key=action.equals("createItem")?"":text(body,"key");
        String type=action.equals("createItem") || action.equals("changeItem")?text(body,"type"):"";
        var selected=action.equals("teleport")?UUID.fromString(key):null;
        if (selected!=null && !worlds.arrival(selected).equals(text(body,"arrival")))
            throw new IllegalArgumentException("Aufenthalt gewechselt. Übersicht aktualisieren.");
        var visit=selected==null?null:worlds.stay(selected).visit();
        var tactics=selected==null?null:worlds.route(selected).tactics();
        Runnable landed=()->{
            tactics.cancel(selected);
            for (var subject:bindings.values())
                if (subject.playing && selected.equals(subject.selected)) subject.motion++;
        };
        String result;
        try {
            result=party.intervene(action,selected==null?key:selected.toString(),point,type,
                    change->accounts.getPossessions().intervene(account.id(),clock.millis(),worlds.complete(change),visit));
        } catch (Possessions.Unconfirmed pending) {
            worlds.deferLanding(selected,visit,pending.getEvent(),()->{
                party.land(selected,point);
                landed.run();
            });
            throw pending;
        }
        if (selected!=null) landed.run();
        return data("action",action,"key",result);
    }

    /**
     * Minimal scope for outstanding transmissions. Never transmitted as an identity.
     * @param active session has not expired
     * @param playing owns a visit
     * @param wizard editor permission
     * @param inspecting current editor window
     * @param revoked permission epoch
     * @param sight shared vision
     * @param map permanent map sharing
     * @param positions permission to see group coordinates
     * @param team current group
     * @param sources visits contributing group data
     */
    public record Permission(boolean active,boolean playing,boolean wizard,boolean inspecting,long revoked,
                      boolean sight,boolean map,boolean positions,Groups.View team,
                      java.util.Set<InstanceDirectory.Stay> sources) {
        /** Detect a loss of authority before further publication.
         * @param next current authority
         * @return affected channels or null if all prior grants are still valid */
        public org.jadv.protocol.codec.Wire.Loss loss(Permission next) {
            if (active && !next.active) return org.jadv.protocol.codec.Wire.Loss.SESSION;
            boolean editor=inspecting && !next.inspecting || wizard && !next.wizard || revoked!=next.revoked;
            boolean departed=team!=null && (next.team==null || !next.team.id().equals(team.id()));
            if (departed) return editor?org.jadv.protocol.codec.Wire.Loss.BOTH:org.jadv.protocol.codec.Wire.Loss.GROUP;
            if (editor) return org.jadv.protocol.codec.Wire.Loss.EDITOR;
            boolean visibility=sight && !next.sight || map && !next.map || positions && !next.positions
                    || !next.sources.containsAll(sources)
                    || team!=null && !next.team.members().containsAll(team.members());
            return visibility?org.jadv.protocol.codec.Wire.Loss.VIEW:null;
        }
    }

    /** Revalidate the shared cluster grant before releasing responses or fragments. Log out a revoked session.
     * @param token session credential
     * @return current permission or a withdrawn grant
     * @throws IllegalStateException if authority, group membership or session cleanup cannot be confirmed */
    public synchronized Permission permission(String token) {
        var b=bindings.get(token);
        if (b==null || b.web || b.until!=Long.MAX_VALUE)
            return new Permission(false,false,false,false,0,false,false,false,null,java.util.Set.of());
        if (cluster!=null) {
            try {
                var grant=accounts.grant(b.user);
                b.refresh(grant.user());
                if (b.playing && grant.revision()!=groups.revision()) {
                    try (var lease=exclusive()) { groups.refresh(""); }
                }
            }
            catch (SecurityException invalid) {
                logout(token);
                return new Permission(false,false,false,false,0,false,false,false,null,java.util.Set.of());
            }
        }
        boolean shared=b.playing && accounts.getPossessions().grant(b.selected,"group.sight");
        boolean positions=b.playing && accounts.getPossessions().grant(b.selected,"group.position");
        var team=b.playing?groups.view(b.selected):null;
        var sources=new java.util.HashSet<InstanceDirectory.Stay>();
        if (team!=null) for (var member:team.members()) {
            if (!member.connected()) continue;
            var stay=worlds.contributor(b.selected,member.actor().id());
            if (stay!=null) sources.add(stay);
        }
        return new Permission(true,b.playing,b.wizard,b.inspecting,b.revoked,shared,
                shared && accounts.getPossessions().grant(b.selected,"group.map"),positions,team,java.util.Set.copyOf(sources));
    }

    /**
     * @param token current game credential
     * @return whether to offer the wizard window
     */
    public synchronized boolean privileged(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.playing && binding.wizard;
    }

    /**
     * @param token current socket credential
     * @param request symbol and requested representation
     * @param updates most recently transmitted personal window
     * @return only the observed definition or its approved PNG
     */
    public synchronized com.google.protobuf.Struct resource(String token,com.google.protobuf.Struct request,
                                                       org.jadv.protocol.sync.Updates updates) {
        try (var lease=exclusive()) {
            var binding=bindings.get(token);
            if (binding==null || !binding.playing || binding.until!=Long.MAX_VALUE) throw expired();
            int symbol=index(request,"symbol");
            boolean seen=permitted(binding,symbol,updates.terrain());
            if (!org.jadv.protocol.terrain.Surface.dynamic(symbol)
                    || !seen && !(binding.inspecting && user(token,false).wizard()))
                throw new IllegalArgumentException("Gelände nicht verfügbar.");
            var surface=worlds.party(binding.selected).terrain().type((char)symbol);
            return switch (text(request,"action")) {
                case "definition" -> surface.wire();
                case "image" -> data("bytes",accounts.getTextures().content(surface.texture()));
                default -> throw new IllegalArgumentException("Unbekannte Ressource.");
            };
        }
    }

    /** Recheck a prepared material without reading or preloading its content.
     * @param token requesting session
     * @param symbol terrain version in the prepared response
     * @param updates most recently issued projection
     * @return whether the material is still visible or inspection is active */
    public synchronized boolean visible(String token,int symbol,org.jadv.protocol.sync.Updates updates) {
        var b=bindings.get(token);
        if (b==null || !b.playing || b.until!=Long.MAX_VALUE) return false;
        try (var lease=exclusive()) {
            return b.inspecting && b.wizard || permitted(b,symbol,updates.terrain());
        }
    }

    /** Recheck a specific released version at the same locations without granting cartography.
     * @param binding active visitor
     * @param symbol requested version
     * @param window last issued display
     * @return true for a current observation or personal history of this visit */
    private boolean permitted(Binding binding,int symbol,org.jadv.protocol.map.Patch window) {
        if (window==null || binding.windowStay==null || !worlds.controls(binding.selected,binding.windowStay)
                || !org.jadv.protocol.terrain.Surface.dynamic(symbol)) return false;
        var tactics=worlds.route(binding.selected).tactics();
        for (int i=window.cells().indexOf(symbol);i>=0;i=window.cells().indexOf(symbol,i+1)) {
            int x=window.left()+i%org.jadv.protocol.map.Patch.SIDE,y=window.top()+i/org.jadv.protocol.map.Patch.SIDE;
            if (tactics.permitted(binding.selected,x,y,(char)symbol)) return true;
        }
        return false;
    }

    /** Saves the entire live instance in one transaction. */
    synchronized void save() {
        try (var lease=exclusive()) {
            checkpoint(worlds.locations());
        }
    }

    /** @param locations active players to checkpoint in one transaction */
    private void checkpoint(Map<UUID,Party.Location> locations) {
        locations.keySet().forEach(worlds::settle);
        long now=clock.millis();
        var captures=locations.keySet().stream().map(id->worlds.capture(id,0,0,now)).toList();
        accounts.getPositions().flush(captures);
        captures.forEach(worlds::acknowledge);
    }

    /** @param token authenticated administrator
     * @param level controlled instance
     * @param attempt exact attempt being aborted */
    synchronized void abort(String token,String level,UUID attempt) {
        try (var lease=exclusive()) {
            admin(token);
            var party=worlds.load(level).party();
            if (attempt==null || !attempt.equals(party.attempt())) throw new IllegalArgumentException("Versuch geändert");
            party.abortEncounter();
        }
    }

    /** @return whether public registration is open */
    public synchronized boolean registrations() { return accounts.registrations(); }

    /** Refuse self-registration once maintenance closes this target.
     * @param name requested login
     * @param password first password
     * @throws IllegalStateException while admission or storage is unavailable
     * @throws SecurityException on shutdown
     * @throws IllegalArgumentException if registration is closed or invalid
     */
    public synchronized void register(String name, String password) {
        if (!accepting()) throw expired();
        requireEntry();
        if (!registrations()) throw new IllegalArgumentException("Registrierung geschlossen.");
        accounts.create(name,password,false,false,false);
    }

    /**
     * @param name login
     * @param password credential
     * @param web independent browser session
     * @return new session, takeover offer or pending game trip without a session or credential
     * @throws IllegalArgumentException on rejected credentials or restricted access in transit
     * @throws IllegalStateException on service or admission failure
     * @throws SecurityException after shutdown or loss of authority
     */
    public Access login(String name, String password, boolean web) {
        if (stopping) throw expired();
        if (failedSince >= 0 || checkpoints.paused()) throw new IllegalStateException("Speicherung unterbrochen.");
        if (!outstanding.tryAcquire()) throw busy();
        try {
            if (!checks.tryAcquire(5,TimeUnit.SECONDS)) throw busy();
            try {
                if (stopping) throw expired();
                return admit(accounts.prove(name,password),web);
            } finally {
                checks.release();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw busy();
        } finally {
            outstanding.release();
        }
    }

    /** @return transient refusal without account details */
    private static IllegalStateException busy() {
        return new IllegalStateException("Dienst nicht verfügbar.");
    }

    /**
     * Serialize the final check with revocation, shutdown and ownership changes.
     * @param proof matching credential snapshot
     * @param web independent browser session
     * @return new session, takeover offer or pending game trip without a session or credential
     * @throws IllegalArgumentException on rejected credentials or restricted access in transit
     * @throws IllegalStateException on service or admission failure
     * @throws SecurityException after shutdown or loss of authority
     */
    private synchronized Access admit(Accounts.Proof proof,boolean web) {
        try (var lease=exclusive()) {
            if (failedSince >= 0 || checkpoints.paused()) throw new IllegalStateException("Speicherung unterbrochen.");
            if (web?stopping || !executing():!accepting()) throw expired();
            expire();
            var admission=accounts.admission(proof,id->web || bindings.values().stream()
                    .anyMatch(binding->!binding.web && binding.user.equals(id)));
            var user=admission.user();
            if (admission.pending()!=null) {
                if (web || user.change()) throw new IllegalArgumentException("Reise offen. Rückkehr abwarten.");
                return new Access("",false,user,admission.pending());
            }
            String token = Passwords.token();
            if (!web) {
                for (var current : bindings.values()) {
                    if (!current.web && current.user.equals(user.id())) {
                        if (current.until==0) throw expired();
                        if (offers.values().stream().filter(o->o.session().equals(current.id)).limit(MAX_OFFERS).count()>=MAX_OFFERS)
                            throw busy();
                        offers.put(token,new Offer(current.id,clock.millis()+30_000));
                        return new Access(token,true,user,null);
                    }
                }
            }
            var binding = new Binding(user.id(),web);
            binding.authority=user.authority();
            if (web) binding.until = clock.millis()+1_800_000;
            bindings.put(token,binding);
            return new Access(token,false,user,null);
        }
    }

    /** All information needed to reply without another database access.
     * @param token replacement credential
     * @param user active account
     * @param roster current selection when playing */
    public record Handoff(String token,Accounts.User user,Roster roster) {
        /** Avoid exposing credentials in diagnostics. */
        @Override public String toString() { return "Handoff"; }
    }

    /** Resolve uncertain travel and complete all reads before changing ownership.
     * @param binding previous session
     * @return prepared response, still unpublished */
    private Handoff prepare(Binding binding) {
        var level=binding.playing?worlds.area(binding.selected).party().level():null;
        var user=accounts.get(binding.user);
        binding.refresh(user);
        if (binding.playing && user.change()) throw expired();
        var roster=Roster.EMPTY;
        if (binding.playing) {
            var heroes=accounts.getHeroes();
            roster=new Roster("","",binding.selected,heroes.list(binding.user),heroes.races(),level,"",heroes.getLimit());
        }
        return new Handoff(Passwords.token(),user,roster);
    }

    /** Replace an existing game session only while the activation still runs.
     * @param offer credential issued for one exact previous binding
     * @return activated game session and its ready response
     * @throws SecurityException on shutdown or expiration of the offer
     */
    public synchronized Handoff take(String offer) {
        if (stopping) throw expired();
        try (var lease=exclusive()) {
            expire();
            var request = offers.get(offer);
            if (request == null) throw expired();
            var previous = bindings.entrySet().stream()
                    .filter(e -> e.getValue().until!=0 && e.getValue().id.equals(request.session())).findFirst().orElseThrow(Sessions::expired);
            var binding = previous.getValue();
            var next=prepare(binding);
            var actor=binding.playing?next.roster.heroes().stream().filter(h->h.id().equals(binding.selected))
                    .findFirst().orElseThrow(Sessions::expired):null;
            if (clock.millis()>=request.until()) throw expired();
            binding.stop.run();
            if (actor!=null) {
                worlds.presence(actor.id(),Long.MAX_VALUE);
                if (binding.until==Long.MAX_VALUE || clock.millis()>=binding.until) groups.enter(actor);
                else groups.resume(actor.id());
            }
            offers.values().removeIf(o->o.session().equals(binding.id));
            revoke(previous.getKey(),binding);
            bindings.remove(previous.getKey());
            binding.until = Long.MAX_VALUE;
            var replacement = new Binding(binding.user,false);
            replacement.selected = binding.selected;
            replacement.playing = binding.playing;
            replacement.bag=binding.bag;
            replacement.passage=binding.passage;
            replacement.authority=next.user.authority();
            replacement.wizard=next.user.wizard();
            replacement.stop = binding.stop;
            replacement.release = binding.release;
            bindings.put(next.token,replacement);
            return next;
        }
    }

    /** Leave final cleanup to the stop procedure after shutdown begins.
     * @param token pending offer or live session to cancel immediately
     */
    public synchronized void logout(String token) {
        if (stopping) return;
        try (var lease=exclusive()) {
            var pending=detach(token);
            if (pending!=null) release(pending);
        }
    }

    /** @param token external credential
     * @return internal retry key or null for an already released session */
    private String detach(String token) {
        offers.remove(token);
        var removed=bindings.remove(token);
        if (removed==null) return null;
        revoke(token,removed);
        offers.values().removeIf(offer->offer.session().equals(removed.id));
        String pending=Passwords.token();
        removed.until=0;
        removed.disable();
        bindings.put(pending,removed);
        return pending;
    }

    /** Release the account only after the last local binding has saved.
     * @param token local session
     * @param binding completed binding */
    private void unbind(String token,Binding binding) {
        binding.playing=false;
        binding.bag=null;
        binding.release=()->{};
        binding.stop=()->{};
        var fence=accounts.getDatabase().fence();
        if (fence!=null && bindings.values().stream().noneMatch(b->b!=binding && b.user.equals(binding.user)))
            fence.leave(binding.user);
        bindings.remove(token);
    }

    /** @param pending internal retry key for a revoked session */
    private void release(String pending) {
        var removed=bindings.get(pending);
        if (removed==null) return;
        removed.stop.run();
        if (removed.playing && (worlds.dying(removed.selected) || bookings.pending(removed.selected)
                || !worlds.party(removed.selected).canLeave(removed.selected))) {
            groups.lost(removed.selected);
            return;
        }
        removed.release.run();
        if (removed.playing) groups.exit(removed.selected);
        unbind(pending,removed);
    }

    /**
     * @param token controlling game
     * @param stop movement cancellation
     * @param release figure removal
     */
    public synchronized void attach(String token, Runnable stop, Runnable release) {
        user(token,false);
        var binding = bindings.get(token);
        binding.stop = stop;
        binding.release = release;
    }

    /**
     * Cancel optional reads and queued commands under the same fence as credential replacement.
     * @param token previous connection
     * @param binding previous authority
     */
    private void revoke(String token,Binding binding) {
        if (workers==null) return;
        workers.cancel(token);
        if (binding.playing) for (var level:worlds.levels()) level.loop().revoke(binding.id);
    }

    /** Ignore late transport notifications once shutdown owns all visits.
     * @param token connection that disappeared */
    public synchronized void lost(String token) {
        if (stopping) return;
        try (var lease=exclusive()) {
            offers.remove(token);
            var binding = bindings.get(token);
            if (binding == null || binding.web || binding.until != Long.MAX_VALUE) return;
            binding.deleting=null;
            binding.menu=null;
            binding.disable();
            binding.until = clock.millis()+PrivateRuns.RECONNECT;
            revoke(token,binding);
            binding.stop.run();
            if (binding.playing) {
                accounts.getExchange().cancel(binding.selected);
                groups.lost(binding.selected);
                worlds.presence(binding.selected,binding.until);
            }
        }
    }

    /** Restore a disconnected visit before shutdown begins.
     * @param token opaque prior game credential
     * @return activated game session and its ready response
     * @throws SecurityException on shutdown or expiration of the previous visit
     */
    public synchronized Handoff resume(String token) {
        if (stopping) throw expired();
        try (var lease=exclusive()) {
            expire();
            var binding = bindings.get(token);
            if (binding == null || binding.web || binding.until == Long.MAX_VALUE || clock.millis()>=binding.until) throw expired();
            var next=prepare(binding);
            if (next.user.change() || clock.millis()>=binding.until) throw expired();
            if (binding.playing) {
                worlds.presence(binding.selected,Long.MAX_VALUE);
                groups.resume(binding.selected);
            }
            bindings.remove(token);
            binding.until = Long.MAX_VALUE;
            binding.relocated=false;
            binding.relocationNotice="";
            binding.wizard=next.user.wizard();
            bindings.put(next.token,binding);
            return next;
        }
    }

    /** Removes expired entries even when no further request is received. */
    public synchronized void expire() {
        try (var lease=exclusive()) {
            long now = clock.millis();
            offers.values().removeIf(offer -> offer.until() <= now);
            groups.expire();
            chat.expire();
            if (now>=auditAt) {
                auditAt=now+3_600_000;
                try { accounts.getAudit().purge(now); accounts.getEvidence().purge(now); }
                catch (java.sql.SQLException failed) {
                    auditAt=now+60_000;
                    System.err.println("Chatbereinigung fehlgeschlagen.");
                }
            }
            for (var entry:List.copyOf(bindings.entrySet())) {
                var binding=entry.getValue();
                if (binding.until>now) continue;
                if (binding.playing && (worlds.dying(binding.selected) || bookings.pending(binding.selected)
                        || worlds.party(binding.selected).retained(binding.selected))) continue;
                if (binding.playing) {
                    binding.stop.run();
                    binding.release.run();
                    if (binding.until==0) groups.exit(binding.selected);
                    unbind(entry.getKey(),binding);
                } else logout(entry.getKey());
            }
        }
    }

    /** @param condition affected sessions
     * @return internal cleanup keys after revoking every matching credential */
    private List<String> detachAll(java.util.function.Predicate<Binding> condition) {
        var tokens=bindings.entrySet().stream().filter(e -> condition.test(e.getValue())).map(Map.Entry::getKey).toList();
        return tokens.stream().map(this::detach).toList();
    }

    /** @param condition sessions to release */
    private void revoke(java.util.function.Predicate<Binding> condition) {
        var pending=detachAll(condition);
        RuntimeException failure=null;
        for (String key:pending) {
            try { release(key); }
            catch (RuntimeException error) {
                if (failure==null) failure=error;
                else if (failure!=error) failure.addSuppressed(error);
            }
        }
        if (failure!=null) throw failure;
    }

    /** @return generic access failure without account information */
    private static SecurityException expired() { return new SecurityException("Bitte erneut anmelden."); }

    /**
     * Check the account and log out a revoked session, stopping movement even for a retained body.
     * @param token session credential
     * @param web required channel
     * @return current account including mandatory change status
     * @throws SecurityException on expiry, wrong channel or revocation
     * @throws IllegalStateException when the store cannot confirm access or cleanup
     */
    public synchronized Accounts.User current(String token, boolean web) {
        if (stopping) throw expired();
        if (!bindings.containsKey(token)) throw expired();
        expire();
        var binding = bindings.get(token);
        if (binding == null || binding.web != web || (!web && binding.until != Long.MAX_VALUE)) throw expired();
        if (web) binding.until = clock.millis()+1_800_000;
        var user = accounts.get(binding.user);
        try { binding.refresh(user); }
        catch (SecurityException invalid) {
            logout(token);
            throw invalid;
        }
        return user;
    }

    /**
     * @param token credential
     * @param web required channel
     * @return unrestricted active account
     */
    public synchronized Accounts.User user(String token, boolean web) {
        var user = current(token,web);
        if (user.change()) throw new SecurityException("Zuerst Passwort ändern.");
        return user;
    }

    /** Share authorisation with the in-game editor and keep the preview separate from any release.
     * @param token live web session
     * @param form empty for overview, or the submitted authoring action
     * @return data for the account world authoring page
     * @throws SecurityException on unavailable or revoked authorisation
     */
    public synchronized Map<String,Object> authorMap(String token, Map<String,String> form) {
        var user = user(token, true);
        if (!user.wizard() || accounts.getDatabase().fence() != null)
            throw new SecurityException("Magierrecht auf dem Einzelserver erforderlich.");
        var binding = bindings.get(token);
        String action = form.getOrDefault("action", "");
        switch (action) {
            case "" -> { }
            case "cancel" -> binding.mapDraft = null;
            case "check" -> {
                binding.mapDraft = null;
                var point = new org.jadv.protocol.terrain.Point(
                        Double.parseDouble(form.getOrDefault("x", "")), Double.parseDouble(form.getOrDefault("y", "")));
                String access=form.getOrDefault("access","public");
                String seats=form.getOrDefault("seats","");
                int capacity=switch (access) {
                    case "public" -> 0;
                    case "private" -> {
                        if (seats.isBlank()) yield -1;
                        int limit=Integer.parseInt(seats);
                        if (limit<1) throw new IllegalArgumentException("Instanzgröße muss positiv sein.");
                        yield limit;
                    }
                    default -> throw new IllegalArgumentException("Unbekannte Zugangsart.");
                };
                binding.mapDraft = worlds.getMaps().check(form.get("map"), form.get("level"), form.get("source"), point,
                        form.get("document"),capacity,privateLifetime(form),alternateOrigin(form));
            }
            case "apply" -> {
                var draft = binding.mapDraft;
                if (draft == null || !draft.id().toString().equals(form.get("draft")))
                    throw new IllegalArgumentException("Map vor der Freigabe prüfen.");
                var result = worlds.getMaps().apply(user, draft, clock.millis());
                binding.mapDraft = null;
                return Map.of("notice", result.map() + " · Version " + result.revision() + " freigegeben.", "checked", false);
            }
            default -> throw new IllegalArgumentException("Unbekannte Aktion.");
        }
        var draft = binding.mapDraft;
        if (draft == null) return Map.of("checked", false, "notice", "");
        var edition = draft.edition();
        return Map.ofEntries(Map.entry("checked",true),Map.entry("notice",""),Map.entry("draft",draft.id().toString()),
                Map.entry("map",edition.map()),Map.entry("title",edition.definition().title()),
                Map.entry("edition",edition.revision()),Map.entry("origin",edition.source()),
                Map.entry("access",edition.privateMap()?"Privat · "+edition.capacity(accounts.getGameplay().group())+" Plätze":"Öffentlich"),
                Map.entry("timing",edition.privateMap()?timing(edition.lifetime()):""),
                Map.entry("point",edition.entrance().x()+" / "+edition.entrance().y()),
                Map.entry("alternate",edition.alternate()==null?"":edition.alternate().level()+" bei "
                        +edition.alternate().point().x()+" / "+edition.alternate().point().y()));
    }

    /** @param form submitted authoring inputs
     * @return approved entry proposal, or null when all optional fields are empty */
    private static MapReleases.Origin alternateOrigin(Map<String,String> form) {
        String level=form.getOrDefault("alternate", "");
        String x=form.getOrDefault("alternate-x", "");
        String y=form.getOrDefault("alternate-y", "");
        if (level.isBlank() && x.isBlank() && y.isBlank()) return null;
        return new MapReleases.Origin(level,new org.jadv.protocol.terrain.Point(Double.parseDouble(x),Double.parseDouble(y)));
    }

    /** @param policy reviewed intervals
     * @return the timing summary included in the publication preview */
    private static String timing(RunLifetime.Policy policy) {
        return "Leerlauf "+policy.idle()/60_000+" min · Ausstieg "+policy.exit()/60_000+" min"
                +(policy.limit()==0?"":" · Zeitlimit "+policy.limit()/60_000+" min");
    }

    /** @param form confirmed authoring fields
     * @return private real-time policy with standard defaults */
    private static RunLifetime.Policy privateLifetime(Map<String,String> form) {
        return new RunLifetime.Policy(minutes(form.get("idle"),RunLifetime.IDLE),minutes(form.get("exit"),RunLifetime.EXIT),
                minutes(form.get("limit"),0));
    }

    /** @param text optional minute count
     * @param fallback interval when omitted
     * @return validated milliseconds */
    private static long minutes(String text,long fallback) {
        if (text==null || text.isBlank()) return fallback;
        long value=Long.parseLong(text);
        if (value<0 || value>525_600) throw new IllegalArgumentException("Ungültige Instanzfrist.");
        return value*60_000L;
    }

    /**
     * @param token live session
     * @param web required channel
     * @param old previous password
     * @param next replacement
     * @return committed account state without a second lookup
     */
    public synchronized Accounts.User password(String token, boolean web, String old, String next) {
        try (var lease=exclusive()) {
            var user=current(token,web);
            UUID id=user.id();
            accounts.password(id,Objects.requireNonNull(old),next);
            var keep = bindings.get(token);
            offers.values().removeIf(o -> o.session().equals(keep.id));
            afterPassword(id,keep);
            return new Accounts.User(id,user.login(),false,user.active(),user.admin(),user.wizard(),user.authority(),user.invalidated());
        }
    }

    /** Require a web operator.
     * @param token web administrator credential
     * @return current operator and epoch
     * @throws SecurityException on missing administration rights */
    private Accounts.User admin(String token) {
        var user=user(token,true);
        if (!user.admin()) throw new SecurityException("Administrator erforderlich.");
        return user;
    }

    /**
     * @param token administrator credential
     * @return accounts without password data
     */
    public synchronized List<Accounts.User> users(String token) {
        admin(token);
        return accounts.list();
    }

    /**
     * @param token administrator credential
     * @return current sessions without credentials
     */
    public synchronized List<View> list(String token) {
        admin(token);
        return bindings.values().stream().map(b -> new View(b.id,b.user,b.web,
                !b.web && b.until != Long.MAX_VALUE)).toList();
    }

    /** @param token current web session
     * @param form submitted operator fields
     * @return receipt for the active administrator */
    public synchronized String reviewReward(String token,Map<String,String> form) {
        var user=admin(token);
        if (failedSince>=0 || checkpoints.paused() || stopping) throw new IllegalStateException("Speicherung gesperrt");
        try { return Accounts.authorized(user,false,()->accounts.getEvidence().review(user.id(),form,clock.millis())); }
        catch (java.sql.SQLException failure) { throw new IllegalStateException("Beleg unbestätigt",failure); }
    }

    /**
     * @param token administrator browser session
     * @param purpose explicit reason
     * @param start inclusive UTC milliseconds
     * @param end exclusive UTC milliseconds
     * @return operator-only records
     * @throws java.sql.SQLException on failed recording */
    public synchronized List<ChatAudit.Entry> chatRecords(String token,String purpose,long start,long end) throws java.sql.SQLException {
        return chatRecords(token,purpose,start,end,"");
    }

    /** @param token browser session
     * @param purpose audit purpose
     * @param start inclusive time
     * @param end exclusive time
     * @param cursor last entry on the previous page
     * @return newly authorized page
     * @throws java.sql.SQLException on storage failure */
    public synchronized List<ChatAudit.Entry> chatRecords(String token,String purpose,long start,long end,String cursor)
            throws java.sql.SQLException {
        var user=admin(token);
        return Accounts.authorized(user,false,()->accounts.getAudit().inspect(user.id(),purpose,start,end,clock.millis(),cursor));
    }

    /**
     * @param token administrator credential
     * @param id session to revoke
     */
    public synchronized void end(String token, UUID id) {
        try (var lease=exclusive()) {
            admin(token);
            revoke(b -> b.id.equals(id));
        }
    }

    /**
     * @param token administrator credential
     * @param enabled self-service registration setting
     */
    public synchronized void registrations(String token, boolean enabled) {
        Accounts.authorized(admin(token),false,()->{ accounts.registrations(enabled); return null; });
    }

    /**
     * @param token administrator credential
     * @param name new login
     * @return password to display once
     */
    public synchronized String create(String token, String name) {
        String secret = Passwords.token();
        Accounts.authorized(admin(token),false,()->accounts.create(name,secret,true,false,false));
        return secret;
    }

    /**
     * @param token administrator credential
     * @param id target account
     * @return password to display once
     */
    public synchronized String reset(String token, UUID id) {
        try (var lease=exclusive()) {
            String secret = Passwords.token();
            Accounts.authorized(admin(token),false,()->{ accounts.password(id,null,secret); return null; });
            afterPassword(id,null);
            return secret;
        }
    }

    /** Detach all revoked credentials before trying fallible character checkpoints.
     * @param id changed account
     * @param keep session changing its own password, or null on administrator reset */
    private void afterPassword(UUID id,Binding keep) {
        var keys=detachAll(b -> b.user.equals(id) && b!=keep);
        for (String key:keys) {
            try { release(key); }
            catch (RuntimeException failure) {
                System.err.println("Sitzungsfreigabe nach Passwortwechsel wird erneut versucht.");
            }
        }
    }

    /**
     * @param token administrator credential
     * @param id target account
     * @param active allow access
     * @param administrator grant web administration
     * @param wizard grant editing
     */
    public synchronized void flags(String token, UUID id, boolean active, boolean administrator, boolean wizard) {
        flags(token,id,active,administrator,wizard,null);
    }

    /** Apply one revision-checked change across all serving nodes.
     * @param token administrator session
     * @param id target
     * @param active permit logins
     * @param administrator permit web administration
     * @param wizard permit editing
     * @param revision displayed version, required in a cluster
     * @throws IllegalArgumentException on a missing or stale revision or removal of the final administrator
     * @throws SecurityException on revoked or missing authority
     * @throws IllegalStateException if the store cannot confirm the transaction */
    public synchronized void flags(String token,UUID id,boolean active,boolean administrator,boolean wizard,Long revision) {
        try (var lease=exclusive()) {
            var actor=user(token,true);
            if (!actor.admin()) throw new SecurityException("Administrator erforderlich.");
            if (cluster!=null && revision==null) throw new IllegalArgumentException("Basisrevision fehlt.");
            long expected=revision==null?accounts.get(id).authority():revision;
            accounts.flags(actor,id,expected,active,administrator,wizard);
            if (!active) revoke(b -> b.user.equals(id));
            else {
                var current=accounts.get(id);
                revoke(b->b.user.equals(id) && (!current.active() || b.authority<current.invalidated()));
                bindings.values().stream().filter(b->b.user.equals(id) && b.until!=0).forEach(b->b.refresh(current));
            }
        }
    }

    /** Live game transports, including those still at login. */
    private final Map<String,Runnable> sockets=new HashMap<>();
    /** Wall time processing each scheduled update, including lock contention. */
    private final de.jadventure.world.movement.Timings steps=new de.jadventure.world.movement.Timings();
    /** Interval between starts, including scheduler delay. */
    private final de.jadventure.world.movement.Timings intervals=new de.jadventure.world.movement.Timings();
    /** Previous scheduled invocation on the single simulation thread. */
    private long previous;
    /** Total exchanges and binary payload bytes in each direction. */
    private long requests,incoming,outgoing;
    /** Applicable announcement. A reserved arrival may still complete until the cutoff. */
    private volatile Maintenance maintenance;
    /** Original installation, captured before gameplay can start. */
    private final String installation;
    /** A confirmed maintenance stop must never write a second checkpoint on shutdown. */
    private volatile boolean secured;
    /** Refuse new work while retrying the final storage barrier or releasing the process. */
    private volatile boolean stopping;

    /** Schedule one recovery attempt for a storage interruption.
     * @param failure checkpoint or session cleanup error
     * @param now current UTC milliseconds
     * @throws IllegalStateException for failures unrelated to storage */
    private void deferStorage(IllegalStateException failure,long now) {
        if (!(failure instanceof Journeys.Unconfirmed) && !(failure.getCause() instanceof java.sql.SQLException))
            throw failure;
        if (failedSince<0) failedSince=now;
        retryAt=now+1000;
    }

    /**
     * Create the process resources before the timer starts.
     * @throws IllegalStateException if started twice or already shutting down
     */
    public synchronized void start() { start(null); }

    /** Share turn and receipt limits with the primary service in this JVM.
     * @param host started primary service, null for the primary itself
     * @throws IllegalStateException on inconsistent lifecycle */
    public synchronized void start(Sessions host) {
        if (workers!=null || stopping || host!=null && host.workers==null) throw busy();
        operations.prepare();
        worlds.start(bookings);
        workers=host==null?new SimulationWorkers(accounts.getGameplay().workers(),accounts.getDatabase().getCapacity())
                :new SimulationWorkers(host.workers);
        if (cluster==null) begin();
    }

    /** Establish the first deadline and start observations under the admission lock.
     * @throws IllegalStateException if the simulation already began */
    public synchronized void begin() {
        for (var level:worlds.levels()) level.loop().start();
        operations.start();
    }

    /** Last completed step on the fixed activation. */
    private volatile long stepNanos;
    /** Short-lived requests scoped to this activation. */
    private final Seats seats=new Seats();

    /** Check local authority before input, simulation and output.
     * @return whether the process may still serve this activation */
    public boolean executing() {
        var db=accounts.getDatabase();
        return db.getSettings().getMode()==ServerSettings.Mode.CLUSTER?db.fence()!=null && db.fence().getClock().valid():!db.retired();
    }

    /** Check volatile admission barriers without waiting for a session, writer or database.
     * @return whether the storage and lifecycle gates permit new work */
    public boolean available() {
        return !stopping && !operations.settings().closed() && failedSince<0 && !checkpoints.paused() && !operations.held();
    }

    /** Distinguish readiness for new players from the ability to finish an existing trip.
     * @return current local admission state without any blocking reads */
    public boolean admitting() { return maintenance==null && available(); }

    /** Read the committed barrier at an admission boundary, independent of the scheduled refresh.
     * @throws IllegalStateException on a scheduled stop or unreadable barrier */
    private void requireEntry() {
        var db=accounts.getDatabase();
        if (db.pooled()) {
            try {
                db.transaction(c->{ Maintenance.requireEntry(db,c); return null; });
            } catch (java.sql.SQLException failure) { throw busy(); }
        }
        if (stopping || maintenance!=null) throw busy();
    }

    /** Select a single host or instance without using the operator's process as a proxy.
     * @param plan deployment decision
     * @return whether this activation is part of the shutdown */
    private boolean affected(Maintenance plan) {
        var fence=accounts.getDatabase().fence();
        return plan.covers(operations.target().route(),fence==null?null:fence.getOwner().server());
    }

    /** Combine shutdown and local admission status.
     * @return whether new assignments are still permitted */
    private boolean accepting() {
        var db=accounts.getDatabase();
        return !stopping && !operations.settings().closed()
                && (db.getSettings().getMode()!=ServerSettings.Mode.CLUSTER || cluster!=null && cluster.accepting());
    }

    /** Collect the local simulation load without reading mutable party internals.
     * @return live and reserved capacity, process and scheduling metrics */
    public synchronized Registry.Load load() {
        return pressure(population(),seats.size(clock.millis()),stepNanos,worlds.backlog());
    }

    /** Include process metrics for an existing activation or a still vacant host.
     * @param players current occupants
     * @param reserved separately held seats
     * @param nanos last step duration
     * @param behind missed ticks
     * @return current process load */
    public Registry.Load pressure(int players,int reserved,long nanos,int behind) {
        var engine=Runtime.getRuntime();
        var bean=java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        double cpu=bean instanceof com.sun.management.OperatingSystemMXBean system?system.getProcessCpuLoad():-1;
        return new Registry.Load(players,reserved,engine.totalMemory()-engine.freeMemory(),
                cpu,nanos,behind);
    }

    /** Count active visits including suspended sessions.
     * @return residents including disconnected sessions awaiting cleanup */
    private int population() { return worlds.population(); }

    /** Serialize internal reservations and direct admission under the session monitor.
     * @param request validated placement
     * @return single reservation outcome
     * @throws IllegalArgumentException on a locked or full level or invalid deadline
     * @throws IllegalStateException when admission or reservation tracking is unavailable */
    public synchronized boolean reserveSeat(Placement.Request request) {
        try (var lease=exclusive()) {
            if (!accepting() || paused() || failedSince>=0) throw busy();
            requireEntry();
            worlds.checkEntry();
            return seats.hold(request,clock.millis(),accounts.getGameplay().capacity()-population());
        }
    }

    /** Confirm reachability from the client through the public transport before charging it.
     * @param challenge public challenge from the origin
     * @return reply bound to the held reservation
     * @throws IllegalArgumentException on a locked or full level
     * @throws IllegalStateException if admission closed
     * @throws SecurityException if the seat expired or never existed */
    public synchronized String probe(String challenge) {
        try (var lease=exclusive()) {
            if (cluster==null || !accepting() || paused() || failedSince>=0) throw busy();
            var answer=seats.answer(challenge,clock.millis());
            worlds.checkEntry();
            return answer;
        }
    }

    /** Wake due levels without waiting for a peer, transport or checkpoint. */
    public void pulse() {
        var service=workers;
        if (service==null || stopping || !executing()) return;
        for (var level:worlds.levels()) {
            if (level.events().stalled()) level.loop().close();
            else level.loop().wake(service.getTurns(),turn->guard(level,turn),
                    inputs->worlds.advance(level,failedSince<0,inputs));
        }
        service.maintain(this::housekeeping);
    }

    /** Acquire exclusive lifecycle access before expiry, publication and checkpoint work. */
    public synchronized void housekeeping() {
        if (stopping || !executing()) return;
        try (var lease=exclusive()) {
            movements.apply();
            if (failedSince<0 && !checkpoints.paused()) {
                groups.poll();
                expire();
            }
            maintain(false);
        } catch (IllegalStateException failure) {
            deferStorage(failure,clock.millis());
        }
    }

    /**
     * Run one level concurrently with other independent writers.
     * @param level scheduled activation, checked again after obtaining the fence
     * @param turn acceptance cutoff and simulation under a single grant
     */
    private void guard(Worlds.LevelSimulation level,Runnable turn) {
        long started=System.nanoTime();
        ownership.readLock().lock();
        try {
            if (stopping || paused() || level.loop().held() || !worlds.owns(level)) {
                level.loop().defer();
                return;
            }
            long before=level.party().step();
            level.phases().start(TurnPhase.INPUT);
            try { turn.run(); }
            catch (IllegalStateException failure) { deferStorage(failure,clock.millis()); }
            finally {
                if (level.party().step()!=before) {
                    long elapsed=System.nanoTime()-started;
                    stepNanos=elapsed;
                    level.loop().record(started,elapsed,intervals);
                    steps.record(elapsed);
                }
            }
        } finally { ownership.readLock().unlock(); }
    }

    /** Drain accepted work even if startup failed and a final checkpoint is unsafe.
     * @throws IllegalStateException on unresolved work */
    public void halt() {
        stopping=true;
        operations.close();
        var service=workers;
        synchronized (this) {
            movements.close();
            for (var level:worlds.levels()) level.loop().close();
        }
        if (service!=null) service.close();
        bookings.finish();
    }

    /**
     * Revoke all pending input and join workers without holding the session monitor.
     * @throws IllegalStateException on unresolved work or a failed final save
     */
    public void stop() {
        halt();
        if (secured) return;
        synchronized (this) {
            try (var lease=exclusive()) {
                checkpoints.collect(worlds,clock.millis());
                worlds.finish();
                save();
            }
        }
    }

    /** Runs one reference step, including expired session cleanup. */
    public void update() {
        long now=System.nanoTime();
        if (previous!=0) intervals.record(now-previous);
        previous=now;
        try {
            synchronized (this) {
                if (stopping) return;
                if (failedSince<0) {
                    try { expire(); }
                    catch (IllegalStateException failure) {
                        deferStorage(failure,clock.millis());
                    }
                }
                tick();
            }
        } finally {
            steps.record(System.nanoTime()-now);
        }
    }

    /**
     * @param id unique transport
     * @param close nonblocking close request
     * @return whether the server is accepting connections
     */
    public synchronized boolean opened(String id,Runnable close) {
        if (!accepting()) return false;
        sockets.put(id,close);
        return true;
    }

    /** @param id disconnected transport */
    public synchronized void closed(String id) { sockets.remove(id); }

    /**
     * @param input request size
     * @param output reply size
     */
    public synchronized void traffic(int input,int output) {
        if (input>0) requests++;
        incoming+=input;
        outgoing+=output;
    }

    /**
     * @param token administrator session
     * @return aggregate account server snapshot
     */
    public synchronized String report(String token) {
        try (var lease=exclusive()) {
            admin(token);
            return statistics();
        }
    }

    /** Legacy report for the existing measurement harness and periodic observation.
     * @return bounded process counters and durations */
    private String statistics() {
            var heap=Runtime.getRuntime();
            return "Verbindungen "+sockets.size()+" Spieler "
                    +bindings.values().stream().filter(b->b.playing && b.until==Long.MAX_VALUE).count()
                    +" Pausiert "+bindings.values().stream().filter(b->b.playing && b.until!=Long.MAX_VALUE).count()
                    +" Magier "+bindings.values().stream().filter(b->b.inspecting).count()+"\n"
                    +worlds.report()+accounts.getPassages().report(clock.millis())
                    +"Anfragen "+requests+" Eingangsbytes "+incoming+" Ausgangsbytes "+outgoing+"\n"
                    +"Speicherrückstand ms "+Math.max(checkpoints.delay(clock.millis()),
                            failedSince < 0 ? 0 : clock.millis()-failedSince)+" Pause "+paused()+"\n"
                    +"Inventaraufträge "+pendingTransfers()+" Maximum 32\n"
                    +"Anmeldungen "+(CHECKS-checks.availablePermits())+" Maximum "+CHECKS
                    +" Wartende "+checks.getQueueLength()+"\n"
                    +"Heapbytes "+(heap.totalMemory()-heap.freeMemory())+" Limit "+heap.maxMemory()+"\n"
                    +writes.report()+bookings.report()+checkpoints.report()
                    +steps.report("Schritte")+intervals.report("Abstand")+accounts.getPossessions().getEvents().report()+accounts.report();
    }

    /** Apply an edition at an exclusive lifecycle boundary. Web readers consume only committed observations.
     * @param pending observed configuration and command
     * @param now UTC milliseconds
     * @param measure whether to take a detached sample
     * @return observation or null between periods
     * @throws java.sql.SQLException on interrupted command processing */
    public synchronized Monitor.Sample operate(Operations.Pending pending,long now,boolean measure) throws java.sql.SQLException {
        if (stopping || !executing()) return null;
        try (var lease=exclusive()) {
            long revision=operations.apply(pending,bookings::recheck,now);
            if (cluster!=null && failedSince<0) groups.publish(worlds);
            if (!measure) return null;
            var db=accounts.getDatabase();
            var policy=operations.settings();
            var target=operations.target();
            var cpu=pressure(0,0,0,0).cpu();
            var gc=java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                    .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).filter(t->t>=0).summaryStatistics();
            var alerts=java.util.EnumSet.noneOf(Monitor.Alert.class);
            var levels=new StringBuilder();
            for (var level:worlds.levels()) {
                var loop=level.loop();
                if (loop.expensive(policy.warning())) alerts.add(Monitor.Alert.STEP);
                if (loop.shedding()) alerts.add(Monitor.Alert.LOAD);
                if (!level.events().inactive().isEmpty()) alerts.add(Monitor.Alert.EXTENSION);
                levels.append(Operations.key(level)).append(loop.held()?" Pause":" "+loop.observe().state())
                        .append(" Schritt ").append(loop.observe().completed()).append(" Rückstand ").append(loop.backlog()).append(' ');
            }
            int occupied=population();
            int reserved=seats.size(now);
            long oldest=checkpoints.oldest(now);
            if (oldest>5000) alerts.add(Monitor.Alert.SAVE5);
            if (oldest>10000) alerts.add(Monitor.Alert.SAVE10);
            if (failedSince>=0 || checkpoints.paused()) alerts.add(Monitor.Alert.STORAGE);
            if (bookings.uncertain()) alerts.add(Monitor.Alert.RECEIPT);
            if (accounts.getMarket().getDeliveries().outstanding()) alerts.add(Monitor.Alert.DELIVERY);
            boolean publicRoute=cluster==null || cluster.primary();
            boolean ready=publicRoute && admitting() && (cluster==null || cluster.accepting());
            var roles=publicRoute?db.getSettings().getRoles():java.util.Set.of(ServerSettings.Role.SIMULATION);
            if (db.fence()!=null && !db.fence().getClock().accepting()) alerts.add(Monitor.Alert.REGISTRY);
            String summary=(db.fence()==null?"Lokal":"Server "+db.fence().getOwner().server()+" Start "+db.fence().getOwner().boot())
                    +" Rollen "+roles+(cluster==null?"":" "+cluster.readiness())+" Aufnahme "+ready+" Besetzt "+occupied+" Reserviert "+reserved
                    +" Frei "+(publicRoute?Math.max(0,accounts.getGameplay().capacity()-occupied-reserved):0)+" "+levels
                    +" Laufzeit "+policy.value()+" Diagnose "+operations.trace();
            String details="CPU Anteil "+(cpu<0?"unbekannt":cpu)+" GC ms kumuliert "+(gc.getCount()==0?"unbekannt":gc.getSum())
                    +"\n"+network.report(alerts)+"db1 Sicherungsalter 5 s / 10 s ms "+oldest+"\n"
                    +de.jadventure.world.movement.Timings.display(()->statistics()+"\n"+(cluster==null?"":cluster.targets()));
            String keys=worlds.levels().stream().map(Operations::key).collect(java.util.stream.Collectors.joining(" "));
            return new Monitor.Sample(now,target,policy.revision(),revision,keys,summary,details,alerts);
        }
    }

    /** Announce the interruption and drive a retryable final checkpoint from the service thread.
     * @param plan observed durable decision
     * @param now UTC milliseconds
     * @return true only after local completion and its durable acknowledgement
     * @throws IllegalStateException if the writer cannot confirm the checkpoint */
    public synchronized boolean service(Maintenance plan,long now) {
        if (!affected(plan)) return false;
        maintenance=plan;
        if (now<plan.due()) return false;
        if (secured) return true;
        stopping=true;
        var db=accounts.getDatabase();
        var target=operations.target();
        try (var lease=exclusive()) {
            movements.close();
            bookings.collect();
            checkpoints.collect(worlds,now);
            if (!operations.finishPending(bookings::recheck,now) || !bookings.empty() || checkpoints.pending()) throw busy();
            worlds.finish();
            for (var level:worlds.levels()) {
                // No simulation can resume once stopping is set. Only booked returns still need a landing.
                level.loop().settlePause();
                level.party().abortEncounter();
            }
            save();
            if (cluster!=null && accounts.getPassages().pending()) {
                // Relinquish only confirmed visits before checking the real local slot and safe return point.
                for (var hero:worlds.locations().keySet()) {
                    cancelActivities(hero);
                    worlds.leave(hero);
                }
                for (var trip:overdue()) accounts.getPassages().settle(trip,worlds.landing(trip),true,clock);
                if (accounts.getPassages().pending()) throw busy();
            }
            db.transaction(c->{
                if (plan.scope()==Maintenance.Scope.DEPLOYMENT) RecoveryInventory.settled(c);
                plan.record(c,target.activation(),installation,true);
                return null;
            });
            closeVisitors();
            secured=true;
            return true;
        } catch (java.sql.SQLException | RuntimeException failure) {
            try { db.transaction(c->{ plan.record(c,target.activation(),installation,false); return null; }); }
            catch (java.sql.SQLException unavailable) { failure.addSuppressed(unavailable); }
            throw new IllegalStateException("Wartungsstopp fehlgeschlagen. Aufnahme gesperrt.",failure);
        }
    }

    /** Perform a manual stop only outside the scheduled stop procedure.
     * @param token administrator session
     * @param confirmed explicit form confirmation
     * @throws IllegalStateException during maintenance or before confirmed storage
     * @throws IllegalArgumentException on missing confirmation
     * @throws SecurityException without current administrator authority
     */
    public synchronized void drain(String token,boolean confirmed) {
        try (var lease=exclusive()) {
            admin(token);
            if (!confirmed) throw new IllegalArgumentException("Stopp bestätigen.");
            requireEntry();
            bookings.collect();
            if (!bookings.empty()) throw new IllegalStateException("Buchungen offen.");
            worlds.finish();
            save();
            stopping=true;
            movements.close();
            closeVisitors();
        }
    }

    /** Withdraw transports only after all required writes succeeded. */
    private void closeVisitors() {
        for (var level:worlds.levels()) level.loop().close();
        worlds.locations().keySet().forEach(this::cancelActivities);
        bindings.values().forEach(Binding::discardWorldRelease);
        bindings.clear();
        offers.clear();
        for (var close:List.copyOf(sockets.values())) {
            try { close.run(); }
            catch (RuntimeException ignored) { /* Runtime shutdown also closes transports. */ }
        }
    }

    /** @param token browser credential
     * @return own form token, or empty for a missing or expired session */
    public synchronized String form(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.web && binding.until>clock.millis()?binding.form:"";
    }
}
