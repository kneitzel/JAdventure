package org.jadv.server.adapter.socket;

import io.quarkus.websockets.next.CloseReason;
import io.quarkus.websockets.next.OnBinaryMessage;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.UserData.TypedKey;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.travel.Journeys;
import org.jadv.server.travel.Passages;

/** Binary game access. Each connection owns its own version, sequence and authentication state. */
@WebSocket(path="/account")
@Singleton
public class AccountSocket {
    /** Per-connection state, never shared across sockets. */
    private static final TypedKey<Peer> STATE = new TypedKey<>("account");
    /** Administrator and client share the authority. */
    @Inject Sessions sessions;
    /** Guards against accidental access from the meadow. */
    @Inject Database database;
    /** Only explicit loopback bindings may use plaintext. */
    @ConfigProperty(name="quarkus.http.host") String host;

    /** CDI constructor. */
    public AccountSocket() {}

    /** @param connection incoming socket */
    @OnOpen
    public void open(WebSocketConnection connection) {
        if (!database.configured() || !database.getSettings().getRoles().contains(ServerSettings.Role.LOGIN)
                || connection.handshakeRequest().header("Origin") != null
                || (!connection.isSecure() && !"127.0.0.1".equals(host) && !"::1".equals(host))) {
            connection.closeAndAwait(new CloseReason(1008,"Zugang nicht verfügbar"));
            return;
        }
        var cluster=sessions.cluster();
        if (cluster!=null && cluster.probing(connection.handshakeRequest().header("X-JAdventure-Probe"))) {
            connection.closeAndAwait(new CloseReason(1000,"Erreichbar"));
            return;
        }
        if (!sessions.opened(connection.id(),() -> connection.close(new CloseReason(1001,"Server beendet"))
                .subscribe().asCompletionStage())) {
            connection.closeAndAwait(new CloseReason(1001,"Server beendet"));
            return;
        }
        var peer=new Peer(bytes->connection.sendBinary(bytes).await().atMost(java.time.Duration.ofSeconds(5)),
                reason->connection.close(new CloseReason(1008,reason)).subscribe().asCompletionStage(),sessions,new State());
        connection.userData().put(STATE,peer);
        peer.start();
    }

    /**
     * @param connection authenticated transport
     * @param bytes one framed message
     */
    @OnBinaryMessage
    public void receive(WebSocketConnection connection,byte[] bytes) {
        var peer=connection.userData().get(STATE);
        if (peer!=null) peer.receive(bytes);
    }

    /** @param connection disconnected transport */
    @OnClose
    public void close(WebSocketConnection connection) {
        var peer=connection.userData().remove(STATE);
        if (peer!=null) peer.close();
        sessions.closed(connection.id());
    }

    /**
     * @param id request number or zero
     * @param message user-facing error
     * @return refusal before transport encoding
     */
    static AccountPacket failure(long id,String message) {
        return reply(id,"error","",null,false,message);
    }

    /**
     * @param id request number
     * @param op outcome
     * @param token new game credential only on successful binding
     * @param user safe projection or null
     * @param registration registration availability
     * @param message safe status
     * @return reply before transport encoding
     */
    static AccountPacket reply(long id,String op,String token,Accounts.User user,boolean registration,String message) {
        return new AccountPacket(id,AccountPacket.VERSION,op,user==null?"":user.login(),"","",token,message,
                user!=null && user.change(),user!=null && !user.change() && user.wizard(),registration,Roster.EMPTY,null,null);
    }

    /** The connection worker alone executes commands and generates personal deltas. */
    public static class State {
        /** A new connection with no negotiated version. */
        public State() {}
        /** Recipient projection for the current visit. */
        org.jadv.protocol.sync.Updates updates=new org.jadv.protocol.sync.Updates();
        /** Highest consumed request. */
        long last;
        /** Successful version negotiation. */
        boolean ready;
        /** Pending takeover confirmation. */
        boolean offer;
        /** A possibly committed journey requires a fresh session projection. */
        boolean reconnect;
        /** A private preparation, usable once on this connection before the seat expires. */
        private Passages.Plan plan;
        /** Server-side binding, absent before login. */
        volatile String token = "";

        /** Complete a prepared takeover or resume without further reads.
         * @param id incoming request number
         * @param access already confirmed session
         * @return correlated account response */
        private AccountPacket installed(long id,Sessions.Handoff access) {
            token=access.token();
            offer=false;
            return new AccountPacket(id,AccountPacket.VERSION,"account",access.user().login(),"","",token,"",
                    access.user().change(),!access.user().change() && access.user().wizard(),false,access.roster(),null,null);
        }

        /**
         * @param p validated request
         * @param sessions shared authority
         * @return correlated response
         */
        public byte[] apply(AccountPacket p,Sessions sessions) {
            return handle(p,sessions).encode();
        }

        /**
         * Apply one authorised request on the owning connection worker.
         * @param p validated command
         * @param sessions shared authority
         * @return correlated result, including waiting and refusal
         */
        AccountPacket handle(AccountPacket p,Sessions sessions) {
            long id = p.request();
            String op = p.operation();
            if (!ready) {
                if (!op.equals("hello")) return failure(id,"Zuerst Version vereinbaren.");
                ready = true;
                return reply(id,"ready","",null,sessions.registrations(),"");
            }
            if (op.equals("logout") && !token.isEmpty()) {
                plan=null;
                sessions.logout(token);
                updates.clear();
                token = "";
                reconnect = false;
                offer = false;
                return reply(id,"signedOut","",null,sessions.registrations(),"");
            }
            if (reconnect) return reply(id,"resync","",null,false,"Reise wird abgeglichen.");
            if (token.isEmpty()) {
                switch (op) {
                    case "register" -> {
                        sessions.register(p.login(),p.password());
                        return reply(id,"registered","",null,true,"");
                    }
                    case "login" -> {
                        var access = sessions.login(p.login(),p.password(),false);
                        if (access.pending()!=null) return sessions.redirect(access.pending(),false).reply(id);
                        token = access.token();
                        offer = access.offer();
                        if (offer) return reply(id,"offer","",null,false,"");
                        return reply(id,"account",token,access.user(),false,"");
                    }
                    case "probe" -> { return reply(id,"reachable",sessions.probe(p.token()),null,false,""); }
                    case "arrive" -> { return installed(id,sessions.arrive(p.token(),p.roster())); }
                    case "resume" -> {
                        Sessions.Handoff access;
                        try {
                            var trip=sessions.transit(p.token());
                            if (trip!=null) return sessions.redirect(trip,true).reply(id);
                            access=sessions.resume(p.token());
                        }
                        catch (IllegalStateException unavailable) {
                            // No token has rotated. The next connection can safely retry the same credential.
                            return reply(id,"resync","",null,false,"Wiederanschluss ausstehend.");
                        }
                        return installed(id,access);
                    }
                    default -> { return failure(id,"Anmeldung erforderlich."); }
                }
            } else if (offer) {
                if (!op.equals("take")) return failure(id,"Übernahme bestätigen oder abbrechen.");
                Sessions.Handoff access;
                try { access=sessions.take(token); }
                catch (IllegalStateException pending) {
                    return reply(id,"waiting","",null,false,"Übernahme noch nicht möglich. Bitte erneut versuchen.");
                }
                return installed(id,access);
            } else if (op.equals("social")) {
                if (p.special()==null) return failure(id,"Gruppenaktion fehlt.");
                var result=sessions.social(token,p.special());
                return AccountPacket.command(id,op,"","","","").special(result);
            } else if (op.equals("belongings")) {
                if (p.special()==null) return failure(id,"Auftrag fehlt.");
                var result=sessions.belongings(token,p.special());
                return AccountPacket.command(id,op,"","","","").special(result);
            } else if (op.equals("dialogue")) {
                if (p.special()==null) return failure(id,"Gespräch fehlt.");
                var result=sessions.dialogue(token,p.special());
                return AccountPacket.command(id,"dialogue","","","","").special(result);
            } else if (op.equals("resource")) {
                if (p.special()==null) return failure(id,"Ressource fehlt.");
                var result=sessions.resource(token,p.special(),updates);
                return AccountPacket.command(id,"resource","","","","").special(result);
            } else if (op.equals("wizard")) {
                if (p.special()==null) return failure(id,"Magierauftrag fehlt.");
                var data=sessions.wizard(token,p.special());
                return AccountPacket.command(id,"wizard","","","","").special(data);
            } else if (op.equals("play") || op.equals("frame")) {
                org.jadv.protocol.codec.Play view;
                try { view=sessions.play(token,p,updates); }
                catch (Journeys.Unconfirmed pending) {
                    return reply(id,"waiting","",null,false,"Welt wartet auf Reisebestätigung.");
                }
                return new AccountPacket(id,AccountPacket.VERSION,"frame","","","","","",
                        false,sessions.privileged(token),false,Roster.EMPTY,view,null);
            } else if (op.equals("journey") && sessions.cluster()!=null) {
                sessions.roster(token,"quote",p.roster());
                return reply(id,"fare","",null,false,Long.toString(Passages.FARE));
            } else if (op.equals("prepareTrip") && Long.toString(Passages.FARE).equals(p.message())) {
                plan=null;
                plan=sessions.prepareTrip(token,p.roster());
                return plan.route(id);
            } else if (op.equals("depart") && Long.toString(Passages.FARE).equals(p.message())) {
                var readyPlan=plan;
                plan=null;
                try {
                    var ticket=sessions.depart(token,p.roster(),readyPlan,p.token());
                    updates.clear();
                    token="";
                    return ticket.reply(id);
                } catch (Journeys.Unconfirmed uncertain) {
                    updates.clear();
                    reconnect=true;
                    return reply(id,"resync","",null,false,"Reise wird abgeglichen.");
                }
            } else if (op.equals("enter") || op.equals("journey") || op.equals("leave") || op.equals("roster") || op.equals("create")
                    || op.equals("select") || op.equals("prepareDelete") || op.equals("delete")) {
                Roster data;
                try { data=sessions.roster(token,op,p.roster()); }
                catch (IllegalStateException unavailable) {
                    if (!op.equals("journey")) throw unavailable;
                    updates.clear();
                    reconnect=true;
                    return reply(id,"resync","",null,false,"Reise wird abgeglichen.");
                }
                if (op.equals("enter") || op.equals("journey") || op.equals("leave")) updates.clear();
                return AccountPacket.command(id,"roster","","","","").withRoster(data);
            } else if (op.equals("password")) {
                var changed=sessions.password(token,false,p.password(),p.replacement());
                return reply(id,"account","",changed,false,"");
            } else if (!op.equals("state")) {
                return failure(id,"Unzulässige Reihenfolge.");
            }
            return reply(id,"account","",sessions.current(token,false),false,"");
        }
    }
}
