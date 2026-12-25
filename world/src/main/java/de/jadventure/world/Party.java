package de.jadventure.world;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Command;
import org.jadv.protocol.Game;
import org.jadv.protocol.Terrain;
import java.time.Clock;
import java.util.HashSet;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Point;
import org.jadv.protocol.Race;

/** Account world, serialised by the session authority. Players share space freely. */
public final class Party {
    /** Per-enemy ledgers. */
    private final Map<Npc,Participation> attempts=new LinkedHashMap<>();
    /** Server group identity, independent of formation and visibility. */
    private java.util.function.Function<UUID,UUID> team=id->null;
    /** World boss exception for this placement. */
    private boolean openLoot;
    /** Results waiting for durable confirmation. */
    private final java.util.Deque<Participation.Victory> victories=new java.util.ArrayDeque<>();
    /** Corpse expiration steps. */
    private final Map<Npc,Long> respawns=new LinkedHashMap<>();

    /** @param teams trusted identity
     * @param open explicitly open dragon loot */
    public void participation(java.util.function.Function<UUID,UUID> teams,boolean open) {
        team=teams;
        openLoot=open;
    }

    /** @param id admitted member
     * @param group actual group at admission */
    public void joined(UUID id,UUID group) {
        attempts.values().forEach(p->p.member(ticks,id,group));
    }

    /** @param id verified voluntary flight or successful departure */
    public void abandon(UUID id) { attempts.values().forEach(p->p.abandon(id)); }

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
            var ledger=new Participation(key==patrol && attempt()!=null?attempt():UUID.randomUUID(),key==patrol && openLoot);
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

    /** At most one effective use per actor, family and simulation step. */
    private void practiceCredits() {
        var seen=new java.util.HashSet<UUID>();
        for (var credit:credits) if (credit.amount()>0 && credit.source() instanceof Walker w && w.hero!=null) {
            var school=w.training;
            int opponent=credit.kind().equals("damage") && credit.target() instanceof Npc npc
                    ? Math.max(1,npc.training.level)
                    : attempts.entrySet().stream().filter(e->e.getValue().involved(credit.target().responsible().hero)
                            || e.getKey().threat.amount(credit.target())>0)
                    .mapToInt(e->Math.max(1,e.getKey().training.level)).max().orElse(0);
            if (opponent==0) continue;
            int limit=Math.min(100,opponent*2+10);
            String skill;
            if (school.job.equals("MAGE") && credit.kind().equals("damage") && credit.type().equals("fire")
                    && school.mage.fire<limit) skill="Feuer";
            else if ((school.job.equals("PRIEST") || school.job.equals("PALADIN"))
                    && credit.kind().equals("heal") && school.priest.healing<limit) skill="Heilkunst";
            else continue;
            if (seen.add(w.hero)) learning.addLast(new Practice(w.hero,UUID.randomUUID(),skill,limit));
        }
    }

    /** Record successful hostile acts before simultaneous support. */
    private void participation() {
        for (var credit:credits) if (credit.amount()>0 && credit.kind().equals("damage")
                && credit.target() instanceof Npc npc && (npc==patrol || npc==smith)) {
            var offender=credit.source().responsible();
            if (offender.hero!=null) hostile(npc,offender,"damage",credit.amount());
        }
        for (var credit:credits) if (credit.amount()>0 && !credit.kind().equals("damage")) {
            UUID actor=credit.source().responsible().hero;
            UUID helped=credit.target().responsible().hero;
            if (actor!=null) attempts.forEach((npc,ledger)->{
                if (ledger.involved(helped) || npc.threat.amount(credit.target())>0) {
                    ledger.credit(ticks,actor,team.apply(actor),credit.kind(),credit.amount(),false);
                    if (npc==patrol && walkers.containsKey(actor) && ledger.involved(actor))
                        encounter.support(actor,ledger.identity());
                }
            });
        }
        practiceCredits();
        for (var w:walkers.values()) if (!w.alive()) attempts.values().forEach(p->p.death(w.hero));
    }

    /** Credit a confirmed attack and identify its owner independently of combat target eligibility.
     * @param npc attacked resident
     * @param offender responsible character
     * @param kind successful hostile action
     * @param amount effective contribution */
    private void hostile(Npc npc,Body offender,String kind,long amount) {
        var history=trial(npc);
        var id=offender.hero;
        history.credit(ticks,id,team.apply(id),kind,amount,true);
        if (npc!=smith) return;
        int seen=0;
        for (var witness:residents) if (witness.alive() && !(witness instanceof Spells.Spirit)
                && (witness==smith || appearance(witness,smith))
                && detail(witness,offender)==Sight.Detail.IDENTITY) seen++;
        if (history.reportAttack(id,seen))
            offences.addLast(new Offence(id,"smith","attack",history.identity(),clock.millis(),seen,true,false));
    }

    /** Publish only after the encounter decision has had a chance to reset the attempt. */
    private void finishDefeated() {
        for (var npc:List.copyOf(attempts.keySet())) if (!npc.alive()) {
            if (npc==patrol && encounter.status()!=Encounter.Status.WON) continue;
            victories.addLast(attempts.remove(npc).finish(npc==patrol?"dragon":"smith"));
            respawns.put(npc,ticks+(npc==patrol?3600:600));
            npc.actions.cancel();
            npc.path.clear();
            alerted.remove(npc);
        }
    }

    /** Never restore a blocking enemy on top of a resident. */
    private void respawn() {
        for (var npc:List.copyOf(respawns.keySet())) {
            if (ticks<respawns.get(npc)) continue;
            if (npc==patrol) {
                if (walkers.values().stream().anyMatch(w->w.alive() && Navigation.distance(w.position,patrol.home())<w.radius+patrol.radius)) continue;
                restoreBoss();
                boss(lockBoss);
            } else {
                clearHostile(npc);
                npc.position=npc.before=npc.threat.home();
                npc.threat.anchor(npc.position);
                npc.book=new Abilities(10,10,10,10);
                inhabitants.put(npc,npc.position);
                walkers.values().forEach(w->w.eyes.forget(npc));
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
        var book=w.book;
        var action=switch (w.actions.phase()) {
            case FREE -> w.gestureUntil>ticks?"Geste":"Bereit";
            case WINDUP -> "Ausholen";
            case APPROACH -> "Annähern";
            case RECOVERY -> "Erholung";
            case SWITCH -> "Wechsel";
        };
        long phase=Math.max(w.actions.remaining(ticks),Math.max(0,w.gestureUntil-ticks));
        String status=(!w.alive()?"Gefallen":w.power<10000?"Schwäche · 80 %":retained(id)?"Im Kampf":"Friedlich")+" · "+action+" "+phase*50+" ms · Waffe "+
                w.actions.interval(ticks)*50+" ms\nLeben "+book.amount("Leben")/1000+" / "+book.maximum("Leben")/1000+
                " · "+book.primary()+" "+book.available(book.primary())/1000+" · Ausdauer "+book.available("Ausdauer")/1000+
                (book.pending()==null?"":"\nVorbereitung · "+book.pending().grant().name());
        String detail="";
        var selected=w.selection(reference);
        var target=selected==null?null:selected.body;
        if (target instanceof Npc npc) detail=target.name+" · Leben "+target.book.amount("Leben")/1000+
                " · Bedrohung "+npc.threat.amount(w)/Damage.ONE;
        if (target instanceof Npc npc && attempts.containsKey(npc) && attempts.get(npc).locked(ticks,id))
            detail+=" · Beute gesperrt";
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
                && !x.spells.active() && !y.spells.active() && near(x,y,2)
                && x.eyes.actor(geometry,x.position,y,apparent(y,x.position),ticks,Set.of())!=null
                && y.eyes.actor(geometry,y.position,x,apparent(x,y.position),ticks,Set.of())!=null;
    }

    /** @param id dead recipient
     * @param source verified name
     * @param route restoration path
     * @return server offer for this life only */
    public Revival.Offer offer(UUID id,String source,Revival.Route route) {
        var w=walkers.get(id);
        if ((sealed() || w.combat.session()!=null) && route!=Revival.Route.COMBAT && route!=Revival.Route.RECALL)
            throw new IllegalArgumentException("Nur Kampfwiederbelebung möglich");
        return w.book.life.offer(clock.millis(),source,w.position,route);
    }

    /** @param id current character
     * @return local point and offers */
    public List<Revival.Offer> choices(UUID id) {
        reconcileRevival();
        var w=walkers.get(id);
        return w.book.life.choices(clock.millis(),sealed(),w.combat.session()!=null,start).stream()
                .filter(o->o.route()!=Revival.Route.RECALL || mayAccept(w,o.id())).toList();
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
        if (choice.equals(w.book.life.saved().accepted())) return false;
        var offer=choices(id).stream().filter(o->choice.equals(o.id())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Angebot abgelaufen"));
        if (w.alive() || offer.route()!=Revival.Route.POINT && !offer.point().equals(w.position))
            throw new IllegalArgumentException("Todesort hat sich geändert");
        var point=w.navigation(patrol.blocksPlayers() && patrol.alive()?List.of(patrol):List.of()).freeSpawn(offer.point());
        long now=clock.millis();
        var next=w.book.life.restore(w.book,offer,now);
        var recall=offer.route()==Revival.Route.RECALL?recalls.ticket(choice):null;
        Runnable install=()->{
            recalls.confirm(recall,attempt());
            // A confirmed recall is spent even if its recipient left or entered with a new body.
            if (walkers.get(id)!=w) return;
            w.position=w.before=point;
            members.put(id,point);
            w.book=next;
            refreshLife(w);
            w.knowledge.observe(geometry,point,w.eyes.sight);
            w.log("Wiederbelebt");
        };
        try {
            commit.accept(new Location(level,point),next.save(now,false));
        } catch (IllegalStateException failure) {
            pendingRevival=()->{ if (confirmed.getAsBoolean()) install.run(); };
            reconcileRevival();
            if (w.book!=next) throw failure;
            return true;
        }
        install.run();
        return true;
    }

    /** @param w participating body */
    private void refreshLife(Walker w) {
        long now=clock.millis();
        var saved=w.book.life.saved();
        w.shielded=now<saved.safeUntil();
        w.power=now<saved.weakUntil()?8000:10000;
    }

    /** Final death decision after all simultaneous effects. */
    private void fallen() {
        for (var w:walkers.values()) if (!w.alive() && w.book.life.fall(clock.millis())) {
            stop(w.hero);
            w.wards.clear();
            w.links.clear();
            w.training.rogue.reveal();
            w.training.rogue.trap=null;
            if (w.book.primary().equals("Energie")) w.book.adjust("Kombopunkte",-5000,clock.millis());
            if (w.training.active.containsKey("Letztes Aufgebot"))
                w.book.maximum("Leben",50+10*w.training.stats.get(2),true);
            w.training.active.clear();
            w.rescue=false;
            w.training.paladin.ground=null;
            w.training.warrior.clear();
            if (w.book.primary().equals("Wut")) w.book.adjust("Wut",-w.book.amount("Wut"),clock.millis());
            w.sprint=false;
            patrol.threat.forget(w);
            if (smith!=null) smith.threat.forget(w);
            w.log("Gefallen");
        }
    }

    /** @return admission locked by this attempt */
    public boolean sealed() { return encounter.locked(); }

    /** @return current attempt identity, never an award */
    public UUID attempt() { return encounter.id(); }

    /** @param source verified original attacker
     * @param target original receiver */
    private void released(Body source,Body target) {
        var hero=source.responsible().hero;
        if (target!=null && target==smith && hero!=null) trial(smith);
        if (target!=patrol || hero==null) return;
        if (encounter.status()!=Encounter.Status.ACTIVE) recalls.reset();
        if (encounter.attack(hero,walkers.keySet()) && sealed())
            for (var member:walkers.values()) if (member.alive()) engage(member,patrol);
        trial(patrol);
    }

    /** Decide after all simultaneous effects and rescues. */
    private void resolveEncounter() {
        if (encounter.status()!=Encounter.Status.ACTIVE) return;
        var capable=new HashSet<UUID>();
        for (var id:encounter.members()) {
            var actor=walkers.get(id);
            if (actor!=null && actor.alive() && (sealed() || retained(id))) capable.add(id);
        }
        for (int phase:encounter.decide(ticks,patrol.book.amount("Leben"),patrol.book.maximum("Leben"),capable)) {
            patrol.defence=new Damage.Defence(new Damage.Chances(0,0,0),phase*10,0,0,Set.of(),List.of(),0,0);
        }
        if (encounter.status()==Encounter.Status.RESET) restoreBoss();
        else if (encounter.status()==Encounter.Status.WON) {
            alerted.remove(patrol);
            patrol.threat.anchor(patrol.home());
            for (var actor:walkers.values()) actor.combat.end(ticks,patrol);
        } else if (sealed()) {
            for (var id:capable) walkers.get(id).combat.hold(ticks,patrol);
        }
    }

    /** Stop an unfinished attempt without a reward. */
    public void abortEncounter() {
        if (encounter.status()==Encounter.Status.ACTIVE) {
            encounter.abort();
            restoreBoss();
        }
    }

    /** Discard effects tied to the previous combat attempt.
     * @param target reset body whose previous attempt has ended */
    private void clearHostile(Npc target) {
        target.training.active.clear();
        target.wards.clear();
        target.links.clear();
        target.spells.cancel();
        wounds.removeIf(wound->wound.enemy==target);
        flames.removeIf(flame->flame.victim==target);
        blessings.removeIf(blessing->blessing.target==target);
    }

    /** Release temporary NPC state. Leave character consumables untouched. */
    private void restoreBoss() {
        clearHostile(patrol);
        attempts.remove(patrol);
        alerted.remove(patrol);
        patrol.relocate(patrol.home(),ticks);
        patrol.book=new Abilities(10,10,10,10);
        patrol.defence=new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,Set.of(),List.of(),0,0);
        for (var actor:walkers.values()) {
            actor.eyes.forget(patrol);
            actor.combat.end(ticks,patrol);
            if (actor.actions.target()==patrol) actor.actions.cancel();
        }
    }

    /** Default server policy has no player versus player combat. */
    private Combat.Policy policy=new Combat.Policy(point->false,(a,b)->false,false);
    /** Publishes combat status immediately under the simulation lock. */
    private java.util.function.BiConsumer<UUID,UUID> status=(id,session)->{};

    /** @param zone protected points
     * @param allied current party membership
     * @param pvp explicit ruleset switch
     * @param status combat publication */
    public void rules(java.util.function.Predicate<Point> zone,java.util.function.BiPredicate<UUID,UUID> allied,
                      boolean pvp,java.util.function.BiConsumer<UUID,UUID> status) {
        policy=new Combat.Policy(zone,allied,pvp);
        this.status=status;
    }

    /** @param id verified hero
     * @return whether the player may leave voluntarily */
    public boolean canLeave(UUID id) {
        var actor=walkers.get(id);
        return !sealed() && (!actor.alive() || actor.combat.canLeave(ticks));
    }

    /** @param id authenticated participant
     * @return living and still fighting or recovering */
    public boolean retained(UUID id) {
        var w=walkers.get(id);
        return sealed() || w.alive() && w.combat.session()!=null;
    }

    /** @param actor attacker or recipient
     * @param opponent one active opponent */
    private void engage(Body actor,Body opponent) {
        actor.combat.engage(ticks,opponent);
        if (actor.hero!=null) status.accept(actor.hero,actor.combat.session());
    }

    /** Only active NPCs need combat decisions. */
    private final Set<Npc> alerted=new java.util.LinkedHashSet<>();

    /** Shared step resolution. */
    final Settlement health=new Settlement();
    /** Step-local credited effects for combat systems. */
    List<Settlement.Credit> credits=List.of();

    /** Per-instance server draws, replaceable by a fixed generator during replay. */
    java.util.random.RandomGenerator rolls=new java.util.Random();

    /** Common geometry with private collision data. */
    private final Editions geometry;
    /** Level default, distinct from the current patrol centre. */
    private final Point dragonStart;
    /** Persistent map identity. */
    private final String level;
    /** Shared, validated start in the default level. */
    private final Point start;
    /** Optional fixed light, supplied by the server level. */
    private final Point beacon;
    /** The patrol shares the simulation clock with players. */
    private final Patrol patrol;
    /** Membership follows authoritative positions only. */
    private final SpatialIndex<UUID> members;
    /** Largest currently needed search radius for vision 100. */
    private double actorRange=26;
    /** Players indexed by durable identities, never by login. */
    private final Map<UUID,Walker> walkers = new LinkedHashMap<>();
    /** Simulation time in twentieths of a second. */
    private long ticks;

    /** Server-selected character and all meaningful inputs to one inventory operation.
     * @param hero verified character
     * @param request client key
     * @param action take, equip, unequip or manage
     * @param item target UUID or canonical management intent
     * @param expected private inventory revision or -1 for legacy commands */
    public record Order(UUID hero, String request, String action, String item, long expected) {
        /** Reject malformed orders before resource acquisition. */
        public Order {
            if (hero == null || request == null || request.isBlank() || request.length() > 120 || expected < -1
                    || action==null || !Set.of("take", "equip", "unequip", "manage").contains(action) || item == null || item.length() > 120)
                throw new IllegalArgumentException("Ungültiger Auftrag.");
        }
    }

    /** Original result. Never replace the current view with a historical receipt.
     * @param order verified inputs
     * @param revision resulting inventory revision
     * @param at server UTC milliseconds
     * @param message feedback
     * @param owned original owned UUIDs with equipment flags
     * @param amounts material quantities keyed by owned UUID */
    public record Receipt(Order order, long revision, long at, String message, Map<String,Boolean> owned, Map<String,Integer> amounts) {
        /** Freeze even when read from storage. */
        public Receipt {
            owned = Map.copyOf(owned);
            amounts = amounts==null ? Map.of() : Map.copyOf(amounts);
        }

        /** @param input proposed replay
         * @return this receipt for the same intent */
        public Receipt match(Order input) {
            if (!order.equals(input)) throw new IllegalArgumentException("Vorgangs-ID bereits anders verwendet.");
            return this;
        }
    }

    /** Transactional item storage supplied by the owning server. */
    public interface Store {
        /** @return last committed stock or a freshly persisted initial stock */
        ItemStock load();

        /** @param stock simulation state
         * @return durable replacement if the previous commit was uncertain */
        default ItemStock reconcile(ItemStock stock) { return stock; }

        /** @param order verified intention
         * @return existing result or null before first use */
        default Receipt prior(Order order) { return null; }

        /** @param next proposed stock
         * @param order inventory intent
         * @param now server UTC milliseconds
         * @param message success notice
         * @return true only after a new commit */
        default boolean transfer(ItemStock next, Order order, long now, String message) {
            return commit(next, order.hero(), order.request());
        }

        /** @param stock current or proposed possessions
         * @param owner player or NPC key
         * @return derived carrying capacity */
        default Packing.Limits limits(ItemStock stock,String owner) { return Packing.DEFAULT; }

        /** Allow stable carrying limits to be reused while the inventory is unchanged.
         * @param stock current local stock revision
         * @param owner player identity
         * @return stable base strength while this stock is unchanged, or null for time-dependent limits */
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

        /** @return stationary nonblocking characters supplied by the level */
        default List<Point> residents() { return List.of(); }

        /** @return persistent type versions before loading any references */
        default List<org.jadv.protocol.Surface> surfaces() { return List.of(); }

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
    private Party(Clock clock,Store store,LevelDefinition meadow) {
        this(clock,store,meadow.id(),meadow.collisionMap(),meadow.starts().get("Robin"),meadow.starts().get("Drache"));
    }

    /**
     * @param clock time for refill deadlines
     * @param store inventory repository
     * @param level persistent level key
     * @param geometry server terrain
     * @param start default spawn
     * @param dragon patrol centre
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
     * @param dragon patrol centre
     * @param beacon optional fixed light
     */
    public Party(Clock clock,Store store,String level,Terrain geometry,Point start,Point dragon,Point beacon) {
        this.beacon=beacon;
        this.geometry=new Editions(geometry);
        this.dragonStart=dragon;
        this.level=level;
        this.start=start;
        this.patrol=new Patrol(this.geometry,dragon);
        this.inhabitants=new SpatialIndex<>(Math.max(geometry.width(),geometry.height()));
        this.members=new SpatialIndex<>(Math.max(geometry.width(),geometry.height()));
        this.clock=clock;
        this.store=store;
    }

    /** Load on first use, after the database has completed its migrations. */
    private void load() {
        if (stock!=null) return;
        for (var surface:store.surfaces()) geometry.register(surface);
        for (var revision:store.revisions()) geometry.publish(revision);
        var home=store.patrolHome();
        if (home!=null) patrol.relocate(home,ticks);
        stock=store.load();
        if (stock!=null) for (var item:stock.pieces().values()) {
            var floor=Custody.floor(item);
            if (floor!=null && !level.equals(floor.level())) throw new IllegalStateException("Falscher Bodenort");
        }
        if (store.smith()) {
            smith=new Npc(geometry,Game.SMITH,new Point(15.5,15),.3);
            residents.add(smith);
            inhabitants.put(smith,smith.position);
            farmer=new Npc(geometry,org.jadv.protocol.Game.FARMER,new Point(18.5,16),.3);
            residents.add(farmer);
            inhabitants.put(farmer,farmer.position);
        }
        for (var point:store.residents()) {
            var npc=new Npc(geometry,"Wache · "+residents.size(),point,.3);
            residents.add(npc);
            inhabitants.put(npc,point);
        }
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
            var point=new Point(w.position.x()+Math.cos(angle),w.position.y()+Math.sin(angle));
            if (!navigation.canMove(w.position,point)
                    || !new Navigation(geometry.newInstance(),0,List.of()).canMove(point,point)
                    || stock.pieces().values().stream()
                    .anyMatch(p->p.position()!=null && Navigation.distance(p.position(),point)<.4)) continue;
            return Custody.drop(stock,hero,id,consent,level,point,clock.millis());
        }
        throw new IllegalArgumentException("Kein freier Ablageort");
    }

    /** Handle downtime and empty instances using the same clock. */
    private void refill() {
        stock = store.reconcile(stock);
        if (scheduled!=stock) {
            scheduled=stock;
            expireAt=Custody.earliest(stock.pieces());
        }
        long now=clock.millis();
        var next=(now>=expireAt ? stock.expire(now) : stock).replenish(now);
        if (next!=stock && store.commit(next,null,null)) stock=next;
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
     */
    public void enter(Hero hero,Race race,Location saved) {
        enter(hero,race,saved,Map.of());
    }

    /**
     * @param hero verified character
     * @param race catalogue attributes
     * @param saved stored location
     * @param memory personal fixed terrain for this instance
     */
    public void enter(Hero hero,Race race,Location saved,Map<Integer,String> memory) {
        if (sealed()) throw new IllegalArgumentException("Gebiet gesperrt.");
        load();
        refill();
        double radius = race.radiusCm()/100.0;
        var planner = new Navigation(geometry,radius,patrol.alive() && patrol.blocksPlayers() ? List.of(
                new org.jadv.protocol.Obstacle("npc",patrol.position.x(),patrol.position.y(),patrol.radius)) : List.of());
        Point origin = saved==null || !level.equals(saved.level()) ? start : saved.point();
        if (!Double.isFinite(origin.x()) || !Double.isFinite(origin.y())) origin=start;
        Point spawn;
        try {
            spawn=planner.freeSpawn(origin);
        } catch (IllegalStateException unavailable) {
            spawn=planner.freeSpawn(start);
        }
        var walker = new Walker(hero.name(),spawn,radius,race,memory);
        walker.hero=hero.id();
        if (!hero.vocation().isBlank()) walker.family=Gear.Profession.valueOf(org.jadv.protocol.Vocation.require(hero.vocation()).family());
        if (walkers.putIfAbsent(hero.id(),walker)!=null) throw new IllegalStateException("Figur bereits aktiv.");
        actorRange=Math.max(actorRange,Math.sqrt(new Sight(100).limit(walker.optics))*1.04);
        members.put(hero.id(),spawn);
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
        stock=next;
    }

    /** @return visitor count without allocating a checkpoint */
    public int population() { return walkers.size(); }

    /** @param id character to check
     * @return whether this world currently controls the actor */
    public boolean present(UUID id) { return walkers.containsKey(id); }

    /** @param id character released for a local journey */
    public void detach(UUID id) {
        var gone=walkers.remove(id);
        status.accept(id,null);
        for (var npc:alerted) npc.threat.forget(gone);
        for (var other:gone.training.warrior.recipients) unlink(gone,gone.training.warrior,other);
        radiating.remove(gone);
        var bond=gone.training.paladin.bond;
        if (bond!=null) bond.links.removeIf(l->l.protector()==gone);
        gone.spells.cancel();
        removeSpirit(gone);
        walkers.values().forEach(w->w.eyes.forget(gone));
        members.remove(id);
    }

    /** @param id verified departing character */
    public void leave(UUID id) {
        store.departed(id);
        detach(id);
    }

    /** @param id disconnected or transferred character */
    public void stop(UUID id) {
        // A pending revival in this instance must never delay local cancellation.
        var walker=walkers.get(id);
        walker.spells.cancel();
        walker.book.cancel();
        walker.actions.cancel();
        walker.stop();
    }

    /** @param actor current visitor
     * @return authoritative position for permission checks */
    public Point point(UUID actor) { reconcileRevival(); return walkers.get(actor).position; }

    /** @param id verified follower
     * @param target freshly permitted point in this world
     * @param gap desired minimum separation in metres */
    public void follow(UUID id,Point target,double gap) {
        var w=walkers.get(id);
        if (!w.alive()) return;
        if (Navigation.distance(w.position,target)<=gap) {
            w.stop();
            return;
        }
        if (target.equals(w.target) && gap==w.followGap && !w.path.isEmpty()) return;
        w.stop();
        w.path=w.plan().route(w.position,target,gap);
        if (!w.path.isEmpty()) { w.target=target; w.followGap=gap; }
    }

    /** @return snapshot of all positions for a single checkpoint */
    public Map<UUID,Location> locations() {
        reconcileRevival();
        var result = new LinkedHashMap<UUID,Location>();
        walkers.forEach((id,w) -> result.put(id,new Location(level,w.position)));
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
        var w = walkers.get(id);
        if (!w.alive()) throw new IllegalArgumentException("Figur ist tot");
        if (w.training.has("Zeitgewinn",ticks)) throw new IllegalArgumentException("Zeitgewinn aktiv");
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
        if (inventory && w.training.rogue.art!=null) throw new IllegalArgumentException("Technik vorbereitet");
        if (inventory) {
            var order = new Order(id, command.requestId(), command.op(), command.item(), expected);
            try {
                stock = store.reconcile(stock);
                var prior = store.prior(order);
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
                w.stop();
                var item=stock.pieces().get(command.item());
                if (item==null || item.position()==null || !view(id).ground().containsKey(command.item())) feedback="Bereits aufgenommen oder außer Sicht";
                else {
                    w.pickup=command;
                    w.expected=expected;
                    w.target=item.position();
                    w.path=w.plan().route(w.position,w.target,Game.REACH);
                    collect(id,w);
                    return;
                }
            }
            case "equip","unequip" -> {
                var item=stock.pieces().get(command.item());
                boolean equip="equip".equals(command.op());
                if (item==null || !id.toString().equals(item.owner())) feedback="Gegenstand nicht verfügbar";
                else if (equip && !w.trained(item)) feedback="Klasse ungeeignet";
                else if (item.lot()!=null && !item.typeId().equals("arrow") || Craft.inserted(item) || Custody.stored(item)) feedback="Nicht anlegbar";
                else if ((w.actions.busy() || retained(id)) && !w.committing) {
                    if (!Set.of("main","off","ammo").containsAll(Gear.slots(item))) feedback="Im Kampf gesperrt";
                    else feedback=w.switchWeapon(()->command(id,command,expected));
                }
                else try {
                    var next=equip ? Gear.equip(stock,item.owner(),List.of(new Gear.Selection(item.id(),"")),
                            store.limits(stock,item.owner()),Map.of(),false) : stock.wear(item,false);
                    feedback=change(next,id,command,expected,equip ? "Angelegt" : "Abgelegt");
                } catch (IllegalArgumentException denied) {
                    feedback=denied.getMessage();
                }
            }
            case "move" -> {
                w.actions.move();
                var goal = new Point(command.x(),command.y());
                w.stop();
                var navigation = w.plan();
                w.path = navigation.route(w.position,goal,0);
                if (!w.path.isEmpty()) w.target=goal;
                else if (!w.position.equals(goal)) feedback="Ziel nicht erreichbar";
            }
            case "flee" -> {
                if (sealed() || !policy.protectedArea().test(w.position))
                    throw new IllegalArgumentException("Flucht nur im Schutzbereich");
                abandon(id);
                stop(id);
                patrol.threat.forget(w);
                if (smith!=null) smith.threat.forget(w);
                feedback="Geflohen";
            }
            case "passive","defensive" -> w.combat.stance(ticks,Combat.Stance.valueOf(command.op().toUpperCase(java.util.Locale.ROOT)));
            case "sprint" -> {
                w.training.rogue.reveal();
                w.sprint=w.book.available("Ausdauer")>0;
                w.gait="run";
            }
            case "fireball","beam","circle","chain","summon" -> {
                var body=command.op().equals("summon")?w:w.resolve(command.item());
                if (body==null) throw new IllegalArgumentException("Ziel nicht freigegeben");
                if (w.training.job.equals("MAGE") || w.training.job.equals("PRIEST") || w.training.job.equals("PALADIN")) throw new IllegalArgumentException("Rang auswählen");
                var spell=switch (command.op()) {
                    case "summon" -> new Spells.Definition("Erlernt/Geist/1","arcane",Spells.Shape.SPIRIT,0,1,200,1,0,0,1,true);
                    case "beam" -> new Spells.Definition("Erlernt/Strahl/1","arcane",Spells.Shape.BOLT,0,10,20,1,25,0,12,true);
                    case "circle" -> new Spells.Definition("Erlernt/Feuerkreis/1","fire",Spells.Shape.CIRCLE,8,1,1,10,25,4,12,true);
                    case "chain" -> new Spells.Definition("Erlernt/Kettenblitz/1","lightning",Spells.Shape.CHAIN,0,1,1,5,25,8,20,true);
                    default -> new Spells.Definition("Erlernt/Feuerball/1","fire",Spells.Shape.BOLT,8,1,1,1,25,0,20,true);
                };
                w.spells.start(UUID.fromString(command.requestId()),spell,body,ticks,clock.millis());
                if (body!=w) { w.book.life.hostile(); w.shielded=false; engage(w,body); }
                w.spellKey=command.item();
                w.spellShape=spell.shape();
            }
            case "cancel" -> {
                if (w.training.warrior.charge!=null) w.stop();
                if (w.training.rogue.art!=null) {
                    w.training.rogue.art=null;
                    w.book.cancel();
                }
                w.spells.cancel();
                w.actions.cancel();
                w.animate("idle",ticks,false);
            }
            case "walk","run" -> {
                w.sprint=false;
                w.gait=command.op();
                w.animate(w.gait,ticks,true);
            }
            case "attack","once","block" -> {
                if (w.training.warrior.guard) throw new IllegalArgumentException("Deckung aktiv");
                if (w.spells.active() || w.spells.recovering(ticks)) throw new IllegalArgumentException("Zauber läuft");
                if (!command.op().equals("block") && command.item()!=null && !command.item().isBlank()) {
                    Body body=w.resolve(command.item());
                    if (body==null) feedback="Ziel nicht freigegeben";
                    else if (!w.actions.request(ticks,new Actions.Order(body,Long.parseLong(command.item()),command.op().equals("attack"))))
                        feedback="Noch nicht bereit";
                    else {
                        w.training.rogue.reveal();
                        w.book.life.hostile();
                        w.shielded=false;
                        w.pickup=null;
                        w.strike(id);
                    }
                } else {
                    w.animate(command.op(),ticks,true);
                    w.gestureUntil=ticks+14;
                    w.log(command.op().equals("block")?"Block":"Angriff");
                }
            }
            default -> throw new IllegalArgumentException("Unbekannte Aktion.");
        }
        w.notice=feedback;
        w.reply=command.requestId();
    }

    /**
     * @param next complete candidate
     * @param id verified owner
     * @param command original intention
     * @param expected private inventory revision
     * @param notice success text
     * @return feedback without leaking private state
     */
    private String change(ItemStock next,UUID id,Command command,long expected,String notice) {
        try {
            next=store.bind(next,command);
            Packing.verify(stock,next,id.toString(),store.limits(next,id.toString()));
            var order = new Order(id, command.requestId(), command.op(), command.item(), expected);
            if (!store.transfer(next, order, clock.millis(), notice)) {
                stock = store.load();
                var replay = store.prior(order);
                return replay == null ? "Bereits verarbeitet" : replay.message();
            }
            if (command.op().equals("take")) walkers.values().forEach(w->w.eyes.forget(command.item()));
            stock=next;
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
        else if (w.navigation(List.of()).reached(w.position,item.position(),Game.REACH)) {
            try {
                long now=clock.millis();
                if (!Custody.available(item,id.toString(),now)) w.notice="Geschützt oder abgelaufen";
                else w.notice=change(stock.take(item,id.toString(),now),id,command,w.expected,"Aufgenommen");
            } catch (IllegalArgumentException full) {
                w.notice="Inventar voll";
            }
        } else if (w.path.isEmpty()) w.notice="Ziel nicht erreichbar";
        else return;
        w.reply=command.requestId();
        w.stop();
    }

    /**
     * @param walker moving player
     * @return currently active blockers, excluding all other players
     */
    private List<Body> obstacles(Walker walker) {
        return patrol.blocks(walker) ? List.of(patrol) : List.of();
    }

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
     * @return receipt notice after storage */
    public String manage(Order order,String action,String id,String target,int amount,Custody.Consent consent,boolean combat) {
        UUID hero=order.hero();
        if (!living(hero)) throw new IllegalArgumentException("Figur ist tot");
        var original=inventoryState(hero);
        if (!order.action().equals("manage") || order.expected()<0 ||
                !order.item().equals(String.join("/",action,id,target,""+amount,consent.name())))
            throw new IllegalArgumentException("Ungültiger Auftrag");
        var prior=store.prior(order);
        if (prior!=null) return prior.match(order).message();
        var item=original.pieces().get(id);
        var owner=hero.toString();
        if (item==null || !owner.equals(item.owner()) || Craft.inserted(item)
                || item.guard()!=null && item.guard().trading())
            throw new IllegalArgumentException("Stück nicht verfügbar");
        var walker=walkers.get(hero);
        if (walker.training.rogue.art!=null) throw new IllegalArgumentException("Technik vorbereitet");
        if (action.equals("toggle") && !item.equipped() && !walker.trained(item))
            throw new IllegalArgumentException("Klasse ungeeignet");
        if (action.equals("toggle") && !walker.committing && (combat || walker.actions.busy())) {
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
                yield store.bind(Gear.equip(original,owner,List.of(new Gear.Selection(id,"")),limits,Map.of(),combat),
                        new Command("equip",order.request(),id,0,0));
            }
            case "move" -> Gear.move(original,owner,id,target.isEmpty()?null:target,limits);
            case "split" -> Packing.transfer(original,id,owner,owner,amount,limits);
            case "merge" -> Packing.merge(original,owner,id,target,amount,limits);
            case "store","fetch" -> Custody.bank(original,hero,id,action.equals("store"),canSpeak(hero),
                    combat,Custody.PLACES,limits);
            case "drop" -> drop(hero,id,consent);
            case "destroy" -> Custody.destroy(original,hero,id,consent);
            case "lock" -> {
                var old=item.guard();
                var pieces=new LinkedHashMap<>(original.pieces());
                pieces.put(id,item.guarded(new Custody.Guard(old==null || !old.locked(),old!=null && old.quest(),false,null)));
                yield new ItemStock(original.spawns(),pieces,original.vacant());
            }
            default -> throw new IllegalArgumentException("Aktion unbekannt");
        };
        Packing.verify(original,next,owner,store.limits(next,owner));
        if (store.transfer(next,order,clock.millis(),"Bestätigt")) stock=next;
        else stock=store.load();
        return "Bestätigt";
    }

    /** Refresh a possibly committed inventory before any retry. */
    public void reconcile() {
        reconcileRevival();
        if (stock != null) stock = store.reconcile(stock);
    }

    /** @param durable whether scheduled transfers may run */
    public void tick(boolean durable) { tick(durable,()->{}); }

    /** @param durable whether storage is available
     * @param beforeMotion refresh permissions after expiring effects */
    public void tick(boolean durable,Runnable beforeMotion) {
        reconcileRevival();
        ticks++;
        recalls.expire(clock.millis());
        if (!respawns.isEmpty()) respawn();
        if (durable && stock!=null && !walkers.isEmpty()) refill();
        store.effects(clock.millis(),java.util.Collections.unmodifiableSet(walkers.keySet()));
        if (walkers.isEmpty()) return;
        walkers.values().forEach(w -> w.before=w.position);
        if (patrol.alive() && !patrol.threat.busy()) patrol.step(ticks,walkers.values());
        for (var entry : walkers.entrySet()) {
            var w=entry.getValue();
            refreshLife(w);
            int effective=store.vision(entry.getKey(),w.baseVision);
            if (effective!=w.currentVision) {
                w.eyes.revise(effective);
                w.currentVision=effective;
                w.knowledge.observe(geometry,w.position,w.eyes.sight);
            }
        }
        beforeMotion.run();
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
            if (w.path.isEmpty()) continue;
            if (w.knowledge.outdated(geometry)) w.knowledge.observe(geometry,w.position,w.eyes.sight);
            if (w.checked!=w.path.getFirst() || w.planned!=w.knowledge.barriers()) {
                var planner=w.plan();
                if (!planner.canMove(w.position,w.path.getFirst()) && !w.replan(planner)) continue;
                w.checked=w.path.getFirst();
            }
            Integer strength=store.stableStrength(stock,entry.getKey());
            if (strength==null || !strength.equals(w.strength) || w.weighed.get()!=stock) {
                String owner=entry.getKey().toString();
                if (w.weighed.get()!=stock) w.grams=Packing.grams(stock,owner);
                w.burden=store.limits(stock,owner).load(w.grams);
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
            if (w.actions.phase()!=Actions.Phase.WINDUP) w.animate(w.gait,ticks,false);
            double speed=w.burden.speed(w.gait.equals("run"));
            int sprint=w.sprint?Math.min(250,w.book.available("Ausdauer")):0;
            double pace=w.training.warrior.charge!=null?12:speed*(1+sprint/500.0)*(w.training.warrior.guard?.5:w.training.rogue.sneaking?.7:1);
            if (w.followGap>0) {
                double remaining=Navigation.distance(w.position,w.target)-w.followGap;
                if (remaining<=1e-8) { w.arrive(); continue; }
                var surface=geometry.type(geometry.cell(w.position.x(),w.position.y()));
                double factor=surface==null?1:surface.speed()/100.0;
                if (factor>0) pace=Math.min(pace,remaining*Body.HZ/factor);
            }
            if (!w.advance(pace,obstacles(w))) {
                // A failed step never authorises a search through hidden terrain.
                w.knowledge.observe(geometry,w.position,w.eyes.sight);
                if (w.position.equals(w.stalled)) w.blocked();
                else {
                    w.stalled=w.position;
                    w.replan(w.plan());
                }
            }
            else if (durable && w.pickup!=null) collect(entry.getKey(),w);
            else if (w.path.isEmpty()) w.arrive();
            if (!w.position.equals(w.before)) {
                if (sprint>0) {
                    var terrain=geometry.type(geometry.cell(w.before.x(),w.before.y()));
                    double step=pace*(terrain==null?1:terrain.speed()/100.0)/Body.HZ;
                    int spent=(int)Math.round(sprint*Math.min(1,Navigation.distance(w.position,w.before)/step));
                    w.book.charge("Ausdauer",spent,clock.millis());
                    if (w.book.available("Ausdauer")==0) w.sprint=false;
                }
                members.put(entry.getKey(),w.position);
            }
            if (ticks%2==0 || w.path.isEmpty()) w.knowledge.observe(geometry,w.position,w.eyes.sight);
        }
        walkers.forEach((id,w)->{
            if (!durable && w.actions.phase()==Actions.Phase.SWITCH) {
                w.actions.cancel();
                w.notice="Wechsel abgebrochen";
            } else if (w.actions.busy()) w.strike(id);
        });
        for (var w:walkers.values()) {
            if (w.spells.active()) {
                if (!durable) w.spells.cancel();
                else cast(w);
            }
            var summoned=w.spells.companion(ticks);
            if (summoned!=w.spirit) {
                removeSpirit(w);
                if (summoned!=null) {
                    w.spirit=summoned;
                    residents.add(summoned);
                    inhabitants.put(summoned,summoned.position);
                }
            }
        }
        if (!wounds.isEmpty()) wounds();
        for (var w:walkers.values()) if (w.training.job.equals("ROGUE")) rogueStep(w,durable);
        if (!blessings.isEmpty()) pulses();
        if (!flames.isEmpty()) flames();
        for (var w:walkers.values()) {
            var prayer=w.training.priest;
            if (prayer.cooldown>0 && !w.spells.active()) {
                if (prayer.started>0) w.book.deadline(prayer.action,prayer.started+prayer.cooldown);
                prayer.cooldown=0;
            }
            if (w.spirit!=null) spirit(w);
            var state=w.training;
            w.book.gifts.values().removeIf(g->g.until()<=clock.millis());
            if (state.resting>=0) {
                if (retained(w.hero) || !w.alive() || !w.position.equals(w.before)) state.resting=-1;
                else if (ticks>=state.resting+100) {
                    w.book.adjust("Ausdauer",w.book.maximum("Ausdauer")/5,clock.millis());
                    state.resting=-1;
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
        resolveEncounter();
        finishDefeated();
        for (var credit:credits) if (credit.amount()>0) {
            inform(credit);
            if (credit.kind().equals("damage")) credit.target().training.rogue.reveal();
            if (credit.kind().equals("damage") && credit.target().training.priest.action.equals("Gebet"))
                credit.target().spells.cancel();
            if (credit.target().training.job.equals("WARRIOR") && credit.target()!=credit.source()) {
                if (credit.kind().equals("damage") && credit.source() instanceof Npc)
                    credit.target().training.warrior.taken(ticks,credit.amount(),100);
                if (credit.kind().equals("absorb")) credit.target().training.warrior.taken(ticks,credit.amount(),50);
            }
            String kind=switch (credit.kind()) {
                case "heal" -> "Heilung";
                case "absorb" -> "Schild";
                case "redirect" -> "Übernahme";
                default -> "Schaden";
            };
            String message=kind+" "+(credit.amount()+Damage.ONE/2)/Damage.ONE;
            if (credit.source() instanceof Walker w) w.log(message+" · bewirkt");
            if (credit.target() instanceof Walker w) w.log(message+" · erhalten");
        }
        if (alerted.contains(patrol) && patrol.alive() && !patrol.threat.busy()) {
            patrol.animate("idle",ticks,false);
            patrol.book.adjust("Leben",patrol.book.maximum("Leben"),clock.millis());
            alerted.remove(patrol);
        }
        if (smith!=null && alerted.contains(smith) && smith.alive() && !smith.threat.busy()) {
            smith.actions.cancel();
            smith.path.clear();
            clearHostile(smith);
            attempts.remove(smith);
            smith.animate("idle",ticks,false);
            smith.book.adjust("Leben",smith.book.maximum("Leben"),clock.millis());
            alerted.remove(smith);
        }
        for (var credit:credits) if (credit.amount()>0 && !credit.kind().equals("damage"))
            credit.source().combat.assist(ticks,credit.target().combat);
        for (var w:walkers.values()) {
            w.combat.step(ticks);
            if (w.combat.session()==null && w.book.primary().equals("Energie")) w.book.adjust("Kombopunkte",-5000,clock.millis());
            status.accept(w.hero,w.combat.session());
        }
        patrol.combat.step(ticks);
        if (smith!=null) smith.combat.step(ticks);
    }

    /** @param guard observing NPC
     * @param hero local player
     * @return individual perception for the guard's decision */
    boolean detects(Npc guard,UUID hero) { return sees(guard,walkers.get(hero)); }

    /** @param observer current NPC
     * @param other combat participant
     * @return own line of sight without inspecting a hidden actor's current public label */
    private boolean sees(Npc observer,Body other) {
        return policy.allows(observer,other) && appearance(observer,other);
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
        var size=other instanceof Walker w?apparent(w,observer.position):other==patrol?Perception.DRAGON:GUARD;
        return observer.vision.detail(geometry,observer.position,other.position,size,false);
    }

    /** @param credit confirmed support or damage */
    private void inform(Settlement.Credit credit) {
        Body source=credit.source(),target=credit.target();
        if (credit.kind().equals("damage") && target instanceof Npc npc && npc.alive()) {
            npc.training.active.remove("Verwandlung");
            boolean first=npc.threat.amount(source)==0;
            threaten(npc,source,credit.type().equals("holy") && source.training.path.equals("Beschützer")
                    ?credit.amount()*5/4:credit.amount());
            alerted.add(npc);
            if (first) {
                var neighbours=new java.util.ArrayList<>(inhabitants.within(npc.position,24));
                neighbours.add(patrol);
                Threat.signal(npc,source,neighbours,(other,actor)->other!=smith && !(other instanceof Spells.Spirit)
                        && sees(other,actor),ticks,2);
                for (var other:neighbours) if (other.threat.busy()) alerted.add(other);
            }
        } else if (credit.kind().equals("damage") && target instanceof Walker w && source==patrol
                && w.combat.defensive() && !w.actions.busy() && !w.spells.active() && w.alive()) {
            var actor=w.eyes.actor(geometry,w.position,patrol,Perception.DRAGON,ticks,Set.of());
            if (actor!=null && actor.attitude()<0) w.actions.request(ticks,new Actions.Order(patrol,actor.reference(),true));
        } else if (!credit.kind().equals("damage")) {
            var informed=alerted.stream().filter(n->n.threat.amount(target)>0 && sees(n,source)).toList();
            long amount=credit.kind().equals("redirect")?Math.multiplyExact(credit.amount(),2):credit.amount();
            Threat.support(source,amount,informed,ticks);
        }
    }

    /** @param npc active combatant */
    private void respond(Npc npc) {
        npc.before=npc.position;
        if (!npc.alive() || !npc.threat.busy()) {
            // Living named opponents reset only after this step's outstanding hits settle.
            if (!npc.alive() || npc!=smith && npc!=patrol) alerted.remove(npc);
            return;
        }
        if (npc.training.has("Verwandlung",ticks)) return;
        var plan=npc.navigation(List.of());
        var target=npc.threat.choose(ticks,b->sees(npc,b),b->plan.reached(npc.position,b.position,60));
        if (npc.threat.returning) {
            if (npc.path.isEmpty()) npc.path=plan.route(npc.position,npc.threat.home(),0);
            if (npc.path.isEmpty()) {
                npc.threat.returning=false;
                return;
            }
        } else if (target==null) {
            npc.actions.cancel();
            npc.path.clear();
            return;
        } else {
            if (npc.training.has("Entwaffnen",ticks)) return;
            var weapon=npc==patrol?new Actions.Weapon("bite",3,8,16,36,0):new Actions.Weapon("hand",1,8,16,30,0);
            if (!npc.actions.busy()) npc.actions.request(ticks,new Actions.Order(target,0,false));
            var hit=npc.actions.step(ticks,weapon,o->sees(npc,o.body()),()->plan);
            if (hit!=null) {
                engage(npc,hit);
                engage(hit,npc);
                var result=defend(npc,hit);
                health.hit(npc,hit,result,npc.drain);
            }
        }
        if (npc.training.has("Frostkreis",ticks)) return;
        if (!npc.path.isEmpty()) {
            var obstacles=new java.util.ArrayList<Body>();
            if (npc.blocksPlayers()) obstacles.addAll(walkers.values());
            npc.animate("run",ticks,false);
            if (!npc.advance(npc.training.has("Kniesehnenhieb",ticks)?1.5:npc.training.has("Fesseltritt",ticks)?1.8:npc.training.has("Eis",ticks)?1.95:npc.training.has("Frost",ticks)?2.25:3,obstacles)) npc.path.clear();
            if (npc!=patrol) inhabitants.put(npc,npc.position);
        }
    }

    /** @param owner controlling participant */
    private void removeSpirit(Walker owner) {
        if (owner.spirit==null) return;
        residents.remove(owner.spirit);
        inhabitants.remove(owner.spirit);
        walkers.values().forEach(w->w.eyes.forget(owner.spirit));
        patrol.threat.forget(owner.spirit);
        if (smith!=null) smith.threat.forget(owner.spirit);
        owner.training.mage.order="";
        owner.spirit=null;
    }

    /** @param actor subject
     * @param point observer
     * @return individual apparent size without revealing who noticed the subject */
    private Sight.Target apparent(Walker actor,Point point) {
        int factor=actor.training.rogue.factor(Navigation.distance(actor.position,point),ticks);
        if (factor==1000) return actor.optics;
        return new Sight.Target((int)(actor.height*1000),Math.max(1,actor.visibility*factor/1000));
    }

    /** @param w actor
     * @param slot equipped position
     * @return exact usable instance or null */
    private ItemInstance hand(Walker w,String slot) {
        for (var item:stock.pieces().values()) if (item.equipped() && w.hero.toString().equals(item.owner())
                && Gear.slots(item).contains(slot) && (item.craft()==null || item.craft().intact())) return item;
        return null;
    }

    /** @param w source
     * @param key exact request
     * @param material material or weapon key
     * @param next proposed possessions
     * @return first durable transfer */
    private boolean use(Walker w,UUID key,String material,ItemStock next) {
        var order=new Order(w.hero,"skill-"+key,"manage",material,-1);
        if (store.prior(order)!=null || !store.transfer(next,order,clock.millis(),"Verbraucht")) {
            stock=store.load();
            return false;
        }
        stock=next;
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
        var state=w.training;
        var r=state.rogue;
        var name=art.scope();
        long now=clock.millis();
        if (state.ready>ticks || w.book.pending()!=null || w.spells.active())
            throw new IllegalArgumentException("Technik gesperrt");
        Runnable pay=()->state.pay(art,request,ticks,now);
        switch (name) {
            case "Köcher nachladen" -> { pay.run(); r.reload=!r.reload; }
            case "Schleichen" -> {
                if (retained(w.hero)) throw new IllegalArgumentException("Im Kampf");
                pay.run();
                w.sprint=false;
                r.sneaking=!r.sneaking;
            }
            case "Konzentration" -> { pay.run(); w.book.adjust("Energie",40000,now); }
            case "Konzentrationsübung" -> { pay.run(); state.begin(name,ticks,200); }
            case "Erholung" -> {
                if (retained(w.hero)) throw new IllegalArgumentException("Im Kampf");
                pay.run();
                state.resting=ticks;
            }
            case "Fluchtsprung" -> {
                double h=Math.toRadians(w.heading);
                Point dest=w.position;
                var nav=w.navigation(obstacles(w));
                for (int i=1;i<=50;i++) {
                    var p=new Point(w.position.x()-i*Math.sin(h)/10,w.position.y()+i*Math.cos(h)/10);
                    if (!nav.canMove(w.position,p)) break;
                    dest=p;
                }
                if (dest.equals(w.position)) throw new IllegalArgumentException("Kein Platz");
                pay.run();
                w.stop();
                w.position=w.before=dest;
                members.put(w.hero,dest);
                w.knowledge.observe(geometry,dest,w.eyes.sight);
            }
            case "Rauchbombe" -> { pay.run(); state.begin(name,ticks,60); }
            case "Waldläufermarke" -> {
                if (!near(w,enemy,35)) throw new IllegalArgumentException("Ziel prüfen");
                pay.run();
                r.marked=enemy;
                state.begin(name,ticks,state.level>=50?360:240);
            }
            case "Giftklinge" -> { pay.run(); state.begin(name,ticks,state.level>=50?240:160); }
            case "Giftauftrag" -> {
                var blade=hand(w,"main");
                var dose=stock.pieces().values().stream().filter(i->i.typeId().equals("poison")
                        && w.hero.toString().equals(i.owner()) && !Custody.stored(i)).findFirst().orElseThrow(
                                ()->new IllegalArgumentException("Giftdosis fehlt"));
                if (blade==null || w.book.available("Energie")<10000) throw new IllegalArgumentException("Klinge oder Energie fehlt");
                state.checkPayment(art,ticks,now);
                var next=Rogue.coat(stock,w.hero,blade,dose,now);
                if (!use(w,request,dose.id(),next)) return "Bereits ausgeführt";
                pay.run();
            }
            case "Schlingenfalle" -> {
                if (!ground(w,ground,5) || !w.navigation(obstacles(w)).canMove(ground,ground))
                    throw new IllegalArgumentException("Kein Boden");
                pay.run();
                r.trap=ground;
                r.armed=ticks+20;
            }
            default -> {
                if (!near(w,enemy,r.reach(name)) || name.equals("Riposte") && !state.has("Parade",ticks)
                        || name.equals("Finte") && enemy.threat.amount(w)==0)
                    throw new IllegalArgumentException("Ziel prüfen");
                if (name.equals("Finte")) { pay.run(); enemy.threat.feint(w); break; }
                var weapon=hand(w,"main");
                if (weapon==null || Rogue.ranged(name)!=weapon.typeId().equals("bow")
                        || name.equals("Hinterhalt") && (!r.sneaking && !state.has("Rauchbombe",ticks)
                        || !Set.of("dagger","sword").contains(weapon.typeId())))
                    throw new IllegalArgumentException("Waffe und Haltung prüfen");
                var ammo=Rogue.ranged(name)?ammunition(w):null;
                if (Rogue.ranged(name) && ammo==null) throw new IllegalArgumentException("Pfeile fehlen");
                r.reserve(art,request,ticks,now);
                r.ammo=ammo==null?null:ammo.id();
                r.weapon=weapon.id();
                r.reference=reference;
                r.extra=extra;
            }
        }
        return name;
    }

    /** @param w owner
     * @return selected ammunition, or matching quiver stock after explicit opt-in */
    private ItemInstance ammunition(Walker w) {
        var r=w.training.rogue;
        var stack=hand(w,"ammo");
        if (stack!=null) {
            r.choice=stack.lot();
            return stack;
        }
        if (!r.reload || r.choice==null) return null;
        return stock.pieces().values().stream().filter(i->i.typeId().equals("arrow") && w.hero.toString().equals(i.owner())
                && Gear.inside(i) && stock.pieces().get(i.place()).typeId().equals("quiver")
                && i.lot().edition()==r.choice.edition() && i.lot().properties().equals(r.choice.properties()))
                .min(java.util.Comparator.comparing(ItemInstance::id)).orElse(null);
    }

    /** @param w source
     * @param durable storage available */
    private void rogueStep(Walker w,boolean durable) {
        var state=w.training;
        var r=state.rogue;
        if (r.trap!=null && ticks>=r.armed) {
            if (ticks>=r.armed+600) r.trap=null;
            else for (var enemy:new Npc[]{patrol,smith}) if (enemy!=null && policy.allows(w,enemy)
                    && (enemy==patrol || enemy.threat.amount(w)>0) && Navigation.distance(r.trap,enemy.position)<=1.5
                    && new Navigation(geometry,0,List.of()).reached(r.trap,enemy.position,1.5)) {
                enemy.training.begin("Frostkreis",ticks,60);
                r.trap=null;
                break;
            }
        }
        if (r.art==null) return;
        var cast=w.book.pending();
        if (cast==null) { r.art=null; return; }
        var name=r.art.scope();
        var target=(Npc)w.resolve(r.reference);
        var blade=hand(w,"main");
        if (!durable || !w.alive() || blade==null || !blade.id().equals(r.weapon) || !near(w,target,r.reach(name))
                || name.equals("Gezielter Schuss") && !w.position.equals(r.origin)
                || name.equals("Hinterhalt") && (sees(target,w) || !r.sneaking && !state.has("Rauchbombe",ticks))) {
            r.art=null;
            w.book.cancel();
            w.log("Technik abgebrochen");
            return;
        }
        if (cast.release()>ticks) return;
        r.art=null;
        w.heading=Math.toDegrees(Math.atan2(target.position.x()-w.position.x(),w.position.y()-target.position.y()));
        var victims=List.of(target);
        if (r.ammo!=null) {
            var ammo=ammunition(w);
            if (ammo==null || !ammo.id().equals(r.ammo)) { w.book.cancel(); return; }
            if (name.equals("Pfeilfächer")) victims=sweep(w,target,20,30,r.extra,Math.min(3,ammo.units()));
            try {
                if (!use(w,cast.request(),ammo.id(),Rogue.consume(stock,w.hero,ammo.id(),victims.size()))) {
                    w.book.cancel();
                    return;
                }
            } catch (IllegalStateException | IllegalArgumentException problem) {
                w.book.cancel();
                w.log("Munition nicht bestätigt");
                return;
            }
        }
        if (w.book.release(ticks,clock.millis())==null) return;
        r.reveal();
        w.book.life.hostile();
        w.shielded=false;
        if (name.equals("Riposte")) state.active.remove("Parade");
        if (name.equals("Tritt")) {
            if (target.spells.active()) target.spells.interrupt(target.spells.casting(),ticks+40);
            target.actions.cancel();
        } else if (name.equals("Fesseltritt")) target.training.begin(name,ticks,80);
        else for (var victim:victims) {
            released(w,victim);
            engage(w,victim);
            engage(victim,w);
            long power=(rolls.nextInt(12,19)*10000L+state.stats.get(1)*5000L)*r.ratio(name,victim,ticks)/10000;
            if (name.equals("Blutung")) { wound(w,victim,"bleed",power/6,6,20); continue; }
            var part=new Damage.Part("slash",0,0,power,true,true,true);
            var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,victim.behind(w));
            var hit=Damage.resolve(attack,defence(victim),rolls,(k,v)->v);
            int points=switch (name) {
                case "Hinterhalt" -> 2;
                case "Riposte" -> state.level>=50?2:1;
                case "Schneller Schnitt","Gezielter Schuss" -> 1;
                default -> 0;
            };
            contact(w,victim,blade,hit,points);
        }
    }

    /** @param w owner
     * @param enemy originally struck recipient
     * @param blade exact instance
     * @param hit independently defended weapon contact
     * @param points builder gain */
    private void contact(Walker w,Npc enemy,ItemInstance blade,Damage.Hit hit,int points) {
        health.contact(w,enemy,hit,w.drain,()->{
            if (points>0) w.book.adjust("Kombopunkte",points*1000,clock.millis());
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
            long power=30000L+1000L*w.training.stats.get(1);
            if (w.training.has("Giftklinge",ticks)) {
                power=power*15/10;
                w.training.active.remove("Giftklinge");
            }
            wound(w,enemy,"poison",power,4,40);
        });
    }

    /** @param owner source of this exact wound
     * @param enemy recipient
     * @param type bleed or poison
     * @param power fixed damage
     * @param left pulses remaining
     * @param due next tick
     * @param period simulation steps */
    private record Wound(Walker owner,Npc enemy,String type,long power,int left,long due,int period) {}
    /** Personal pulses cannot trigger weapons. */
    private final List<Wound> wounds=new java.util.ArrayList<>();

    /** @param w source
     * @param target original receiver
     * @param type damage category
     * @param power per pulse
     * @param count pulses
     * @param period interval */
    private void wound(Walker w,Npc target,String type,long power,int count,int period) {
        long due=ticks+period;
        for (var old:List.copyOf(wounds)) if (old.owner==w && old.enemy==target && old.type.equals(type)) {
            due=old.due;
            wounds.remove(old);
        }
        wounds.add(new Wound(w,target,type,power,count,due,period));
    }

    /** Release damage without another weapon callback. */
    private void wounds() {
        for (var wound:List.copyOf(wounds)) {
            if (walkers.get(wound.owner.hero)!=wound.owner || !wound.enemy.alive()) { wounds.remove(wound); continue; }
            if (ticks<wound.due) continue;
            if (policy.residual(wound.owner,wound.enemy)) magicHit(wound.owner,wound.enemy,wound.type,wound.power,false);
            wounds.remove(wound);
            if (wound.left>1) wounds.add(new Wound(wound.owner,wound.enemy,wound.type,wound.power,wound.left-1,
                    ticks+wound.period,wound.period));
        }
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
    public void recalls(boolean allowed) { recalls.enabled=allowed; }

    /** @param w dead member
     * @param id personal offer
     * @return permission checked before the atomic location transaction */
    private boolean mayAccept(Walker w,UUID id) {
        var ticket=recalls.ticket(id);
        return ticket!=null && ticket.group().equals(team.apply(w.hero))
                && recalls.available(ticket.group(),ticket.attempt(),encounter);
    }

    /** @param owner origin
     * @param target original receiver or null for a ground circle
     * @param point fixed centre
     * @param power fixed value
     * @param remaining steps left
     * @param due release step */
    private record Blessing(Walker owner,Body target,Point point,long power,int remaining,long due) {}

    /** Personal renewals and marks, plus ground circles. */
    private final List<Blessing> blessings=new java.util.ArrayList<>();

    /** @param w original caster
     * @param other potential member
     * @param range permitted range
     * @return visible member in this instance */
    private boolean member(Walker w,Walker other,double range) {
        return w==other || walkers.get(other.hero)==other && policy.allies().test(w.hero,other.hero)
                && near(w,other,range) && w.eyes.actor(geometry,w.position,other,other.optics,ticks,Set.of())!=null;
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
                && (ground ? p==w || policy.allies().test(w.hero,p.hero) : member(w,p,radius+Navigation.distance(w.position,centre)))
                && reach.reached(centre,p.position,radius))
                .sorted(java.util.Comparator.comparingDouble((Walker p)->(double)p.book.amount("Leben")/p.book.maximum("Leben"))
                        .thenComparingDouble(p->Navigation.distance(centre,p.position))).limit(max).toList();
    }

    /** Only active local aura sources. */
    private final Set<Walker> radiating=new java.util.LinkedHashSet<>();

    /** @param actor beneficiary
     * @param kind exact aura suffix
     * @return strongest single contribution */
    private boolean aura(Body actor,String kind) {
        if (actor.hero==null || !actor.alive()) return false;
        for (var w:radiating) if (w.alive() && w.training.paladin.aura.endsWith(kind)
                && (actor==w || policy.allies().test(w.hero,actor.hero) && near(w,actor,15))) return true;
        return false;
    }

    /** @param id verified hero
     * @return natural mana recovery multiplier */
    public int manaRecovery(UUID id) {
        var w=walkers.get(id);
        return 10000+(aura(w,"Zuversicht")?1000:0)+(w.training.paladin.blessed("Segen der Weisheit",clock.millis())?1500:0);
    }

    /** @param w attacking actor
     * @param weapon physical weapon component
     * @return additive bonuses in basis points */
    private int directFactor(Body w,boolean weapon) {
        return 10000+(aura(w,"Eifers")?500:0)+(weapon && w.training.paladin.blessed("Segen der Kraft",clock.millis())?500:0);
    }

    /** @param w verified caster
     * @return visible recipients only */
    private String holyStatus(Walker w) {
        var p=w.training.paladin;
        var list=new java.util.ArrayList<String>();
        if (!p.aura.isEmpty()) {
            list.add(p.aura);
            for (var a:walkers.values()) if (a.alive() && member(w,a,15)) list.add(a.name);
        }
        if (p.bond instanceof Walker a && member(w,a,15)) {
            list.add("Schutzbund "+a.name);
            if (a.links.stream().anyMatch(l->l.protector()!=w && l.share()>(w.training.has("Schutzgelöbnis",ticks)?4500:3000)))
                list.add("Stärkere Übernahme");
        }
        for (var gift:w.book.gifts.values()) if (gift.until()>clock.millis())
            list.add(gift.kind()+" "+Math.ceilDiv(gift.until()-clock.millis(),1000)+" s");
        if (w.training.warrior.guard) list.add("Deckung");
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
        var s=w.training;
        var p=s.paladin;
        var name=art.scope();
        long now=clock.millis();
        Runnable pay=()->s.pay(art,request,ticks,now);
        if (name.startsWith("Aura ")) {
            if (p.aura.equals(name)) { radiating.remove(w); p.aura=""; s.remember(request,name); }
            else {
                if (ticks<p.change) throw new IllegalArgumentException("Aura gesperrt");
                pay.run();
                p.change=ticks+100;
                radiating.add(w);
                p.aura=name;
            }
        } else if (Set.of("Heiliger Hieb","Urteil","Herausforderung").contains(name)) {
            boolean judge=name.equals("Urteil"),taunt=name.equals("Herausforderung");
            var weapon=hand(w,"main");
            if (!near(w,enemy,taunt?20:judge?18:1.5) || !judge && !taunt && (weapon==null || s.warrior.guard))
                throw new IllegalArgumentException("Ziel oder Hauptwaffe prüfen");
            pay.run();
            w.book.life.hostile();
            w.shielded=false;
            w.heading=Math.toDegrees(Math.atan2(enemy.position.x()-w.position.x(),w.position.y()-enemy.position.y()));
            if (taunt) {
                provoke(w,enemy);
                return name;
            }
            released(w,enemy);
            engage(w,enemy);
            engage(enemy,w);
            boolean bonus=!judge && p.marked==enemy && s.has("Urteilsmarke",ticks);
            var attack=p.strike(name,judge?"":weapon.typeId(),enemy.behind(w),bonus);
            var hit=Damage.resolve(attack,defence(enemy),rolls,(kind,value)->Damage.scale(value,directFactor(w,!kind.equals("holy"))
                    +(kind.equals("holy") && s.path.equals("Richter")?1000:0)));
            if (hit.total()>0 && s.path.equals("Richter") && s.level>=15) {
                if (judge) { p.marked=enemy; s.begin("Urteilsmarke",ticks,s.level>=50?200:120); }
                else if (bonus) p.marked=null;
            }
            health.hit(w,enemy,hit,0);
        } else if (name.equals("Weihe")) {
            pay.run();
            p.ground=w.position;
            p.due=ticks+20;
            p.extra=extra;
            s.begin(name,ticks,161);
        } else if (name.equals("Schutzgelöbnis")) {
            if (!s.has("Schutzbund",ticks) || p.bond==null || !p.bond.alive() || !near(w,p.bond,15)
                    || !policy.allies().test(w.hero,p.bond.hero)) throw new IllegalArgumentException("Kein Schutzbund");
            pay.run();
            s.begin(name,ticks,s.level>=50?160:120);
        } else if (name.equals("Zuflucht des Lichts")) {
            pay.run();
            s.begin(name,ticks,120);
        } else if (name.startsWith("Segen ") || Set.of("Schutzbund","Lichtbrücke","Opfer des Lichts").contains(name)) {
            boolean gift=name.startsWith("Segen ");
            var target=ally(w,friendly,gift?20:name.equals("Opfer des Lichts")?12:15);
            if (target==null || target==w && !gift) throw new IllegalArgumentException("Gruppenmitglied wählen");
            int cost=Math.ceilDiv(w.book.maximum("Leben")*15,100);
            if (name.equals("Opfer des Lichts") && w.book.amount("Leben")<cost+1000)
                throw new IllegalArgumentException("Zu wenig Leben");
            pay.run();
            if (gift) target.book.gifts.put(w.hero,new Abilities.Gift(name,now+300000));
            else if (name.equals("Schutzbund")) {
                if (p.bond!=null) p.bond.links.removeIf(l->l.protector()==w);
                p.bond=target;
                p.since=ticks;
                s.begin(name,ticks,160);
            }
            else if (name.equals("Lichtbrücke")) { p.bridge=target; s.begin(name,ticks,200); }
            else { w.book.adjust("Leben",-cost,now); health.heal(w,target,cost*20L); }
        } else return pray(w,request,art,enemy,reference,friendly,ground);
        w.log(name);
        return name;
    }

    /** @param w paladin after movement, before damage */
    private void maintainHoly(Walker w) {
        var s=w.training;
        var p=s.paladin;
        if (!w.alive()) { radiating.remove(w); p.aura=""; p.bridge=null; p.ground=null; }
        if (s.warrior.guard && !wears(w,"shield")) s.warrior.guard(ticks,false);
        if (p.bridge!=null && (!s.has("Lichtbrücke",ticks) || walkers.get(p.bridge.hero)!=p.bridge
                || !p.bridge.alive() || !policy.allies().test(w.hero,p.bridge.hero))) p.bridge=null;
        if (p.bond!=null) {
            var b=p.bond;
            b.links.removeIf(l->l.protector()==w);
            if (!s.has("Schutzbund",ticks) || !w.alive() || !b.alive() || walkers.get(b.hero)!=b
                    || !policy.allies().test(w.hero,b.hero)) p.bond=null;
            else if (near(w,b,15)) b.links.add(new Settlement.Link(w,s.has("Schutzgelöbnis",ticks)?4500:3000,p.since));
        }
        if (p.pulseDue(ticks)) {
            for (var npc:new Npc[]{patrol,smith}) if (npc!=null && policy.allows(w,npc)
                    && (npc.threat.amount(w)>0 || npc==patrol && p.extra)
                    && new Navigation(geometry,0,List.of()).reached(p.ground,npc.position,4))
                magicHit(w,npc,"holy",30000L+2000L*s.stats.get(4),false);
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
        var state=w.training;
        var name=art.scope();
        if (state.ready>ticks || state.has("Zeitgewinn",ticks)) throw new IllegalArgumentException("Technik gesperrt");
        if (name.equals("Konzentrationsübung") || name.equals("Erholung")) {
            if (name.equals("Erholung") && retained(w.hero)) throw new IllegalArgumentException("Kampf läuft");
            state.pay(art,request,ticks,clock.millis());
            if (name.equals("Erholung")) state.resting=ticks;
            else state.begin(name,ticks,200);
            return name;
        }
        Body target=Priest.harmful(name)?enemy:w;
        if (!Priest.harmful(name) && !friendly.isEmpty() && !Set.of("Heilkreis","Zuflucht","Gruppenheilung","Gebet").contains(name))
            target=walkers.values().stream().filter(p->p.name.equals(friendly)).findFirst().orElse(null);
        if (target==null || w.book.pending()!=null || w.spells.active()) throw new IllegalArgumentException("Ziel oder Vorbereitung prüfen");
        var prayer=state.priest;
        prayer.action=name;
        prayer.target=target;
        prayer.reference=reference;
        prayer.ground=ground;
        prayer.attempt=attempt();
        prayer.group=team.apply(w.hero);
        prayer.death=target.book.life.saved().death();
        if (!validPrayer(w)) throw new IllegalArgumentException("Voraussetzung für Gebet fehlt");
        prayer.start(request,art,target,ticks,clock.millis());
        if (target instanceof Npc) { w.book.life.hostile(); w.shielded=false; }
        return name;
    }

    /** @param w caster
     * @return original target still eligible at this step */
    private boolean validPrayer(Walker w) {
        var p=w.training.priest;
        String name=p.action;
        if (Priest.harmful(name)) return w.resolve(p.reference)==p.target && near(w,p.target,Priest.range(name));
        if (!(p.target instanceof Walker target) || !member(w,target,w.training.job.equals("PALADIN")?15:Priest.range(name))) return false;
        if (Priest.raises(name)) {
            if (!target.book.life.space(clock.millis()) || !target.book.life.saved().death().equals(p.death)) return false;
            if (name.equals("Wiederbelebung")) return !sealed() && !retained(w.hero) && target.combat.session()==null;
            return recalls.available(p.group,p.attempt,encounter)
                    && encounter.members().contains(target.hero) && encounter.members().contains(w.hero)
                    && p.group.equals(team.apply(w.hero)) && p.group.equals(team.apply(target.hero));
        }
        return target.alive() && switch (name) {
            case "Heilkreis" -> ground(w,p.ground,20);
            case "Reinigung","Bann" -> cleanse.remove(target.hero,name.equals("Bann"),false);
            case "Rettungsgebet" -> !target.rescue;
            default -> true;
        };
    }

    /** @param w caster
     * @param target chosen member
     * @param group exclusive shield group
     * @param units whole capacity
     * @param duration ticks */
    private void protect(Walker w,Body target,int group,int units,int duration) {
        target.wards.removeIf(a->a.end<=ticks || a.left==0);
        if (target.wards.stream().anyMatch(a->a.priority==group && (a.left>units*10000L ||
                a.left==units*10000L && a.end>=ticks+duration))) return;
        target.wards.removeIf(a->a.priority==group);
        target.wards.add(new Settlement.Ward(w,group,ticks+duration,Set.of(),units));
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
        blessings.add(new Blessing(w,target,w.training.priest.ground,power,count,due));
    }

    /** Once per scheduled renewal, mark or circle. */
    private void pulses() {
        for (var b:List.copyOf(blessings)) {
            var w=b.owner;
            var target=b.target;
            if (walkers.get(w.hero)!=w && !(target instanceof Walker) || target!=null && (!target.alive()
                    || target.hero!=null && walkers.get(target.hero)!=target)) { blessings.remove(b); continue; }
            if (ticks<b.due) continue;
            if (target==null) for (var p:recipients(w,b.point,4,5,null,true)) health.heal(w,p,b.power);
            else if (target instanceof Npc npc) magicHit(w,npc,"shadow",b.power,false);
            else health.heal(w,target,b.power);
            blessings.remove(b);
            if (b.remaining>1) blessings.add(new Blessing(w,target,b.point,b.power,b.remaining-1,ticks+(target instanceof Npc?40:20)));
        }
    }

    /** @param w priest whose reservation has just committed */
    private void deliver(Walker w) {
        var p=w.training.priest;
        if (p.started==0) p.started=Math.max(1,clock.millis());
        var t=p.target;
        int wisdom=w.training.stats.get(4),intellect=w.training.stats.get(3);
        boolean master=w.training.level>=50;
        int shadow=w.training.path.equals("Schattenpriester")?11000:10000;
        if (w.training.core(p.action))
            w.training.active.remove("Konzentrationsübung");
        switch (p.action) {
            case "Rückruf","Wiederbelebung" -> {
                boolean battle=p.action.equals("Rückruf");
                var offer=offer(t.hero,w.name,battle?Revival.Route.RECALL:Revival.Route.PRAYER);
                if (battle) recalls.offer(offer.id(),new Recalls.Ticket(p.group,p.attempt,offer.until()));
            }
            case "Erneuerung" -> bless(w,t,50000L+2000L*wisdom,6);
            case "Heilkreis" -> bless(w,null,30000L+2000L*wisdom,8);
            case "Gebet" -> w.book.adjust("Mana",w.book.maximum("Mana")/20,clock.millis());
            case "Schattenmal" -> bless(w,t,Damage.scale(50000L+1500L*(intellect+wisdom),shadow),4);
            case "Lichtfunke" -> magicHit(w,(Npc)t,"holy",rolls.nextInt(12,19)*10000L+3000L*(intellect+wisdom),true);
            case "Stille" -> t.spells.interrupt("",ticks+40);
            case "Reinigung","Bann" -> cleanse.remove(t.hero,p.action.equals("Bann"),true);
            case "Rettungsgebet" -> { t.rescue=true; t.training.begin(p.action,ticks,120); }
            case "Schutzwort" -> protect(w,t,20,(20+2*wisdom)*(w.training.path.equals("Bewahrer")?115:100)/100,160);
            case "Zuflucht" -> recipients(w,w.position,10,4,null).forEach(a->protect(w,a,21,15+wisdom,master?160:120));
            case "Gruppenheilung" -> recipients(w,w.position,15,5,null).forEach(a->health.heal(w,a,150000L+6000L*wisdom));
            case "Heilwelle" -> {
                health.heal(w,t,p.direct());
                for (var a:recipients(w,t.position,8,master?3:2,(Walker)t))
                    if (a.book.amount("Leben")<a.book.maximum("Leben")) health.heal(w,a,p.direct()*6/10);
            }
            case "Seelenband" -> {
                var part=new Damage.Part("shadow",0,0,Damage.scale(90000L+2000L*(wisdom+intellect),shadow),false,false,false);
                var attack=new Damage.Attack(List.of(part),0,false,0,10000,0,0,false);
                var damage=Damage.resolve(attack,t.defence,rolls,(k,v)->v);
                released(w,t);
                engage(w,t);
                engage(t,w);
                var injured=recipients(w,w.position,15,1,null).getFirst();
                health.soul(w,t,damage,injured,master?4000:3000);
            }
            default -> health.heal(w,t,p.direct());
        }
        w.log(p.action+" · ausgelöst");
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

    /** @param w caster
     * @param target proposed ground
     * @param reach permitted radius
     * @return currently visible point */
    private boolean ground(Walker w,Point target,int reach) {
        return target!=null && target.x()>=0 && target.y()>=0 && target.x()<geometry.width() && target.y()<geometry.height()
                && Navigation.distance(w.position,target)<=reach
                && w.eyes.sight.sees(geometry,w.position,(int)target.x(),(int)target.y());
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
        var state=w.training;
        var mage=state.mage;
        var name=art.scope();
        if (state.has("Zeitgewinn",ticks) || state.ready>ticks || w.actions.interval(ticks)>0) throw new IllegalArgumentException("Zauber gesperrt");
        int reach=mage.range(name);
        if (reach>0 && !near(w,target,reach)) throw new IllegalArgumentException("Ziel oder Reichweite prüfen");
        if (name.startsWith("Geist ")) {
            if (w.spells.companion(ticks)==null) throw new IllegalArgumentException("Kein Geist");
            mage.order=name;
            mage.enemy=reference;
            state.remember(id,name);
            return name;
        }
        if (name.equals("Konzentrationsübung") || name.equals("Erholung")) {
            if (name.equals("Erholung") && retained(w.hero)) throw new IllegalArgumentException("Kampf läuft");
            state.pay(art,id,ticks,clock.millis());
            if (name.equals("Erholung")) state.resting=ticks;
            else state.begin(name,ticks,200);
            return name;
        }
        if (name.equals("Blinzeln") && (!ground(w,point,8) || !w.navigation(obstacles(w)).canMove(w.position,point))
                || name.equals("Flammenfeld") && !ground(w,point,20)
                || name.equals("Zauberstab") && !wears(w,"wand")
                || name.equals("Flammenstoß") && flames.stream().noneMatch(f->f.victim==target)
                || name.equals("Gegenzauber") && target.spells.casting().isEmpty()
                || name.equals("Elementargeist") && !w.navigation(obstacles(w)).canMove(w.position,w.position))
            throw new IllegalArgumentException("Voraussetzung für Zauber fehlt");
        mage.start(id,art,reach>0?target:w,ticks,clock.millis());
        mage.key=reference;
        mage.ground=point;
        mage.extra=extra;
        if (reach>0) { w.book.life.hostile(); w.shielded=false; }
        w.log(name);
        return name;
    }

    /** @param w caster
     * @param name exact school action
     * @param target independently checked target */
    private void impulse(Walker w,String name,Npc target) {
        var mage=w.training.mage;
        var power=mage.power(name,rolls);
        if (name.equals("Eislanze") && (target.training.has("Frost",ticks) || target.training.has("Eis",ticks)))
            power=power*125/100;
        boolean frost=w.training.path.equals("Frostmagier");
        boolean immune=target.defence.immune().contains("slow");
        if (frost && immune && name.equals("Frostpfeil")) power=power*110/100;
        var result=magicHit(w,target,Mage.school(name),power,true);
        if (result.total()<=0) return;
        if (name.equals("Frostpfeil") && !immune) target.training.begin(frost?"Eis":"Frost",ticks,80);
        if (name.startsWith("Feuerball") && w.training.path.equals("Feuermagier")) {
            flames.removeIf(f->f.caster==w && f.victim==target);
            long raw=result.parts().getFirst().raw();
            flames.add(new Flame(w,target,null,raw/15,ticks+40,w.training.level>=50?4:3,false));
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
        var hit=Damage.resolve(attack,recipient.defence,rolls,(kind,value)->direct?Damage.scale(value,directFactor(source,false)):value);
        released(source.responsible(),recipient);
        engage(source.responsible(),recipient);
        engage(recipient,source);
        if (direct && hit.total()>0) recipient.training.active.remove("Frostkreis");
        if (direct) health.hit(source,recipient,hit,0);
        else health.residual(source,recipient,hit);
        return hit;
    }

    /** @param w controlling mage
     * @param recipient original validated target */
    private void releaseMagic(Walker w,Body recipient) {
        var state=w.training;
        var mage=state.mage;
        var name=mage.action;
        mage.paid++;
        if (state.core(name))
            state.active.remove("Konzentrationsübung");
        var target=recipient instanceof Npc n?n:null;
        switch (name) {
            case "Meditation" -> w.book.adjust("Mana",w.book.maximum("Mana")/20,clock.millis());
            case "Zeitgewinn" -> { w.stop(); state.begin(name,ticks,60); }
            case "Blinzeln" -> {
                w.stop();
                w.before=w.position=mage.ground;
                members.put(w.hero,w.position);
                w.knowledge.observe(geometry,w.position,w.eyes.sight);
            }
            case "Barriere" -> protect(w,w,1,30+state.stats.get(3),160);
            case "Flammenfeld" -> flames.add(new Flame(w,null,mage.ground,mage.power(name,rolls),ticks+20,6,mage.extra));
            case "Frostkreis" -> sweep(w,null,5,180,mage.extra,5).forEach(n->n.training.begin(name,ticks,60));
            case "Verwandlung" -> {
                if (!target.defence.immune().contains("control")) {
                    target.actions.cancel();
                    target.training.begin(name,ticks,160);
                }
            }
            case "Magie lösen" -> target.wards.stream().filter(a->a.priority==1)
                    .max(java.util.Comparator.comparingInt(a->a.priority)).ifPresent(target.wards::remove);
            case "Gegenzauber" -> target.spells.interrupt(target.spells.casting(),ticks+60);
            case "Flammenstoß" -> sweep(w,null,28,180,mage.extra,8).stream()
                    .filter(n->n!=target && near(target,n,3)).limit(3).forEach(n->impulse(w,name,n));
            case "Arkane Welle" -> {
                w.heading=Math.toDegrees(Math.atan2(target.position.x()-w.position.x(),w.position.y()-target.position.y()));
                sweep(w,target,10,45,mage.extra,state.level>=50?6:4).forEach(n->impulse(w,name,n));
            }
            default -> {
                impulse(w,name,target);
                if (name.equals("Arkanstrahl") && mage.paid==3 && state.path.equals("Arkanist"))
                    w.book.adjust("Mana",6000,clock.millis());
            }
        }
        w.log(name+" · ausgelöst");
    }

    /** @param w mage
     * @param recipient originally authorised target
     * @return whether the spell is still permitted */
    private boolean permitsMagic(Walker w,Body recipient) {
        var mage=w.training.mage;
        String name=mage.action;
        if (recipient!=w && (w.resolve(mage.key)!=recipient || !near(w,recipient,mage.range(name)))) return false;
        return switch (name) {
            case "Blinzeln" -> ground(w,mage.ground,8) && w.navigation(obstacles(w)).canMove(w.position,mage.ground);
            case "Flammenfeld" -> ground(w,mage.ground,20);
            case "Elementargeist" -> w.navigation(obstacles(w)).canMove(w.position,w.position);
            case "Zauberstab" -> wears(w,"wand");
            case "Gegenzauber" -> !recipient.spells.casting().isEmpty();
            default -> true;
        };
    }

    /** @param w controlling mage */
    private void spirit(Walker w) {
        var spirit=w.spirit;
        var mage=w.training.mage;
        if (spirit==null || mage.order.equals("Geist hält inne")) return;
        if (Navigation.distance(spirit.position,w.position)>2) {
            spirit.path=spirit.navigation(obstacles(w)).route(spirit.position,w.position,1);
            if (!spirit.path.isEmpty()) spirit.advance(5,obstacles(w));
            inhabitants.put(spirit,spirit.position);
        }
        if (mage.next>ticks || mage.order.equals("Geist folgt")) return;
        var target=mage.order.equals("Geist greift an")?w.resolve(mage.enemy):w.actions.target();
        if (target==null && mage.order.equals("Geist greift an")) {
            mage.enemy="";
            mage.order="Geist folgt";
        }
        if (target instanceof Npc npc && policy.allows(spirit,target) && near(spirit,target,15)
                && w.eyes.actor(geometry,w.position,npc,npc==patrol?Perception.DRAGON:GUARD,ticks,Set.of())!=null) {
            magicHit(spirit,npc,"arcane",60000,true);
            mage.next=ticks+40;
        }
    }

    /** Each field uses its original point. Burning refreshes only the source's own timer. */
    private void flames() {
        for (var fire:List.copyOf(flames)) {
            var w=fire.caster;
            if (walkers.get(w.hero)!=w || fire.victim!=null && !fire.victim.alive()) { flames.remove(fire); continue; }
            if (ticks<fire.step) continue;
            if (fire.victim!=null) {
                if (policy.residual(w,fire.victim)) magicHit(w,fire.victim,"fire",fire.power,false);
            } else java.util.stream.Stream.<Npc>of(patrol,smith)
                    .filter(n->n!=null && policy.allows(w,n) && (n.threat.amount(w)>0 || fire.extra && n==patrol))
                    .filter(n->Navigation.distance(n.position,fire.centre)<=3)
                    .filter(n->new Navigation(geometry,0,List.of()).reached(fire.centre,n.position,3))
                    .limit(5).forEach(n->magicHit(w,n,"fire",fire.power,false));
            flames.remove(fire);
            if (fire.left>1) flames.add(new Flame(w,fire.victim,fire.centre,fire.power,ticks+(fire.victim==null?20:40),
                    fire.left-1,fire.extra));
        }
    }

    /** @param caster character with a server-selected spell definition */
    private void cast(Walker caster) {
        if (caster.training.job.equals("PRIEST") || caster.training.job.equals("PALADIN")) {
            for (var released:caster.spells.step(ticks,clock.millis(),List.of(),(s,t)->validPrayer(caster)))
                deliver(caster);
            return;
        }
        if (caster.training.job.equals("MAGE")) {
            for (var released:caster.spells.step(ticks,clock.millis(),List.of(),(s,t)->permitsMagic(caster,t)))
                releaseMagic(caster,released.recipient());
            return;
        }
        var candidates=new java.util.ArrayList<Body>(residents);
        candidates.add(patrol);
        var released=caster.spells.step(ticks,clock.millis(),candidates,
                (source,recipient)->switch (caster.spellShape) {
                    case SPIRIT -> source==recipient;
                    case BOLT -> caster.resolve(caster.spellKey)==recipient;
                    case CIRCLE,CHAIN -> recipient==patrol && policy.allows(caster,recipient) && caster.eyes.actor(geometry,caster.position,patrol,
                            Perception.DRAGON,ticks,Set.of())!=null;
                });
        for (var effect:released) {
            var part=new Damage.Part(effect.school(),0,0,effect.power(),false,false,true);
            var attack=new Damage.Attack(List.of(part),0,false,500,15000,0,0,false);
            var result=Damage.resolve(attack,effect.recipient().defence,rolls,(kind,value)->value);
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
    public Abilities abilities(UUID id) { reconcileRevival(); return walkers.get(id).book; }

    /** @param id verified hero
     * @param book restored personal state */
    public void abilities(UUID id,Abilities book) {
        walkers.get(id).book=book;
        refreshLife(walkers.get(id));
    }

    /**
     * @param id verified active character
     * @return private exploration for checkpointing and presentation
     */
    public Knowledge knowledge(UUID id) {
        var w=walkers.get(id);
        if (w.knowledge.outdated(geometry)) w.knowledge.observe(geometry,w.position,w.eyes.sight);
        return w.knowledge;
    }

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
            persist.accept(new Intervention(action,key,walker.position,point,"","",null));
            walker.stop();
            walker.before=walker.position=point;
            walker.knowledge.observe(geometry,point,walker.eyes.sight);
            walker.notice="Versetzt";
            members.put(id,point);
            return key;
        }
        if (action.equals("relocate")) {
            if (!key.equals("dragon") || !patrol.navigation(List.of()).canMove(point,point)
                    || walkers.values().stream().anyMatch(w->Navigation.distance(w.position,point)<w.radius+patrol.radius))
                throw new IllegalArgumentException("Ungültiger NPC-Standort.");
            persist.accept(new Intervention(action,key,patrol.position,point,"","",null));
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
        stock=next;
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
        walkers.forEach((id,w)->entries.add(new Entry("player",id.toString(),w.name,w.position,-1)));
        entries.add(new Entry("npc","dragon",patrol.name,patrol.position,-1));
        for (var npc:residents) entries.add(new Entry("npc",npc.name,npc.name,npc.position,-1));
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
                double dx=w.position.x()-Math.clamp(w.position.x(),d.x(),d.x()+1);
                double dy=w.position.y()-Math.clamp(w.position.y(),d.y(),d.y()+1);
                if (dx*dx+dy*dy<=w.radius*w.radius)
                    throw new IllegalArgumentException("Spieler auf Feld "+d.x()+"/"+d.y());
            }
            for (var npc:residents) check(preview,npc.position,npc.radius,"NPC");
            check(preview,patrol.position,patrol.radius,"NPC");
            check(preview,patrol.home(),patrol.radius,"Patrouille");
            if (smith!=null) check(preview,smith.threat.home(),smith.radius,"Dorfschmied");
            for (var item:stock.pieces().values()) if (item.position()!=null)
                check(preview,item.position(),0,"Bodenstück");
        } else {
            check(preview,dragonStart,patrol.radius,"NPC-Start");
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
        var self = walkers.get(id);
        var ground=new LinkedHashMap<String,Point>();
        var types=new LinkedHashMap<String,String>();
        var carried=new HashSet<String>();
        var worn=new LinkedHashMap<UUID,Set<String>>();
        var gear=new LinkedHashMap<String,String>();
        var local=itemsNear(self);
        candidatesTested+=local.size();
        var loose=new HashSet<String>();
        for (var item : local) {
            if (item.position()!=null) {
                if (ground.size()<ItemStock.MAX_GROUND && self.eyes.ground(geometry,self.position,item,item.position(),ticks,ground,types))
                    loose.add(item.id());
            } else if (item.equipped() && Game.ITEM_TYPES.containsKey(item.typeId())) {
                var owner=UUID.fromString(item.owner());
                if (walkers.containsKey(owner)) {
                    String key=owner.equals(id)?item.id():"worn-"+item.typeId();
                    worn.computeIfAbsent(owner,ignored -> new HashSet<>()).add(key);
                    gear.put(key,item.typeId());
                }
            } else if (id.toString().equals(item.owner()) && !Craft.inserted(item) && !Custody.stored(item)) {
                carried.add(item.id());
                types.put(item.id(),item.typeId());
            }
        }
        if (beacon!=null) {
            self.eyes.ground(geometry,self.position,null,beacon,ticks,ground,types);
        }
        var actors=new java.util.ArrayList<org.jadv.protocol.Actor>();
        double reach=Math.max(2.08,actorRange*self.eyes.sight.metres()/30);
        var candidates=within(self.position,Math.nextUp(reach));
        var nearby=new HashSet<Body>();
        var inhabitants=residentsNear(self);
        candidatesTested+=candidates.size()+inhabitants.size()+1+(beacon==null?0:1);
        for (var key:candidates) {
            var w=walkers.get(key);
            nearby.add(w);
            var equipment=worn.getOrDefault(key,Set.of());
            var actor=w==self?w.view(ticks,equipment):
                    self.eyes.actor(geometry,self.position,w,apparent(w,self.position),ticks,equipment);
            if (actor!=null) {
                actors.add(actor);
                for (String item:actor.equipped()) types.put(item,gear.get(item));
            }
        }
        for (var npc:inhabitants) {
            nearby.add(npc);
            var view=self.eyes.actor(geometry,self.position,npc,GUARD,ticks,Set.of());
            if (view!=null) actors.add(view);
        }
        self.eyes.retain(nearby,loose);
        var dragon=self.eyes.actor(geometry,self.position,patrol,Perception.DRAGON,ticks,Set.of());
        if (dragon!=null) actors.add(dragon);
        visible+=actors.size()+ground.size();
        return new Frame(++self.viewNumber,actors,ground,types,carried,self.gait,self.notice,self.reply);
    }

    /** @param id verified owner
     * @param job class family
     * @param level current level
     * @param path trained direction
     * @param stats base attributes */
    public void train(UUID id,String job,int level,String path,List<Integer> stats) {
        var w=walkers.get(id);
        if (w.family==null || !w.family.name().equals(job)) throw new IllegalArgumentException("Falsche Ausbildung");
        w.training.load(job,level,path,stats);
    }

    /** @param id active owner
     * @param practice verified skills in tenths */
    public void mastery(UUID id,Map<String,Integer> practice) {
        walkers.get(id).training.rogue.stealth=practice.getOrDefault("Schleichen",0)/10;
        walkers.get(id).training.priest.healing=practice.getOrDefault("Heilkunst",0)/10;
        walkers.get(id).training.mage.fire=practice.getOrDefault("Feuer",0)/10;
    }

    /** @param name exact title
     * @param scope cooldown
     * @param cost visible currency */
    public record Technique(String name,String scope,String cost) {}

    /** @param id authenticated character
     * @return own unlocked techniques */
    public List<Technique> training(UUID id) {
        var school=walkers.get(id).training;
        return school.arts().stream().map(a->new Technique(a.title(),a.scope(),school.cost(a,ticks)+" "+a.pool())).toList();
    }

    /** @param id authenticated character
     * @return personal stance */
    public String posture(UUID id) {
        var school=walkers.get(id).training;
        if (school.job.equals("PALADIN")) return holyStatus((Walker)school.owner);
        if (school.job.equals("ROGUE")) {
            var w=(Walker)school.owner;
            var blade=hand(w,"main");
            var poison=blade==null || blade.craft()==null?null:blade.craft().coating();
            var ammo=ammunition(w);
            return (school.rogue.sneaking?"Schleichen":"Sichtbar")+(school.has("Rauchbombe",ticks)?" · Rauch":"")
                    +" · Pfeile "+(ammo==null?0:ammo.units())+(school.rogue.reload?" · Nachladen":"")
                    +" · Gift "+(poison!=null && poison.until()>clock.millis()?poison.charges():0);
        }
        if (school.job.equals("PRIEST")) {
            var w=(Walker)school.owner;
            var rows=new java.util.ArrayList<String>();
            for (var other:recipients(w,w.position,25,5,null)) {
                long shield=other.wards.stream().filter(a->a.end>ticks).mapToLong(a->a.left).sum();
                long count=blessings.stream().filter(b->b.owner==w && b.target==other).mapToLong(b->b.remaining).sum();
                rows.add(other.name+" · Leben "+other.book.amount("Leben")/1000+" / "+other.book.maximum("Leben")/1000
                        +" · Schutz "+shield/Damage.ONE+" · Erneuerung "+count
                        +(cleanse.remove(other.hero,false,false)?" · Reinigung":"")+(cleanse.remove(other.hero,true,false)?" · Bann":""));
            }
            return String.join("\n",rows);
        }
        if (school.job.equals("MAGE")) {
            var w=school.owner;
            var details=new java.util.ArrayList<String>();
            for (String key:List.of("fire","frost","arcane")) {
                String label=key.equals("fire")?"Feuer":key.equals("frost")?"Frost":"Arkan";
                long left=w.spells.locked(key,ticks);
                if (left>0) details.add(label+" gesperrt "+left+" ms");
                if (w.spells.casting().equals(key)) details.add(label+" · Vorbereitung "+school.mage.action);
            }
            for (var ward:w.wards) if (ward.source==w && ward.end>ticks && ward.left>0)
                details.add("Barriere "+ward.left/Damage.ONE+" · "+Math.ceilDiv(ward.end-ticks,20)+" s");
            var spirit=w.spells.companion(ticks);
            if (spirit!=null) details.add("Geist "+Math.ceilDiv(spirit.end-ticks,20)+" s · "+school.mage.order);
            return String.join("\n",details);
        }
        if (!school.job.equals("WARRIOR")) return "";
        return school.warrior.stance+(school.warrior.guard?" · Deckung":"");
    }

    /** @param id authenticated character
     * @return relative stamina regeneration */
    public int recovery(UUID id) {
        var school=walkers.get(id).training;
        return (school.warrior.guard?2500:10000)*(100+(school.has("Durchhalteruf",ticks)?15:0)+(aura(school.owner,"Zuversicht")?10:0))/100;
    }

    /** @param actor origin
     * @param key authorised equipment type
     * @return usable equipped instance */
    private boolean wears(Body actor,String key) {
        return stock!=null && stock.pieces().values().stream().anyMatch(p->p.equipped()
                && actor.hero.toString().equals(p.owner()) && p.typeId().equals(key)
                && (p.craft()==null || p.craft().intact()));
    }

    /** @param w origin
     * @param other visible target
     * @param limit allowed range
     * @return unobstructed target */
    private boolean near(Body w,Body other,double limit) {
        return other!=null && Navigation.distance(w.position,other.position)<=limit
                && w.actions.reaches(other,new Actions.Weapon("",limit,0,1,1,0));
    }

    /** @param w caster
     * @param name visible ally
     * @param radius cast radius
     * @return living party member or null */
    private Walker ally(Walker w,String name,double radius) {
        if (name.equals(w.name) || name.isEmpty()) return w;
        for (var friend:walkers.values()) if (friend.name.equals(name) && friend.alive() && near(w,friend,radius)
                && policy.allies().test(w.hero,friend.hero)
                && w.eyes.actor(geometry,w.position,friend,friend.optics,ticks,Set.of())!=null) return friend;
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
        for (var n:new Npc[]{patrol,smith}) {
            if (n==null || n==main || !policy.allows(w,n) || !w.actions.secondary(n,area)) continue;
            var view=w.eyes.actor(geometry,w.position,n,n==patrol?Perception.DRAGON:GUARD,ticks,Set.of());
            if (view!=null && view.attitude()!=0 && (n.threat.amount(w)>0 || extra && view.attitude()<0)) result.add(n);
        }
        result.sort(java.util.Comparator.comparingDouble(n->n==main?-1:Navigation.distance(w.position,n.position)));
        return result.stream().limit(count).toList();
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
        var school=w.training;
        var prior=school.used.get(request);
        if (prior!=null) {
            if (!prior.equals(name)) throw new IllegalArgumentException("Abweichende Technik");
            return "Bereits ausgeführt";
        }
        var art=school.arts().stream().filter(a->a.title().equals(name)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Nicht gelernt"));
        if (!w.alive() || school.warrior.charge!=null || w.actions.phase()==Actions.Phase.SWITCH) throw new IllegalArgumentException("Technik gesperrt");
        var target=(Npc)w.resolve(reference);
        long now=clock.millis();
        if (school.job.equals("PALADIN") && !name.equals("Deckung") && !name.equals("Schildstoß"))
            return holy(w,request,art,target,reference,friendly,extra,point);
        if (school.job.equals("ROGUE")) return trick(w,request,art,target,reference,point,extra);
        if (school.job.equals("PRIEST")) return pray(w,request,art,target,reference,friendly,point);
        if (school.job.equals("MAGE")) return magic(w,request,art,target,reference,extra,point);
        var fighter=school.warrior;
        Runnable pay=()->school.pay(art,request,ticks,now);
        switch (name) {
            case "Defensiv","Offensiv","Ausgeglichen" -> {
                if (fighter.change>ticks || fighter.stance.equals(name)) throw new IllegalArgumentException("Haltung gesperrt");
                pay.run();
                fighter.change=ticks+20;
                fighter.stance=name;
            }
            case "Deckung" -> {
                if (!wears(w,"shield")) throw new IllegalArgumentException("Schild fehlt");
                pay.run();
                w.actions.cancel();
                fighter.guard(ticks,!fighter.guard);
            }
            case "Kampfschrei" -> { pay.run(); fighter.gain(20000,ticks,false); }
            case "Zweite Luft" -> { pay.run(); fighter.pulses=5; fighter.pulse=ticks+20; }
            case "Abfangen","Bewachen" -> {
                boolean intercept=name.equals("Abfangen");
                var other=ally(w,friendly,intercept?15:10);
                if (other==null || other==w || other.training.warrior.watched==w || other.training.warrior.intercept==w)
                    throw new IllegalArgumentException("Kein Schutz möglich");
                pay.run();
                if (intercept) { fighter.intercept=other; school.begin(name,ticks,160); }
                else fighter.watched=fighter.watched==other?null:other;
            }
            case "Schlachtruf","Verteidigungsruf","Durchhalteruf" -> {
                pay.run();
                fighter.cry=name;
                fighter.allies=walkers.values().stream().filter(b->b.alive() && (b==w ||
                        policy.allies().test(id,b.hero) && near(w,b,20))).map(b->(Body)b).toList();
                school.begin("Ruf",ticks,2400);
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
                    int life=50+10*school.stats.get(2);
                    w.book.maximum("Leben",life*120/100,retained(id));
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
        var school=w.training;
        var fighter=school.warrior;
        var weapon=w.weapon();
        if (target==null || fighter.guard || fighter.charge!=null || w.actions.phase()==Actions.Phase.WINDUP)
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
        if (range==0?!w.actions.reaches(target,weapon):!near(w,target,range))
            throw new IllegalArgumentException("Außer Reichweite");
        if (name.equals("Schildstoß") && !wears(w,"shield") || name.equals("Gegenangriff") && !school.has("Konter",ticks)
                || name.equals("Hinrichten") && (long)target.book.amount("Leben")*5>target.book.maximum("Leben")
                || name.equals("Doppelschlag") && !dualWielding(w))
            throw new IllegalArgumentException("Voraussetzung fehlt");
        if (charge) {
            if (Navigation.distance(w.position,target.position)<4 || target.altitude>w.height+weapon.reach())
                throw new IllegalArgumentException("Kein Sturmweg");
            var route=w.plan().route(w.position,target.position,w.radius+target.radius+weapon.reach());
            if (route.isEmpty()) throw new IllegalArgumentException("Kein Weg");
            pay.run();
            w.actions.cancel();
            w.stop();
            w.target=target.position;
            w.path=route;
            fighter.charge=target;
            fighter.arrival=ticks+40;
        } else pay.run();
        w.book.life.hostile();
        w.shielded=false;
        if (charge) return;
        w.heading=Math.toDegrees(Math.atan2(target.position.x()-w.position.x(),w.position.y()-target.position.y()));
        if (name.equals("Schwachstelle erkennen")) { school.begin(name,ticks,200); fighter.weak=target; return; }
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
        if (!enemy.threat.provoke(actor,ticks,60)) return;
        released(actor,enemy);
        engage(actor,enemy);
        engage(enemy,actor);
        alerted.add(enemy);
        if (enemy==patrol || enemy==smith)
            hostile(enemy,actor,"taunt",1);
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
        var school=w.training;
        var fighter=school.warrior;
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
        int strength=store.limits(stock,w.hero.toString()).strength();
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
            var attack=Damage.melee(i==0?type:secondary.typeId(),strength,school.stats.get(1),target.behind(w));
            var hit=new Damage.Attack(attack.parts(),0,i==1,chance,15000,0,0,attack.rear());
            int scale=factor;
            var result=Damage.resolve(hit,defence(target),rolls,(kind,value)->Damage.scale(value,scale));
            health.hit(w,target,result,w.drain);
            if (result.total()==0) continue;
            switch (name) {
                case "Sturmangriff" -> fighter.gain(15000,ticks,false);
                case "Schildstoß" -> {
                    if (target.spells.active()) target.spells.interrupt(target.spells.casting(),ticks+60);
                    target.actions.cancel();
                }
                case "Gegenangriff" -> school.active.remove("Konter");
                case "Rüstungsspalter" -> target.training.begin(name,ticks,160);
                case "Entwaffnen" -> { target.actions.cancel(); target.training.begin(name,ticks,60); }
                case "Kniesehnenhieb" -> target.training.begin(name,ticks,80);
                case "Verwüstung" -> school.begin(name,ticks,60);
                default -> { }
            }
        }
    }

    /** @param actor affected combatant
     * @return effective defences before this strike */
    private Damage.Defence defence(Body actor) {
        var base=actor.defence;
        var school=actor.training;
        var odds=base.chances();
        int parry=school.warrior.trained("Waffenmeister",10) || school.path.equals("Duellant")?500:0;
        int armour=base.armour()*(school.has("Rüstungsspalter",ticks)?85:100)/100;
        armour=armour*(100+(school.has("Verteidigungsruf",ticks)?10:0)+(aura(actor,"Standhaftigkeit")?10:0))/100;
        return new Damage.Defence(new Damage.Chances(odds.dodge(),Math.min(10000,odds.parry()+parry),odds.block()),
                armour,base.percent(),base.flat(),base.immune(),base.resistance(),base.protection(),base.reduction());
    }

    /** @param npc attacker
     * @param hit defender
     * @return one adjudicated attack */
    private Damage.Hit defend(Npc npc,Body hit) {
        var training=hit.training;
        var fighter=training.warrior;
        var attack=Damage.melee("",npc==patrol?40:10,10,hit.behind(npc));
        var defence=defence(hit);
        var result=Damage.resolve(attack,defence,rolls,(k,v)->Damage.scale(v,training.has("Zeitgewinn",ticks)?3000:fighter.incoming(ticks)));
        if (result.reaction()==Damage.Reaction.PARRY && training.path.equals("Duellant"))
            training.begin("Parade",ticks,40);
        if (!training.job.equals("WARRIOR") && !training.job.equals("PALADIN")) return result;
        boolean parry=!attack.rear() && training.has("Meisterparade",ticks);
        if (parry || result.parts().isEmpty()) {
            var part=attack.parts().getFirst();
            long nominal=(part.min()+part.max())*5000L+part.bonus();
            fighter.taken(ticks,nominal,parry || result.reaction()==Damage.Reaction.PARRY?75:50);
            if (parry) {
                training.active.remove("Meisterparade");
                return new Damage.Hit(Damage.Reaction.PARRY,false,List.of(),0);
            }
            return result;
        }
        var part=result.parts().getFirst();
        if (!fighter.guard || attack.rear() || defence.immune().contains(part.type())) {
            fighter.taken(ticks,part.blocked(),100);
            return result;
        }
        long potential=Damage.scale(part.raw(),ticks<fighter.perfect?10000:5000);
        long prevented=fighter.block(ticks,potential,clock.millis());
        fighter.taken(ticks,prevented,100);
        long after=part.raw()-prevented;
        after=Math.max(after/10,after*100/(100L+defence.armour()));
        after=Damage.scale(Damage.scale(after,10000-defence.resist(part.type())),fighter.incoming(ticks));
        return new Damage.Hit(Damage.Reaction.BLOCK,result.critical(),
                List.of(new Damage.Portion(part.type(),part.raw(),prevented,after)),after);
    }

    /** @param w active owner
     * @param fighter warrior state
     * @param protectedBody old recipient */
    private void unlink(Walker w,Warrior fighter,Body protectedBody) {
        if (protectedBody!=null) protectedBody.links.removeIf(l->l.protector()==w && fighter.links.contains(l));
    }

    /** @param w active owner */
    private void maintain(Walker w) {
        var school=w.training;
        var fighter=school.warrior;
        if (school.active.containsKey("Rettungsgebet") && !school.has("Rettungsgebet",ticks)) {
            w.rescue=false;
            school.active.remove("Rettungsgebet");
        }
        if (school.job.equals("PALADIN")) { maintainHoly(w); return; }
        if (!school.job.equals("WARRIOR")) return;
        for (var entry:fighter.recipients) unlink(w,fighter,entry);
        fighter.links.clear();
        fighter.recipients.clear();
        if (!w.alive()) return;
        if ((fighter.guard || school.has("Schildwall",ticks)) && !wears(w,"shield")) {
            fighter.guard(ticks,false);
            school.active.remove("Schildwall");
        }
        if (school.active.containsKey("Letztes Aufgebot") && !school.has("Letztes Aufgebot",ticks)) {
            w.book.maximum("Leben",50+10*school.stats.get(2),retained(w.hero));
            school.active.remove("Letztes Aufgebot");
        }
        if (!school.has("Abfangen",ticks)) fighter.intercept=null;
        if (!school.has("Ruf",ticks)) fighter.allies=List.of();
        else fighter.allies=fighter.allies.stream().filter(friend->walkers.get(friend.hero)==friend).toList();
        for (var friend:fighter.allies) if (friend.alive() && (friend==w || policy.allies().test(w.hero,friend.hero)))
            friend.training.begin(fighter.cry,ticks,1);
        for (var target:new Body[]{fighter.watched,fighter.intercept}) {
            if (target==null || fighter.recipients.contains(target)) continue;
            if (!target.alive() || walkers.get(target.hero)!=target || !policy.allies().test(w.hero,target.hero)) {
                if (fighter.watched==target) fighter.watched=null;
                if (fighter.intercept==target) fighter.intercept=null;
                continue;
            }
            if (!near(w,target,10)) continue;
            int share=target==fighter.intercept?(fighter.trained("Verteidiger",30)?5000:4000):1000;
            var link=new Settlement.Link(w,share,ticks);
            fighter.links.add(link);
            fighter.recipients.add(target);
            target.links.add(link);
        }
        if (fighter.pulses>0 && ticks>=fighter.pulse) {
            health.heal(w,w,w.book.maximum("Leben")*10L/25);
            fighter.pulses--;
            fighter.pulse+=20;
        }
        if (fighter.charge instanceof Npc enemy) {
            if (!policy.allows(w,enemy) || ticks>=fighter.arrival || !near(w,enemy,18)) {
                w.path.clear();
                fighter.charge=null;
            } else if (w.actions.reaches(enemy,w.weapon())) {
                w.path.clear();
                fighter.charge=null;
                weaponStrike(w,enemy,"Sturmangriff");
            }
        }
    }

    /** @param npc affected enemy
     * @param source threat creator
     * @param amount actual credited points */
    private void threaten(Npc npc,Body source,long amount) {
        long value=Damage.scale(amount,source.training.warrior.threat());
        for (var link:source.links) if (link.protector().training.warrior.watched==source) {
            long moved=value/5;
            npc.threat.add(link.protector(),moved,ticks);
            value-=moved;
            break;
        }
        npc.threat.add(source,value,ticks);
    }

    /** Motion state that survives reconnect but never a logout. */
    private final class Walker extends Body {
        /** Revision for the cached movement penalty. */
        private java.lang.ref.WeakReference<ItemStock> weighed=new java.lang.ref.WeakReference<>(null);
        /** Last base strength or null while equipment effects may expire. */
        private Integer strength;
        /** Total weight for the stock revision. */
        private long grams;
        /** Mobility for the current possessions. */
        private Packing.Load burden;

        /** Private ordering even for immediate updates within the same simulation tick. */
        long viewNumber;
        /** Fixed terrain only. */
        final Knowledge knowledge;
        /** Private visibility history. */
        final Perception eyes;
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
        /** Position at a failed authoritative step, to bound retries. */
        Point stalled;
        /** Claim waiting for arrival. */
        Command pickup;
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
        Spells.Spirit spirit;
        /** True only inside the final revalidation of a switch. */
        boolean committing;

        /** @param apply command with original private revision
         * @return preliminary status, never a transfer receipt */
        String switchWeapon(Runnable apply) {
            boolean started=actions.change(ticks,()->{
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
            if (family==null || Set.of("chest","legs","boots","ring").contains(item.typeId()) || Gear.bag(item.typeId())) return true;
            return Gear.permits(family,item.typeId());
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
            if (key==null || key.isBlank()) return null;
            for (var candidate:new Body[]{patrol,smith}) {
                if (candidate==null || !policy.allows(this,candidate)) continue;
                var actor=eyes.actor(geometry,position,candidate,candidate==patrol?Perception.DRAGON:GUARD,ticks,Set.of());
                if (actor!=null && actor.attitude()!=0 && key.equals(Long.toString(actor.reference()))) return new Selection(candidate,actor.reference());
            }
            return null;
        }

        /** Read the effective main hand again before advancing the swing.
         * @return current weapon definition with instance binding */
        Actions.Weapon weapon() {
            return Actions.melee(stock==null?null:hand(this,"main"));
        }

        /** @param id character with a pending attack */
        void strike(UUID id) {
            var phase=actions.phase();
            var held=weapon();
            var hit=actions.step(ticks,held,o->resolve(Long.toString(o.ref()))==o.body(),this::plan);
            if (actions.phase()==Actions.Phase.WINDUP && phase!=Actions.Phase.WINDUP) engage(this,actions.target());
            if (hit!=null) {
                released(this,hit);
                engage(this,hit);
                engage(hit,this);
                var type=held.key().isEmpty()?"":stock.pieces().get(held.key()).typeId();
                int strength=stock==null?10:store.limits(stock,id.toString()).strength();
                var attack=Damage.melee(type,strength,training.stats.get(1),hit.behind(this));
                var result=Damage.resolve(attack,defence(hit),rolls,(kind,value)->Damage.scale(
                        Damage.scale(value,training.warrior.offence(ticks,hit)),(training.has("Schlachtruf",ticks)?1000:0)+directFactor(this,true)));
                if (result.total()>0) training.warrior.gain(held.interval()*250,ticks,false);
                if (training.job.equals("ROGUE") && hit instanceof Npc npc) {
                    var main=hand(this,"main");
                    contact(this,npc,main,result,0);
                    var other=hand(this,"off");
                    if (other!=null && other!=main && other.typeId().equals("dagger") && ticks>=training.rogue.secondary) {
                        var side=Damage.melee("dagger",strength,training.stats.get(1),hit.behind(this));
                        var off=new Damage.Attack(side.parts(),0,true,500,15000,0,0,side.rear());
                        contact(this,npc,other,Damage.resolve(off,defence(hit),rolls,(k,v)->v),0);
                        training.rogue.secondary=ticks+20;
                    }
                } else health.hit(this,hit,result,drain);
                notice="Trefferwert "+result.rounded()+(result.critical()?" · kritisch":"");
                log(notice);
            }
            else if (phase==Actions.Phase.WINDUP && actions.phase()==Actions.Phase.RECOVERY)
                notice="Ziel außer Reichweite";
            if (!actions.busy() || actions.phase()==Actions.Phase.FREE) {
                animate(path.isEmpty()?"idle":gait,ticks,false);
            }
        }

        /** Selected gait. */
        String gait="walk";
        /** Current personal feedback. */
        String notice="";
        /** Last processed intention. */
        String reply="";
        /** End of an attack or block. */
        long gestureUntil;

        /**
         * @param name public character name
         * @param position validated spawn
         * @param radius footprint in metres
         * @param race server attributes
         * @param memory personal exploration
         */
        Walker(String name,Point position,double radius,Race race,Map<Integer,String> memory) {
            super(Party.this.geometry,name,position,radius);
            height=race.heightCm()/100.0;
            baseVision=currentVision=race.vision();
            eyes=new Perception(currentVision);
            knowledge=new Knowledge(memory);
            knowledge.observe(geometry,position,eyes.sight);
            visibility=race.visibility();
            optics=new Sight.Target(race.heightCm()*10,race.visibility());
        }

        /** @return a fresh planner using only this character's current knowledge */
        Navigation plan() {
            planned=knowledge.barriers();
            var known=knowledge.routeMap(geometry);
            var bodies=patrol.alive() && patrol.blocksPlayers() && eyes.sight.detail(geometry,position,patrol.position,
                    Perception.DRAGON,false)!=Sight.Detail.HIDDEN
                    ?List.of(new org.jadv.protocol.Obstacle("npc",patrol.position.x(),patrol.position.y(),patrol.radius))
                    :List.<org.jadv.protocol.Obstacle>of();
            return new Navigation(known,radius,bodies);
        }

        /**
         * @param planner knowledge after a discovery
         * @return whether the original goal is still reachable
         */
        boolean replan(Navigation planner) {
            if (training.warrior.charge!=null || target==null) {
                training.warrior.charge=null;
                blocked();
                return false;
            }
            path=planner.route(position,target,pickup==null?followGap:Game.REACH);
            if (!path.isEmpty()) return true;
            blocked();
            return false;
        }

        /** Cancel an obstructed trip without describing hidden terrain. */
        void blocked() {
            notice="Weg blockiert";
            stop();
        }

        /** Cancels all pending movement. */
        void stop() {
            training.warrior.charge=null;
            arrive();
        }

        /** Normal arrival keeps the strike for combat maintenance. */
        void arrive() {
            checked=null;
            stalled=null;
            if (pickup!=null) reply=pickup.requestId();
            pickup=null;
            followGap=0;
            target=null;
            path.clear();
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
                && farmer.combat.session()==null && near(w,farmer,3)
                && w.eyes.actor(geometry,w.position,farmer,GUARD,ticks,Set.of())!=null?farmerId:null;
    }

    /** @param id verified owner
     * @return enforce the workshop radius without revealing obstructed terrain */
    public boolean station(UUID id) {
        return canSpeak(id) && living(id) && !retained(id) && near(walkers.get(id),smith,2);
    }

    /** @param id verified owner starting a public interaction */
    public void reveal(UUID id) { walkers.get(id).training.rogue.reveal(); }

    /** @param id active visitor
     * @return whether the smith is visible and within unobstructed conversation range */
    public boolean canSpeak(UUID id) {
        var w=walkers.get(id);
        return smith!=null && smith.alive() && w!=null && w.alive() && w.navigation(List.of()).reached(w.position,smith.position,3)
                && w.eyes.identifies(geometry,w.position,smith,GUARD,ticks);
    }

    /** Stationary nonblocking inhabitants. */
    private final List<Npc> residents=new java.util.ArrayList<>();
    /** Cumulative candidate and disclosed object counts across personal views. */
    private long candidatesTested,visible;

    /** @return process and instance measurements without object identities */
    public String report() {
        return "Kandidaten "+candidatesTested+" Sichtbar "+visible+" Sichtlinien "+Sight.rays.sum()
                +" NPC "+(1+residents.size())+" Stücke "+(stock==null?0:stock.pieces().size())+"\n"
                +Navigation.paths.report("Wege");
    }

    /**
     * @param self current observer
     * @return stationary NPC candidates
     */
    private List<Npc> residentsNear(Walker self) {
        return inhabitants.within(self.position,Math.nextUp(1.04*Math.sqrt(self.eyes.sight.limit(GUARD))));
    }

    /**
     * @param self current observer
     * @return ground candidates and owned equipment
     */
    private java.util.Collection<ItemInstance> itemsNear(Walker self) {
        if (indexed!=stock) {
            groundIndex=new SpatialIndex<>(Math.max(geometry.width(),geometry.height()));
            held.clear();
            for (var item:stock.pieces().values()) {
                if (item.position()==null) held.add(item);
                else groundIndex.put(item,item.position());
            }
            indexed=stock;
        }
        var result=groundIndex.within(self.position,self.eyes.itemRange());
        if (result.size()>ItemStock.MAX_GROUND) {
            result.sort(java.util.Comparator.comparingDouble((ItemInstance item)->
                    Navigation.distance(self.position,item.position())).thenComparing(ItemInstance::id));
        }
        result.addAll(held);
        return result;
    }

    /** Index of nonblocking residents. */
    private final SpatialIndex<Npc> inhabitants;
    /** Snapshot identity invalidates both item collections on every mutation. */
    private ItemStock indexed;
    /** Nearby loose equipment only. */
    private SpatialIndex<ItemInstance> groundIndex;
    /** Possible private inventory and public appearance references. */
    private final List<ItemInstance> held=new java.util.ArrayList<>();
}
