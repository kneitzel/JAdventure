package org.jadv.server;

import de.jadventure.world.Timings;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;

/** Ledger read counts and independent elapsed times per account store. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class StockReads {
    /** Transaction-local measurement owner. No stock or customer identity is bound here. */
    static final ScopedValue<StockReads> STORE=ScopedValue.newInstance();
    /** Full ledger reads, including direct repository calls. */
    final LongAdder complete=new LongAdder();
    /** Personal SQL materialisations for the counter. */
    final LongAdder personal=new LongAdder();
    /** Successful revalidations of a detached cart view. */
    final LongAdder hits=new LongAdder();
    /** Reconciliation of a stale global view. */
    final LongAdder reconciled=new LongAdder();
    /** Full ledger read time. */
    final Timings loading=new Timings();
    /** Personal read time excluding cache hits. */
    private final Timings fetching=new Timings();
    /** Time spent in scoped catch-up. */
    final Timings reconciling=new Timings();
    /** Counter work including commit and delivery but excluding queue wait. */
    final Timings market=new Timings();

    /** Use a proposal's owner only after validation under both database locks.
     * @param c locked transaction
     * @param hero visitor
     * @param version global guard
     * @param cached last private proposal or null
     * @return checked owner projection
     * @throws SQLException on read failure */
    ItemLedger.State read(Connection c,UUID hero,long version,ItemLedger.State cached) throws SQLException {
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
    ItemLedger.State refresh(Database db,ItemLedger.State previous) throws SQLException {
        long start=System.nanoTime();
        reconciled.increment();
        try { return db.transaction(c->ItemLedger.refresh(c,previous)); }
        finally { reconciling.record(System.nanoTime()-start); }
    }

    /** Report only aggregate counts and durations.
     * @return private server diagnostics */
    String report() {
        return "Bestandswiederverwendung "+hits.sum()+"\n"+loading.report("Vollbestand")
                +fetching.report("Handelsbestand")+reconciling.report("Bestandsabgleich")+market.report("Handelsdauer");
    }
}
