package org.jadv.server;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.reward.MilestoneLoot;
import org.jadv.server.reward.Rewards;
import org.jadv.server.travel.PrivateRuns;

/** A disposable worker terminates on each side of the milestone transaction boundary. */
public final class MilestoneLootCrash {
    /** Test launcher only. */
    private MilestoneLootCrash() {}

    /** @param args phase, beneficiary and immutable run key
     * @throws Exception on an unexpected storage failure */
    public static void main(String[] args) throws Exception {
        if (!"isolated".equals(System.getenv("JADV_TEST_CRASH"))) throw new IllegalStateException();
        if (args.length!=3 || !Set.of("before","after").contains(args[0]))
            throw new IllegalArgumentException("Invalid crash phase");
        RewardsCrash.requireDisposable();
        UUID hero=UUID.fromString(args[1]);
        UUID run=UUID.fromString(args[2]);
        var db=new Database(System.getenv());
        db.initialize();
        db.retain();
        db.transaction(c->{
            PrivateRuns.lock(c);
            Rewards.money(c,hero,3);
            MilestoneLoot.earn(c,run,"guard","dagger",Map.of(hero,hero),1000);
            if (args[0].equals("before")) Runtime.getRuntime().halt(31);
            return null;
        });
        var accounts=new Accounts(db);
        var visit=accounts.getPositions().claim(hero,accounts.getPossessions(),1000);
        accounts.getMilestoneLoot().played(Map.of(hero,visit),1,120_000);
        Runtime.getRuntime().halt(32);
    }
}
