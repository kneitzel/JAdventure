// JADV-40 JADV-48 JADV-49 JADV-50 JADV-51 · P35
package org.jadv.client;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/** Black-box participants for the disposable loopback account server. */
public final class CrowdCheck {
    /** Test launcher only. */
    private CrowdCheck() {}

    /**
     * @param connection authenticated transport
     * @param name unique public test name
     * @param id server-assigned character ID
     */
    private record Player(AccountConnection connection,String name,UUID id) {
        /** @throws Exception if the owner cannot enter */
        void enter() throws Exception {
            if (!connection.send("enter",Roster.command("","",id).choose("paladin")).operation().equals("roster")) {
                throw new AssertionError("entry failed");
            }
        }

        /** @return current view
         * @throws Exception if the connection fails
         */
        Frame view() throws Exception { return connection.send("frame").play().frame(); }

        /**
         * @param target chosen world coordinates
         * @return frames received before arrival
         * @throws Exception on rejection or lost motion
         */
        int travel(Point target) throws Exception {
            var id=UUID.randomUUID().toString();
            var state=connection.play(new Command("move",id,"",target.x(),target.y())).play().frame();
            if (!state.replyId().equals(id)) throw new AssertionError("missing acknowledgement");
            for (int i=1;i<=120;i++) {
                var self=state.actors().stream().filter(a -> name.equals(a.name())).findFirst().orElseThrow();
                if (self.target()==null) {
                    if (!(Math.hypot(self.x()-target.x(),self.y()-target.y())<=.001)) {
                        throw new AssertionError(name+" missed "+target+" at "+self.x()+", "+self.y()+" "+state.notice());
                    }
                    return i;
                }
                Thread.sleep(50);
                state=view();
            }
            throw new AssertionError("travel timeout");
        }
    }

    /**
     * @param group all players sharing the same start
     * @param out true to scatter, false to return
     * @throws Exception on a failed or missing arrival
     */
    private static void wave(List<Player> group,boolean out) throws Exception {
        try (var pool=new LoadTasks(30)) {
            var ready=new CountDownLatch(group.size());
            var go=new CountDownLatch(1);
            var results=new ArrayList<Future<Integer>>();
            for (int i=0;i<group.size();i++) {
                var player=group.get(i);
                double angle=2*Math.PI*i/group.size();
                var target=out ? new Point(17.5+1.25*Math.cos(angle),15+1.25*Math.sin(angle)) : new Point(17.5,15);
                results.add(pool.submit(() -> {
                    ready.countDown();
                    pool.await(go);
                    return player.travel(target);
                }));
            }
            pool.await(ready);
            long start=System.nanoTime();
            go.countDown();
            int packets=0;
            for (var result : results) packets+=pool.read(result);
            System.out.printf("wave users=%d out=%s replies=%d ms=%d%n",group.size(),out,packets,
                    (System.nanoTime()-start)/1_000_000);
        }
    }

    /**
     * @param sync isolated rendezvous directory
     * @param file expected test barrier
     * @throws Exception on timeout
     */
    private static void await(Path sync,String file) throws Exception {
        for (int i=0;i<900;i++) {
            if (Files.exists(sync.resolve(file))) return;
            Thread.sleep(100);
        }
        throw new AssertionError("missing "+file);
    }

    /**
     * @param view current observer projection
     * @return the only loose shield
     */
    private static String shield(Frame view) {
        var items=view.ground().keySet().stream().filter(key -> "shield".equals(view.types().get(key))).toList();
        if (items.size()!=1) throw new AssertionError("shield count "+items.size());
        return items.getFirst();
    }

    /** @param players currently connected test accounts
     * @return all expected names at the shared start */
    private static java.util.Set<String> roster(List<Player> players) {
        var names=new java.util.HashSet<>(List.of(Game.ACCOUNT_DRAGON,Game.SMITH,Game.FARMER));
        players.forEach(p->names.add(p.name()));
        return names;
    }

    /** @param actors decoded visible actors
     * @param expected unique names of players and residents */
    private static void verifyRoster(List<org.jadv.protocol.message.Actor> actors,java.util.Set<String> expected) {
        if (actors.size()!=expected.size() || !actors.stream().map(org.jadv.protocol.message.Actor::name)
                .collect(java.util.stream.Collectors.toSet()).equals(expected)) throw new AssertionError("unexpected roster");
    }

    /**
     * @param args isolated loopback address from the test script
     * @throws Exception if a crowd, desktop or refill check fails
     */
    public static void main(String[] args) throws Exception {
        var url=URI.create(args[0]);
        if (!"127.0.0.1".equals(url.getHost())) throw new IllegalArgumentException("loopback only");
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        var players=new ArrayList<Player>();
        long start=System.nanoTime();
        try {
            for (int i=0;i<100;i++) {
                var socket=new AccountConnection(url);
                String name="Guest"+i;
                String secret=UUID.randomUUID().toString();
                try {
                    socket.send("hello");
                    if (!socket.send("register",name,secret,"","").operation().equals("registered")
                            || !socket.send("login",name,secret,"","").operation().equals("account")) {
                        throw new AssertionError("test registration failed");
                    }
                    var hero=socket.send("create",Roster.command(name,"human",null).choose("paladin")).roster().heroes().getFirst();
                    players.add(new Player(socket,name,hero.id()));
                } catch (Throwable failure) {
                    socket.close();
                    throw failure;
                }
            }
            System.out.println("100 accounts prepared ms="+(System.nanoTime()-start)/1_000_000);
            int entered=0;
            for (int count : List.of(10,50,100)) {
                while (entered<count) players.get(entered++).enter();
                var group=players.subList(0,count);
                var names=roster(group);
                for (var player : group) {
                    var all=player.view().actors();
                    verifyRoster(all,names);
                    if (all.stream().anyMatch(a -> !a.name().equals(Game.ACCOUNT_DRAGON) && !a.name().equals(Game.SMITH) && !a.name().equals(Game.FARMER)
                            && (a.x()!=17.5 || a.y()!=15))) throw new AssertionError("start position");
                }
                wave(group,true);
                wave(group,false);
            }
            var observer=players.getFirst();
            observer.travel(new Point(13,9.5));
            String original=shield(observer.view());
            observer.travel(new Point(17.5,15));
            for (int i=98;i<100;i++) players.get(i).connection().send("logout");
            Files.createFile(sync.resolve("crowd.ready"));
            await(sync,"Robin.picked");
            await(sync,"Mira.picked");
            var joined=roster(players.subList(0,98));
            joined.addAll(List.of("Falk2","Luna1"));
            verifyRoster(observer.view().actors(),joined);
            for (int i=1;i<98;i++) players.get(i).connection().send("logout");
            observer.connection().send("leave");
            Files.createFile(sync.resolve("crowd.left"));
            await(sync,"empty");
            start=System.nanoTime();
            Thread.sleep(61_000);
            observer.enter();
            // The start has line of sight to both villagers. The shield clearing does not.
            var names=observer.view().actors().stream().map(org.jadv.protocol.message.Actor::name).toList();
            if (names.size()!=4 || !names.containsAll(List.of(observer.name(),Game.ACCOUNT_DRAGON,Game.SMITH,Game.FARMER)))
                throw new AssertionError("unexpected population on re-entry: "+names);
            observer.travel(new Point(13,9.5));
            String replacement=shield(observer.view());
            if (original.equals(replacement)) throw new AssertionError("old shield after vacancy");
            if (!replacement.equals(shield(observer.view()))) throw new AssertionError("unstable shield identity");
            System.out.println("new shield after vacancy ms="+(System.nanoTime()-start)/1_000_000);
            observer.connection().send("logout");
        } finally {
            for (var player : players) player.connection().close();
        }
    }
}
