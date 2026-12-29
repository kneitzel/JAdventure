package de.jadventure.world.movement;

import com.google.protobuf.ByteString;
import de.jadventure.world.Partitions;
import de.jadventure.world.combat.Settlement;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Repeat the whole conflict, including the step that resolves the spell and the inventory receipt. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class ConflictTest {
    /** First arrival. */
    private static final UUID A=new UUID(1,1);
    /** Second arrival. */
    private static final UUID B=new UUID(1,2);
    /** Independent combat participant. */
    private static final UUID MAGE=new UUID(1,3);
    /** Only available sword. */
    private static final String SWORD=new UUID(2,1).toString();

    /** A deterministic store with a single allowed booking. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static class Store implements Party.Store {
        /** Committed state, initially one loose sword. */
        private ItemStock stock=ItemStock.fresh(Map.of()).add(
                new ItemInstance(SWORD,"sword",new Point(12.5,15),null,null,false));
        /** Original receipt for the winning request. */
        private InventoryReceipt receipt;

        @Override public ItemStock load() { return stock; }
        @Override public boolean smith() { return true; }
        @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        @Override public boolean transfer(ItemStock next,InventoryOrder order,long now,String notice) {
            assertNull(receipt);
            stock=next;
            receipt=new InventoryReceipt(order,1,now,notice,Map.of(SWORD,false),Map.of());
            return true;
        }
        @Override public InventoryReceipt prior(InventoryOrder order) {
            return receipt!=null && receipt.order().equals(order)?receipt:null;
        }
    }

    /** Complete approved outputs and business state for each logical turn.
     * @param positions active visits
     * @param frames three personal projections
     * @param receipt committed result if present
     * @param mana spell resource
     * @param damage effective credited damage by the mage */
    private record State(Map<UUID,Party.Location> positions,List<Frame> frames,InventoryReceipt receipt,int mana,long damage) {}

    /** Create an actual personal take packet for the input experiment.
     * @param admission request number
     * @return privately owned immutable data */
    private static Preparation request(int admission) {
        var input=Preparation.create(new Preparation.Version(1,1,admission,admission,1,1,0));
        var command=new Command("take","contest"+admission,SWORD,0,0);
        var packet=AccountPacket.command(admission,"play","","","","").withPlay(Play.request(command,0));
        return new Preparation(input.version(),ByteString.copyFrom(packet.encode()),input.frame(),input.centre(),input.candidates());
    }

    /** Finish a second input before releasing the first one.
     * @param mode serial or two bounded workers
     * @return validated intentions in order
     * @throws InterruptedException on shutdown */
    private static List<Command> prepare(Partitions.Mode mode) throws InterruptedException {
        var later=new CountDownLatch(mode==Partitions.Mode.SERIAL?0:1);
        try (var pool=new Partitions(mode,2)) {
            var answers=pool.apply(List.of(request(1),request(2)),input->{
                var result=input.calculate(Preparation.Work.INPUT);
                if (input.version().sequence()==2) later.countDown();
                else try { assertTrue(later.await(2,TimeUnit.SECONDS)); }
                catch (InterruptedException stopped) { throw new AssertionError(stopped); }
                return result;
            },System.nanoTime()+TimeUnit.SECONDS.toNanos(3));
            assertTrue(pool.counters().endsWith(",0,0"));
            return answers.stream().map(answer->(Command)answer.result()).toList();
        }
    }

    /** Compare each personal view, movement, receipt and seeded hit under the same ordered inputs.
     * @param mode preparation strategy
     * @param first earlier request
     * @param nearer first arrival has a shorter walk
     * @return trace through the winning pickup and cast
     * @throws InterruptedException on shutdown */
    private static List<State> replay(Partitions.Mode mode,UUID first,boolean nearer) throws InterruptedException {
        var inputs=prepare(mode);
        var store=new Store();
        var party=new Party(Clock.fixed(Instant.ofEpochMilli(900000),ZoneOffset.UTC),store,"drachenwiese",
                new ChunkMap(128,8,(x,y)->'g'),new Point(8.5,15),new Point(90,15));
        party.seed(23);
        var human=new Race("human","Mensch","",180,43,100,100,"human",true);
        party.enter(new Hero(A,"Anna","human"),human,nearer?new Party.Location("drachenwiese",new Point(10,15)):null);
        party.enter(new Hero(B,"Ben","human"),human,null);
        party.enter(new Hero(MAGE,"Ida","human","mage"),human,new Party.Location("drachenwiese",new Point(14,15)));
        party.abilities(MAGE,new Abilities(8,16,12,6));
        party.train(MAGE,"MAGE",50,"Feuermagier",List.of(6,10,8,16,12,8));
        var smith=party.view(MAGE).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        var trace=new ArrayList<State>();
        for (int step=1;step<=40;step++) {
            party.tick(true,()->{},()->{
                if (party.step()==1) {
                    party.command(first,inputs.getFirst());
                    party.command(first.equals(A)?B:A,inputs.getLast());
                    party.command(first,inputs.getFirst());
                    party.technique(MAGE,new UUID(3,1),"Feuerball 1",Long.toString(smith.reference()),"",false);
                }
            },phase->{});
            var views=List.of(party.view(A),party.view(B),party.view(MAGE));
            long damage=party.credits().stream().filter(c->MAGE.equals(c.source().getHero())).mapToLong(Settlement.Credit::amount).sum();
            trace.add(new State(party.locations(),views,store.receipt,party.abilities(MAGE).amount("Mana"),damage));
        }
        var winner=nearer?A:first;
        assertNotNull(store.receipt);
        assertEquals(winner,store.receipt.order().hero());
        assertEquals(winner.toString(),store.load().pieces().get(SWORD).owner());
        assertTrue(party.view(winner).inventory().contains(SWORD));
        assertFalse(party.view(winner.equals(A)?B:A).inventory().contains(SWORD));
        party.command(winner,inputs.get(winner.equals(first)?0:1));
        assertEquals(store.receipt.order().request(),party.view(winner).replyId());
        assertTrue(trace.stream().anyMatch(state->state.damage>0));
        return trace;
    }

    /** Complete a pickup during a repeated empty lookup. A different command must not reuse its key. */
    @Test void approach() {
        var callbacks=new ArrayList<Runnable>();
        var store=new Store() {
            @Override public boolean defer(ItemStock next,InventoryOrder order,long now,String notice,
                                           java.util.function.BiConsumer<InventoryReceipt,String> complete) {
                callbacks.add(()->{
                    assertTrue(transfer(next,order,now,notice));
                    complete.accept(prior(order),"");
                });
                return true;
            }
            @Override public ItemStock reconcile(ItemStock stock) { return load(); }
        };
        var party=new Party(Clock.fixed(Instant.ofEpochMilli(900000),ZoneOffset.UTC),store,"road",
                new ChunkMap(128,8,(x,y)->'g'),new Point(8.5,15),new Point(90,15));
        party.enter(new Hero(A,"Anna","human"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        var take=new Command("take","later",SWORD,0,0);
        party.command(A,take);
        assertTrue(callbacks.isEmpty());
        for (int i=0;i<40 && callbacks.isEmpty();i++) party.tick();
        var order=new InventoryOrder(A,"later","take",SWORD,-1);
        var earlier=java.util.Optional.ofNullable(store.prior(order));
        assertTrue(earlier.isEmpty());
        assertEquals(1,callbacks.size());
        assertNotEquals("later",party.view(A).replyId());
        callbacks.getFirst().run();
        party.command(A,take,-1,earlier);
        assertEquals("Aufgenommen",party.view(A).notice());
        assertThrows(IllegalArgumentException.class,()->party.command(A,new Command("equip","later",SWORD,0,0),-1,earlier));
        assertEquals(1,callbacks.size());
    }

    /** Admission wins ties regardless of arrival order. Earlier reach still wins a different turn.
     * @throws InterruptedException on shutdown */
    @Test void simultaneous() throws InterruptedException {
        for (var first:List.of(B,A)) for (boolean nearer:List.of(false,true)) {
            var expected=replay(Partitions.Mode.SERIAL,first,nearer);
            for (var mode:List.of(Partitions.Mode.PLATFORM,Partitions.Mode.VIRTUAL))
                assertEquals(expected,replay(mode,first,nearer));
        }
    }
}
