package org.jadv.server;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.Clock;
import org.jadv.protocol.Roster;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Play;
import static org.jadv.protocol.Wizard.*;
import de.jadventure.world.Party;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Single-process authority for web access and exclusive game control. */
@Singleton
final class Sessions {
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
    /** Time source shared with expiry checks. */
    private final Clock clock;
    /** Group authority shares the world and session lifetime. */
    final Groups groups;
    /** Live messages on this process only. */
    private final Chat chat;
    /** UTC deadline for the next cleanup. */
    private long auditAt;
    /** Local level authorities under the session monitor. */
    final Worlds worlds;
    /** Next scheduled checkpoint, in milliseconds. */
    private long checkpoint;
    /** First unsuccessful durability checkpoint, negative when healthy. */
    private volatile long failedSince = -1;
    /** Earliest retry time in UTC milliseconds. */
    private long retryAt;
    /** Live bindings by opaque credential. */
    private final Map<String,Binding> bindings = new HashMap<>();
    /** P63 permits twelve concurrent game logins, one owner and eleven offers. */
    private static final int MAX_OFFERS=11;
    /** Authenticated takeover offers referencing the exact prior session. */
    private final Map<String,Offer> offers = new HashMap<>();

    /**
     * @param accounts persistent repository
     */
    @Inject
    Sessions(Accounts accounts) {
        this(accounts, Clock.systemUTC());
    }

    /**
     * @param accounts persistent repository
     * @param clock controlled time for tests
     */
    Sessions(Accounts accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
        groups=new Groups(clock,Integer.parseInt(System.getenv().getOrDefault("JADV_GROUP_SIZE","6")));
        worlds=new Worlds(accounts,groups,clock,Integer.parseInt(System.getenv().getOrDefault("JADV_LEVEL_CAPACITY","1000")),
                Double.parseDouble(System.getenv().getOrDefault("JADV_FOLLOW_DISTANCE","2")));
        chat=new Chat(clock,groups,worlds::party,accounts.audit);
        worlds.message=chat::system;
        worlds.reward=chat::reward;
        checkpoint = clock.millis()+10_000;
    }

    /**
     * Non-secret administration view.
     * @param id session key, distinct from credential
     * @param user account key
     * @param web web or game
     * @param paused game waiting for reconnect
     */
    record View(UUID id, UUID user, boolean web, boolean paused) {}

    /**
     * Result of an authenticated request, never log the token.
     * @param token access credential or unconfirmed offer
     * @param offer confirmation still required
     * @param user account confirmed during admission, never sent on an offer
     */
    record Access(String token, boolean offer, Accounts.User user) {
        @Override public String toString() { return "Access[redacted]"; }
    }

    /**
     * @param session exact predecessor
     * @param until expiry in epoch milliseconds
     */
    private record Offer(UUID session, long until) {}

    /** State visible only while holding the service monitor. */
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
        /** Server-verified selection, retained across transfers. */
        UUID selected;
        /** Private offer for this character. */
        Dialogue.Menu menu;
        /** Present only while controlling a character. */
        boolean playing;
        /** Origin of the last successfully projected terrain, valid until the next transfer. */
        String windowLevel;
        /** Explicit rather than implicit special access. */
        boolean inspecting;
        /** Incomplete image, scoped to this activation. */
        java.io.ByteArrayOutputStream upload;
        /** Session-scoped data draft. */
        Studio studio;
        /** Revoke any partially received content as well. */
        void disable() { inspecting=false; upload=null; studio=null; }
        /** Menu hint only. Each privileged call still checks the account. */
        boolean wizard;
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

    /**
     * @param token authenticated game credential
     * @param op character lifecycle operation
     * @param command character fields without any owner supplied by the caller
     * @return the confirmed list with current selection
     */
    synchronized Roster roster(String token,String op,Roster command) {
        var account=user(token,false);
        UUID owner = account.id();
        var binding = bindings.get(token);
        binding.wizard=account.wizard();
        var heroes = accounts.heroes;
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
                worlds.load(accounts.level()).party().delete(owner,pending);
                groups.exit(pending);
                chat.forget(pending);
                if (pending.equals(binding.selected)) binding.selected=null;
            }
            case "roster" -> { /* read only */ }
            case "create" -> {
                if (binding.playing) throw new IllegalArgumentException("Zuerst die Welt verlassen.");
                org.jadv.protocol.Vocation.require(command.vocation());
                heroes.create(owner,command.name(),command.race(),command.vocation());
                accounts.possessions.invalidate();
            }
            case "select", "enter" -> {
                var hero = heroes.require(owner,command.selected());
                if (binding.playing && !hero.id().equals(binding.selected)) {
                    throw new IllegalArgumentException("Zuerst die Welt verlassen.");
                }
                if (op.equals("enter") && !binding.playing) {
                    boolean legacy=hero.vocation().isEmpty();
                    if (legacy) org.jadv.protocol.Vocation.require(command.vocation());
                    var chosen=legacy?new org.jadv.protocol.Hero(hero.id(),hero.name(),hero.race(),command.vocation()):hero;
                    if (!command.vocation().isEmpty() && !chosen.vocation().equals(command.vocation()))
                        throw new IllegalArgumentException("Klasse dauerhaft festgelegt");
                    var races=heroes.races();
                    var race=races.stream().filter(r -> r.id().equals(hero.race())).findFirst().orElseThrow();
                    UUID id = hero.id();
                    var roster=heroes.list(owner).stream().map(h->h.id().equals(id)?chosen:h).toList();
                    worlds.enter(chosen,race);
                    Roster admitted;
                    try {
                        var party=worlds.area(id).party();
                        admitted=new Roster("","",id,roster,races,party.level(),"",heroes.limit);
                        if (legacy) {
                            var skills=party.abilities(id);
                            heroes.adopt(owner,hero,chosen.vocation(),(state,path)->{
                                worlds.entryStats(id,skills,state);
                                Classes.train(party,id,state,path);
                                groups.enter(chosen);
                            });
                        } else groups.enter(chosen);
                    } catch (RuntimeException failure) {
                        groups.exit(id);
                        worlds.leave(id);
                        throw failure;
                    }
                    binding.selected=id;
                    binding.windowLevel=null;
                    binding.menu=null;
                    binding.playing=true;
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
            case "journey" -> {
                if (!binding.playing || !binding.selected.equals(command.selected()) || failedSince>=0 || binding.inspecting) throw new IllegalArgumentException("Reise nicht möglich.");
                var hero=heroes.require(owner,binding.selected);
                var race=heroes.races().stream().filter(r->r.id().equals(hero.race())).findFirst().orElseThrow();
                var source=worlds.area(binding.selected);
                try {
                    worlds.cross(hero,race,UUID.fromString(command.name()),command.race(),0);
                } catch (Journeys.Unconfirmed failure) {
                    resetAfterTravel(binding);
                    throw failure;
                }
                if (worlds.area(binding.selected)!=source) resetAfterTravel(binding);
            }
            case "leave" -> {
                if (binding.playing) {
                    if (!worlds.party(binding.selected).canLeave(binding.selected))
                        throw new IllegalArgumentException("Zehn Sekunden ohne weitere Kampfhandlung abwarten.");
                    binding.release.run();
                    groups.exit(binding.selected);
                    binding.playing=false;
                    binding.disable();
                    binding.stop=() -> {};
                    binding.release=() -> {};
                }
            }
            default -> throw new IllegalArgumentException("Unbekannte Figurenaktion.");
        }
        return new Roster("","",binding.selected,heroes.list(owner),heroes.races(),
                binding.playing?worlds.party(binding.selected).level():accounts.level(),"",heroes.limit);
    }

    /** Invalidate level-local actions and camera history.
     * @param binding session leaving the source level or waiting for its receipt */
    private void resetAfterTravel(Binding binding) {
        binding.windowLevel=null;
        binding.menu=null;
        cancelActivities(binding.selected);
    }

    /** End every outstanding local preparation.
     * @param id actor losing access to outstanding local interactions */
    private void cancelActivities(UUID id) {
        accounts.academy.trials.remove(id);
        accounts.talks.menus.remove(id);
        accounts.workshop.cancel(id);
        accounts.trades.tasks.remove(id);
        accounts.exchange.cancel(id);
    }

    /**
     * @param token administrator web credential
     * @return read-only display fields for the account panel
     */
    synchronized Map<UUID,List<String>> overview(String token) {
        admin(token);
        return accounts.heroes.overview();
    }

    /**
     * @param token current socket credential
     * @param updates projection cache of the requesting connection
     * @param request validated intention or frame request
     * @return current view for this binding only
     */
    Play play(String token,AccountPacket request,org.jadv.protocol.Updates updates) {
        var command = request.play() == null ? null : request.play().intention();
        boolean transfer = command != null && switch (command.op()) {
            case "take", "equip", "unequip" -> true;
            default -> false;
        };
        if (transfer && !transfers.tryAcquire()) throw new IllegalStateException("Inventar ausgelastet.");
        try {
            return project(token, request, updates);
        } finally {
            if (transfer) transfers.release();
        }
    }

    /** @param token authenticated account
     * @param request group action or poll
     * @return individual response */
    synchronized com.google.protobuf.Struct social(String token,com.google.protobuf.Struct request) {
        var binding=bindings.get(token);
        if (binding==null || binding.web || binding.until!=Long.MAX_VALUE || !binding.playing) throw expired();
        if (paused()) throw new IllegalStateException("Simulation pausiert.");
        UUID id=binding.selected;
        String action=text(request,"action");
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
        return chat.deliver(id,result);
    }

    /** @param token active account session
     * @param body personal tool query
     * @return approved data only for the selected character */
    com.google.protobuf.Struct belongings(String token,com.google.protobuf.Struct body) {
        if (!transfers.tryAcquire()) throw new IllegalStateException("Inventar ausgelastet.");
        try {
            synchronized (this) {
                user(token,false);
                var binding=bindings.get(token);
                if (!binding.playing) throw new IllegalStateException("Besitz gesperrt.");
                String action=text(body,"action");
                if (action.equals("market") && text(body,"mode").equals("receipt"))
                    return accounts.market.respond(binding.selected,"smith",body,clock.millis());
                if ((action.equals("workshop") || action.equals("occupation")) && text(body,"mode").equals("receipt"))
                    return accounts.workshop.receipt(binding.selected,body);
                if (failedSince>=0 || paused()) throw new IllegalStateException("Besitz gesperrt.");
                var current=worlds.party(binding.selected);
                if (action.equals("exchange")) {
                    accounts.exchange.sweep(clock.millis(),worlds::partners);
                    UUID other=null;
                    if (text(body,"mode").equals("invite")) {
                        other=groups.named(text(body,"name")).id();
                        if (!worlds.partners(binding.selected,other)) throw new IllegalArgumentException("Tausch nicht möglich");
                    }
                    return accounts.exchange.respond(binding.selected,other,body,clock.millis(),id->groups.require(id).name());
                }
                if (action.equals("journal")) {
                    try {
                        return accounts.talks.db.transaction(c->QuestBook.read(c,binding.selected,clock.millis(),
                                body.containsFields("page")?index(body,"page"):0));
                    } catch (java.sql.SQLException failure) { throw new IllegalStateException("Questbuch nicht verfügbar",failure); }
                }
                if (action.equals("mediate")) {
                    if (current.farmer(binding.selected)==null) throw new IllegalArgumentException("Vermittler aufsuchen");
                    try {
                        return accounts.talks.db.transaction(c->data("message",Justice.settle(c,binding.selected,
                                UUID.fromString(text(body,"id")),text(body,"mode"),clock.millis())));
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
                    if (java.util.Set.of("coins","potion").contains(text(body,"mode"))) {
                        var state=accounts.classes.read(binding.selected);
                        if (state!=null) {
                            accounts.classes.apply(current,binding.selected,state);
                            state.resize(current.abilities(binding.selected),groups.fighting(binding.selected));
                            accounts.possessions.strengths.put(binding.selected,state.stats().getFirst());
                        }
                    }
                    return result;
                }
                if (action.equals("farmer"))
                    return accounts.talks.respond(binding.selected,current.farmer(binding.selected),body,clock.millis(),
                            ()->Objectives.witnesses(binding.selected,groups,worlds));
                if (action.equals("occupation") && text(body,"mode").equals("cancel"))
                    return accounts.trades.respond(binding.selected,body,clock.millis());
                if (action.equals("workshop")) {
                    if (!text(body,"mode").equals("cancel") && !current.station(binding.selected)) throw new IllegalArgumentException("Schmiede aufsuchen");
                    return accounts.workshop.respond(binding.selected,body,clock.millis());
                }
                if (action.equals("occupation")) {
                    if (accounts.workshop.active.containsKey(binding.selected)) throw new IllegalArgumentException("Auftrag läuft");
                    if (!current.station(binding.selected)) throw new IllegalArgumentException("Schmiede aufsuchen");
                    return accounts.trades.respond(binding.selected,body,clock.millis());
                }
                if (action.equals("market")) {
                    if (!current.canSpeak(binding.selected) || !current.living(binding.selected) || groups.fighting(binding.selected))
                        throw new IllegalArgumentException("Beim Dorfschmied außerhalb des Kampfes handeln");
                    current.reveal(binding.selected);
                    return accounts.market.respond(binding.selected,"smith",body,clock.millis());
                }
                if (java.util.Set.of("trial","exercise","gearSave","gearApply").contains(action)) {
                    if (current.farmer(binding.selected)==null || groups.fighting(binding.selected))
                        throw new IllegalArgumentException("Ausbilder außerhalb des Kampfes aufsuchen");
                    return accounts.academy.respond(binding.selected,groups.require(binding.selected).vocation(),body,clock.millis());
                }
                if (action.equals("career") || action.equals("specialise") || action.equals("allocate")) {
                    var reply=accounts.classes.respond(binding.selected,groups.require(binding.selected).vocation(),body,
                            groups.fighting(binding.selected) || !current.living(binding.selected));
                    if (action.equals("allocate") || action.equals("specialise")) {
                        var state=accounts.classes.read(binding.selected);
                        accounts.classes.apply(current,binding.selected,state);
                        state.resize(current.abilities(binding.selected),false);
                        accounts.possessions.strengths.put(binding.selected,state.stats().getFirst());
                    }
                    return reply;
                }
                if (java.util.Set.of("loot","filter","collect").contains(action)) {
                    if (action.equals("collect") && !current.living(binding.selected))
                        throw new IllegalArgumentException("Erst wiederbeleben");
                    return accounts.rewards.respond(binding.selected,body,clock.millis());
                }
                if (action.equals("revive") || action.equals("decline")) {
                    UUID key=UUID.fromString(text(body,"choice"));
                    if (action.equals("decline")) current.abilities(binding.selected).life().decline(key);
                    else worlds.revive(binding.selected,key);
                }
                if (java.util.Set.of("battle","revive","decline").contains(action)) {
                    var after=worlds.party(binding.selected);
                    var view=after.battle(binding.selected,text(body,"reference"));
                    var lines=view.events().stream().map(row->org.jadv.protocol.Wizard.data("sequence",""+row.sequence(),"line",row.message())).toList();
                    var offers=after.choices(binding.selected).stream().map(o->data("key",o.id().toString(),
                            "label",o.title()+" · "+o.point().x()+" / "+o.point().y()+" · "+o.terms())).toList();
                    return org.jadv.protocol.Wizard.data("offers",offers,"status",view.status(),"target",view.target(),"reference",view.reference(),"lines",lines);
                }
                if (!current.living(binding.selected) && !java.util.Set.of("read","effects","skills").contains(action))
                    throw new IllegalArgumentException("Figur ist tot");
                if (java.util.Set.of("skills","cast").contains(text(body,"action")))
                    return accounts.skills.respond(worlds.party(binding.selected),binding.selected,body,clock.millis());
                return Belongings.respond(worlds.party(binding.selected),accounts.possessions,binding.selected,body,groups.fighting(binding.selected));
            }
        } finally {
            transfers.release();
        }
    }

    /** @param token active game connection
     * @param body request to inspect or use an offer
     * @return private confirmation after commit */
    synchronized com.google.protobuf.Struct dialogue(String token, com.google.protobuf.Struct body) {
        user(token,false);
        var binding=bindings.get(token);
        var prior=binding.menu;
        binding.menu=null;
        if (!binding.playing || failedSince>=0 || paused()) throw new IllegalStateException("Gespräch nicht möglich.");
        var current=worlds.party(binding.selected);
        if (!current.canSpeak(binding.selected)) throw new IllegalArgumentException("Näher zum Dorfschmied gehen.");
        current.reveal(binding.selected);
        var result=accounts.dialogue.interact(binding.selected,prior,body,clock.millis());
        binding.menu=result.menu();
        return result.body();
    }

    /** @param token game session
     * @param request player input
     * @param updates private projection
     * @return response within the simulation lock */
    private synchronized Play project(String token, AccountPacket request, org.jadv.protocol.Updates updates) {
        var binding = bindings.get(token);
        if (binding==null || binding.web || binding.until!=Long.MAX_VALUE) throw expired();
        if (!binding.playing) throw new IllegalArgumentException("Zuerst die Welt betreten.");
        var party=worlds.party(binding.selected);
        var tactics=worlds.area(binding.selected).tactics();
        String query=request.play()==null?null:request.play().query();
        if (query!=null && (!request.operation().equals("frame") || request.play().intention()!=null))
            throw new IllegalArgumentException("Nur Belegabfrage.");
        if ("play".equals(request.operation())) {
            if (paused()) throw new IllegalStateException("Simulation pausiert.");
            if (request.play()==null || request.play().intention()==null) throw new IllegalArgumentException("Eingabe fehlt.");
            if (failedSince >= 0 && java.util.Set.of("take","equip","unequip").contains(request.play().intention().op()))
                throw new IllegalStateException("Besitzänderungen gesperrt.");
            var revision = request.play().inventoryRevision();
            if (java.util.Set.of("move","take","stop").contains(request.play().intention().op())) tactics.cancel(binding.selected);
            party.command(binding.selected, request.play().intention(), revision == null ? -1 : revision);
        }
        var view=paused()?tactics.observation(binding.selected,party.view(binding.selected)):tactics.view(binding.selected);
        if (failedSince >= 0) {
            view = new org.jadv.protocol.Frame(view.revision(), view.actors(), view.ground(), view.types(),
                    view.inventory(), view.gait(), paused() ? "Simulation pausiert." : "Speicherung unterbrochen.",
                    view.replyId());
        }
        var centre=request.play()==null?null:request.play().camera();
        if (centre==null || !Frontier.ID.equals(party.level())) centre=party.locations().get(binding.selected).point();
        var window=Frontier.window(party.knowledge(binding.selected),centre);
        window=tactics.terrain(binding.selected,window);
        org.jadv.protocol.InventoryResult result = null;
        if (query != null) {
            var receipt = accounts.possessions.receipt(binding.selected, query);
            if (receipt != null && !receipt.order().action().equals("manage")) {
                var order = receipt.order();
                result = new org.jadv.protocol.InventoryResult(order.request(), order.action(), order.item(),
                        receipt.revision(), receipt.at(), receipt.message(), receipt.owned(), receipt.amounts());
            }
        }
        long current = accounts.possessions.revision(binding.selected);
        var frame=updates.send(view,party.step(),request.play()==null?0:request.play().base(),window)
                .inventory(current, null, result);
        binding.windowLevel=party.level();
        return frame;
    }

    /**
     * @param token new game credential
     * @return current roster if resuming a world, empty otherwise
     */
    synchronized Roster active(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.playing ? roster(token,"roster",Roster.EMPTY) : Roster.EMPTY;
    }

    /** @return whether the outage budget has expired */
    private boolean paused() {
        return failedSince >= 0 && clock.millis() - failedSince >= 30_000;
    }

    /** At most one coalesced checkpoint per character. Retry once per second during an outage. */
    synchronized void tick() {
        if (stopping) return;
        long now = clock.millis();
        try {
            if (failedSince >= 0) {
                if (paused()) accounts.possessions.pause(now);
                if (now >= retryAt) {
                    for (var id:worlds.locations().keySet()) worlds.party(id).reconcile();
                    expire();
                    save();
                    checkpoint = now + 10_000;
                    failedSince = -1;
                } else {
                    if (!paused()) worlds.tick(false);
                    return;
                }
            }
            worlds.tick(true);
            accounts.exchange.sweep(now,worlds::partners);
            for (var entry:java.util.List.copyOf(accounts.workshop.active.entrySet()))
                if (now>=entry.getValue().due()+30000 || !groups.connected(entry.getKey())
                        || !worlds.party(entry.getKey()).station(entry.getKey())) accounts.workshop.cancel(entry.getKey());
            accounts.academy.trials.entrySet().removeIf(t->now>=t.getValue().until || !groups.connected(t.getKey())
                    || worlds.party(t.getKey()).farmer(t.getKey())==null);
            accounts.talks.menus.entrySet().removeIf(t->now>=t.getValue().until() || !groups.connected(t.getKey())
                    || !t.getValue().speaker().equals(worlds.party(t.getKey()).farmer(t.getKey())));
            accounts.trades.tasks.entrySet().removeIf(t->now>=t.getValue().ready()+30000
                    || !groups.connected(t.getKey()) || !worlds.party(t.getKey()).station(t.getKey()));
            if (now >= checkpoint) {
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
    synchronized com.google.protobuf.Struct wizard(String token,com.google.protobuf.Struct body) {
        var account=user(token,false);
        var binding=bindings.get(token);
        if (failedSince >= 0) throw new IllegalStateException("Speicherung unterbrochen.");
        if (!account.wizard() || !binding.playing) {
            binding.disable();
            throw new IllegalArgumentException("Magierzugriff verweigert.");
        }
        var party=worlds.party(binding.selected);
        String action=org.jadv.protocol.Wizard.text(body,"action");
        if (action.equals("disable") || action.equals("enable")) {
            binding.disable();
            binding.inspecting=action.equals("enable");
            return org.jadv.protocol.Wizard.data("action",action,"level",party.level(),
                    "width",party.terrain().width(),"height",party.terrain().height());
        }
        if (!binding.inspecting) throw new IllegalArgumentException("Magiermodus ausgeschaltet.");
        if (action.equals("inspect") || action.equals("region")) return Inspector.read(party,action,body);
        if (!party.level().equals(accounts.level())) throw new IllegalArgumentException("Bearbeitung nur im Startgebiet.");
        if (action.equals("studio")) {
            if (binding.studio==null) {
                var draft=new Studio(account.id());
                Releases.respond(accounts.talks.db,draft,data("mode","reload"),clock.millis());
                binding.studio=draft;
            }
            return Releases.respond(accounts.talks.db,binding.studio,body,clock.millis());
        }
        if (action.equals("upload")) {
            if (binding.upload==null) binding.upload=new java.io.ByteArrayOutputStream();
            return accounts.textures.accept(binding.upload,body,account.id(),clock.millis());
        }
        if (action.equals("define")) {
            if (!text(body,"texture").isEmpty()) accounts.textures.content(text(body,"texture"));
            return party.terrain().define(body,v->accounts.possessions.define(v,account.id(),clock.millis())).wire();
        }
        if (action.equals("palette")) {
            var types=party.terrain().palette();
            int offset=index(body,"offset");
            return data("total",types.size(),"rows",types.stream().skip(offset).limit(64)
                    .map(org.jadv.protocol.Surface::wire).toList());
        }
        if (action.startsWith("edit")) return Editor.command(party,action,body,account.id(),accounts.possessions);
        var point=switch (action) {
            case "teleport","relocate","createItem","moveItem" -> new org.jadv.protocol.Point(number(body,"x"),number(body,"y"));
            default -> null;
        };
        String key=action.equals("createItem")?"":text(body,"key");
        String type=action.equals("createItem") || action.equals("changeItem")?text(body,"type"):"";
        String result=party.intervene(action,key,point,type,
                change->accounts.possessions.intervene(account.id(),clock.millis(),worlds.complete(change)));
        return data("action",action,"key",result);
    }

    /**
     * @param token current game credential
     * @return whether to offer the wizard window
     */
    synchronized boolean privileged(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.playing && binding.wizard;
    }

    /**
     * @param token current socket credential
     * @param request symbol and requested representation
     * @param updates most recently transmitted personal window
     * @return only the observed definition or its approved PNG
     */
    synchronized com.google.protobuf.Struct resource(String token,com.google.protobuf.Struct request,
                                                       org.jadv.protocol.Updates updates) {
        var binding=bindings.get(token);
        if (binding==null || !binding.playing || binding.until!=Long.MAX_VALUE) throw expired();
        int symbol=index(request,"symbol");
        var window=updates.terrain();
        boolean seen=window!=null && worlds.area(binding.selected).party().level().equals(binding.windowLevel)
                && window.cells().indexOf(symbol)>=0;
        if (!org.jadv.protocol.Surface.dynamic(symbol)
                || !seen && !(binding.inspecting && user(token,false).wizard()))
            throw new IllegalArgumentException("Gelände nicht verfügbar.");
        var surface=worlds.party(binding.selected).terrain().type((char)symbol);
        return switch (text(request,"action")) {
            case "definition" -> surface.wire();
            case "image" -> data("bytes",accounts.textures.content(surface.texture()));
            default -> throw new IllegalArgumentException("Unbekannte Ressource.");
        };
    }

    /** Saves the entire live instance in one transaction. */
    synchronized void save() { checkpoint(worlds.locations()); }

    /** @param locations active players to checkpoint in one transaction */
    private void checkpoint(Map<UUID,Party.Location> locations) {
        var terrain=new HashMap<UUID,Map<Integer,String>>();
        for (var id:locations.keySet()) terrain.put(id,worlds.party(id).knowledge(id).changes());
        locations.keySet().forEach(worlds::settle);
        var skills=new HashMap<UUID,de.jadventure.world.Abilities.State>();
        for (var id:locations.keySet()) skills.put(id,worlds.party(id).abilities(id).save(clock.millis(),false));
        accounts.positions.save(locations,terrain,skills);
        for (var id:locations.keySet()) worlds.party(id).knowledge(id).saved();
    }

    /** @param token authenticated administrator
     * @param level controlled instance
     * @param attempt exact attempt being aborted */
    synchronized void abort(String token,String level,UUID attempt) {
        admin(token);
        var party=worlds.load(level).party();
        if (attempt==null || !attempt.equals(party.attempt())) throw new IllegalArgumentException("Versuch geändert");
        party.abortEncounter();
    }

    /** @return whether public registration is open */
    synchronized boolean registrations() { return accounts.registrations(); }

    /**
     * @param name requested login
     * @param password first password
     */
    synchronized void register(String name, String password) {
        if (stopping) throw expired();
        if (!registrations()) throw new IllegalArgumentException("Registrierung geschlossen.");
        accounts.create(name,password,false,false,false);
    }

    /**
     * @param name login
     * @param password credential
     * @param web independent browser session
     * @return access or a short-lived takeover offer
     */
    Access login(String name, String password, boolean web) {
        if (stopping) throw expired();
        if (failedSince >= 0) throw new IllegalStateException("Speicherung unterbrochen.");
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
     * @return new binding or offer for the exact current game session
     */
    private synchronized Access admit(Accounts.Proof proof,boolean web) {
        if (failedSince >= 0) throw new IllegalStateException("Speicherung unterbrochen.");
        if (stopping) throw expired();
        expire();
        var user=accounts.confirm(proof);
        String token = Passwords.token();
        if (!web) {
            for (var current : bindings.values()) {
                if (!current.web && current.user.equals(user.id())) {
                    if (current.until==0) throw expired();
                    if (offers.values().stream().filter(o->o.session().equals(current.id)).limit(MAX_OFFERS).count()>=MAX_OFFERS)
                        throw busy();
                    offers.put(token,new Offer(current.id,clock.millis()+30_000));
                    return new Access(token,true,user);
                }
            }
        }
        var binding = new Binding(user.id(),web);
        if (web) binding.until = clock.millis()+1_800_000;
        bindings.put(token,binding);
        return new Access(token,false,user);
    }

    /** All information needed to reply without another database access.
     * @param token replacement credential
     * @param user active account
     * @param roster current selection when playing */
    record Handoff(String token,Accounts.User user,Roster roster) {
        /** Avoid exposing credentials in diagnostics. */
        @Override public String toString() { return "Handoff"; }
    }

    /** Resolve uncertain travel and complete all reads before changing ownership.
     * @param binding previous session
     * @return prepared response, still unpublished */
    private Handoff prepare(Binding binding) {
        var level=binding.playing?worlds.area(binding.selected).party().level():null;
        var user=accounts.get(binding.user);
        if (!user.active() || binding.playing && user.change()) throw expired();
        var roster=Roster.EMPTY;
        if (binding.playing) {
            var heroes=accounts.heroes;
            roster=new Roster("","",binding.selected,heroes.list(binding.user),heroes.races(),level,"",heroes.limit);
        }
        return new Handoff(Passwords.token(),user,roster);
    }

    /**
     * @param offer credential issued for one exact previous binding
     * @return activated game session and its ready response
     */
    synchronized Handoff take(String offer) {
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
        if (actor!=null) groups.enter(actor);
        offers.values().removeIf(o->o.session().equals(binding.id));
        bindings.remove(previous.getKey());
        binding.until = Long.MAX_VALUE;
        var replacement = new Binding(binding.user,false);
        replacement.selected = binding.selected;
        replacement.playing = binding.playing;
        replacement.wizard=next.user.wizard();
        replacement.stop = binding.stop;
        replacement.release = binding.release;
        bindings.put(next.token,replacement);
        return next;
    }

    /**
     * @param token pending offer or live session to cancel immediately
     */
    synchronized void logout(String token) {
        var pending=detach(token);
        if (pending!=null) release(pending);
    }

    /** @param token external credential
     * @return internal retry key or null for an already released session */
    private String detach(String token) {
        offers.remove(token);
        var removed=bindings.remove(token);
        if (removed==null) return null;
        offers.values().removeIf(offer->offer.session().equals(removed.id));
        String pending=Passwords.token();
        removed.until=0;
        removed.disable();
        bindings.put(pending,removed);
        return pending;
    }

    /** @param pending internal retry key for a revoked session */
    private void release(String pending) {
        var removed=bindings.get(pending);
        if (removed==null) return;
        removed.stop.run();
        if (removed.playing && !worlds.party(removed.selected).canLeave(removed.selected)) {
            groups.lost(removed.selected);
            return;
        }
        removed.release.run();
        if (removed.playing) groups.exit(removed.selected);
        bindings.remove(pending);
    }

    /**
     * @param token controlling game
     * @param stop movement cancellation
     * @param release figure removal
     */
    synchronized void attach(String token, Runnable stop, Runnable release) {
        user(token,false);
        var binding = bindings.get(token);
        binding.stop = stop;
        binding.release = release;
    }

    /** @param token connection that disappeared */
    synchronized void lost(String token) {
        offers.remove(token);
        var binding = bindings.get(token);
        if (binding == null || binding.web || binding.until != Long.MAX_VALUE) return;
        binding.deleting=null;
        binding.menu=null;
        binding.disable();
        binding.until = clock.millis()+30_000;
        if (binding.playing) groups.lost(binding.selected);
        binding.stop.run();
    }

    /**
     * @param token opaque prior game credential
     * @return activated game session and its ready response
     */
    synchronized Handoff resume(String token) {
        expire();
        var binding = bindings.get(token);
        if (binding == null || binding.web || binding.until == Long.MAX_VALUE || clock.millis()>=binding.until) throw expired();
        var next=prepare(binding);
        if (next.user.change() || clock.millis()>=binding.until) throw expired();
        bindings.remove(token);
        binding.until = Long.MAX_VALUE;
        if (binding.playing) groups.resume(binding.selected);
        binding.wizard=next.user.wizard();
        bindings.put(next.token,binding);
        return next;
    }

    /** Removes expired entries even when no further request is received. */
    synchronized void expire() {
        long now = clock.millis();
        offers.values().removeIf(offer -> offer.until() <= now);
        groups.expire();
        chat.expire();
        if (now>=auditAt) {
            auditAt=now+3_600_000;
            try { accounts.audit.purge(now); accounts.evidence.purge(now); }
            catch (java.sql.SQLException failed) {
                auditAt=now+60_000;
                System.err.println("Chatbereinigung fehlgeschlagen.");
            }
        }
        for (var entry:List.copyOf(bindings.entrySet())) {
            var binding=entry.getValue();
            if (binding.until>now) continue;
            if (binding.playing && worlds.party(binding.selected).retained(binding.selected)) continue;
            if (binding.playing) {
                binding.stop.run();
                binding.release.run();
                if (binding.until==0) groups.exit(binding.selected);
                bindings.remove(entry.getKey());
            } else logout(entry.getKey());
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
     * @param token session credential
     * @param web required channel
     * @return current account including mandatory change status
     */
    synchronized Accounts.User current(String token, boolean web) {
        if (!bindings.containsKey(token)) throw expired();
        expire();
        var binding = bindings.get(token);
        if (binding == null || binding.web != web || (!web && binding.until != Long.MAX_VALUE)) throw expired();
        if (web) binding.until = clock.millis()+1_800_000;
        var user = accounts.get(binding.user);
        if (!user.active()) throw expired();
        return user;
    }

    /**
     * @param token credential
     * @param web required channel
     * @return unrestricted active account
     */
    synchronized Accounts.User user(String token, boolean web) {
        var user = current(token,web);
        if (user.change()) throw new SecurityException("Zuerst Passwort ändern.");
        return user;
    }

    /**
     * @param token live session
     * @param web required channel
     * @param old previous password
     * @param next replacement
     * @return committed account state without a second lookup
     */
    synchronized Accounts.User password(String token, boolean web, String old, String next) {
        var user=current(token,web);
        UUID id=user.id();
        accounts.password(id,Objects.requireNonNull(old),next);
        var keep = bindings.get(token);
        offers.values().removeIf(o -> o.session().equals(keep.id));
        afterPassword(id,keep);
        return new Accounts.User(id,user.login(),false,user.active(),user.admin(),user.wizard());
    }

    /** @param token web administrator credential */
    private void admin(String token) {
        if (!user(token,true).admin()) throw new SecurityException("Administrator erforderlich.");
    }

    /**
     * @param token administrator credential
     * @return accounts without password data
     */
    synchronized List<Accounts.User> users(String token) {
        admin(token);
        return accounts.list();
    }

    /**
     * @param token administrator credential
     * @return current sessions without credentials
     */
    synchronized List<View> list(String token) {
        admin(token);
        return bindings.values().stream().map(b -> new View(b.id,b.user,b.web,
                !b.web && b.until != Long.MAX_VALUE)).toList();
    }

    /** @param token current web session
     * @param form submitted operator fields
     * @return receipt for the active administrator */
    synchronized String reviewReward(String token,Map<String,String> form) {
        admin(token);
        if (failedSince>=0 || stopping) throw new IllegalStateException("Speicherung gesperrt");
        try { return accounts.evidence.review(bindings.get(token).user,form,clock.millis()); }
        catch (java.sql.SQLException failure) { throw new IllegalStateException("Beleg unbestätigt",failure); }
    }

    /**
     * @param token administrator browser session
     * @param purpose explicit reason
     * @param start inclusive UTC milliseconds
     * @param end exclusive UTC milliseconds
     * @return operator-only records
     * @throws java.sql.SQLException on failed recording */
    synchronized List<ChatAudit.Entry> chatRecords(String token,String purpose,long start,long end) throws java.sql.SQLException {
        return chatRecords(token,purpose,start,end,"");
    }

    /** @param token browser session
     * @param purpose audit purpose
     * @param start inclusive time
     * @param end exclusive time
     * @param cursor last entry on the previous page
     * @return newly authorized page
     * @throws java.sql.SQLException on storage failure */
    synchronized List<ChatAudit.Entry> chatRecords(String token,String purpose,long start,long end,String cursor)
            throws java.sql.SQLException {
        admin(token);
        return accounts.audit.inspect(bindings.get(token).user,purpose,start,end,clock.millis(),cursor);
    }

    /**
     * @param token administrator credential
     * @param id session to revoke
     */
    synchronized void end(String token, UUID id) {
        admin(token);
        revoke(b -> b.id.equals(id));
    }

    /**
     * @param token administrator credential
     * @param enabled self-service registration setting
     */
    synchronized void registrations(String token, boolean enabled) {
        admin(token);
        accounts.registrations(enabled);
    }

    /**
     * @param token administrator credential
     * @param name new login
     * @return password to display once
     */
    synchronized String create(String token, String name) {
        admin(token);
        String secret = Passwords.token();
        accounts.create(name,secret,true,false,false);
        return secret;
    }

    /**
     * @param token administrator credential
     * @param id target account
     * @return password to display once
     */
    synchronized String reset(String token, UUID id) {
        admin(token);
        String secret = Passwords.token();
        accounts.password(id,null,secret);
        afterPassword(id,null);
        return secret;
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
    synchronized void flags(String token, UUID id, boolean active, boolean administrator, boolean wizard) {
        admin(token);
        accounts.flags(id,active,administrator,wizard);
        bindings.values().stream().filter(b->b.user.equals(id)).forEach(b->{
            b.wizard=wizard;
            if (!wizard) b.disable();
        });
        if (!active) revoke(b -> b.user.equals(id));
    }

    /** Live game transports, including those still at login. */
    private final Map<String,Runnable> sockets=new HashMap<>();
    /** Wall time processing each scheduled update, including lock contention. */
    private final de.jadventure.world.Timings steps=new de.jadventure.world.Timings();
    /** Interval between starts, including scheduler delay. */
    private final de.jadventure.world.Timings intervals=new de.jadventure.world.Timings();
    /** Previous scheduled invocation on the single simulation thread. */
    private long previous;
    /** Total exchanges and binary payload bytes in each direction. */
    private long requests,incoming,outgoing;
    /** Set only after the final transaction succeeds. */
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

    /** Runs one scheduled step, including expired session cleanup. */
    void update() {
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
    synchronized boolean opened(String id,Runnable close) {
        if (stopping) return false;
        sockets.put(id,close);
        return true;
    }

    /** @param id disconnected transport */
    synchronized void closed(String id) { sockets.remove(id); }

    /**
     * @param input request size
     * @param output reply size
     */
    synchronized void traffic(int input,int output) {
        requests++;
        incoming+=input;
        outgoing+=output;
    }

    /**
     * @param token administrator session
     * @return aggregate account server snapshot
     */
    synchronized String report(String token) {
        admin(token);
        var heap=Runtime.getRuntime();
        return "Verbindungen "+sockets.size()+" Spieler "
                +bindings.values().stream().filter(b->b.playing && b.until==Long.MAX_VALUE).count()
                +" Pausiert "+bindings.values().stream().filter(b->b.playing && b.until!=Long.MAX_VALUE).count()
                +" Magier "+bindings.values().stream().filter(b->b.inspecting).count()+"\n"
                +worlds.report()
                +"Anfragen "+requests+" Eingangsbytes "+incoming+" Ausgangsbytes "+outgoing+"\n"
                +"Speicherrückstand ms "+(failedSince < 0 ? 0 : clock.millis()-failedSince)+" Pause "+paused()+"\n"
                +"Inventaraufträge "+pendingTransfers()+" Maximum 32\n"
                +"Anmeldungen "+(CHECKS-checks.availablePermits())+" Maximum "+CHECKS
                +" Wartende "+checks.getQueueLength()+"\n"
                +"Heapbytes "+(heap.totalMemory()-heap.freeMemory())+" Limit "+heap.maxMemory()+"\n"
                +steps.report("Schritte")+intervals.report("Abstand")+accounts.possessions.events.report()+accounts.report();
    }

    /**
     * @param token administrator session
     * @param confirmed explicit form confirmation
     */
    synchronized void drain(String token,boolean confirmed) {
        admin(token);
        if (!confirmed) throw new IllegalArgumentException("Stopp bestätigen.");
        worlds.finish();
        save();
        stopping=true;
        worlds.locations().keySet().forEach(this::cancelActivities);
        bindings.clear();
        offers.clear();
        for (var close:List.copyOf(sockets.values())) {
            try { close.run(); }
            catch (RuntimeException ignored) { /* Runtime shutdown also closes transports. */ }
        }
    }

    /** @param token browser credential
     * @return own form token, or empty for a missing or expired session */
    synchronized String form(String token) {
        var binding=bindings.get(token);
        return binding!=null && binding.web && binding.until>clock.millis()?binding.form:"";
    }
}
