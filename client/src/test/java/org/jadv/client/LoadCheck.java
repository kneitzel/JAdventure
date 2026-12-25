// JADV-65 · P59
package org.jadv.client;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.Command;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Roster;
import static org.jadv.protocol.Wizard.*;

/** Paced, concurrent clients. Guest zero is the visible application. */
public final class LoadCheck {
    /** Test launcher only. */
    private LoadCheck() {}

    /** Additional workload in a separate disposable deployment. */
    private static final boolean RPG="yes".equals(System.getenv("JADV_TEST_RPG"));

    /** Duration of the measured phase, excluding warm-up. */
    private static final int SECONDS=15;
    /** Nanoseconds per scheduled request. */
    private static final long PERIOD=50_000_000;
    /** Number of scheduled requests per simulated connection. */
    private static final int PLANNED=(int)(SECONDS*1_000_000_000L/PERIOD);

    /** @param reply ordinary poll or movement reply
     * @return validated full frame, before counting the sample */
    static Frame requireFrame(org.jadv.protocol.AccountPacket reply) {
        if (!"frame".equals(reply.operation()) || reply.play()==null || reply.play().frame()==null)
            throw new AssertionError("Invalid poll response: "+reply.operation());
        return reply.play().frame();
    }

    /** Report missed and late requests separately for each peer.
     * @param index simulated device
     * @param replies ordinary requests that received a reply, including a final late one
     * @param completed replies received inside the sample window
     * @return delivered load and comparison against the complete request grid */
    static String coverage(int index,int replies,int completed) {
        if (completed<0 || completed>replies || replies>PLANNED) throw new AssertionError("Invalid poll count");
        return String.format(java.util.Locale.ROOT,
                "device=%d planned=%d missed=%d completed=%d late=%d polls/s=%.2f workload=%s",
                index,PLANNED,PLANNED-replies,completed,replies-completed,completed/(double)SECONDS,
                completed==PLANNED?"FULL":"REDUCED");
    }

    /** One independent device. */
    private static final class Device implements AutoCloseable {
        /** Loopback deployment address. */
        final URI address;
        /** Participant ordinal. */
        final int index;
        /** Verified return to play after reconnect. */
        boolean resumed;
        /** Live socket. */
        AccountConnection socket;
        /** Identity for controlled self-teleports. */
        final String key;
        /** Current reconnect credential. */
        String token;
        /** Personal state. */
        Frame view;
        /** Measured ordinary response times in nanoseconds. */
        final List<Long> times=new ArrayList<>();
        /** Ordinary request replies received before the measurement deadline. */
        int completed;

        /**
         * @param address isolated test server
         * @param index guest number
         * @throws Exception on access or shared start failure
         */
        Device(URI address,int index) throws Exception {
            this.address=address;
            this.index=index;
            socket=new AccountConnection(address);
            try {
                socket.send("hello");
                String name="Guest"+index;
                token=socket.send("login",name,System.getenv("JADV_TEST_SECRET"),"","").token();
                var id=socket.send("roster").roster().heroes().getFirst().id();
                key=id.toString();
                socket.send("enter",Roster.command("","",id).choose("paladin"));
                view=socket.send("frame").play().frame();
                var self=view.actors().stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
                if (self.x()!=17.5 || self.y()!=15) throw new AssertionError("Wrong shared start");
                if (index<=2 && !socket.wizard(data("action","enable")).operation().equals("wizard"))
                    throw new AssertionError("Missing wizard");
                if (index==3 && !socket.wizard(data("action","enable")).operation().equals("error"))
                    throw new AssertionError("Unexpected permission");
            } catch (Exception | Error failure) {
                socket.close();
                throw failure;
            }
        }

        /** @param option approved dialogue choice
         * @throws Exception on missing reply or lost confirmation */
        void choose(String option) throws Exception {
            var menu=socket.belongings(data("action","farmer","mode","menu")).special();
            var preview=socket.belongings(data("action","farmer","mode","preview","id",option,"key",text(menu,"key"))).special();
            var confirm=data("action","farmer","mode","confirm","key",text(preview,"key"));
            var result=socket.belongings(confirm).special();
            if (!text(result,"state").equals("done") || !result.equals(socket.belongings(confirm).special())) throw new AssertionError("Lost quest receipt");
        }

        /** @throws Exception on an inconsistent transaction */
        void purchase() throws Exception {
            var cart=data("action","market","mode","preview","cart",List.of(data("id","bread","count",1)));
            var first=socket.belongings(cart).special();
            var next=socket.belongings(cart).special();
            var stale=data("action","market","mode","confirm","key",text(first,"key"));
            if (!socket.belongings(stale).operation().equals("error")) throw new AssertionError("Stale proposal accepted");
            var pay=data("action","market","mode","confirm","key",text(next,"key"));
            var paid=socket.belongings(pay).special();
            if (!"paid".equals(text(paid,"state")) || !paid.equals(socket.belongings(pay).special()))
                throw new AssertionError("Lost trade receipt");
        }

        /** @throws Exception on failure to restore an active game */
        void reconnect() throws Exception {
            socket.close();
            Thread.sleep(250);
            socket=new AccountConnection(address);
            socket.send("hello");
            var reply=socket.send("resume","","","",token);
            if (!reply.operation().equals("account") || reply.token().isEmpty() || reply.token().equals(token) || reply.roster()==null
                    || !key.equals(String.valueOf(reply.roster().selected()))) throw new AssertionError("Lost session");
            token=reply.token();
            view=requireFrame(socket.send("frame"));
            if (view.actors().stream().noneMatch(a->a.name().equals("Guest"+index)))
                throw new AssertionError("Missing resumed character");
        }

        /**
         * @param start common start in nanoseconds
         * @param seconds fixed duration
         * @param item contested piece or null during warmup
         * @throws Exception on missed command, game loss or failed wizard access
         */
        void play(long start,int seconds,String item) throws Exception {
            long next=start;
            int action=0,inspection=0;
            int samples=0;
            boolean pickup=false;
            while (next-start<seconds*1_000_000_000L) {
                for (long wait;(wait=next-System.nanoTime())>0;) {
                    java.util.concurrent.locks.LockSupport.parkNanos(wait);
                    if (Thread.interrupted()) throw new InterruptedException();
                }
                if (System.nanoTime()-start>=seconds*1_000_000_000L) break;
                long elapsed=(System.nanoTime()-start)/1_000_000;
                if (item!=null && index==5 && elapsed>=6500 && !resumed) {
                    reconnect();
                    resumed=true;
                }
                if (item!=null && index<=2 && inspection<15 && elapsed>=inspection*1000L) {
                    var request=inspection%4==1?data("action","teleport","key",key,"x",inspection%8==1?71:17.5,"y",15)
                            :(inspection+index)%2==0?data("action","inspect","offset",0)
                            :data("action","region","x",inspection*128,"y",256*index);
                    if (!socket.wizard(request).operation().equals("wizard")) throw new AssertionError("Privilege lost");
                    inspection++;
                }
                if (RPG && item!=null && (index==6 || index==7) && elapsed>=1000L*samples && samples<15) {
                    var team=socket.social(data("action","read")).special();
                    if (rows(team,"members").size()!=2 || rows(team,"members").stream().anyMatch(m->!m.containsFields("x")))
                        throw new AssertionError("Missing party view");
                    if (samples==1 && index==6) purchase();
                    if (index==7 && samples==3) choose("accept");
                    if (index==7 && samples==5) choose("clue");
                    if (index==7 && samples==7) choose("help");
                    samples++;
                }
                Command command=null;
                if (item!=null && action<5 && elapsed>=action*3000L) {
                    if (pickup) throw new AssertionError("Missing pickup outcome");
                    double angle=index*2.399963;
                    double radius=action%2==0?5:1;
                    command=action==0 && (index==3 || index==4)
                            ?new Command("take","contest",item,0,0)
                            :new Command("move","move"+action,"",17.5+radius*Math.cos(angle),15+radius*.65*Math.sin(angle));
                    if (RPG && (index==6 || index==7))
                        command=new Command("move","move"+action,"",17.5,15);
                }
                long before=System.nanoTime();
                if (before-start>=seconds*1_000_000_000L) break;
                var reply=command==null?socket.send("frame"):socket.play(command);
                view=requireFrame(reply);
                if (command!=null) action++;
                if (item!=null) {
                    long end=System.nanoTime();
                    times.add(end-before);
                    if (end-start<seconds*1_000_000_000L) completed++;
                }
                if (command!=null && command.op().equals("take")) pickup=true;
                else if (command!=null && !command.requestId().equals(view.replyId())) throw new AssertionError("Lost command");
                // A distant pickup can finish in a later frame after walking into reach.
                if (pickup && "contest".equals(view.replyId())) pickup=false;
                next=nextSlot(next,System.nanoTime());
            }
            if (RPG && item!=null && (index==6 || index==7) && samples!=15) throw new AssertionError("Group samples");
            if (item!=null && (action!=5 || index==5 && !resumed || index<=2 && inspection<15))
                throw new AssertionError("Incomplete load sequence "+index+" "+action+" "+inspection);
        }

        @Override public void close() { socket.close(); }
    }

    /**
     * @param devices participating sockets
     * @param seconds phase duration
     * @param item contested piece or null during warmup
     * @throws Exception if a participant fails
     */
    private static void run(List<Device> devices,int seconds,String item) throws Exception {
        try (var pool=new LoadTasks(seconds+30L)) {
            var results=new ArrayList<Future<Void>>();
            long start=System.nanoTime()+50_000_000;
            for (var device:devices) results.add(pool.submit(()->{ device.play(start,seconds,item); return null; }));
            for (var result:results) pool.read(result);
        }
    }

    /**
     * @param args address and total number of participants
     * @throws Exception on failure of any assertion
     */
    public static void main(String[] args) throws Exception {
        int count=Integer.parseInt(args[1]);
        if (count<(RPG?8:6) || count>100) throw new IllegalArgumentException("Required participants missing or capacity exceeded");
        var address=URI.create(args[0]);
        if (!"127.0.0.1".equals(address.getHost())) throw new IllegalArgumentException();
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        var devices=new ArrayList<Device>();
        try {
            for (int i=1;i<count;i++) devices.add(new Device(address,i));
            if (RPG) {
                var a=devices.get(5).socket;
                var b=devices.get(6).socket;
                a.social(data("action","invite","name","Guest7"));
                var invite=rows(b.social(data("action","read")).special(),"offers").getFirst();
                b.social(data("action","accept","key",text(invite,"key")));
            }
            run(devices,5,null);
            var view=devices.getFirst().view;
            String sword=view.ground().keySet().stream().filter(k->"sword".equals(view.types().get(k))).findFirst().orElseThrow();
            Files.createFile(sync.resolve("ready"));
            for (int i=0;!Files.exists(sync.resolve("begin"));i++) {
                if (i>1000) throw new AssertionError("No start signal");
                Thread.sleep(10);
            }
            run(devices,SECONDS,sword);
            if (devices.stream().mapToLong(d->(d.view.inventory().contains(sword)?1:0)
                    +d.view.actors().stream().filter(a->a.name().equals("Guest"+d.index)
                            && a.equipped().contains(sword)).count()).sum()!=1)
                throw new AssertionError("Ownership divergence among simulated devices");
            long resumed=devices.stream().filter(d->d.resumed).count();
            if (resumed!=1) throw new AssertionError("Missing recovery");
            var all=new ArrayList<Long>();
            devices.forEach(device->all.addAll(device.times));
            Collections.sort(all);
            int n=all.size();
            System.out.printf(java.util.Locale.ROOT,"replies=%d ms p50 %.3f p95 %.3f p99 %.3f simulatedWinners=1 resumed=%d errors=0%n",
                    n,all.get((n*50-1)/100)/1e6,all.get((n*95-1)/100)/1e6,all.get((n*99-1)/100)/1e6,resumed);
            if (RPG) System.out.println("OK: party=30 purchase=1 stale=1 quest=3 replay=4");
            Files.createFile(sync.resolve("sample"));
            for (var device:devices)
                System.out.println(coverage(device.index,device.times.size(),device.completed));
            System.out.printf("workload=%s reducedDevices=%d/%d%n",
                    devices.stream().allMatch(d->d.completed==PLANNED)?"FULL":"REDUCED",
                    devices.stream().filter(d->d.completed<PLANNED).count(),devices.size());
            for (int i=0;!Files.exists(sync.resolve("done"));i++) {
                if (i>1500) throw new AssertionError("No final sample");
                Thread.sleep(10);
            }
        } finally {
            devices.forEach(Device::close);
        }
    }

    /** Skip elapsed slots without drifting off the original grid.
     * @param prior scheduled start in monotonic nanoseconds
     * @param now time at completion
     * @return first strictly future slot on the original 50 ms grid */
    static long nextSlot(long prior,long now) {
        return prior+((now-prior)/PERIOD+1)*PERIOD;
    }
}
