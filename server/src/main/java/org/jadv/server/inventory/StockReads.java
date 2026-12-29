package org.jadv.server.inventory;

import de.jadventure.world.movement.Timings;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import org.jadv.server.port.Transactions;

/** Ledger read counts and independent elapsed times per account store. */
@lombok.NoArgsConstructor
public final class StockReads {
    /** Transaction-local measurement owner. No stock or customer identity is bound here. */
    public static final ScopedValue<StockReads> STORE=ScopedValue.newInstance();
    /** Full ledger reads, including direct repository calls. */
    @lombok.Getter
    private final LongAdder complete=new LongAdder();
    /** Personal SQL materialisations for the counter. */
    @lombok.Getter
    private final LongAdder personal=new LongAdder();
    /** Successful revalidations of a detached cart view. */
    @lombok.Getter
    private final LongAdder hits=new LongAdder();
    /** Reconciliation of a stale global view. */
    @lombok.Getter
    private final LongAdder reconciled=new LongAdder();
    /** Full ledger read time. */
    final Timings loading=new Timings();
    /** Personal read time excluding cache hits. */
    private final Timings fetching=new Timings();
    /** Time spent in scoped catch-up. */
    final Timings reconciling=new Timings();
    /** Counter work including commit and delivery but excluding queue wait. */
    @lombok.Getter
    private final Timings market=new Timings();

    /** Use a proposal's owner only after validation under both database locks.
     * @param c locked transaction
     * @param hero visitor
     * @param version global guard
     * @param cached last private proposal or null
     * @return checked owner projection
     * @throws SQLException on read failure */
    public ItemLedger.State read(Connection c,UUID hero,long version,ItemLedger.State cached) throws SQLException {
        if (cached!=null && hero.equals(cached.owner())) {
            var current=cached.checked(c,version);
            if (current!=null) {
                hits.increment();
                return current;
            }
        }
        long start=System.nanoTime();
        personal.increment();
        try { return ItemLedger.personal(c,hero,version); }
        finally { fetching.record(System.nanoTime()-start); }
    }

    /** Measure recovery from a confirmed view, including the transaction itself.
     * @param db account store
     * @param previous full snapshot before the gap
     * @return new confirmed projection
     * @throws SQLException on failed read or a backwards version */
    public ItemLedger.State refresh(Transactions db,ItemLedger.State previous) throws SQLException {
        long start=System.nanoTime();
        reconciled.increment();
        try { return db.transaction(c->ItemLedger.refresh(c,previous)); }
        finally { reconciling.record(System.nanoTime()-start); }
    }

    /** Report only aggregate counts and durations.
     * @return private server diagnostics */
    public String report() {
        return "Bestandswiederverwendung "+hits.sum()+"\n"+loading.report("Vollbestand")
                +fetching.report("Handelsbestand")+reconciling.report("Bestandsabgleich")+market.report("Handelsdauer");
    }
}
