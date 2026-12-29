package org.jadv.client;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;

import static org.jadv.protocol.extension.Wizard.*;

/** JADV-111, JADV-112. Two network buyers and a fresh connection with only the original receipt key. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
final class CounterCheck {
    /** Exercise the packaged server before and after a process restart.
     * @param args isolated address and phase name
     * @throws Exception on unverified identity, lost ownership or duplicate debit
     */
    public static void main(String[] args) throws Exception {
        var endpoint=AccountConnection.endpoint(args[0]);
        if (!"127.0.0.1".equals(endpoint.getHost())) throw new IllegalArgumentException("Expected private test");
        var keys=java.nio.file.Path.of("purchase-keys");
        if (args[1].equals("buy")) {
            java.nio.file.Files.write(keys,buy(endpoint),java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE);
            System.out.println("COUNTER_BOUGHT");
        } else if (args[1].equals("read")) {
            var approvals=java.nio.file.Files.readAllLines(keys);
            if (approvals.size()!=2 || approvals.stream().anyMatch(k->!org.jadv.protocol.message.ItemOrder.canonical(k)))
                throw new AssertionError("Invalid fixture keys");
            try (var first=login(endpoint,"Nord"); var second=login(endpoint,"Sued")) {
                boolean won=receipt(first,approvals.get(0));
                if (won==receipt(second,approvals.get(1))) throw new AssertionError("Expected one sword");
                buyback(won?first:second);
                first.send("logout");
                second.send("logout");
            }
            System.out.println("COUNTER_RECOVERED");
        } else throw new IllegalArgumentException("Unknown test phase");
    }

    /** Approve the last shared sword from parallel independent buyers and discard both application replies.
     * @param endpoint isolated loopback service
     * @return both original approval keys for the next process
     * @throws Exception on preparation failure or an unbounded concurrent response
     */
    private static List<String> buy(URI endpoint) throws Exception {
        try (var northBuyer=login(endpoint,"Nord"); var southBuyer=login(endpoint,"Sued")) {
            for (var buyer:List.of(northBuyer,southBuyer)) purchase(buyer,"ore");
            var north=approve(northBuyer,"sword");
            var south=approve(southBuyer,"sword");
            try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var ready=new java.util.concurrent.CyclicBarrier(2);
                var northReply=workers.submit(()->{ ready.await(5,TimeUnit.SECONDS); return northBuyer.belongings(north); });
                var southReply=workers.submit(()->{ ready.await(5,TimeUnit.SECONDS); return southBuyer.belongings(south); });
                northReply.get(12,TimeUnit.SECONDS);
                southReply.get(12,TimeUnit.SECONDS);
            }
            northBuyer.send("logout");
            southBuyer.send("logout");
            return List.of(text(north,"key"),text(south,"key"));
        }
    }

    /** Open the sole test character on a new socket.
     * @param endpoint isolated loopback service
     * @param name test account
     * @return entered session
     * @throws IOException on failed login or entry */
    private static AccountConnection login(URI endpoint,String name) throws IOException {
        var socket=new AccountConnection(endpoint);
        try {
            socket.send("hello");
            socket.send("login",name,System.getenv("JADV_TEST_COUNTER_SECRET"),"","");
            var id=socket.send("roster").roster().heroes().getFirst().id();
            if (!socket.send("enter",Roster.command("","",id).choose("paladin")).operation().equals("roster"))
                throw new IOException("Entry failed");
            return socket;
        } catch (IOException | RuntimeException | Error failure) {
            socket.close();
            throw failure;
        }
    }

    /** Obtain two proposals and reject the older key.
     * @param socket entered session
     * @param id offer or original piece
     * @return current confirmation
     * @throws IOException on communication failure */
    private static Struct approve(AccountConnection socket,String id) throws IOException {
        var cart=data("action","market","mode","preview","cart",List.of(data("id",id,"count",1)));
        var first=socket.belongings(cart).special();
        var second=socket.belongings(cart).special();
        var stale=data("action","market","mode","confirm","key",text(first,"key"));
        if (!socket.belongings(stale).operation().equals("error")) throw new AssertionError("Stale proposal accepted");
        return data("action","market","mode","confirm","key",text(second,"key"));
    }

    /** Buy or sell once and compare an immediate replay.
     * @param socket entered session
     * @param id selection key
     * @throws IOException on communication failure */
    private static void purchase(AccountConnection socket,String id) throws IOException {
        var request=approve(socket,id);
        var response=socket.belongings(request);
        var paid=response.special();
        if (paid==null) {
            var reason=switch(response.message()) {
                case "Vorschau fehlt" -> "preview";
                case "Handel unterbrochen" -> "contact";
                case "Inventar ausgelastet." -> "busy";
                default -> "other";
            };
            throw new AssertionError("COUNTER_REJECTED "+reason);
        }
        if (!"paid".equals(text(paid,"state"))) throw new AssertionError("COUNTER_REJECTED replacement");
        if (!paid.equals(socket.belongings(request).special())) throw new AssertionError("COUNTER_REJECTED replay");
    }

    /** Compare fresh inventory with the original reply and the actual balance.
     * @param socket newly authenticated buyer
     * @param key original confirmation
     * @return whether the character won
     * @throws IOException on communication failure */
    private static boolean receipt(AccountConnection socket,String key) throws IOException {
        var check=data("action","market","mode","receipt","key",key);
        var order=data("action","market","mode","confirm","key",key);
        var receipt=socket.belongings(check).special();
        boolean won="paid".equals(text(receipt,"state"));
        if (!key.equals(text(receipt,"key")) || !receipt.equals(socket.belongings(check).special())
                || won && !receipt.equals(socket.belongings(order).special())
                || !won && !"absent".equals(text(receipt,"state"))) throw new AssertionError("Replay");
        var items=rows(socket.belongings(data("action","read")).special(),"items");
        if (items.stream().filter(p->text(p,"type").equals("sword")).mapToInt(p->index(p,"units")).sum()!=(won?1:0)
                || items.stream().filter(p->text(p,"type").equals("ore")).mapToInt(p->index(p,"units")).sum()!=(won?0:1))
            throw new AssertionError("Wrong inventory");
        var menu=socket.belongings(data("action","market","mode","menu")).special();
        if (!text(menu,"message").equals("0 Gold "+(won?9:19)+" Silber 70 Kupfer"))
            throw new AssertionError("Balance mismatch");
        return won;
    }

    /** Return the same individually identified potion from private escrow.
     * @param socket successful buyer
     * @throws IOException on communication failure */
    private static void buyback(AccountConnection socket) throws IOException {
        purchase(socket,"potion");
        var menu=data("action","market","mode","menu");
        var offer=rows(socket.belongings(menu).special(),"offers").stream()
                .filter(row->text(row,"label").startsWith("Verkauf") && text(row,"id").length()==36)
                .filter(row->text(row,"label").contains(org.jadv.protocol.message.Game.ACCOUNT_TYPES.get("potion").name())).findFirst().orElseThrow();
        String id=text(offer,"id");
        purchase(socket,id);
        purchase(socket,"back/"+id);
        var items=rows(socket.belongings(data("action","read")).special(),"items");
        if (items.stream().filter(p->text(p,"id").equals(id) && text(p,"type").equals("potion") && index(p,"units")==1).count()!=1)
            throw new AssertionError("Buyback identity");
        if (!text(socket.belongings(menu).special(),"message").equals("0 Gold 9 Silber 50 Kupfer"))
            throw new AssertionError("Buyback charge");
    }
}
