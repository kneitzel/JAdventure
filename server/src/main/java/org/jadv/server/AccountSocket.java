package org.jadv.server;

import io.quarkus.websockets.next.CloseReason;
import io.quarkus.websockets.next.OnBinaryMessage;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.UserData.TypedKey;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Roster;

/** Binary game access. Each connection owns its own version, sequence and authentication state. */
@WebSocket(path="/account")
@Singleton
public class AccountSocket {
    /** Per-connection state, never shared across sockets. */
    private static final TypedKey<State> STATE = new TypedKey<>("account");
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
        if (!database.configured() || connection.handshakeRequest().header("Origin") != null
                || (!connection.isSecure() && !"127.0.0.1".equals(host) && !"::1".equals(host))) {
            connection.closeAndAwait(new CloseReason(1008,"Zugang nicht verfügbar"));
            return;
        }
        if (!sessions.opened(connection.id(),() -> connection.close(new CloseReason(1001,"Server beendet"))
                .subscribe().asCompletionStage())) {
            connection.closeAndAwait(new CloseReason(1001,"Server beendet"));
            return;
        }
        connection.userData().put(STATE,new State());
    }

    /**
     * @param connection authenticated transport
     * @param bytes one framed message
     * @return safe reply without credential echo
     */
    @OnBinaryMessage
    public byte[] receive(WebSocketConnection connection,byte[] bytes) {
        byte[] response=dispatch(connection,bytes);
        sessions.traffic(bytes.length,response.length);
        return response;
    }

    /**
     * @param connection current transport
     * @param bytes request
     * @return encoded result
     */
    private byte[] dispatch(WebSocketConnection connection,byte[] bytes) {
        State state = connection.userData().get(STATE);
        if (state == null) return failure(0,"Zugang gesperrt.");
        long id = 0;
        try {
            var packet = AccountPacket.decode(bytes);
            id = packet.request();
            if (id<=state.last) return failure(id,"Anfragenummer ungültig.");
            state.last = id;
            if (packet.version()!=AccountPacket.VERSION) return failure(id,"Protokollversion nicht unterstützt.");
            return state.apply(packet,sessions);
        } catch (IOException malformed) {
            return failure(0,"Ungültige Protobuf-Nachricht.");
        } catch (SecurityException expired) {
            return reply(id,"expired","",null,false,"Bitte erneut anmelden.");
        } catch (IllegalArgumentException invalid) {
            return failure(id,invalid.getMessage());
        } catch (IllegalStateException unavailable) {
            return failure(id,"Dienst nicht verfügbar.");
        }
    }

    /** @param connection disconnected transport */
    @OnClose
    public void close(WebSocketConnection connection) {
        sessions.closed(connection.id());
        State state = connection.userData().remove(STATE);
        if (state != null) sessions.lost(state.token);
    }

    /**
     * @param id request number or zero
     * @param message user-facing error
     * @return encoded refusal
     */
    private static byte[] failure(long id,String message) {
        return reply(id,"error","",null,false,message);
    }

    /**
     * @param id request number
     * @param op outcome
     * @param token new game credential only on successful binding
     * @param user safe projection or null
     * @param registration registration availability
     * @param message safe status
     * @return encoded reply
     */
    private static byte[] reply(long id,String op,String token,Accounts.User user,boolean registration,String message) {
        return new AccountPacket(id,AccountPacket.VERSION,op,user==null?"":user.login(),"","",token,message,
                user!=null && user.change(),user!=null && !user.change() && user.wizard(),registration,Roster.EMPTY,null,null).encode();
    }

    /** Quarkus processes callbacks for one connection serially. */
    static final class State {
        /** A new connection with no negotiated version. */
        State() {}
        /** Recipient projection for the current visit. */
        final org.jadv.protocol.Updates updates=new org.jadv.protocol.Updates();
        /** Highest consumed request. */
        long last;
        /** Successful version negotiation. */
        boolean ready;
        /** Pending takeover confirmation. */
        boolean offer;
        /** A possibly committed journey requires a fresh session projection. */
        boolean reconnect;
        /** Server-side binding, absent before login. */
        String token = "";

        /** Complete a prepared takeover or resume without further reads.
         * @param id incoming request number
         * @param access already confirmed session
         * @return correlated account response */
        private byte[] installed(long id,Sessions.Handoff access) {
            token=access.token();
            offer=false;
            return new AccountPacket(id,AccountPacket.VERSION,"account",access.user().login(),"","",token,"",
                    access.user().change(),!access.user().change() && access.user().wizard(),false,access.roster(),null,null).encode();
        }

        /**
         * @param p validated request
         * @param sessions shared authority
         * @return correlated response
         */
        byte[] apply(AccountPacket p,Sessions sessions) {
            long id = p.request();
            String op = p.operation();
            if (!ready) {
                if (!op.equals("hello")) return failure(id,"Zuerst Version vereinbaren.");
                ready = true;
                return reply(id,"ready","",null,sessions.registrations(),"");
            }
            if (op.equals("logout") && !token.isEmpty()) {
                sessions.logout(token);
                updates.clear();
                token = "";
                reconnect = false;
                offer = false;
                return reply(id,"signedOut","",null,sessions.registrations(),"");
            }
            if (reconnect) return reply(id,"resync","",null,false,"Reise wird abgeglichen.");
            boolean issue = false;
            if (token.isEmpty()) {
                switch (op) {
                    case "register" -> {
                        sessions.register(p.login(),p.password());
                        return reply(id,"registered","",null,true,"");
                    }
                    case "login" -> {
                        var access = sessions.login(p.login(),p.password(),false);
                        token = access.token();
                        offer = access.offer();
                        if (offer) return reply(id,"offer","",null,false,"");
                    }
                    case "resume" -> {
                        Sessions.Handoff access;
                        try { access=sessions.resume(p.token()); }
                        catch (IllegalStateException unavailable) {
                            // No token has rotated. The next connection can safely retry the same credential.
                            return reply(id,"resync","",null,false,"Wiederanschluss ausstehend.");
                        }
                        return installed(id,access);
                    }
                    default -> { return failure(id,"Anmeldung erforderlich."); }
                }
                issue = true;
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
                return AccountPacket.command(id,op,"","","","").special(result).encode();
            } else if (op.equals("belongings")) {
                if (p.special()==null) return failure(id,"Auftrag fehlt.");
                var result=sessions.belongings(token,p.special());
                return AccountPacket.command(id,op,"","","","").special(result).encode();
            } else if (op.equals("dialogue")) {
                if (p.special()==null) return failure(id,"Gespräch fehlt.");
                var result=sessions.dialogue(token,p.special());
                return AccountPacket.command(id,"dialogue","","","","").special(result).encode();
            } else if (op.equals("resource")) {
                if (p.special()==null) return failure(id,"Ressource fehlt.");
                var result=sessions.resource(token,p.special(),updates);
                return AccountPacket.command(id,"resource","","","","").special(result).encode();
            } else if (op.equals("wizard")) {
                if (p.special()==null) return failure(id,"Magierauftrag fehlt.");
                var data=sessions.wizard(token,p.special());
                return AccountPacket.command(id,"wizard","","","","").special(data).encode();
            } else if (op.equals("play") || op.equals("frame")) {
                org.jadv.protocol.Play view;
                try { view=sessions.play(token,p,updates); }
                catch (Journeys.Unconfirmed pending) {
                    return reply(id,"waiting","",null,false,"Welt wartet auf Reisebestätigung.");
                }
                return new AccountPacket(id,AccountPacket.VERSION,"frame","","","","","",
                        false,sessions.privileged(token),false,Roster.EMPTY,view,null).encode();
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
                return AccountPacket.command(id,"roster","","","","").withRoster(data).encode();
            } else if (op.equals("password")) {
                sessions.password(token,false,p.password(),p.replacement());
            } else if (!op.equals("state")) {
                return failure(id,"Unzulässige Reihenfolge.");
            }
            var user = sessions.current(token,false);
            var active = issue ? sessions.active(token) : Roster.EMPTY;
            return new AccountPacket(id,AccountPacket.VERSION,"account",user.login(),"","",issue?token:"","",
                    user.change(),!user.change() && user.wizard(),false,active,null,null).encode();
        }
    }
}
