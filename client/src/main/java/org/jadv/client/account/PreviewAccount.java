package org.jadv.client.account;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Game;

/** A one-shot ordinary account sign-in for the locally prepared editor child. */
public final class PreviewAccount {
    private static final String FLAG="--editor-preview=";
    private static final String PLAYER="test-player-1";
    private static final String HERO="Weltprobe";
    private enum Phase { LOGIN, ACCOUNT, LIST, SELECT, ENTER, LOADING, DONE }

    private final URI endpoint;
    private final Path access;
    private final long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
    private Phase phase=Phase.LOGIN;

    private PreviewAccount(URI endpoint,Path access) {
        this.endpoint=endpoint;
        this.access=access;
    }

    public static boolean requested(String[] args) {
        return java.util.Arrays.stream(args).anyMatch(arg->arg.startsWith(FLAG));
    }

    public static PreviewAccount read(String[] args) throws IOException {
        if (args.length!=2 || !args[0].startsWith("--server=") || !args[1].startsWith(FLAG))
            throw new IOException("Ungültiger Start der Weltprobe.");
        var endpoint=AccountConnection.endpoint(args[0].substring("--server=".length()));
        Path access=Path.of(args[1].substring(FLAG.length())).normalize();
        Path home=Path.of(System.getProperty("user.home")).toRealPath();
        if (!"127.0.0.1".equals(endpoint.getHost()) || !"ws".equals(endpoint.getScheme()) || endpoint.getPort()<=0
                || !Files.isRegularFile(access,LinkOption.NOFOLLOW_LINKS) || Files.size(access)>16_384
                || !home.endsWith("client") || !access.toRealPath().equals(home.resolveSibling("store").resolve("access.json")))
            throw new IOException("Die Weltprobe benötigt ihren eigenen örtlichen Testbestand.");
        return new PreviewAccount(endpoint,access);
    }

    public StartMenu.Options options() { return StartMenu.Options.parse("--server="+endpoint); }

    /** Standard login, case-specific roster entry and the ordinary world handshakes. */
    public void advance(AccountSession session) throws IOException {
        if (phase==Phase.DONE) return;
        if (System.nanoTime()>=deadline) throw new IOException("Die Weltprobe hat keine Spielansicht erhalten.");
        var page=session.page();
        if (page==AccountSession.Page.BUSY || page==AccountSession.Page.RECOVERING) return;
        switch (phase) {
            case LOGIN -> {
                var users=Game.JSON.readTree(Files.readAllBytes(access));
                String password="";
                if (users.isArray()) for (var user:users) if (PLAYER.equals(user.path("name").asText())) {
                    password=user.path("password").asText();
                    break;
                }
                if (password.isBlank()) throw new IOException("Örtliches Probekonto fehlt.");
                session.enter(endpoint.toString(),PLAYER,password,false);
                phase=Phase.ACCOUNT;
            }
            case ACCOUNT -> {
                require(session,page==AccountSession.Page.ACCOUNT && !session.mandatory());
                session.list();
                phase=Phase.LIST;
            }
            case LIST,SELECT -> {
                require(session,page==AccountSession.Page.ROSTER);
                var heroes=session.roster().heroes();
                require(session,heroes.size()==1 && HERO.equals(heroes.getFirst().name()) && !heroes.getFirst().vocation().isBlank());
                var expected=heroes.getFirst().id();
                if (Objects.equals(expected,session.roster().selected())) {
                    session.join("");
                    phase=Phase.ENTER;
                } else {
                    require(session,phase==Phase.LIST);
                    session.select(expected);
                    phase=Phase.SELECT;
                }
            }
            case ENTER,LOADING -> {
                require(session,page==AccountSession.Page.WORLD);
                phase=Phase.LOADING;
                if (session.world()!=null) {
                    phase=Phase.DONE;
                    System.out.println("WORLD_PREVIEW entered");
                }
            }
            case DONE -> { }
        }
    }

    private static void require(AccountSession session,boolean allowed) throws IOException {
        if (!allowed) throw new IOException("Örtlicher Spieleintritt verweigert. "+session.status());
    }
}
