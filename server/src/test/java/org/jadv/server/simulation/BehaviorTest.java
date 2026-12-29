package org.jadv.server.simulation;

import de.jadventure.world.simulation.model.CharacterId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.BlockingProbe;
import org.jadv.server.ZoneFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Effects;
import org.jadv.server.content.Sandbox;
import org.jadv.server.content.Scenarios;
import org.jadv.server.content.Studio;
import org.jadv.server.content.Village;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.operations.Monitor;
import org.jadv.server.operations.Operations;
import org.jadv.server.operations.Orders;
import org.jadv.server.operations.Recording;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.trade.business.Smith;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.simulation.Events.*;
import static org.jadv.server.simulation.GameEvents.*;
import static org.junit.jupiter.api.Assertions.*;

/** End-to-end contracts, deterministic work limits and cross-activation evidence. */
@Tag("JADV-144")
public final class BehaviorTest {
    /** Created by JUnit. */
    BehaviorTest() {}

    /** Allocate a fresh reference activation.
     * @return an independent playthrough of the same level template */
    public static InstanceDirectory.Activation address() {
        var destination=new InstanceDirectory.Destination(new InstanceDirectory.LevelId("drachenwiese",1),"public");
        return new InstanceDirectory(60).acquire(destination,ignored->{});
    }

    /** Create a typed release entry.
     * @param id editor entry
     * @param base inherited template if present
     * @param code deployed identifier
     * @param values parameter overrides
     * @return data-only definition */
    private Studio.Entry definition(String id,String base,String code,String values) {
        return new Studio.Entry(id,"NPC",base,"kraft","SET","INTEGER","5",code,values,"");
    }

    /** Validate all three sources of configuration and two simultaneously bound versions. */
    @Test void registration() {
        var catalogue=new GameEvents(()->0);
        Village.install(catalogue);
        var implementation="org.jadv.server.Smith";
        var latest=implementation+"@2";
        var type=definition("smith","",latest,"grade=2,range=4");
        var placement=definition("werkstatt","smith",latest,"range=6");
        var definitions=Map.of(type.id(),type,placement.id(),placement);
        Studio.validate(definitions);
        assertEquals(Map.of("grade",2L,"range",6L),catalogue.resolve(Village.workshop(definitions)));
        assertEquals(Map.of("grade",0L,"range",3L),catalogue.resolve(Village.workshop(Map.of())));
        for (var bad:List.of("missing:class",implementation+"@3",Smith.class.getName()+"@2","java.lang.Runtime"))
            assertTrue(assertThrows(IllegalArgumentException.class,()->definition("bad","",bad,""))
                    .getMessage().contains("bad.implementation"));
        for (var value:List.of("x=3","x=zero","x=1,x=2"))
            assertTrue(assertThrows(IllegalArgumentException.class,()->definition("bad","",latest,value))
                    .getMessage().contains("bad.x"));
        for (var value:List.of("range=-1","range=11","range=1,range=2","grade=4","range=1.5"))
            assertThrows(IllegalArgumentException.class,()->definition("bad","",latest,value));
        var old=catalogue.activation();
        var fresh=catalogue.activation();
        var scenario=new Scenarios(Scenarios.DEFAULTS);
        var legacy=definition("werkstatt","",implementation+"@1","3");
        var oldItem=new Studio.Entry("werkstatt","ITEM","","kraft","SET","INTEGER","5","","","");
        Studio.validate(Map.of(oldItem.id(),oldItem));
        assertEquals(Village.workshop(Map.of()),Village.workshop(Map.of("werkstatt",definition("werkstatt","",implementation,"7"))));
        assertTrue(Village.describe(placement,definitions).contains("Rufstufe 2 (smith)"));
        var strict=definition("werkstatt","smith",latest,"grade=3");
        var inherited=Map.of(type.id(),type,strict.id(),strict);
        assertTrue(Village.describe(strict,inherited).contains("Reichweite 4 (smith)"));
        var preview=Sandbox.preview(new Sandbox.Bundle(Sandbox.SOURCE,1,inherited,scenario),0,1);
        assertTrue(preview.contains("MAGE · Kein Gespräch"),preview);
        var v1=Village.prepare(old,new Sandbox.Bundle(Sandbox.SOURCE,1,Map.of(legacy.id(),legacy),scenario));
        var v2=Village.prepare(fresh,new Sandbox.Bundle(Sandbox.SOURCE,2,definitions,scenario));
        var actor=UUID.randomUUID();
        v1.bind(actor);
        v2.bind(actor);
        assertTrue(v1.eligible().contains(Conditions.Grade.NEUTRAL));
        assertEquals(Set.of(Conditions.Grade.FRIENDLY_II,Conditions.Grade.FRIENDLY_III),v2.eligible());
        for (var events:List.of(old,fresh)) {
            events.post(new Armed(14),Set.of(actor));
            events.advance(1);
            assertEquals(implementation,events.getTrace().snapshot().getFirst().implementation().name());
            assertEquals(events==old?1:2,events.getTrace().snapshot().getFirst().implementation().version());
        }
        fresh.suspend(Village.WORKSHOP,true);
        v2.bind(UUID.randomUUID());
        assertTrue(v2.eligible().isEmpty());
        fresh.suspend(Village.WORKSHOP,false);
        v2.refresh();
        assertEquals(Set.of(Conditions.Grade.FRIENDLY_II,Conditions.Grade.FRIENDLY_III),v2.eligible());
        fresh.advance(21);
        old.advance(21);
        assertFalse(fresh.enabled(actor,Village.WORKSHOP));
        assertEquals(1,fresh.getTrace().snapshot().size());
        assertEquals("Alarm",old.getTrace().snapshot().getLast().kind());
        v1.bind(null);
        assertFalse(old.enabled(actor,Village.WORKSHOP));
    }

    /** Replay ordered competing triggers.
     * @param parallel whether to prepare independent inputs on separate workers
     * @return gameplay outcomes, excluding measured callback times
     * @throws Exception on preparation failure */
    private List<String> replay(boolean parallel) throws Exception {
        var events=new GameEvents(()->0);
        Village.install(events);
        var actor=new UUID(1,1);
        var buyer=new UUID(2,2);
        var attacker=new UUID(3,3);
        var accepted=new ArrayList<String>();
        events.initialize(address(),17,(id,command)->{
            assertEquals(actor,id);
            accepted.add(command.getClass().getSimpleName());
            return command instanceof Switch?new Armed(14):new Heard(1);
        });
        events.attach(actor,Village.workshop(Map.of()));
        var capture=new Recording(UUID.randomUUID(),Village.WORKSHOP,()->0);
        events.getTrace().recordTo(capture);
        var inputs=List.<Fact>of(new Requested(buyer),new Paid(new UUID(4,4)),new Attacked(attacker));
        events.begin(1,500);
        try (var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var ordered=inputs.stream().map(f->parallel?pool.submit(()->f)
                    :java.util.concurrent.CompletableFuture.completedFuture(f)).toList();
            for (var input:ordered) events.post(input.get(),Set.of(actor));
        }
        events.decide();
        assertEquals(List.of("Switch","Help"),accepted);
        assertTrue(events.getTrace().tree(1).contains("Bereich belegt"));
        assertTrue(events.getTrace().tree(2).contains("Paid"));
        assertTrue(events.getTrace().tree(3).contains("Armed"));
        events.advance(21);
        assertTrue(events.getTrace().tree(3).contains("Alarm"));
        capture.close();
        var tree=capture.render();
        assertTrue(tree.contains("Paid") && tree.contains("Alarm") && tree.contains("Schritt 21"));
        assertFalse(tree.contains(buyer.toString()) || tree.contains(attacker.toString()));
        events.occupied(actor,Set.of(Area.COMBAT));
        events.post(new Attacked(attacker),Set.of(actor));
        events.advance(22);
        assertEquals(List.of("Switch","Help","Help"),accepted);
        return events.getTrace().snapshot().stream().map(n->n.kind()+n.id()+n.cause()+n.decision()+n.stamp().step()).toList();
    }

    /** Replay the same input order regardless of completion order.
     * @throws Exception on preparation failure */
    @Test void ordered() throws Exception { assertEquals(replay(false),replay(true)); }

    /** Run the blocking callback in a separate disposable JVM with a hard outer deadline.
     * @throws Exception on child process failure */
    @Test void stuck() throws Exception {
        var launch=new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",
                System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),BlockingProbe.class.getName());
        launch.environment().clear();
        var child=launch.inheritIO().start();
        try {
            assertTrue(child.waitFor(10,TimeUnit.SECONDS));
            assertEquals(0,child.exitValue());
        } finally { ZoneFixture.stop(child); }
    }

    /** Exercise separately authorized pure and timed roles at their individual boundaries. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Roles implements Behavior,Condition,Calculation,Effect,Adjustment {
        /** Effect instants observed through the narrow context. */
        final List<Long> due=new ArrayList<>();
        /** Ordered activation, suspension, pulse and termination callbacks. */
        final List<String> changes=new ArrayList<>();

        @Override public Result evaluate(ConditionContext input) { return Result.ERROR; }
        @Override public long calculate(ValueContext input) { return Math.addExact(1,input.values().get("base")); }
        @Override public long adjust(DamageContext input,Phase phase) { return input.amount()/2; }
        @Override public List<Reaction> onEffect(EffectContext input,Event event) {
            if (event.signal() instanceof Effects.Pulse) due.add(input.due());
            changes.add(event.signal() instanceof Effects.Transition next?next.state().name():event.signal().getClass().getSimpleName());
            return List.of();
        }
        @Override public List<Reaction> onEvent(NpcContext input,Event event) {
            if (event.signal() instanceof Named name && name.name().equals("group:round"))
                return List.of(new Reaction(0,new Proposal(Set.of(),new Named("group:next"))));
            if (event.signal() instanceof Named name && name.name().equals("group:next"))
                return java.util.Collections.nCopies(240,new Reaction(0,new Proposal(Set.of(),new Named("group:end"))));
            return List.of();
        }
    }

    /** Exercise the 4,097th proposal across generations and verify typed results without recursive reflection. */
    @Test void roles() {
        var events=new GameEvents(()->0);
        var roles=new Roles();
        var actor=UUID.randomUUID();
        var key=events.approve(Roles.class,1,()->roles,Map.of(),Set.of(Effects.Pulse.class,Effects.Ended.class,Effects.Transition.class,Named.class));
        events.attach(actor,new Assignment("role",key,1,Map.of()));
        var targets=Set.of(actor);
        for (int i=0;i<17;i++) events.post(new Named("group:round"),targets);
        events.advance(1);
        assertTrue(events.report().contains("Vorschlagslimit Vorschläge 3857"),events::report);
        assertTrue(events.enabled(actor,"role"));
        events.advance(2);
        assertEquals(11,events.calculate(actor,"role",new ValueContext(Map.of("base",10L))).orElseThrow());
        assertEquals(5,events.adjust(actor,"role",new DamageContext(10,false),Phase.REFLECTION));
        assertEquals(0,events.adjust(actor,"role",new DamageContext(5,true),Phase.REFLECTION));
        var effects=new Effects(actor,0);
        effects.apply(new Effects.Rule("renew",1,"renew","heal",Effects.Basis.PLAY,5000,1000,7,Effects.Repeat.REFRESH,
                Effects.Scope.PER_CASTER,1,false,true,false),actor,actor);
        effects.transitions().forEach(change->events.emit(change,targets));
        assertTrue(effects.transitions().isEmpty());
        effects.protect("heal",Effects.Immunity.SUPPRESS_EXISTING);
        effects.transitions().forEach(change->events.emit(change,targets));
        effects.protect("heal",null);
        effects.transitions().forEach(change->events.emit(change,targets));
        for (var signal:effects.advance(5000,5000,true,true)) events.emit(signal,targets);
        assertEquals(List.of(1000L,2000L,3000L,4000L,5000L),roles.due);
        assertEquals(List.of("ACTIVE","SUPPRESSED","ACTIVE","Pulse","Pulse","Pulse","Pulse","Pulse","Ended"),roles.changes);
        for (int i=0;i<3;i++) assertFalse(events.permits(actor,"role",new ConditionContext(0,0)));
        assertFalse(events.enabled(actor,"role"));
        assertTrue(events.calculate(actor,"role",new ValueContext(Map.of("base",10L))).isEmpty());
    }

    /** A branch can use the amount debited on the sender exactly once. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Sender implements Behavior,Condition {
        /** Recipient in a separate activation. */
        private final UUID other;
        /** Number of terminal signals, independent of the measured callback times. */
        private int leaves;

        @Override public Result evaluate(ConditionContext input) { throw new IllegalStateException("private"); }

        /** Build a direct action or a one-step timer.
         * @param next follow-up
         * @return one independent candidate */
        private Reaction reaction(Signal next) {
            return new Reaction(next instanceof Alarm?1:0,new Proposal(Set.of(),next));
        }

        @Override public List<Reaction> onEvent(NpcContext context,Event event) {
            if (event.signal() instanceof Alarm alarm) {
                if (alarm.key().equals("clock")) return List.of(reaction(alarm));
                return java.util.Collections.nCopies(128,reaction(new Named("group:done")));
            }
            return switch (((Named)event.signal()).name()) {
                case "group:send" -> List.of(reaction(new Forward(other,new Named("group:receive"),127)),
                        reaction(new Alarm("here")));
                case "group:receive" -> List.of(reaction(new Alarm("there")));
                case "group:timer" -> java.util.Collections.nCopies(256,reaction(new Alarm("clock")));
                case "group:again" -> List.of(reaction(new Alarm("clock",true)));
                case "group:stop" -> List.of(reaction(new Cancel("clock")));
                case "group:bad" -> List.of(reaction(new Help(other)));
                default -> { leaves++; yield List.of(); }
            };
        }
    }

    /** Attach one isolated sender.
     * @param events dispatcher
     * @param actor holder
     * @param sender fresh test instance */
    private void attach(GameEvents events,UUID actor,Sender sender) {
        var type=events.approve(Sender.class,1,()->sender,Map.of(),Set.of(Named.class,Alarm.class),
                Set.of(Forward.class,Alarm.class,Cancel.class,Named.class));
        events.attach(actor,new Assignment("branch",type,50,Map.of()));
    }

    /** Split the full budget across two timers and reject repeated or stale transfers. */
    @Test void split() {
        var a=UUID.randomUUID();
        var b=UUID.randomUUID();
        var x=new Sender(b);
        var y=new Sender(a);
        var left=new GameEvents(()->0);
        var right=new GameEvents(()->0);
        var here=new InstanceDirectory.Stay(address(),new CharacterId(a),UUID.randomUUID());
        var there=new InstanceDirectory.Stay(address(),new CharacterId(b),UUID.randomUUID());
        var visits=new java.util.HashMap<>(Map.of(a,here,b,there));
        left.initialize(here.activation(),1,(id,action)->null);
        right.initialize(there.activation(),1,(id,action)->null);
        left.routing((from,to)->visits.get(to));
        right.routing((from,to)->visits.get(to));
        attach(left,a,x);
        attach(right,b,y);
        left.post(new Named("group:send"),Set.of(a));
        left.advance(1);
        var packet=left.outgoing.removeFirst();
        assertTrue(right.receive(packet)>0);
        assertEquals(0,right.receive(packet));
        right.advance(1);
        right.advance(2);
        left.advance(2);
        var branch=right.getTrace().snapshot().getFirst();
        assertEquals(packet.origin(),branch.root());
        assertEquals(packet.cause(),branch.parent());
        assertEquals(packet.origin(),right.getTrace().snapshot().getLast().root());
        assertTrue(right.getTrace().tree(branch.origin()).contains(here.activation().instance().value().toString()));
        assertEquals(127,x.leaves);
        assertEquals(126,y.leaves);
        assertEquals(256,x.leaves+y.leaves+3);
        assertTrue(left.report().contains("Kettenlimit"));
        assertTrue(right.report().contains("Kettenlimit"));
        assertEquals(0,right.receive(packet));
        left.post(new Named("group:send"),Set.of(a));
        left.advance(3);
        var late=left.outgoing.removeFirst();
        visits.put(b,new InstanceDirectory.Stay(there.activation(),there.character(),UUID.randomUUID()));
        assertEquals(0,right.receive(late));
        visits.put(b,there);
        assertEquals(0,right.receive(late));
        assertEquals(0,left.receive(late));
    }

    /** An alarm never starts a fresh origin, even across many steps. */
    @Test void timers() {
        var events=new GameEvents(()->0);
        var actor=UUID.randomUUID();
        attach(events,actor,new Sender(actor));
        var target=Set.of(actor);
        for (int i=0;i<16;i++) events.emit(new Named("group:timer"),target);
        assertTrue(events.report().contains("Fehler 0 Timer 4096"),events::report);
        events.emit(new Named("group:again"),target);
        assertTrue(events.report().contains("Vorschlagslimit"),events::report);
        assertTrue(events.enabled(actor,"branch"));
        events.begin(1,0);
        events.emit(new Named("group:timer"),target);
        assertTrue(events.report().contains("Timerlimit"),events::report);
        events.emit(new Named("group:again"),target);
        events.emit(new Named("group:again"),target);
        assertTrue(events.report().contains("Timer 1 "),events::report);
        events.emit(new Named("group:stop"),target);
        assertTrue(events.report().contains("Timer 0 "),events::report);
        events.emit(new Named("group:again"),target);
        for (int i=2;i<=18;i++) events.advance(i);
        var last=events.getTrace().snapshot().getLast();
        assertEquals(16,last.depth());
        assertEquals(17,last.stamp().step());
        assertEquals("Tiefenlimit",last.decision());
        assertTrue(events.report().contains("Timer 0 "),events::report);
    }

    /** A release approved before a new fault may not clear the subsequent quarantine.
     * @param tmp isolated booking store
     * @throws Exception on storage failure */
    @Test @Tag("JADV-155") void releaseRevision(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",tmp.resolve("control").toString()));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            var user=accounts.create("Operator","operator-test-only",false,true,false);
            var sessions=new Sessions(accounts);
            var level=sessions.getWorlds().load("drachenwiese");
            var events=level.events();
            var actor=UUID.randomUUID();
            attach(events,actor,new Sender(actor));
            var target=sessions.getOperations().target();
            long now=System.currentTimeMillis();
            var levelKey=Operations.key(level);
            var release=db.transaction(c->{
                Monitor.publish(c,new Monitor.Sample(now,target,0,0,levelKey,"","",Set.of()));
                var order=Orders.create(c,user,now,Orders.Verb.RELEASE,"Test",target,0,levelKey+"/branch");
                return Orders.confirm(c,user,order.id(),now+1,target);
            });
            for (int i=0;i<3;i++) assertFalse(events.permits(actor,"branch",new ConditionContext(0,0)));
            var settings=db.transaction(c->Orders.desired(c,false));
            sessions.operate(new Operations.Pending(settings,release.id()),now+2,false);
            assertEquals(Orders.Outcome.VERALTET,db.transaction(c->Orders.find(c,release.id())).outcome());
            assertFalse(events.enabled(actor,"branch"));
            assertTrue(events.report().lines().anyMatch(line->line.startsWith("branch v1 ") && line.endsWith("Gesperrt 1")));
        } finally { db.release(); }
    }

    /** Mandatory failures are closed, sanitized and isolated from an unrelated assignment. */
    @Test void failed() {
        var events=new GameEvents(()->0);
        var id=UUID.randomUUID();
        attach(events,id,new Sender(id));
        Village.install(events);
        events.attach(id,Village.workshop(Map.of()));
        events.emit(new Named("group:again"),Set.of(id));
        events.emit(new Named("group:bad"),Set.of(id));
        for (int i=0;i<3;i++) assertFalse(events.permits(id,"branch",new ConditionContext(0,0)));
        assertFalse(events.enabled(id,"branch"));
        assertTrue(events.enabled(id,Village.WORKSHOP));
        assertTrue(events.report().contains("Timer 0 "));
        assertFalse(events.report().contains("private"));
        assertThrows(IllegalArgumentException.class,()->events.emit(new Paid(id),Set.of(id)));
        assertThrows(IllegalArgumentException.class,()->new Proposal(Set.of(),new Paid(id)));
        assertThrows(IllegalArgumentException.class,()->new Forward(id,new Named("smith:paid"),1));
    }
}
