package org.jadv.server;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.reward.Rewards;
import org.jadv.server.trade.Followups;
import org.jadv.server.trade.Market;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** JADV-141. Terminate fresh PostgreSQL clients on the exact sides of both commits. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class CounterCrash {
    /** Exit code only reachable from the matching insert in this child. */
    private static final int STOPPED=79;

    /** Interrupt both transitions before and after the database commit.
     * @param settings verified disposable cluster
     * @param db controller connection
     * @throws Exception on test failure */
    public static void run(Map<String,String> settings,Database db) throws Exception {
        var accounts=new Accounts(db);
        var user=accounts.create("Crash","crash-test-only",false,false,false);
        long now=System.currentTimeMillis()+100000;
        for (var point:java.util.List.of("source-after","target-before","target-after","source-before")) {
            now+=120000;
            var hero=accounts.getHeroes().create(user.id(),point,"human").id();
            db.transaction(c->Rewards.money(c,hero,2000));
            var ore=accounts.getMarket().respond(hero,"smith",preview(line("ore",1)),now);
            accounts.getMarket().respond(hero,"smith",pay(ore),now);
            long balance=db.transaction(c->Rewards.money(c,hero,0));
            interrupt(settings,hero,now,point);
            verify(db,hero,now,balance,point);
        }
    }

    /** Start one isolated JVM and require the selected hard stop.
     * @param settings private test environment
     * @param hero funded buyer
     * @param now synthetic acceptance time
     * @param point process stop boundary
     * @throws Exception on process failure */
    private static void interrupt(Map<String,String> settings,UUID hero,long now,String point) throws Exception {
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",
                System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                CounterCrash.class.getName(),hero.toString(),Long.toString(now),point);
        builder.environment().clear();
        builder.environment().putAll(settings);
        var child=builder.redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(18,TimeUnit.SECONDS),point);
            assertEquals(STOPPED,child.exitValue(),point);
        } finally { ZoneFixture.stop(child); }
    }

    /** Check durable effects from a different process.
     * @param db separate controller
     * @param hero isolated buyer
     * @param now admission time
     * @param balance credit before the crash
     * @param point exact process stop
     * @throws Exception on inconsistent evidence */
    private static void verify(Database db,UUID hero,long now,long balance,String point) throws Exception {
        var market=new Accounts(db).getMarket();
        boolean paid=!point.equals("source-before");
        var sword=Market.shared("sword");
        var key=db.transaction(c->{
            try (var read=c.prepareStatement("SELECT request_id FROM game_world.cart_terms WHERE hero_id=?")) {
                read.setObject(1,hero);
                try (var row=read.executeQuery()) {
                    assertTrue(row.next());
                    var id=row.getObject(1,UUID.class);
                    assertFalse(row.next());
                    return id;
                }
            }
        });
        var request=data("mode","receipt","key",key.toString());
        assertEquals(paid?"paid":"absent",text(market.respond(hero,"smith",request,now),"state"));
        assertEquals(balance-(paid?1000:0),(long)db.transaction(c->Rewards.money(c,hero,0)));
        assertEquals(paid?1:0,market.getRepo().load().pieces().values().stream()
                .filter(p->hero.toString().equals(p.owner()) && p.typeId().equals("sword")).count());
        var waiting=db.transaction(Followups::next);
        assertEquals(paid,waiting!=null);
        if (paid) assertEquals(key,waiting.key());
        var prior=db.transaction(c->Market.supply(c,sword,hero,now+600000));
        assertEquals(point.equals("target-after")?0:1,prior.held());
        assertThrows(IllegalArgumentException.class,()->market.respond(hero,"other",preview(line("sword",1)),now));
        market.getDeliveries().poll();
        assertNull(db.transaction(Followups::next));
        if (paid) market.getDeliveries().send(waiting);
        var later=db.transaction(c->Market.supply(c,sword,hero,now+600000));
        assertEquals(paid?1:0,later.units());
        assertEquals(paid?0:1,later.held());
        assertEquals(balance-(paid?1000:0),(long)db.transaction(c->Rewards.money(c,hero,0)));
    }

    /** Intentionally skip all finally blocks in the child, losing in-memory proposals and acknowledgements.
     * @param args isolated buyer, synthetic time and fault point
     * @throws Exception on setup failure */
    public static void main(String[] args) throws Exception {
        var env=System.getenv();
        LoadSeed.disposable(env,false);
        var hero=UUID.fromString(args[0]);
        long now=Long.parseLong(args[1]);
        var db=new Database(env);
        db.retain();
        var market=new Accounts(db).getMarket();
        var proposal=market.respond(hero,"smith",preview(line("sword",1)),now);
        var fault=new LostReply(db,args[2].startsWith("source")?"cart_delivery":"cart_received",0);
        Runnable stop=()->Runtime.getRuntime().halt(STOPPED);
        if (args[2].endsWith("before")) fault.before=stop;
        else fault.after=stop;
        market.respond(hero,"smith",pay(proposal),now);
        throw new AssertionError("Missing crash boundary");
    }
}
