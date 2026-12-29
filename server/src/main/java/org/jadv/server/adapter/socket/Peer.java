package org.jadv.server.adapter.socket;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.connection.Capacity;
import org.jadv.protocol.connection.Heartbeat;
import org.jadv.protocol.sync.ViewWindow;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.operations.Monitor;
import org.jadv.server.session.facade.Sessions;

import static org.jadv.protocol.codec.Wire.Kind.*;

/** One ordered connection worker. WebSocket callbacks only admit bounded work or signal loss. */
final class Peer implements AutoCloseable {
    /** Stable key for network timing until disconnect. */
    private final Monitor.ConnectionKey timing = new Monitor.ConnectionKey();

    /** Bound transport. */
    private final Consumer<byte[]> writer;
    /** Asynchronous close notification to the registered transport. */
    private final Consumer<String> disconnect;
    /** Local authority. */
    private final Sessions sessions;
    /** Independent flow control per connection. */
    private final Capacity capacity=new Capacity();
    /** Domain state for this connection only. */
    private final AccountSocket.State state;
    /** Complete inbound messages, never reordered relative to other game requests. */
    private final ArrayDeque<Input> commands=new ArrayDeque<>();
    /** Reserved control path while a view window is blocked. */
    private final ArrayDeque<Input> control=new ArrayDeque<>();
    /** Incomplete replies. */
    private final Deliveries output=new Deliveries(capacity);
    /** Idle transport detection is independent of play. */
    private final Heartbeat heartbeat=new Heartbeat(System.nanoTime());
    /** Replaced on travel, never on a missing delta. */
    private ViewWindow window=new ViewWindow();
    /** The visit has acknowledged its first applicable view on this transport. */
    private boolean arrivalViewApplied;
    /** Current scope for outstanding bytes. */
    private Sessions.Permission permission;
    /** Connection-local visit and permission counters. */
    private Wire.Scope authority=new Wire.Scope(0,0);
    /** Last changes of the two independently revocable tool permissions. */
    private long editorFrom,groupFrom;
    /** Negotiated stream mode and initial view request. */
    private boolean streaming,watching;
    /** Time to inspect the next level update. */
    private long due;
    /** Unpublished cursor for a single dependent view. Never becomes a base before FINISH.
     * @param cursor immutable snapshot owned by the sender
     * @param delta change relative to the preceding complete view
     * @param size encoded bytes
     * @param wizard editor flag on this projection */
    private record Publication(org.jadv.protocol.sync.Updates cursor,Play delta,int size,boolean wizard) {}
    /** Cleared on withdrawal without advancing the issued sequence. */
    private Publication staged;
    /** Editor menu state on the most recent complete projection. */
    private boolean offered;
    /** Last published voluntary private return authority. */
    private boolean returnEnabled;
    /** Last transmitted complete list of personal map hints. */
    private java.util.List<org.jadv.protocol.codec.QuestGuide> questGuides=java.util.List.of();
    /** Last requested camera position, null for following. */
    private Point camera;
    /** Last published private inventory version. */
    private Long inventory;
    /** Maximum work between background parts. */
    private int burst;
    /** Shutdown may arrive while a database operation is pending. */
    private volatile boolean closed;

    /** One accepted, charged request.
     * @param wire parsed envelope or null for a malformed legacy greeting
     * @param until monotonic admission deadline
     * @param refused regular queue filled before this request
     * @param charge reserved until completion */
    private record Input(Wire wire,long until,boolean refused,Capacity.Reservation charge) {}

    /** Bind a single ordered writer to the local game authority.
     * @param writer bounded binary handoff
     * @param disconnect close notification
     * @param sessions active local authority
     * @param state connection-local command handler */
    public Peer(Consumer<byte[]> writer,Consumer<String> disconnect,Sessions sessions,AccountSocket.State state) {
        this.state=java.util.Objects.requireNonNull(state);
        this.writer=java.util.Objects.requireNonNull(writer);
        this.disconnect=java.util.Objects.requireNonNull(disconnect);
        this.sessions=java.util.Objects.requireNonNull(sessions);
    }

    /** Start exactly one consumer and sender after registration. */
    void start() { Thread.startVirtualThread(this::run); }

    /** Admit a bounded command or priority control from the WebSocket reader.
     * @param bytes one complete bounded WebSocket message */
    void receive(byte[] bytes) {
        if (closed || !sessions.executing()) return;
        sessions.traffic(bytes.length,0);
        Wire wire=null;
        try { wire=Wire.decode(bytes); }
        catch (IOException | RuntimeException malformed) {
            // The first unsupported greeting gets a version diagnostic without parsing credentials.
        }
        boolean priority=wire!=null && switch(wire.kind()) {
            case APPLIED,REBUILD,PING,PONG -> true;
            default -> false;
        };
        synchronized (this) {
            if (closed) return;
            var slot=capacity.take(bytes.length,priority);
            boolean refused=slot==null && wire!=null && wire.kind()==REQUEST;
            if (refused) slot=capacity.take(bytes.length,true);
            if (slot!=null) {
                (priority?control:commands).addLast(new Input(wire,System.nanoTime()+8_000_000_000L,refused,slot));
                notifyAll();
                return;
            }
        }
        terminate("Eingang ausgelastet.");
    }

    /** Select the next input or yield to a pending delivery.
     * @return next task, or null for a timed check or an outgoing part
     * @throws InterruptedException on worker shutdown */
    private synchronized Input next() throws InterruptedException {
        if (closed) return null;
        if (!control.isEmpty() && (burst<4 || commands.isEmpty() && output.first()==null)) {
            burst++;
            return control.removeFirst();
        }
        var first=commands.peekFirst();
        if (first!=null && (output.first()==null || burst<4 && output.count()<4)) {
            burst=output.first()==null?0:burst+1;
            return commands.removeFirst();
        }
        if (output.first()==null) {
            if (watching && System.nanoTime()-due>=0) return null;
            long delay=watching?Math.clamp((due-System.nanoTime())/1_000_000,1,50):200;
            wait(delay);
        }
        return null;
    }

    /** Give an already arrived ACK or rebuild priority over another unsolicited projection.
     * @return whether the next input can release a view credit or revoke the base */
    private synchronized boolean acknowledging() {
        var next=control.peekFirst();
        return next!=null && (next.wire.kind()==APPLIED || next.wire.kind()==REBUILD);
    }

    /** Execute no socket write under a lifecycle or simulation lock. */
    private void run() {
        try {
            while (!closed) {
                var task=next();
                try (var slot=task==null?null:task.charge) {
                    if (!sessions.executing()) throw new IOException("Zuständigkeit abgelaufen.");
                    if (task!=null) {
                        if (System.nanoTime()-task.until>=0) throw new IOException("Anfrage abgelaufen.");
                        process(task.wire,task.refused);
                    }
                }
                if (closed) break;
                long now=System.nanoTime();
                long ping=heartbeat.check(now);
                if (ping<0) throw new IOException("Lebenszeichen fehlt.");
                if (ping>0 && state.ready) signal(PING,ping);
                if (task==null && output.first()!=null) {
                    burst=0;
                    sendPart();
                }
                // Drain acknowledgements before building another view. A slow projection must not
                // create a loop in which every processed ACK immediately adds another obligation.
                if (watching && output.count()<4 && !output.projecting() && now-due>=0 && !acknowledging()) {
                    checkPermission();
                    if (!watching) continue;
                    due=now+50_000_000L;
                    project(AccountPacket.command(0,"frame","","","","").withPlay(Play.request(null,0).looking(camera)));
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failure) {
            terminate("Übertragung beendet.");
        } finally {
            sessions.getNetwork().waiting(timing,0);
            output.close();
            staged=null;
            state.updates.clear();
            window.invalidate();
            close();
            sessions.lost(state.token);
        }
    }

    /** Negotiate or dispatch a message after validating its scope.
     * @param wire incoming message
     * @param refused whether only a refusal was admitted
     * @throws IOException on invalid direction, protocol violation or transport failure */
    private void process(Wire wire,boolean refused) throws IOException {
        if (!state.ready) {
            if (wire==null || wire.kind()!=HELLO) { incompatible(); return; }
            try { streaming=wire.agree().push(); }
            catch (IOException unsupported) { incompatible(); return; }
            state.ready=true;
            state.last=1;
            send(Wire.greeting(true,streaming,sessions.registrations()));
            heartbeat.heard(System.nanoTime(),0);
            return;
        }
        if (wire==null) throw new IOException("Ungültige Hülle.");
        heartbeat.heard(System.nanoTime(),wire.kind()==PONG?wire.value():0);
        if (wire.kind()==PING) { signal(PONG,wire.value()); return; }
        if (wire.kind()==PONG) return;
        boolean current=authority.equals(wire.scope());
        if (wire.kind()==APPLIED || wire.kind()==REBUILD) {
            if (current && watching) {
                if (wire.kind()==APPLIED) {
                    if (window.applied(wire.value()) && !arrivalViewApplied)
                        arrivalViewApplied=sessions.arrivalReady(state.token);
                    sessions.getNetwork().waiting(timing,window.oldest());
                }
                else withdraw(Wire.Loss.VIEW);
            }
            return;
        }
        if (wire.kind()!=REQUEST) throw new IOException("Unerwartete Nachricht.");
        var request=AccountPacket.decode(wire.body().toByteArray());
        long id=request.request();
        if (id<=state.last || request.version()!=AccountPacket.VERSION) throw new IOException("Veraltete Anfrage.");
        state.last=id;
        checkPermission();
        if (!state.token.isEmpty() && !state.offer && !permission.active()) {
            var expired=AccountPacket.command(id,"expired","","","","");
            publish(expired,expired.encode());
            return;
        }
        if (!authority.equals(wire.scope())) {
            boolean independent=wire.visit()==authority.visit() && wire.release()>0 && wire.release()<authority.release()
                    && switch (request.operation()) {
                        case "wizard" -> wire.release()>=editorFrom;
                        case "social" -> wire.release()>=groupFrom;
                        case "play" -> request.play()!=null && request.play().intention()!=null
                                && java.util.Set.of("cancel","move","stop").contains(request.play().intention().op());
                        case "belongings","dialogue","leave","logout","state" -> true;
                        case "frame" -> request.play()!=null && request.play().query()!=null;
                        default -> false;
                    };
            if (!independent) { reject(id,"Aufenthalt oder Freigabe geändert."); return; }
        }
        if (refused) { reject(id,"Eingang ausgelastet. Später erneut versuchen."); return; }
        String op=request.operation();
        if (output.busy() && ("resource".equals(op) || "wizard".equals(op) && request.special()!=null
                && java.util.Set.of("region","inspect","palette","image").contains(
                org.jadv.protocol.extension.Wizard.text(request.special(),"action")))) {
            reject(id,"Hintergrundübertragungen ausgelastet. Später erneut versuchen.");
            return;
        }
        if (streaming && ("frame".equals(op) || "play".equals(op))) {
            if ("frame".equals(op) && (request.play()==null || request.play().query()==null)
                    && (window.full(0) || staged!=null)) {
                reject(id,"Ansichtsfenster voll. Bestätigung abwarten.");
                return;
            }
            camera=request.play()==null?null:request.play().camera();
            project(request);
            return;
        }
        AccountPacket result;
        if ("social".equals(op)) {
            Sessions.Permission after;
            synchronized (sessions) {
                result=handle(request);
                after=scope();
                if (result.special()!=null && result.special().containsFields("groupRevision")
                        && !Long.toString(sessions.getGroups().revision()).equals(
                                org.jadv.protocol.extension.Wizard.text(result.special(),"groupRevision")))
                    result=result.messagesOnly(true);
            }
            // The group answer is already filtered after the action, including a deliberate departure.
            reconcile(after);
        } else result=handle(request);
        boolean transition="signedOut".equals(result.operation()) || "destination".equals(result.operation())
                || "roster".equals(result.operation()) && java.util.Set.of("enter","leave","journey").contains(op)
                || "account".equals(result.operation()) && ("take".equals(op) || "resume".equals(op) || "arrive".equals(op));
        if (transition) {
            withdraw(Wire.Loss.VISIT);
            permission=scope();
        } else if (checkPermission() && result.special()!=null) {
            if ("social".equals(op)) result=result.messagesOnly(wire.release()<groupFrom);
            if ("resource".equals(op) || "wizard".equals(op) && wire.release()<editorFrom
                    && !"disable".equals(org.jadv.protocol.extension.Wizard.text(request.special(),"action"))) {
                reject(id,"Freigabe geändert. Beleg prüfen.");
                return;
            }
        }
        if (permission==null) permission=scope();
        if (!permission.active() && !state.token.isEmpty() && !state.offer && !"expired".equals(result.operation())) {
            reject(id,"Sitzung beendet.");
            return;
        }
        if (op.equals("wizard") && result.special()!=null && !permission.wizard()) {
            reject(id,"Magierzugriff entzogen.");
            return;
        }
        int symbol=op.equals("resource") && result.special()!=null?
                org.jadv.protocol.extension.Wizard.index(request.special(),"symbol"):-1;
        publish(result,result.encode(),symbol);
    }

    /** Legacy clients can read the failure without having to understand the new transport. */
    private void incompatible() {
        transmit(AccountSocket.failure(0,"Protokollversion oder Pflichtfunktion nicht unterstützt.").encode());
    }

    /** Convert expected domain failures into personalised replies.
     * @param request validated command
     * @return correlated success, refusal or expiry */
    private AccountPacket handle(AccountPacket request) {
        try { return state.handle(request,sessions); }
        catch (SecurityException expired) {
            return AccountPacket.command(request.request(),"expired","","","","");
        } catch (IllegalArgumentException invalid) {
            return AccountSocket.failure(request.request(),invalid.getMessage());
        } catch (IllegalStateException unavailable) {
            return AccountSocket.failure(request.request(),"Dienst nicht verfügbar.");
        }
    }

    /** Compare against the last issued frame. Suppression never advances the base.
     * @param request action, first view, receipt or internal projection
     * @throws IOException on writer failure or protocol overflow */
    private void project(AccountPacket request) throws IOException {
        var id=request.request();
        if (window.expired(System.nanoTime())) withdraw(Wire.Loss.VIEW);
        var original=state.updates;
        var base=staged==null?original:staged.cursor;
        var candidate=base.fork();
        var play=request.play();
        var input=Play.request(play==null?null:play.intention(),base.sequence()).looking(camera);
        if (play!=null) input=input.inventory(play.inventoryRevision(),play.query(),null).exploring(play.recall());
        AccountPacket answer;
        state.updates=candidate;
        try { answer=handle(request.withPlay(input)); }
        finally { state.updates=original; }
        if (answer.play()==null) {
            if (id>0) publish(answer,answer.encode());
            else if ("expired".equals(answer.operation())) terminate("Sitzung abgelaufen.");
            return;
        }
        watching=true;
        var delta=answer.play();
        if (id==0 && offered==answer.wizard() && !original.changed(delta)
                && returnEnabled==delta.returnEnabled() && questGuides.equals(delta.questGuides())
                && java.util.Objects.equals(inventory,delta.inventoryRevision())) {
            if (staged==null) original.retain(candidate,delta);
            return;
        }
        var bytes=answer.encode();
        if (checkPermission()) {
            if (id>0) reject(id,"Freigabe geändert. Beleg prüfen.");
            return;
        }
        if (id==0 && window.full(bytes.length) && acknowledging()) return;
        if (staged!=null || window.full(bytes.length)) {
            sessions.getNetwork().getCoalesced().increment();
            if (base.critical(delta) || !delta.questGuides().containsAll(questGuides)) withdraw(Wire.Loss.VIEW);
            if (id>0) outcome(answer,input.intention());
            return;
        }
        var pending=new Publication(candidate,delta,bytes.length,answer.wizard());
        publish(answer,bytes);
        due=System.nanoTime()+50_000_000L;
        if (bytes.length>Wire.PART) staged=pending;
        else issued(pending);
    }

    /** Complete a command without spending another view credit.
     * @param answer checked outcome whose view cannot be sent
     * @param intention command awaiting feedback, absent for a receipt check
     * @throws IOException on bounded delivery failure */
    private void outcome(AccountPacket answer,org.jadv.protocol.message.Command intention) throws IOException {
        var delta=answer.play();
        var feedback=delta.frame();
        String message=intention!=null && !feedback.replyId().isEmpty()
                && feedback.replyId().equals(intention.requestId())?feedback.notice():"";
        var response=AccountSocket.reply(answer.request(),"outcome","",null,false,message);
        var result=delta.result();
        if (result!=null) response=response.withPlay(Play.request(null,0).inventory(null,null,result));
        publish(response,response.encode());
    }

    /** Commit the cursor only once all bytes were handed to the socket.
     * @param publication completed view */
    private void issued(Publication publication) {
        window.sent(publication.delta,publication.size,System.nanoTime());
        sessions.getNetwork().waiting(timing,window.oldest());
        state.updates=publication.cursor;
        inventory=publication.delta.inventoryRevision();
        offered=publication.wizard;
        returnEnabled=publication.delta.returnEnabled();
        questGuides=publication.delta.questGuides();
    }

    /** Look up the current session grants.
     * @return current permission for transmission */
    private Sessions.Permission scope() { return sessions.permission(state.token); }

    /** Revoke queued data after an authority change.
     * @return whether the old permission was withdrawn
     * @throws IOException on failed withdrawal */
    private boolean checkPermission() throws IOException {
        if (state.token.isEmpty() || state.offer) return false;
        var relocated=sessions.relocationDetail(state.token);
        if (!relocated.roster().equals(org.jadv.protocol.codec.Roster.EMPTY)) {
            withdraw(Wire.Loss.RELOCATION);
            permission=scope();
            var transition=AccountSocket.reply(0,"relocated","",null,false,relocated.notice()).withRoster(relocated.roster());
            publish(transition,transition.encode());
            return true;
        }
        return reconcile(scope());
    }

    /** Apply a grant snapshot taken at the same boundary as a domain operation.
     * @param next observed authority
     * @return whether a withdrawal was sent
     * @throws IOException on delivery failure */
    private boolean reconcile(Sessions.Permission next) throws IOException {
        var loss=permission==null?null:permission.loss(next);
        permission=next;
        if (loss==null) return false;
        if (!next.active()) watching=false;
        withdraw(loss);
        return true;
    }

    /** Invalidate dependent transfers and tell the client to hide the old view.
     * @param loss affected channels
     * @throws IOException on failed withdrawal or response */
    private void withdraw(Wire.Loss loss) throws IOException {
        sessions.getNetwork().waiting(timing,0);
        sessions.getNetwork().getRebuild().increment();
        authority=authority.next(loss.travel());
        if (loss.editor()) editorFrom=authority.release();
        if (loss.group()) groupFrom=authority.release();
        if (loss.travel()) {
            watching=false;
            arrivalViewApplied=false;
            camera=null;
            window=new ViewWindow();
            state.updates.clear();
        } else {
            window.invalidate();
            state.updates.invalidate();
        }
        due=0;
        staged=null;
        inventory=null;
        returnEnabled=false;
        questGuides=java.util.List.of();
        signal(WITHDRAW,loss.getCode());
        for (int i=output.count();i>0;i--) {
            var transfer=output.first();
            boolean cancelled=!transfer.restart(loss);
            var reduced=!cancelled && transfer.group?transfer.filterGroup(loss.group()):null;
            output.advance(cancelled || reduced!=null);
            if (reduced!=null) send(authority.message(RESPONSE,0,0,ByteString.copyFrom(reduced)));
            if (cancelled && transfer.request!=0)
                reject(transfer.request,"Übertragung verworfen. Beleg prüfen.");
        }
    }

    /** Send a correlated refusal.
     * @param id request number
     * @param reason safe message
     * @throws IOException on delivery failure */
    private void reject(long id,String reason) throws IOException {
        var result=AccountSocket.failure(id,reason);
        publish(result,result.encode());
    }

    /** Choose immediate delivery or a bounded sequence of parts.
     * @param packet personal result or stream view
     * @param bytes exact encoded domain payload
     * @throws IOException on exceeded delivery limits */
    private void publish(AccountPacket packet,byte[] bytes) throws IOException {
        publish(packet,bytes,-1);
    }

    /** Retain the requested symbol for each remaining material block.
     * @param packet personal result or stream view
     * @param bytes exact encoded domain payload
     * @param symbol material symbol or negative sentinel
     * @throws IOException on exhausted delivery limits */
    private void publish(AccountPacket packet,byte[] bytes,int symbol) throws IOException {
        long id=packet.request();
        if (bytes.length>Wire.PART) {
            output.add(id,bytes,"frame".equals(packet.operation()),"wizard".equals(packet.operation()),symbol,"social".equals(packet.operation()));
            return;
        }
        send(authority.message(id==0?UPDATE:RESPONSE,0,0,ByteString.copyFrom(bytes)));
    }

    /** Recheck privileges before constructing every part.
     * @throws IOException on expiry or failed withdrawal */
    private void sendPart() throws IOException {
        if (checkPermission()) return;
        var chunk=output.first();
        if (chunk.privileged && (!permission.wizard() || !permission.inspecting())) { withdraw(Wire.Loss.EDITOR); return; }
        if (chunk.symbol>=0 && !sessions.visible(state.token,chunk.symbol,state.updates)) { withdraw(Wire.Loss.VIEW); return; }
        var wire=chunk.next(authority);
        send(wire);
        if (wire.kind()==FINISH && chunk.view && staged!=null) {
            issued(staged);
            staged=null;
        }
        output.advance(wire.kind()==FINISH);
    }

    /** Emit a control message for the current scope.
     * @param kind control message
     * @param value challenge or cause */
    private void signal(Wire.Kind kind,long value) { send(authority.control(kind,value)); }

    /** Encode the checked envelope before handing it to the socket.
     * @param wire next authorised part */
    private void send(Wire wire) { transmit(wire.encode()); }

    /** Account for a completed handoff.
     * @param bytes complete binary message
     * @throws IllegalStateException after transport loss */
    private void transmit(byte[] bytes) {
        if (closed || !sessions.executing()) throw new IllegalStateException("Verbindung beendet.");
        writer.accept(bytes);
        sessions.traffic(0,bytes.length);
    }

    /** Close the transport and request a socket shutdown.
     * @param reason safe explanation for a terminal failure */
    private void terminate(String reason) {
        if (closed) return;
        close();
        sessions.getNetwork().getInterrupted().increment();
        disconnect.accept(reason);
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed=true;
            for (var queue:java.util.List.of(control,commands)) {
                queue.forEach(input->input.charge.close());
                queue.clear();
            }
            notifyAll();
        }
        sessions.lost(state.token);
    }
}
