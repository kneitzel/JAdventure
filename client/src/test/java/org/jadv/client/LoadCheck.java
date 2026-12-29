// JADV-65 JADV-132 · P59 P128
package org.jadv.client;

import com.google.protobuf.Struct;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;

import static org.jadv.client.PollWindow.PERIOD;
import static org.jadv.protocol.extension.Wizard.*;

/** Paced, concurrent clients. Guest zero is the visible application. */
public final class LoadCheck {
    /** Test launcher only. */
    private LoadCheck() {}

    /** Two competing collectors, one reconnecting guest, a village pair and two independent characters. */
    private static final int FIRST=3,SECOND=4,RETURNING=5,MERCHANT=6,QUEST=7,TRAVELLER=8,FIGHTER=9;

    /** Resolve the numbered guests once the transfer and login phases have finished.
     * @param devices sorted guests without the visible player
     * @param number guest number
     * @return participating device */
    private static Device guest(List<Device> devices,int number) {
        var device=devices.get(number-1);
        if (device.index!=number) throw new AssertionError("Wrong guest");
        return device;
    }

    /** Authenticate one synthetic player.
     * @param socket new local game connection
     * @param index guest number
     * @return confirmed account with its reconnect credential
     * @throws java.io.IOException on failed exchange */
    private static AccountPacket login(AccountConnection socket,int index) throws java.io.IOException {
        expect(socket.send("hello"),"ready");
        return expect(socket.send("login","Guest"+index,System.getenv("JADV_TEST_SECRET"),"",""),"account");
    }

    /** Additional workload in a separate disposable deployment. */
    private static final boolean RPG="yes".equals(System.getenv("JADV_TEST_RPG"));

    /** Pull reference and automatic delivery never share a socket. */
    private static final boolean PUSH=RPG && !"yes".equals(System.getenv("JADV_TEST_PULL"));

    /** Operations in the measured window, independent of installation of the populated test map. */
    private static final String WORK=System.getenv().getOrDefault("JADV_TEST_WORKLOAD","roleplay");
    /** Use the contest and active quest checks in role play, including the original pull comparison. */
    private static final boolean CONTEST="roleplay".equals(WORK);
    /** Test two groups, trading, repeated map changes and returning clients. */
    private static final boolean EXERCISE="yes".equals(System.getenv("JADV_TEST_EXERCISE"));
    /** Strike the village smith after the last trade using a live interaction reference. */
    private static final boolean COMBAT="yes".equals(System.getenv("JADV_TEST_COMBAT"));
    /** Require refusals above configured capacity while ordinary traffic continues. */
    private static final boolean PRESSURE="yes".equals(System.getenv("JADV_TEST_PRESSURE"));
    /** Characters to move into the second level before warming up. */
    private static final int AWAY=Integer.parseInt(System.getenv().getOrDefault("JADV_TEST_AWAY","0"));
    /** Only the two PostgreSQL layouts use a remote destination. */
    private static final boolean REMOTE=java.util.Set.of("shared","split").contains(
            System.getenv().getOrDefault("JADV_TEST_LAYOUT","single"));

    /** Duration of the measured phase, excluding warm-up. */
    private static final int SECONDS=PollWindow.duration();
    /** Exercise a spread of phases within one slot. */
    private static final boolean STAGGER="yes".equals(System.getenv("JADV_TEST_STAGGER"));
    /** Inject a late start only for the last ordinary participant. */
    private static final boolean DELAY="yes".equals(System.getenv("JADV_TEST_DELAY"));

    /** Exclude failed or incomplete messages from successful flow.
     * @param reply ordinary poll or movement reply
     * @return validated full frame, before counting the sample */
    static Frame requireFrame(org.jadv.protocol.codec.AccountPacket reply) {
        if (!"frame".equals(reply.operation()) || reply.play()==null || reply.play().frame()==null)
            throw new AssertionError("Invalid poll response: "+reply.operation()+" "+diagnostic(reply));
        return reply.play().frame();
    }

    /** Only the village pair disconnects while another participant observes their shared positions. */
    private static final PartyProbe PARTY=new PartyProbe();

    /** Compare completed ordinary actions against the last refusal in each wave. */
    private static final Wave WAVE=new Wave();

    /** One overload episode per hour. Access serialized only when reporting completed requests. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Wave {
        /** Refusals since the last demonstrated recovery and completed waves. */
        private int refusals,verified;
        /** Final response time of this wave, relative to measurement start. */
        private long last;

        /** Record the completed denial, including orderly logout.
         * @param end elapsed nanoseconds */
        synchronized void refused(long end) {
            if (++refusals>4) throw new AssertionError("Previous wave did not recover");
            last=Math.max(last,end);
        }

        /** Require an ordinary input sent after all four clients left.
         * @param sent elapsed nanoseconds to dispatch
         * @param completed elapsed nanoseconds to observation
         * @param frame response correlated with this movement */
        synchronized void confirm(long sent,long completed,Frame frame) {
            if (refusals==4 && sent>last) {
                if (!frame.notice().isBlank()) throw new AssertionError("Recovery movement declined");
                System.out.printf("wave number=%d refused=4 lastNs=%d sentNs=%d confirmedNs=%d%n",
                        ++verified,last,sent,completed);
                System.out.flush();
                refusals=0;
            }
        }

        /** Reject even one wave without an observed action before the end.
         * @param seconds measured duration */
        synchronized void verify(int seconds) {
            if (refusals!=0 || verified!=Math.ceilDiv(seconds,3600)) throw new AssertionError("Incomplete wave");
        }
    }

    /** One independent device. */
    private static final class Device implements AutoCloseable {
        /** Loopback deployment address. */
        URI address;
        /** Participant ordinal. */
        final int index;
        /** Verified return to play after reconnect. */
        boolean resumed;
        /** Live socket. */
        AccountConnection socket;
        /** Identity for controlled self-teleports. */
        final String key;
        /** Selection of the initial wizard visit. */
        final String arrival;
        /** Current reconnect credential. */
        String token;
        /** Personal state. */
        Frame view;
        /** One ledger across both sockets of a reconnecting guest. */
        final PollWindow window=new PollWindow(SECONDS);
        /** Compare real socket deliveries with observations on the original schedule. */
        final StreamSamples flow=new StreamSamples();
        /** Deliberately rejected obsolete market proposal. */
        int rejected;

        /** Current level for approved travel from the common road. */
        String level="grenzland";
        /** Last paid or quest decision for verification after a new connection. */
        Receipt receipt;
        /** Completed operations beyond the short reference sequence. */
        int transfers,purchases,returns,socialReads;

        /** Sign in and validate the shared starting position.
         * @param address isolated test server
         * @param index guest number
         * @throws Exception on access or shared start failure
         */
        Device(URI address,int index) throws Exception {
            this.address=address;
            this.index=index;
            socket=new AccountConnection(address,PUSH);
            try {
                String name="Guest"+index;
                token=login(socket,index).token();
                var id=socket.send("roster").roster().heroes().getFirst().id();
                key=id.toString();
                expect(socket.send("enter",Roster.command("","",id).choose("paladin")),"roster");
                view=requireFrame(socket.send("frame"));
                var self=view.actors().stream().filter(a->a.name().equals(name)).findFirst().orElseThrow();
                if (self.x()!=17.5 || self.y()!=15) throw new AssertionError("Wrong shared start");
                if (index<=2) {
                    var enabled=socket.wizard(data("action","enable"));
                    if (!enabled.operation().equals("wizard")) throw new AssertionError("Missing wizard");
                    arrival=text(enabled.special(),"arrival");
                } else arrival="";
                if (index==FIRST && !socket.wizard(data("action","enable")).operation().equals("error"))
                    throw new AssertionError("Unexpected permission");
            } catch (Exception | Error failure) {
                socket.close();
                throw failure;
            }
        }

        /** Advance the quest and replay the decision.
         * @param option approved dialogue choice
         * @throws Exception on missing reply or lost confirmation */
        void choose(String option) throws Exception {
            var menu=socket.belongings(data("action","farmer","mode","menu")).special();
            var preview=socket.belongings(data("action","farmer","mode","preview","id",option,"key",text(menu,"key"))).special();
            var confirm=data("action","farmer","mode","confirm","key",text(preview,"key"));
            var result=socket.belongings(confirm).special();
            receipt=new Receipt(confirm,result);
            if (!text(result,"state").equals("done") || !result.equals(socket.belongings(confirm).special())) throw new AssertionError("Lost quest receipt");
        }

        /** Check proposal invalidation and replay a purchase.
         * @throws Exception on an inconsistent transaction */
        void purchase() throws Exception {
            String goods=purchases==0?"bread":"potion";
            var cart=data("action","market","mode","preview","cart",List.of(data("id",goods,"count",1)));
            var first=socket.belongings(cart).special();
            var next=socket.belongings(cart).special();
            var stale=data("action","market","mode","confirm","key",text(first,"key"));
            if (!socket.belongings(stale).operation().equals("error")) throw new AssertionError("Stale proposal accepted");
            rejected++;
            var pay=data("action","market","mode","confirm","key",text(next,"key"));
            var paid=socket.belongings(pay).special();
            if (!"paid".equals(text(paid,"state")) || !paid.equals(socket.belongings(pay).special()))
                throw new AssertionError("Lost trade receipt");
            receipt=new Receipt(data("action","market","mode","receipt","key",text(next,"key")),paid);
            purchases++;
        }

        /** Include both equipped and stored pieces in the contest.
         * @param sword stable item instance ID
         * @return whether this guest owns that instance */
        boolean owns(String sword) {
            return view.inventory().contains(sword) || view.actors().stream()
                    .anyMatch(a->a.name().equals("Guest"+index) && a.equipped().contains(sword));
        }

        /** Re-enter with a new connection and compare confirmed state outside the measurement.
         * @throws Exception on unconfirmed logout, identity change or missing receipt */
        void readBack() throws Exception {
            expect(socket.send("logout"),"signedOut");
            socket.close();
            socket=new AccountConnection(address,PUSH);
            login(socket,index);
            var hero=UUID.fromString(key);
            var active=expect(socket.send("enter",Roster.command("","",hero)),"roster");
            if (!hero.equals(active.roster().selected())) throw new AssertionError("Wrong saved character");
            view=requireFrame(socket.send("frame"));
            if (receipt!=null) receipt.check(socket);
        }

        /** Pause one guest and verify the original character after resuming.
         * @param first first scheduled slot
         * @throws Exception on failure to restore an active game */
        void reconnect(long first) throws Exception {
            boolean observed=index==MERCHANT || index==QUEST;
            if (observed) PARTY.observing(index==MERCHANT?QUEST:MERCHANT);
            flow.end(socket);
            socket.close();
            long before=System.nanoTime();
            Thread.sleep(PollWindow.PAUSE_MILLIS);
            window.disconnected(first,before,System.nanoTime());
            if (observed) PARTY.awaitOffline();
            socket=new AccountConnection(address,PUSH);
            flow.begin(socket);
            socket.send("hello");
            var reply=socket.send("resume","","","",token);
            if (!reply.operation().equals("account") || reply.token().isEmpty() || reply.token().equals(token) || reply.roster()==null
                    || !key.equals(String.valueOf(reply.roster().selected()))) throw new AssertionError("Lost session");
            token=reply.token();
            view=requireFrame(socket.send("frame"));
            if (view.actors().stream().noneMatch(a->a.name().equals("Guest"+index)))
                throw new AssertionError("Missing resumed character");
            if (receipt!=null) receipt.check(socket);
            if (observed) PARTY.awaitReturn();
            returns++;
        }

        /** Follow the actual admission and handoff protocol. Only switch after confirmed arrival.
         * @param measuring whether to retain counters across the transport change
         * @throws Exception on unconfirmed arrival, incorrect character or unexpected level */
        void travel(boolean measuring) throws Exception {
            String target=level.equals("grenzland")?"drachenwiese":"grenzland";
            var hero=UUID.fromString(key);
            var trip=Roster.command(UUID.randomUUID().toString(),level,hero);
            AccountPacket accepted;
            if (REMOTE) {
                var ticket=expect(socket.depart(trip,1),"destination");
                var endpoint=socket.destination(ticket.message());
                if (!"127.0.0.1".equals(endpoint.getHost())) throw new AssertionError("Nonlocal destination");
                if (measuring) flow.end(socket);
                socket.close();
                address=endpoint;
                socket=new AccountConnection(address,PUSH);
                if (measuring) flow.begin(socket);
                expect(socket.send("hello"),"ready");
                accepted=expect(socket.arrive(ticket.token(),ticket.roster()),"account");
                token=accepted.token();
            } else accepted=expect(socket.send("journey",trip),"roster");
            if (!target.equals(accepted.roster().level()) || !hero.equals(accepted.roster().selected()))
                throw new AssertionError("Character lost during travel");
            view=requireFrame(socket.send("frame"));
            level=target;
            if (measuring) transfers++;
        }

        /** Schedule additional transactions with substantial separation from the final deadline.
         * @param first origin of this participant's grid
         * @param elapsed milliseconds since that origin
         * @return whether the driver completed extra work
         * @throws Exception if a receipt, handoff, connection or group is lost */
        private boolean exercise(long first,long elapsed) throws Exception {
            if (index==TRAVELLER && elapsed>=10000L+transfers*60000L) {
                travel(true);
            } else if (index==MERCHANT && elapsed>=16000L+Math.max(0,purchases-1)*1800000L && purchases>0) {
                purchase();
            } else if ((index==MERCHANT || index==QUEST) && elapsed>=(index==MERCHANT?22350L:25350L)+returns*1800000L) {
                reconnect(first);
            } else if ((index==FIRST || index==SECOND) && elapsed>=3000L+socialReads*30000L) {
                var social=expect(socket.social(data("action","read")),"social");
                if (rows(social.special(),"members").size()!=2) throw new AssertionError("Second group");
                socialReads++;
            } else return false;
            return true;
        }

        /** Observe a replacement or the effect of a completed input without resending the command.
         * @param command command awaiting a visible result or null while idle
         * @return validated matching update
         * @throws InterruptedException if the measured device stops */
        private org.jadv.protocol.codec.AccountPacket confirmed(Command command) throws InterruptedException {
            long until=System.nanoTime()+5_000_000_000L;
            while (!socket.inputClosed() && System.nanoTime()-until<0) {
                var response=socket.latest();
                if (response!=null && (command==null || command.requestId().equals(requireFrame(response).replyId())))
                    return response;
                Thread.sleep(2);
            }
            throw new AssertionError("Missing effect on guest "+index+" "+socket.statistics());
        }

        /** Issue one phase of polls, skipping deadlines occupied by earlier work.
         * @param start common start in nanoseconds
         * @param peers simulated connections
         * @param seconds fixed duration
         * @param item contested piece or null during warmup
         * @throws Exception on missed command, game loss or failed wizard access
         */
        void play(long start,int peers,int seconds,String item) throws Exception {
            if (item!=null) flow.begin(socket);
            long first=start+(STAGGER?(index-1)*PERIOD/peers:0);
            long deadline=start+seconds*1_000_000_000L;
            long next=first;
            var blocked=new java.util.concurrent.atomic.AtomicLong();
            if (item!=null && DELAY && index==peers) {
                if (PUSH) socket.observe(()->{
                    // One deliberately blocked WebSocket reader. No further demand or ACK during the hold.
                    if (!blocked.compareAndSet(0,-1)) return;
                    long began=System.nanoTime();
                    try { Thread.sleep(350); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    finally { blocked.set(System.nanoTime()-began); }
                });
                long delay=first+350_000_000L-System.nanoTime();
                if (delay>0) java.util.concurrent.TimeUnit.NANOSECONDS.sleep(delay);
                next=nextSlot(first,System.nanoTime());
            }
            int action=0,inspection=0;
            int samples=0;
            boolean pickup=false;
            while (next-start<seconds*1_000_000_000L) {
                for (long wait;(wait=next-System.nanoTime())>0;) {
                    java.util.concurrent.locks.LockSupport.parkNanos(wait);
                    if (Thread.interrupted()) throw new InterruptedException();
                }
                long awake=System.nanoTime();
                if (awake-deadline>=0) break;
                if (item!=null) window.start(first,next,awake);
                long elapsed=(awake-first)/1_000_000;
                if (item!=null && CONTEST && index==RETURNING && elapsed>=6500L+returns*300000L && (!resumed || EXERCISE)) {
                    reconnect(first);
                    resumed=true;
                    window.extra(first,System.nanoTime());
                }
                if (item!=null && EXERCISE && PARTY.needsCheck(index)) {
                    PARTY.read(socket,index);
                    window.extra(first,System.nanoTime());
                }
                if (item!=null && EXERCISE && exercise(first,elapsed)) window.extra(first,System.nanoTime());
                if (item!=null && CONTEST && index<=2 && inspection<seconds && elapsed>=inspection*1000L) {
                    var request=inspection%4==1?data("action","teleport","key",key,"arrival",arrival,"x",inspection%8==1?71:17.5,"y",15)
                            :(inspection+index)%2==0?data("action","inspect","offset",0)
                            :data("action","region","x",(inspection%15)*128,"y",256*index);
                    var result=socket.wizard(request);
                    if (!result.operation().equals("wizard")) throw new AssertionError("Wizard "+index+" at "+inspection
                            +" "+text(request,"action")+" "+result.operation()+" "+diagnostic(result)+" "+socket.statistics());
                    inspection++;
                    window.extra(first,System.nanoTime());
                }
                if (RPG && CONTEST && item!=null && (index==MERCHANT || index==QUEST) && elapsed>=1000L*samples && samples<seconds) {
                    PARTY.read(socket,index);
                    if (samples==1 && index==MERCHANT) purchase();
                    if (index==QUEST && samples==3) choose("accept");
                    if (index==QUEST && samples==5) choose("clue");
                    if (index==QUEST && samples==7) choose("help");
                    samples++;
                    window.extra(first,System.nanoTime());
                }
                Command command=null;
                if (item!=null && !WORK.equals("idle") && action<seconds/3 && elapsed>=action*3000L) {
                    if (pickup) throw new AssertionError("Missing pickup outcome");
                    double angle=index*2.399963;
                    double radius=action%2==0?5:1;
                    command=CONTEST && action==0 && (index==FIRST || index==SECOND)
                            ?new Command("take","contest",item,0,0)
                            :new Command("move","move"+action,"",17.5+radius*Math.cos(angle),15+radius*.65*Math.sin(angle));
                    if (COMBAT && index==FIGHTER && action==seconds/3-2)
                        command=new Command("move","approach","",16.25,15);
                    if (COMBAT && index==FIGHTER && action==seconds/3-1) {
                        var smith=view.actors().stream().filter(a->a.name().equals(org.jadv.protocol.message.Game.SMITH)
                                && a.reference()>0).findFirst().orElseThrow(()->new AssertionError("Missing merchant"));
                        command=new Command("once","duel",Long.toString(smith.reference()),0,0);
                    }
                    if (RPG && CONTEST && (index==MERCHANT || index==QUEST || EXERCISE && index==TRAVELLER))
                        command=new Command("move","move"+action,"",17.5,15);
                }
                long age=socket.viewAge();
                long before=System.nanoTime();
                if (before-deadline>=0) break;
                var reply=command!=null?socket.play(command):PUSH?socket.latest():socket.send("frame");
                if (PUSH && (reply==null || "outcome".equals(reply.operation())))
                    reply=confirmed(command);
                if (reply==null || socket.inputClosed()) throw new AssertionError("No current view");
                view=requireFrame(reply);
                if (command!=null) {
                    if (command.op().equals("once") && !view.notice().isBlank()
                            && !view.notice().startsWith("Trefferwert"))
                        throw new AssertionError("Attack declined "+(view.notice().equals("Ziel nicht freigegeben")?"permission":"other"));
                    action++;
                }
                long end=System.nanoTime();
                if (command!=null && command.op().equals("take")) pickup=true;
                else if (command!=null && !command.requestId().equals(view.replyId())) throw new AssertionError("Lost command");
                // A distant pickup can finish in a later frame after walking into reach.
                if (pickup && "contest".equals(view.replyId())) pickup=false;
                if (item!=null) {
                    window.reply(first,next,before,end,deadline);
                    long planned=first+(action-1)*3_000_000_000L;
                    flow.record(socket,command,planned,before,end,age);
                    if (PRESSURE && index==FIRST && command!=null && command.op().equals("move") && end<deadline)
                        WAVE.confirm(before-start,end-start,view);
                }
                next=nextSlot(next,System.nanoTime());
            }
            if (item!=null && DELAY && PUSH && index==peers) {
                socket.observe(()->{});
                if (blocked.get()<340_000_000L) throw new AssertionError("Reader did not stall");
                System.out.println("slow="+index+" readerNs="+blocked.get());
            }
            if (item!=null) flow.end(socket);
            if (RPG && CONTEST && item!=null && (index==MERCHANT || index==QUEST) && samples!=seconds) throw new AssertionError("Group samples");
            if (item!=null && (action!=(WORK.equals("idle")?0:seconds/3)
                    || CONTEST && (index==RETURNING && !resumed || index<=2 && inspection<seconds)))
                throw new AssertionError("Incomplete load sequence "+index+" "+action+" "+inspection);
        }

        @Override public void close() { socket.close(); }
    }

    /** Correlated replay after reconnection.
     * @param command receipt query or quest confirmation with its stable operation key
     * @param answer complete private receipt */
    private record Receipt(Struct command,Struct answer) {
        /** Require the original result, including item identities.
         * @param socket new authority for the same character
         * @throws java.io.IOException on loss of transport */
        void check(AccountConnection socket) throws java.io.IOException {
            var result=expect(socket.belongings(command),"belongings");
            if (!answer.equals(result.special())) throw new AssertionError("Changed receipt");
        }
    }

    /** Restrict diagnostics to well-known server messages.
     * @param packet game response
     * @return public message or generic label */
    private static String diagnostic(AccountPacket packet) {
        return java.util.Set.of("Reise nicht möglich.","Gebiet voll.","Dienst nicht verfügbar.",
                "Vor dem Serverwechsel die Gruppe verlassen.","Freigabe geändert. Beleg prüfen.",
                "Reisekosten bestätigen.","Reisenachweis ungültig.").contains(String.valueOf(packet.message()))
                ?packet.message():"unknown";
    }

    /** Require a response without exposing private data from the server.
     * @param packet received result
     * @param operation required operation
     * @return validated packet */
    private static AccountPacket expect(AccountPacket packet,String operation) {
        if (!operation.equals(packet.operation()))
            throw new AssertionError("Expected "+operation+" but received "+packet.operation()+" "+diagnostic(packet));
        return packet;
    }

    /** Form a real two-member group before the measured phase.
     * @param devices admitted guests without the visible player
     * @param leader first member, by guest number
     * @throws Exception when a grant is missing */
    private static void invite(List<Device> devices,int leader) throws Exception {
        var a=guest(devices,leader).socket;
        var b=guest(devices,leader+1).socket;
        a.social(data("action","invite","name","Guest"+(leader+1)));
        var invite=rows(b.social(data("action","read")).special(),"offers").getFirst();
        expect(b.social(data("action","accept","key",text(invite,"key"))),"social");
    }

    /** Attempt one real login and entry at a full level. Never treat a generic disconnect as a refusal.
     * @param address full loopback origin
     * @param index extra guest number
     * @return rejection code without player information
     * @throws Exception on admission or missing rejection */
    private static String refused(URI address,int index) throws Exception {
        try (var socket=new AccountConnection(address,true)) {
            login(socket,index);
            var id=socket.send("roster").roster().heroes().getFirst().id();
            var rejection=expect(socket.send("enter",Roster.command("","",id).choose("paladin")),"error");
            if (!java.util.Set.of("Gebiet voll.","Dienst nicht verfügbar.").contains(rejection.message()))
                throw new AssertionError("Unexpected refusal");
            expect(socket.send("logout"),"signedOut");
            return rejection.message().startsWith("Gebiet")?"full":"unavailable";
        }
    }

    /** Repeat a short overload phase every hour, retaining the actual response times.
     * @param address entry route
     * @param start phase origin
     * @param seconds requested duration
     * @param guest excess guest number
     * @throws Exception on lost admission evidence */
    private static void pressure(URI address,long start,int seconds,int guest) throws Exception {
        for (int offset=2;offset<seconds;offset+=3600) {
            long due=start+offset*1_000_000_000L+(STAGGER?(guest-100)*250_000_000L:0);
            TimeUnit.NANOSECONDS.sleep(due-System.nanoTime());
            long sent=System.nanoTime();
            String reason=refused(address,guest);
            long end=System.nanoTime()-start;
            WAVE.refused(end);
            System.out.printf("pressure guest=%d startNs=%d endNs=%d reason=%s%n",guest,sent-start,end,reason);
            System.out.flush();
        }
    }

    /** Run a phase under one shared deadline, adding four attempts for an overload wave.
     * @param devices participating sockets
     * @param seconds phase duration
     * @param item contested piece or null during warmup
     * @throws Exception if a participant fails
     */
    private static void run(List<Device> devices,int seconds,String item) throws Exception {
        try (var pool=new LoadTasks(seconds+30L)) {
            var tasks=new ArrayList<Callable<Void>>();
            long start=System.nanoTime()+50_000_000;
            if (item!=null && PRESSURE) {
                for (int index=100;index<104;index++) {
                    int guest=index;
                    tasks.add(()->{
                        pressure(devices.getFirst().address,start,seconds,guest);
                        return null;
                    });
                }
            }
            for (var device:devices) tasks.add(()->{
                try {
                    device.play(start,devices.size(),seconds,item);
                } catch (Exception | Error failure) {
                    if (item!=null) System.err.println(device.window.report(device.index,true));
                    throw failure;
                }
                return null;
            });
            pool.run(tasks);
        }
    }

    /** Connect the driver group and verify the resulting ownership and recovery.
     * @param args address and total number of participants
     * @throws Exception on failure of any assertion
     */
    public static void main(String[] args) throws Exception {
        int count=Integer.parseInt(args[1]);
        if (count<(EXERCISE?10:RPG?8:6) || count>100 || AWAY<0 || AWAY>Math.max(0,count-10)) throw new IllegalArgumentException("Required participants missing or capacity exceeded");
        var address=URI.create(args[0]);
        if (!"127.0.0.1".equals(address.getHost())) throw new IllegalArgumentException();
        var sync=Path.of(System.getenv("JADV_TEST_SYNC"));
        var devices=new ArrayList<Device>();
        try {
            // Transfer before filling the origin so even a capacity probe starts with valid admissions.
            for (int index=count-AWAY;index<count;index++) {
                var device=new Device(address,index);
                devices.add(device);
                device.travel(false);
            }
            for (int i=1;i<count-AWAY;i++) devices.add(new Device(address,i));
            devices.sort(java.util.Comparator.comparingInt(device->device.index));
            if (RPG && CONTEST) invite(devices,MERCHANT);
            if (EXERCISE) invite(devices,FIRST);
            run(devices,5,null);
            var view=devices.getFirst().view;
            String sword=view.ground().keySet().stream().filter(k->"sword".equals(view.types().get(k))).findFirst().orElseThrow();
            Files.createFile(sync.resolve("ready"));
            for (int i=0;!Files.exists(sync.resolve("begin"));i++) {
                if (i>1000) throw new AssertionError("No start signal");
                Thread.sleep(10);
            }
            run(devices,SECONDS,sword);
            if (PRESSURE) WAVE.verify(SECONDS);
            var winners=devices.stream().filter(d->d.owns(sword)).toList();
            if (CONTEST && (winners.size()!=1 || !java.util.Set.of(FIRST,SECOND).contains(winners.getFirst().index)))
                throw new AssertionError("Ownership divergence among simulated devices");
            long resumed=devices.stream().filter(d->d.resumed).count();
            if (resumed!=(CONTEST?1:0)) throw new AssertionError("Missing recovery");
            var all=new LoadTimes();
            Files.createFile(sync.resolve("sample"));
            devices.forEach(device->all.addAll(device.window.replies));
            System.out.println(((PUSH?"observations":"replies")+"=%d %s simulatedWinners=%d resumed=%d errors=0").formatted(
                    all.size(),all.report(),CONTEST?1:0,resumed));
            if (RPG && CONTEST) {
                var merchant=guest(devices,MERCHANT);
                System.out.printf("OK: party=%d purchase=%d stale=%d quest=3 replay=%d%n",
                        2*SECONDS,merchant.purchases,merchant.rejected,merchant.purchases+3);
                if (EXERCISE) {
                    var traveller=guest(devices,TRAVELLER);
                    System.out.printf("extended returns=%d trips=%d secondGroup=%d checks=%d%n",
                            guest(devices,RETURNING).returns,traveller.transfers,guest(devices,FIRST).socialReads+guest(devices,SECOND).socialReads,
                            merchant.returns+guest(devices,QUEST).returns);
                    int cycles=(SECONDS+1799)/1800;
                    PARTY.report(2*cycles);
                    if (merchant.purchases!=1+cycles || traveller.transfers!=(SECONDS+59)/60
                            || guest(devices,FIRST).socialReads!=SECONDS/30 || guest(devices,SECOND).socialReads!=SECONDS/30
                            || guest(devices,RETURNING).returns!=(SECONDS+299)/300
                            || merchant.returns!=cycles || guest(devices,QUEST).returns!=cycles)
                        throw new AssertionError("Exercise incomplete");
                }
            }
            for (var device:devices) {
                System.out.println(device.window.report(device.index,false).replace("polls/s=",PUSH?"checks/s=":"polls/s=")
                        +" rejected="+device.rejected);
                System.out.println(device.flow.report(device.index));
            }
            long reduced=devices.stream().filter(d->d.window.completed<d.window.planned).count();
            System.out.printf("workload=%s reducedDevices=%d/%d%n",reduced==0?"FULL":"REDUCED",reduced,devices.size());
            var probe=devices.getLast().window;
            if (DELAY && (probe.delayed<5 || probe.completed>probe.planned-5)) throw new AssertionError("Undetected delayed participant");
            for (int i=0;!Files.exists(sync.resolve("done"));i++) {
                if (i>1500) throw new AssertionError("No final sample");
                Thread.sleep(10);
            }
            if (CONTEST && RPG) {
                for (int index:new int[]{FIRST,SECOND,MERCHANT,QUEST}) {
                    var guest=guest(devices,index);
                    guest.readBack();
                    if (guest.owns(sword)!=winners.contains(guest)) throw new AssertionError("Changed sword ownership");
                }
                System.out.println("readBack owner="+winners.getFirst().index+" receipts=2");
            }
            if (PRESSURE) {
                var departing=guest(devices,RETURNING);
                expect(departing.socket.send("logout"),"signedOut");
                try (var admitted=new Device(address,100)) {
                    expect(admitted.socket.send("logout"),"signedOut");
                    System.out.println("recovery admitted=1");
                }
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
