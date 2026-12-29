// JADV-43 JADV-66 · P60
package org.jadv.server;

import de.jadventure.world.perception.Knowledge;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.Frontier;
import org.jadv.server.content.Releases;
import org.jadv.server.content.Sandbox;
import org.jadv.server.content.Scenarios;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.Quests;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.data;

/** Process boundary probe for disposable stores created by the recovery runner. */
public final class RecoveryCheck {
    /** Test launcher only. */
    private RecoveryCheck() {}

    /** Private temporary marker directory. */
    private static final Path TEMP=Path.of(System.getenv("JADV_TEST_SYNC"));
    /** Random test password never passed on the command line. */
    private static final String SECRET=System.getenv("JADV_TEST_SECRET");

    /**
     * @param ok required condition
     * @param operation non-secret step name
     */
    private static void verify(boolean ok,String operation) {
        if (!ok) throw new AssertionError(operation);
    }

    /**
     * @param phase current offline check
     * @throws Exception on storage failure
     */
    private static void offline(String phase) throws Exception {
        var env=System.getenv();
        String port=env.get("JADV_TEST_PG_PORT");
        String url=env.getOrDefault("JADV_DB_URL","");
        if ("h2".equals(env.get("JADV_DB_PROFILE"))) {
            var path=Path.of(env.get("JADV_DB_PATH")).toAbsolutePath();
            verify(path.getParent().toRealPath().equals(TEMP.toRealPath()),"H2 test directory");
            var file=Path.of(path+".mv.db");
            if (phase.equals("seed")) verify(Files.notExists(file,java.nio.file.LinkOption.NOFOLLOW_LINKS),"fresh H2");
            else verify(Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS),"regular H2 file");
        } else {
            verify(port!=null && port.matches("[0-9]+") &&
                    (url.equals("jdbc:postgresql://127.0.0.1:"+port+"/jadv_test") ||
                    url.equals("jdbc:postgresql://127.0.0.1:"+port+"/jadv_copy")),"private test cluster");
            LoadSeed.disposable(env,phase.equals("seed"));
        }
        var database=new Database(env);
        database.initialize();
        database.retain();
        try {
            var accounts=new Accounts(database);
            if (phase.equals("seed")) {
                verify(accounts.list().isEmpty(),"empty test store");
                accounts.create("Operator",SECRET,false,true,false);
                for (String name:new String[]{"Guide","Visitor"}) {
                    var account=accounts.create(name,SECRET,false,false,name.equals("Guide"));
                    var hero=accounts.getHeroes().create(account.id(),name,"human");
                    var claim=UUID.randomUUID();
                    if (account.wizard()) Files.writeString(TEMP.resolve("pending"),claim.toString());
                    if (account.wizard()) database.transaction(c->{
                        Quests.publish(c,Conversations.farm());
                        Quests.accept(c,hero.id(),Conversations.FARM,UUID.randomUUID(),Conditions.Status.PASSED,0);
                        var values=new java.util.TreeMap<>(Scenarios.DEFAULTS);
                        values.put("quest.copper","92");
                        Releases.publish(c,account.id(),new Sandbox.Bundle(Sandbox.SOURCE,0,java.util.Map.of(),new Scenarios(values)),1);
                        var piece=new de.jadventure.world.inventory.ItemInstance(claim.toString(),"ore",null,null,
                                hero.id().toString(),false,new de.jadventure.world.inventory.Packing.Lot(CatalogStore.current(c),1,"standard"));
                        Rewards.reserve(c,hero.id(),new Rewards.Claim(piece,0));
                        return null;
                    });
                    if (account.wizard()) Files.writeString(TEMP.resolve("guide"),account.id().toString());
                }
                return;
            }
            var owner=accounts.authenticate("Guide",SECRET);
            UUID id=accounts.getHeroes().list(owner.id()).getFirst().id();
            var pending=UUID.fromString(Files.readString(TEMP.resolve("pending")));
            database.transaction(c->{
                verify(Quests.open(c,id,Conversations.FARM).definition().copper()==75,"binding");
                verify(Quests.find(c,Conversations.FARM,0).copper()==92 && Releases.get(c,-1).revision()==1,"edition");
                try (var sql=c.prepareStatement("SELECT body FROM game_world.claim WHERE hero_id=? AND piece=?")) {
                    sql.setObject(1,id);
                    sql.setObject(2,pending);
                    try (var row=sql.executeQuery()) { verify(row.next(),"uncollected claim"); }
                }
                return null;
            });
            var items=accounts.getPossessions().load();
            String piece=Files.readString(TEMP.resolve("piece"));
            verify(id.toString().equals(items.pieces().get(piece).owner()),"persistent owner");
            verify(items.pieces().values().stream().filter(p->id.toString().equals(p.owner())).count()==1,"unique piece");
            boolean crash=phase.equals("killed");
            verify(owner.wizard()==crash,"role");
            var point=accounts.getPositions().load(id).point();
            verify(point.x()==(crash?300.5:400.5) && point.y()==15,"committed teleport");
            var memory=new Knowledge(accounts.getPositions().memory(id,Frontier.ID));
            verify(memory.known(17,15)!='?',"known start");
            verify((memory.known(300,15)=='?')==crash,"memory checkpoint at 300,15");
            verify((memory.known(400,15)=='?')==crash,"memory checkpoint at 400,15");
            var dueFile=TEMP.resolve("due");
            if (phase.equals("refilled")) {
                verify(items.vacant().isEmpty() && items.pieces().values().stream()
                        .filter(p->"meadow-sword".equals(p.spawnId()) && !piece.equals(p.id())).count()==1,
                        "single fresh offer");
            } else {
                long due=items.vacant().get("meadow-sword");
                if (crash) {
                    verify(due>System.currentTimeMillis() && due<=System.currentTimeMillis()+60_000,"deadline");
                    Files.writeString(dueFile,Long.toString(due));
                }
                verify(due==Long.parseLong(Files.readString(dueFile)),"absolute deadline");
            }
        } finally {
            database.release();
        }
    }

    /**
     * @param uri loopback test endpoint
     * @throws Exception on refused or malformed reply
     */
    private static void invalid(URI uri) throws Exception {
        var received=new CompletableFuture<String>();
        try (var client=HttpClient.newHttpClient()) {
            var opening=client.newWebSocketBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).buildAsync(uri.resolve("/account"),new WebSocket.Listener() {
                /** Bounded message assembled across demand callbacks. */
                final java.io.ByteArrayOutputStream body=new java.io.ByteArrayOutputStream();
                @Override public java.util.concurrent.CompletionStage<?> onBinary(WebSocket ws,ByteBuffer data,boolean last) {
                    try {
                        var bytes=new byte[data.remaining()];
                        data.get(bytes);
                        if (body.size()+bytes.length>65536) throw new IllegalArgumentException("Reply too large");
                        body.writeBytes(bytes);
                        if (last) received.complete(AccountPacket.decode(body.toByteArray(),true).operation());
                        else ws.request(1);
                    } catch (Exception failure) { received.completeExceptionally(failure); }
                    return null;
                }
            });
            WebSocket socket;
            try { socket=opening.get(5,TimeUnit.SECONDS); }
            catch (Exception failure) {
                if (!opening.cancel(true)) opening.thenAccept(WebSocket::abort);
                throw failure;
            }
            try {
                socket.sendBinary(ByteBuffer.wrap(new byte[]{0}),true).get(5,TimeUnit.SECONDS);
                verify(received.get(5,TimeUnit.SECONDS).equals("error"),"malformed input");
            } finally { socket.abort(); }
        }
    }

    /**
     * @param connection fresh transport
     * @param name test character and login
     * @return active identity
     * @throws Exception on game refusal
     */
    private static UUID enter(AccountConnection connection,String name) throws Exception {
        connection.send("hello");
        verify(connection.send("login",name,SECRET,"","").operation().equals("account"),"login");
        var id=connection.send("roster").roster().heroes().getFirst().id();
        verify(connection.send("enter",Roster.command("","",id).choose("paladin")).operation().equals("roster"),"entry");
        return id;
    }

    /**
     * @param file parent process marker
     * @throws Exception on timeout
     */
    private static void await(String file) throws Exception {
        for (int i=0;i<1000;i++) {
            if (Files.exists(TEMP.resolve(file))) return;
            Thread.sleep(25);
        }
        throw new AssertionError(file);
    }

    /**
     * @param uri test endpoint
     * @param phase prepared fault
     * @throws Exception on an unexpected response
     */
    private static void live(URI uri,String phase) throws Exception {
        verify(uri.getHost().equals("127.0.0.1"),"loopback");
        try (var player=new AccountConnection(uri);var other=new AccountConnection(uri)) {
            var id=enter(player,"Guide");
            enter(other,"Visitor");
            if (phase.equals("restart")) {
                verify(player.send("frame").play().frame().inventory().contains(Files.readString(TEMP.resolve("piece"))),
                        "restored online inventory");
                var view=other.send("frame").play().frame();
                verify(view.ground().keySet().stream().filter(k->"sword".equals(view.types().get(k))).count()==1,
                        "restored online offer");
                return;
            }
            boolean crash=phase.equals("crash");
            if (crash) {
                player.send("leave");
                player.send("enter",Roster.command("","",id).choose("paladin"));
                var before=player.send("frame").play().frame();
                var sword=before.ground().keySet().stream().filter(k->"sword".equals(before.types().get(k))).findFirst().orElseThrow();
                Files.writeString(TEMP.resolve("piece"),sword);
                var view=player.play(new Command("take","recover",sword,0,0)).play().frame();
                for (int i=0;i<80 && !view.inventory().contains(sword);i++) {
                    Thread.sleep(50);
                    view=player.send("frame").play().frame();
                }
                verify(view.inventory().contains(sword),"confirmed pickup");
            }
            var enabled=player.wizard(data("action","enable"));
            verify(enabled.operation().equals("wizard"),"wizard");
            var arrival=org.jadv.protocol.extension.Wizard.text(enabled.special(),"arrival");
            var move=data("action","teleport","key",id.toString(),"arrival",arrival,"x",crash?300.5:400.5,"y",15);
            verify(player.wizard(move).operation().equals("wizard"),"teleport");
            if (!crash) {
                invalid(uri);
                Files.createFile(TEMP.resolve("revoke"));
                await("revoked");
                verify(player.wizard(move).operation().equals("error"),"revoked command");
                verify(other.wizard(data("action","enable")).operation().equals("error"),"visitor escalation");
                verify(other.play(new Command("move","alive","",18.5,15)).play().frame().replyId().equals("alive"),
                        "unrelated session");
            }
            Files.createFile(TEMP.resolve(phase));
            await(phase+"Finished");
            for (var connection:new AccountConnection[]{player,other}) {
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while (!connection.inputClosed() && System.nanoTime()<deadline) Thread.sleep(20);
                verify(connection.inputClosed(),"Server did not close the transport");
            }
        }
    }

    /**
     * @param args phase and optional isolated address
     * @throws Exception on any failed assertion
     */
    public static void main(String[] args) throws Exception {
        verify(args.length==1 && java.util.Set.of("seed","killed","stopped","restored","refilled").contains(args[0])
                || args.length==2 && java.util.Set.of("crash","graceful","restart").contains(args[0]),"test phase");
        verify(TEMP.getFileName().toString().startsWith("jadv-ui-")
                && TEMP.toRealPath().getParent().equals(Path.of("/tmp").toRealPath()),"test directory");
        if (args.length==2) live(URI.create(args[1]),args[0]);
        else offline(args[0]);
        System.out.println("OK: "+args[0]);
    }
}
