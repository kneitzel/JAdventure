package org.jadv.server;

import de.jadventure.world.Custody;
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

/** One instance per released local level. All calls run under the session monitor. */
final class Worlds {
    /** Confirmed reward dispatch. */
    java.util.function.BiConsumer<UUID,String> reward=(id,text)->{};

    /** Committed victories awaiting live stat refresh and individual notifications. */
    private final java.util.Map<UUID,java.util.ArrayDeque<Rewards.Share>> delivery=new java.util.HashMap<>();

    /** @param area loaded simulation
     * @param now real time */
    private void publish(Area area,long now) {
        var party=area.party;
        while (party.practice()!=null) {
            var point=party.practice();
            try {
                var state=accounts.talks.db.transaction(c->Progress.read(c,point.actor())==null?null:
                        Progress.award(c,point.actor(),point.cause(),new Progress.Grant(0,Progress.DEFAULT,point.skill(),point.limit())).state());
                if (state!=null && active.containsKey(point.actor())) active.get(point.actor()).party.mastery(point.actor(),state.practice());
            } catch (java.sql.SQLException failure) { throw new IllegalStateException("Lernpunkt nicht gesichert",failure); }
            party.learned();
        }
        while (party.offence()!=null) {
            try { accounts.talks.db.transaction(c->Justice.report(c,party.offence())); }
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

    /** @param id actor awaiting a death checkpoint */
    void settle(UUID id) {
        var current=area(id);
        var book=current.party.abilities(id);
        if (book.life().phase()!=de.jadventure.world.Revival.Phase.DYING) return;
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
     * @param target reserved destination */
    private record Transfer(UUID id,UUID request,Area origin,Area target) {}
    /** Present only after both the booking response and the immediate receipt lookup failed. */
    private Transfer uncertain;
    /** Throttle probes from all callers while the two instances are reserved. */
    private long nextProbe;

    /** Resolve the reservation before releasing either side for use. A failed read leaves it intact. */
    private void resolveTransfer() {
        var trip=uncertain;
        if (trip==null) return;
        long now=clock.millis();
        if (now<nextProbe) throw new Journeys.Unconfirmed(null);
        nextProbe=now+1000;
        Journeys.Result receipt;
        try { receipt=accounts.journeys.prior(trip.id,trip.request); }
        catch (IllegalStateException unavailable) { throw new Journeys.Unconfirmed(unavailable); }
        if (receipt==null) trip.target.party.detach(trip.id);
        else arrive(trip);
        uncertain=null;
    }

    /** Common road linking the two initial maps. */
    static final Point ROAD=new Point(17.5,15);
    /** @param party current simulation
     * @param tactics level-local routes and signals
     * @param boss loot bound when the level was loaded */
    record Area(Party party,Tactics tactics,Loot.Table boss) {}
    /** Connected or session-reserved actors. */
    private final Map<UUID,Area> active=new HashMap<>();
    /** Loaded levels by released definition. */
    private final Map<String,Area> areas=new HashMap<>();
    /** First instant without active users or encounters. */
    private final Map<String,Long> idle=new HashMap<>();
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
    /** Continuous event time across level unloads. */
    private long step;

    /** @param accounts server data
     * @param groups group controller
     * @param clock active server clock
     * @param capacity admitted actors per level
     * @param gap following distance */
    Worlds(Accounts accounts,Groups groups,Clock clock,int capacity,double gap) {
        this.accounts=accounts;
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
        if (closed) { locked.add(level); idle.remove(level); }
        else locked.remove(level);
    }

    /** @param change original realm intervention
     * @return complete ledger including distant floor items */
    de.jadventure.world.Intervention complete(de.jadventure.world.Intervention change) {
        if (change.next()==null) return change;
        var store=new LocalStore(accounts.possessions,accounts.level(),true);
        store.load();
        return new de.jadventure.world.Intervention(change.action(),change.key(),change.before(),change.after(),
                change.previous(),change.type(),store.combine(change.next()));
    }

    /** @param key stable level
     * @return existing instance or new simulation from its definition */
    Area load(String key) {
        resolveTransfer();
        if (!Set.of(Frontier.ID,"drachenwiese").contains(key)) throw new IllegalArgumentException("Unbekanntes Gebiet.");
        return areas.computeIfAbsent(key,level->{
            var store=new LocalStore(accounts.possessions,level,accounts.level().equals(level));
            Party party=level.equals(Frontier.ID)?new Party(clock,store,level,Frontier.create(),ROAD,
                    new Point(120,12),new Point(160.5,15.5)):new Party(clock,store);
            party.participation(groups::identity,Boolean.parseBoolean(System.getenv("JADV_OPEN_DRAGON_LOOT")));
            party.boss(Frontier.ID.equals(level) && Boolean.parseBoolean(System.getenv("JADV_FRONTIER_BOSS")));
            party.cleanser((id,magic,apply)->accounts.possessions.effects(id,clock.millis()).dispel(magic,apply));
            party.rules(p->Math.hypot(p.x()-ROAD.x(),p.y()-ROAD.y())<=1,groups::allies,false,groups::combat);
            idle.put(level,clock.millis());
            return new Area(party,new Tactics(groups,clock,party,accounts.possessions,gap,this::instance),Releases.boss(accounts.talks.db));
        });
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

    /** @param id verified active character
     * @return controlling instance */
    Area area(UUID id) {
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

    /** @param level verified destination
     * @return available instance */
    private Area admit(String level) {
        if (locked.contains(level)) throw new IllegalArgumentException("Gebiet gesperrt.");
        var target=load(level);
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
    void enter(Hero hero,Race race) {
        var saved=accounts.positions.load(hero.id());
        String key=accounts.level();
        if (saved!=null && !key.equals(saved.level()) && Set.of(Frontier.ID,"drachenwiese").contains(saved.level())
                && accounts.journeys.visited(hero.id(),saved.level())) key=saved.level();
        var area=admit(key);
        var skills=accounts.skills.load(hero.id(),clock.millis());
        var growth=hero.vocation().isEmpty()?null:accounts.classes.read(hero.id());
        var path=growth==null?null:accounts.classes.learned(hero.id());
        if (growth!=null) growth.resize(skills,false);
        boolean fallen=skills.amount("Leben")==0;
        area.party.enter(hero,race,fallen?null:saved,accounts.positions.memory(hero.id(),key));
        try {
            area.party.abilities(hero.id(),skills);
            if (growth!=null) {
                Classes.train(area.party,hero.id(),growth,path);
                accounts.possessions.strengths.put(hero.id(),growth.stats().getFirst());
            }
            active.put(hero.id(),area);
            if (fallen) revive(hero.id(),skills.life().saved().death());
        } catch (RuntimeException failure) {
            active.remove(hero.id());
            accounts.possessions.strengths.remove(hero.id());
            area.party.detach(hero.id());
            vacant(area);
            throw failure;
        }
        idle.remove(key);
    }

    /** @param id authenticated character
     * @return current level and position */
    Party.Location location(UUID id) {
        var world=area(id).party;
        return new Party.Location(world.level(),world.point(id));
    }

    /** @return combined checkpoint with exactly one position per actor */
    Map<UUID,Party.Location> locations() {
        var result=new HashMap<UUID,Party.Location>();
        active.keySet().forEach(id->result.put(id,location(id)));
        return result;
    }

    /** @param source previous instance */
    private void vacant(Area source) {
        String key=source.party.level();
        if (eligible(source)) idle.put(key,clock.millis());
        else idle.remove(key);
    }

    /** @param area loaded instance
     * @return whether the full idle interval may run */
    private boolean eligible(Area area) {
        var party=area.party;
        return party.practice()==null && party.offence()==null && party.victory()==null
                && party.population()==0 && !party.sealed() && !locked.contains(party.level());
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
        current.tactics.cancel(id);
        current.party.leave(id);
        accounts.possessions.strengths.remove(id);
        vacant(current);
    }

    /** @param hero authenticated actor
     * @param race verified actor dimensions
     * @param request original intention
     * @param source client-observed source
     * @param fare server-defined fee
     * @return immutable original trip result */
    Journeys.Result cross(Hero hero,Race race,UUID request,String source,long fare) {
        resolveTransfer();
        UUID id=hero.id();
        var previous=accounts.journeys.prior(id,request);
        if (previous!=null) {
            if (!previous.from().equals(source) || previous.fare()!=fare) throw new IllegalArgumentException("Abweichende Reise.");
            return previous;
        }
        var origin=area(id);
        var position=location(id);
        if (!origin.party.living(id) || !position.level().equals(source) || origin.party.sealed() || locked.contains(source) || groups.fighting(id)
                || Math.hypot(position.point().x()-ROAD.x(),position.point().y()-ROAD.y())>2)
            throw new IllegalArgumentException("Zum Übergang bei 17,5 / 15 gehen und Kampf beenden.");
        String key=Frontier.ID.equals(source)?"drachenwiese":Frontier.ID;
        var target=admit(key);
        var memory=accounts.positions.memory(id,key);
        var known=origin.party.knowledge(id);
        accounts.positions.save(Map.of(id,position),Map.of(id,known.changes()));
        known.saved();
        // Preflight under the session monitor. Only the source can receive actions until commit.
        target.party.enter(hero,race,new Party.Location(key,ROAD),memory);
        var trip=new Transfer(id,request,origin,target);
        Journeys.Result result;
        try {
            if (!hero.vocation().isEmpty()) accounts.classes.apply(target.party,id,accounts.classes.read(id));
            var next=new Party.Location(key,target.party.point(id));
            result=accounts.journeys.book(id,request,source,next,fare,clock.millis());
        } catch (Journeys.Unconfirmed failure) {
            uncertain=trip;
            nextProbe=clock.millis()+1000;
            throw failure;
        } catch (RuntimeException failed) {
            target.party.detach(id);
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
        origin.tactics.cancel(id);
        origin.party.abandon(id);
        origin.party.detach(id);
        accounts.possessions.travel(id);
        active.put(id,target);
        idle.remove(target.party.level());
        vacant(origin);
    }

    /** @param durable whether scheduled writes are available */
    void tick(boolean durable) {
        if (!durable && uncertain!=null) return;
        resolveTransfer();
        long now=clock.millis();
        accounts.possessions.effects(now,Set.copyOf(active.keySet()));
        for (var area:List.copyOf(areas.values())) {
            String key=area.party.level();
            if (eligible(area)) {
                if (durable && now-idle.computeIfAbsent(key,k->now)>=60_000) {
                    areas.remove(key);
                    idle.remove(key);
                    continue;
                }
            } else idle.remove(key);
            area.party.tick(durable,area.tactics::step);
            if (durable) publish(area,now);
        }
        if (durable) active.keySet().forEach(this::settle);
        active.forEach((id,area)->accounts.skills.step(area.party,id,now,durable,groups.fighting(id)));
        if (durable) accounts.possessions.events.advance(++step);
    }

    /** @return process statistics without loading a new level */
    String report() {
        return "Effekte "+active.keySet().stream().mapToInt(id->accounts.possessions.visible(id).size()).sum()
                +" Gruppenposition "+active.keySet().stream().filter(id->accounts.possessions.grant(id,"group.position")).count()+"\n"
                +"Instanzen "+areas.size()+" Welt "+accounts.level()+" Bereiche "+
                areas.values().stream().mapToInt(a->a.party.terrain().resident()).sum()+"\n"+
                areas.values().stream().map(a->a.party.report()).collect(java.util.stream.Collectors.joining("\n"));
    }

    /** One shared transaction ledger with locally projected ground, stock and scenery. */
    private static final class LocalStore implements Party.Store {
        /** Persistent inventory authority. */
        private final Possessions repo;
        /** Ground namespace. */
        private final String level;
        /** Original realm owns historical spawn sites, edits and untagged placements. */
        private final boolean original;
        /** Last projected complete state. */
        private ItemStock full;
        /** Cached local subset. */
        private ItemStock local;
        /** Owners whose effective strength can change without a new inventory revision. */
        private final Set<String> timedGear=new java.util.HashSet<>();

        /** @param repo ledger
         * @param level stable key
         * @param original whether legacy stock belongs here */
        LocalStore(Possessions repo,String level,boolean original) {
            this.repo=repo;
            this.level=level;
            this.original=original;
        }

        /** @param item any ledger entry
         * @return owned piece or local ground */
        private boolean here(ItemInstance item) {
            var floor=Custody.floor(item);
            return item.owner()!=null || (floor==null?original:level.equals(floor.level()));
        }

        @Override public ItemStock load() { return reconcile(null); }

        @Override public ItemStock reconcile(ItemStock stock) {
            var current=repo.reconcile(stock);
            if (current!=full) {
                var pieces=new HashMap<>(current.pieces());
                pieces.values().removeIf(item->!here(item));
                local=new ItemStock(original?current.spawns():Map.of(),pieces,original?current.vacant():Map.of());
                timedGear.clear();
                for (var item:pieces.values()) if (item.equipped() && item.craft()!=null
                        && (item.craft().deadline()!=0 || item.craft().enhancements().values().stream().anyMatch(e->e.expires()!=0)))
                    timedGear.add(item.owner());
                full=current;
            }
            return local;
        }

        /** @param next proposed local state
         * @return whole ledger including untouched distant placements */
        private ItemStock combine(ItemStock next) {
            if (repo.reconcile(full)!=full) throw new IllegalArgumentException("Bestand veraltet.");
            var pieces=new HashMap<>(full.pieces());
            pieces.values().removeIf(this::here);
            next.pieces().forEach((id,item)->{
                if (!here(item) || pieces.putIfAbsent(id,item)!=null) throw new IllegalArgumentException("Ungültiger Ort.");
            });
            return new ItemStock(original?next.spawns():full.spawns(),pieces,original?next.vacant():full.vacant());
        }

        @Override public boolean commit(ItemStock next,UUID owner,String request) {
            return repo.commit(combine(next),owner,request);
        }
        @Override public void delete(UUID owner,UUID id,ItemStock next) { repo.delete(owner,id,combine(next)); }
        @Override public Party.Receipt prior(Party.Order order) { return repo.prior(order); }
        @Override public boolean transfer(ItemStock next,Party.Order order,long now,String notice) {
            return repo.transfer(combine(next),order,now,notice);
        }
        @Override public Integer stableStrength(ItemStock stock,UUID owner) {
            return stock!=local || timedGear.contains(owner.toString())?null:repo.strengths.getOrDefault(owner,10);
        }
        @Override public Packing.Limits limits(ItemStock stock,String owner) { return repo.limits(stock,owner); }
        @Override public ItemStock bind(ItemStock next,Command cmd) { return repo.bind(next,cmd); }
        @Override public void departed(UUID id) { repo.departed(id); }
        @Override public int vision(UUID id,int base) { return repo.vision(id,base); }
        @Override public List<Point> residents() { return original?repo.residents():List.of(); }
        @Override public boolean smith() { return "drachenwiese".equals(level); }
        @Override public List<Surface> surfaces() { return original?repo.surfaces():List.of(); }
        @Override public List<Editions.Revision> revisions() { return original?repo.revisions():List.of(); }
        @Override public Point patrolHome() { return original?repo.patrolHome():null; }
    }
}
