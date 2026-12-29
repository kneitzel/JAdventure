package org.jadv.server.simulation;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemStock;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Possessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.jadventure.world.simulation.Events.*;
import static org.jadv.server.simulation.GameEvents.*;
import static org.junit.jupiter.api.Assertions.*;

/** Trusted test extensions with separate state. */
@Tag("JADV-74")
final class GameEventsTest {
    /** Created by JUnit. */
    GameEventsTest() {}

    /** Reject before reading oversized results or scheduling an undeliverable alarm. */
    @Test void invalidReactions() {
        var world=new GameEvents(()->0L);
        var actor=UUID.randomUUID();
        var key=world.approve(Farmer.class,1,Farmer::new,
                Map.of("crop",new Parameter(String.class,"Korn",0,0)),Set.of(Named.class));
        world.attach(actor,new Assignment("farm",key,1,Map.of()));
        world.emit(new Named("farm:huge"),Set.of(actor));
        world.emit(new Named("farm:start"),Set.of(actor));
        assertTrue(world.report().contains("Fehler 2 Timer 0"));
    }

    /** One instance for each placement, even with the same class name. */
    private static final class Farmer implements Behavior {
        /** Private observations. */
        final List<String> seen = new ArrayList<>();
        /** Parent event for each delivered alarm. */
        final List<Long> parents=new ArrayList<>();
        /** Fault injection. */
        boolean broken;
        /** Number of interrupted actions. */
        int stopped;
        /** Fresh placement. */
        Farmer() {}

        @Override public List<Reaction> onEvent(NpcContext context, Event event) {
            if (event.signal() instanceof Alarm) parents.add(event.cause());
            if (broken) throw new IllegalStateException("broken");
            String crop = context.parameters().get("crop").toString();
            seen.add(crop + ":" + event.depth());
            if (event.signal() instanceof Named name && name.name().equals("farm:huge"))
                return new java.util.AbstractList<>() {
                    @Override public int size() { return 257; }
                    @Override public Reaction get(int i) { throw new AssertionError("Oversized list read"); }
                };
            if (event.signal() instanceof Named name && name.name().equals("farm:later"))
                return List.of(new Reaction(1,new Proposal(Set.of(),new Alarm("many"))));
            if (event.signal() instanceof Alarm alarm && alarm.key().equals("many"))
                return java.util.Collections.nCopies(256,new Reaction(0,new Proposal(Set.of(),new Named("farm:day"))));
            if (event.signal() instanceof Named name && name.name().equals("farm:many"))
                return java.util.Collections.nCopies(256, new Reaction(0, new Proposal(Set.of(), new Named("farm:day"))));
            if (event.signal() instanceof Named name && name.name().equals("farm:start"))
                return List.of(new Reaction(2, new Proposal(Set.of(Area.MOVEMENT, Area.FACING), new Alarm("field"))));
            if (event.signal() instanceof Named name && name.name().equals("farm:loop")) {
                assertEquals(event.origin() + event.depth(), event.id());
                if (event.depth() > 0) assertEquals(event.id()-1, event.cause());
                return List.of(new Reaction(0, new Proposal(Set.of(), name)));
            }
            return List.of();
        }

        @Override public void interrupted(NpcContext context, Event event, Set<Area> occupied) {
            assertEquals(Set.of(Area.MOVEMENT, Area.FACING), occupied);
            stopped++;
        }
    }

    /** Reusing an actor identity elsewhere cannot deliver local alarms or events across levels. */
    @Test @Tag("JADV-135") void activations() {
        var first=new GameEvents(()->0L);
        var second=first.activation();
        var actor=UUID.randomUUID();
        var instances=new ArrayList<Farmer>();
        for (var level:List.of(first,second)) {
            var type=level.approve(Farmer.class,1,()->{
                var farmer=new Farmer();
                instances.add(farmer);
                return farmer;
            },Map.of("crop",new Parameter(String.class,"Korn",0,0)),Set.of(Named.class,Alarm.class));
            level.attach(actor,new Assignment("field",type,40,Map.of()));
        }
        first.emit(new Named("farm:start"),Set.of(actor));
        second.advance(2);
        assertTrue(instances.getLast().seen.isEmpty());
        assertEquals(List.of("Korn:0"),instances.getFirst().seen);
        first.advance(2);
        assertEquals(List.of("Korn:0","Korn:1"),instances.getFirst().seen);
        assertTrue(instances.getLast().seen.isEmpty());
    }

    /** Dispatch a private timer and independently handle a second farmer. */
    @Test void placements() {
        var world = new GameEvents(() -> 0L);
        var instances = new ArrayList<Farmer>();
        var type = world.approve(Farmer.class, 1, () -> {
            var farmer = new Farmer();
            instances.add(farmer);
            return farmer;
        }, Map.of("crop", new Parameter(String.class, "Korn", 0, 0)), Set.of(Named.class, Alarm.class));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        world.attach(a, new Assignment("field", type, 40, Map.of()));
        world.attach(b, new Assignment("field", type, 40, Map.of("crop","Hafer")));
        world.attach(a, new Assignment("later", type, 40, Map.of()));
        world.emit(new Named("farm:start"), Set.of(a));
        assertEquals(1, instances.get(2).stopped);
        world.advance(1);
        assertEquals(List.of("Korn:0"), instances.getFirst().seen);
        assertTrue(instances.get(1).seen.isEmpty());
        world.advance(2);
        assertEquals(List.of("Korn:0","Korn:1"),instances.getFirst().seen);
        assertEquals(1, instances.get(2).seen.size());
        world.emit(new Named("farm:start"), Set.of(b));
        world.retire(b);
        world.advance(4);
        assertEquals(List.of("Hafer:0"), instances.get(1).seen);
        assertThrows(IllegalArgumentException.class, () -> world.attach(a,
                new Assignment("bad", type, 40, Map.of("crop", 3L))));
        assertThrows(IllegalArgumentException.class, () -> world.attach(a,
                new Assignment("other", new Implementation("java.lang.String", 1), 40, Map.of())));
        assertThrows(IllegalArgumentException.class, () -> world.attach(a,
                new Assignment("other", new Implementation(type.name(), 2), 40, Map.of())));
    }

    /** No second subscription can be installed from the factory callback. */
    @Test void recursiveFactory() {
        var world=new GameEvents(()->0L);
        var actor=UUID.randomUUID();
        var key=new Implementation(Farmer.class.getName(),1);
        var assignment=new Assignment("field",key,1,Map.of());
        var first=new java.util.concurrent.atomic.AtomicBoolean(true);
        world.approve(Farmer.class,1,()->{
            if (first.getAndSet(false)) world.attach(actor,assignment);
            return new Farmer();
        },Map.of(),Set.of(Named.class));
        assertThrows(IllegalStateException.class,()->world.attach(actor,assignment));
        world.attach(actor,assignment);
        assertTrue(world.report().contains("Abonnements 1"));
    }

    /** Stop runaway chains and disable only the failing assignment. */
    @Test void quarantine() {
        var world = new GameEvents(() -> 0L);
        var actor = UUID.randomUUID();
        var bad = new Farmer();
        var good = new Farmer();
        var type = world.approve(Farmer.class, 1, () -> bad, Map.of("crop",new Parameter(String.class,"X",0,0)),
                Set.of(Named.class,Alarm.class));
        world.attach(actor, new Assignment("broken", type, 80, Map.of()));
        world.emit(new Named("farm:loop"), Set.of(actor));
        assertEquals(17, bad.seen.size());
        assertTrue(world.report().contains("Kettenlimit"));
        world.emit(new Named("farm:start"),Set.of(actor));
        assertTrue(world.report().contains("Timer 1"));
        var next = world.approve(Farmer.class, 2, () -> good, Map.of("crop",new Parameter(String.class,"Y",0,0)),
                Set.of(Named.class));
        world.attach(actor, new Assignment("good", next, 10, Map.of()));
        bad.broken = true;
        for (int i=0; i<5; i++) world.emit(new Named("farm:day"), Set.of(actor));
        assertTrue(world.report().contains("Timer 0"));
        assertEquals(5, good.seen.size());
        assertTrue(world.report().contains("Fehler 3"));
    }

    /** A second transaction must already see the receipt in the callback. */
    private static final class Observer implements Behavior {
        /** Independent reader. */
        final Possessions reader;
        /** Permit transfers only after the test opts in. */
        boolean permit;
        /** Follow-up count. */
        int confirmations;

        /** @param reader independent repository */
        Observer(Possessions reader) { this.reader = reader; }

        @Override public boolean allows(NpcContext context, Attempt attempt) { return permit; }

        @Override public List<Reaction> onEvent(NpcContext context, Event event) {
            if (event.signal() instanceof Committed done) {
                assertEquals(done.result(), reader.prior(done.result().order()));
                return List.of(new Reaction(0, new Proposal(Set.of(Area.SPEECH), new Named("farm:saved"))));
            }
            assertEquals(1, reader.revision(context.actor()));
            confirmations++;
            return List.of();
        }
    }

    /** @param directory disposable H2 directory */
    @Test @Tag("JADV-72")
    void afterCommit(@TempDir Path directory) {
        var db = new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("events").toString()));
        assertTrue(db.initialize());
        var accounts = new Accounts(db);
        var account = accounts.create("farmer", "private-fixture-password", false, false, false);
        var hero = accounts.getHeroes().create(account.id(),"Bauer","human").id();
        var store = new Possessions(db, new GameEvents(() -> 0L));
        ItemStock stock = store.load();
        var piece = stock.pieces().values().iterator().next();
        var next = stock.take(piece, hero.toString(), 1000);
        var order = new InventoryOrder(hero,"claim","take",piece.id(),0);
        var observer = new Observer(new Possessions(db));
        var type = store.getEvents().approve(Observer.class, 1, () -> observer, Map.of(),
                Set.of(Attempt.class, Committed.class, Named.class));
        store.getEvents().attach(hero, new Assignment("watch", type, 60, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> store.transfer(next,order,1000,"ok"));
        assertEquals(0, observer.confirmations);
        assertNull(store.prior(order));
        observer.permit = true;
        assertTrue(store.transfer(next,order,1001,"ok"));
        assertFalse(store.transfer(next,order,1002,"ok"));
        assertEquals(1, observer.confirmations, store.getEvents().report());
    }

    /** Resolve immutable placement edits and disable excessive runtimes deterministically. */
    @Test void overridesAndRuntime() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var world = new GameEvents(() -> clock.addAndGet(51_000_000L));
        var farmer = new Farmer();
        var type = world.approve(Farmer.class, 1, () -> farmer, Map.of("crop",new Parameter(String.class,"X",0,0)),
                Set.of(Named.class, Alarm.class));
        var original = new Assignment("field", type, 40, Map.of());
        var base = List.of(original);
        assertThrows(IllegalArgumentException.class,()->new Edit(null,"field",null,Map.of()));
        var configure = new Edit(Mode.CONFIGURE, "field", null, Map.of("crop","Hafer"));
        var changed = overlay(base, List.of(configure));
        assertEquals("Hafer", changed.getFirst().parameters().get("crop"));
        assertTrue(original.parameters().isEmpty());
        assertTrue(overlay(base, List.of(new Edit(Mode.DISABLE,"field",null,Map.of()))).isEmpty());
        assertEquals(base, overlay(List.of(), List.of(new Edit(Mode.ADD,"field",original,Map.of()))));
        assertEquals(base, overlay(changed, List.of(new Edit(Mode.OVERRIDE,"field",original,Map.of()))));
        assertThrows(IllegalArgumentException.class, () -> overlay(base, List.of(configure, configure)));
        UUID actor = UUID.randomUUID();
        world.attach(actor, changed.getFirst());
        world.emit(new Named("farm:start"), Set.of(actor));
        assertTrue(world.report().contains("Timer 0"));
        world.emit(new Named("farm:day"), Set.of(actor));
        assertEquals(1, farmer.seen.size());
        assertTrue(world.report().contains("Zeitlimit"));
    }

    /** Follow-up count belongs to the entire root, including concurrent subscribers. */
    @Test void boundedFanout() {
        var world = new GameEvents(() -> 0L);
        var actor = UUID.randomUUID();
        var all = new ArrayList<Farmer>();
        var type = world.approve(Farmer.class, 1, () -> {
            var farmer = new Farmer();
            all.add(farmer);
            return farmer;
        }, Map.of("crop", new Parameter(String.class, "Korn", 0, 0)), Set.of(Named.class));
        world.attach(actor, new Assignment("first", type, 40, Map.of()));
        world.attach(actor, new Assignment("second", type, 30, Map.of()));
        world.emit(new Named("farm:many"), Set.of(actor));
        assertEquals(257, all.getFirst().seen.size());
        assertTrue(world.report().contains("Kettenlimit"));
    }

    /** A slow approval must fail on this attempt before the listener is quarantined. */
    @Test void timeout() {
        var clock=new java.util.concurrent.atomic.AtomicLong();
        var world=new GameEvents(()->clock.addAndGet(51_000_000L));
        var actor=UUID.randomUUID();
        var type=world.approve(Farmer.class,1,Farmer::new,Map.of("crop",new Parameter(String.class,"X",0,0)),
                Set.of(Attempt.class));
        world.attach(actor,new Assignment("slow",type,80,Map.of()));
        assertFalse(world.allows(new InventoryOrder(actor,"claim","take",UUID.randomUUID().toString(),0)));
        assertTrue(world.report().contains("Zeitlimit"));
    }

    /** Scheduling an alarm consumes one of the root's 256 reactions. */
    @Test void delayedLimit() {
        var world=new GameEvents(()->0L);
        var actor=UUID.randomUUID();
        var farmer=new Farmer();
        var type=world.approve(Farmer.class,1,()->farmer,
                Map.of("crop",new Parameter(String.class,"Korn",0,0)),Set.of(Named.class,Alarm.class));
        world.attach(actor,new Assignment("first",type,40,Map.of()));
        world.emit(new Named("farm:later"),Set.of(actor));
        world.advance(1);
        assertEquals(257,farmer.seen.size());
        assertTrue(world.report().contains("Kettenlimit"));
    }

    /** Tied alarms remain in enqueue order. */
    @Test void tiedAlarms() {
        var world=new GameEvents(()->0L);
        var farmer=new Farmer();
        var type=world.approve(Farmer.class,1,()->farmer,
                Map.of("crop",new Parameter(String.class,"Korn",0,0)),Set.of(Named.class,Alarm.class));
        UUID a=UUID.randomUUID();
        world.attach(a,new Assignment("field",type,40,Map.of()));
        for (int i=0;i<5;i++) world.emit(new Named("farm:start"),Set.of(a));
        world.advance(2);
        assertEquals(List.of(1L,2L,3L,4L,5L),farmer.parents);
    }
}
