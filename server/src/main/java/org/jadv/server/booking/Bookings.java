package org.jadv.server.booking;

import com.google.protobuf.Struct;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.server.account.Accounts;
import org.jadv.server.content.Village;
import org.jadv.server.inventory.InventoryWrite;
import org.jadv.server.simulation.Ledger;
import org.jadv.server.trade.Market;

import static org.jadv.protocol.extension.Wizard.text;

/** Own admitted transactions independently of their initiating transport and retain uncertain results. */
@lombok.RequiredArgsConstructor
public final class Bookings implements Ledger {
    /** Delay before another proof attempt on a reserved slot. */
    private static final long RETRY=TimeUnit.MILLISECONDS.toNanos(250);
    /** Fairness across successive brief claims and concurrent combat writers. */
    private final LedgerTurns turns=new LedgerTurns();
    /** Trusted account database and merchant. */
    private final Accounts accounts;
    /** Local scheduler also used for checkpoints. */
    private final WriteQueue writes;
    /** Local reference or a still-authorised cluster activation. */
    private final java.util.function.BooleanSupplier executing;
    /** Register a transition to ledger access between exclusive changes, never during one. */
    private final java.util.concurrent.locks.Lock admission;
    /** Keep at most one outstanding market request per participating actor. */
    private final Map<UUID,Pending> active=new HashMap<>();

    /** Hero and direct item claims retained through receipt recovery. */
    private final Map<UUID,Claim> claims=new HashMap<>();

    /** Completion access belongs exclusively to the simulation owner. */
    @lombok.RequiredArgsConstructor
    private static final class Claim {
        /** Exclude work submitted after an operator preview. */
        final long admitted=System.currentTimeMillis();
        /** Immutable, already checked transfer. */
        final InventoryWrite request;
        /** Deliver back to the same walker only. */
        final java.util.function.BiConsumer<de.jadventure.world.inventory.InventoryReceipt,String> completion;
        /** One slot for the write and all recovery attempts. */
        WriteQueue.Job<InventoryWrite.Outcome> job;
        /** Earliest retry after failed proof, zero during active work. */
        long retry;
    }

    /** Claim a character and an item before handing off to the shared scheduler.
     * @param request validated inventory operation
     * @param completion private result delivery under exclusive access
     * @throws IllegalStateException on loss of authority, saturation or an occupied actor
     * @throws IllegalArgumentException if another player already claimed the item */
    public synchronized void reserve(InventoryWrite request,
            java.util.function.BiConsumer<de.jadventure.world.inventory.InventoryReceipt,String> completion) {
        admit();
        var actor=request.order().hero();
        requireFree(actor);
        if (!executing.getAsBoolean()) throw new IllegalStateException("Zuständigkeit verloren.");
        for (var claim:claims.values())
            if (claim.request.order().item().equals(request.order().item()))
                throw new IllegalArgumentException("Gegenstand bereits reserviert.");
        var database=accounts.getDatabase();
        var claim=new Claim(request,completion);
        claim.job=writes.submit(actor,()->request.execute(database));
        claims.put(actor,claim);
    }

    /** Find the caller's immediate transfer, excluding older jobs.
     * @param actor current character
     * @param request original intention
     * @return outstanding write or null */
    public synchronized WriteQueue.Job<InventoryWrite.Outcome> inventory(UUID actor,String request) {
        var claim=claims.get(actor);
        return claim!=null && claim.request.order().request().equals(request)?claim.job:null;
    }

    /** Publish only settled results. Uncertain requests may only read their original proof. */
    private void deliver() {
        for (var iterator=claims.entrySet().iterator();iterator.hasNext();) {
            if (writes.stopped() || !executing.getAsBoolean()) return;
            var entry=iterator.next();
            var claim=entry.getValue();
            if (claim.retry!=0) {
                if (System.nanoTime()-claim.retry<0) continue;
                var database=accounts.getDatabase();
                var request=claim.request;
                claim.job=writes.follow(claim.job,()->request.resolve(database));
                claim.retry=0;
                continue;
            }
            if (!claim.job.ready()) continue;
            writes.received(claim.job);
            InventoryWrite.Outcome response;
            try { response=claim.job.await(); }
            catch (RuntimeException unresolved) {
                claim.retry=System.nanoTime()+RETRY;
                continue;
            }
            if (!executing.getAsBoolean()) return;
            accounts.getPossessions().publish(claim.request,response);
            claim.completion.accept(response.receipt(),response.reason());
            writes.delivered(claim.job);
            iterator.remove();
            if (response.fresh()) accounts.getPossessions().dispatcher(claim.request.order().hero()).committed(response.receipt());
        }
    }

    /** One admitted request, later converted into a receipt-only lookup if necessary. */
    @lombok.RequiredArgsConstructor
    private static final class Pending {
        /** Exclude work submitted after an operator preview. */
        final long admitted=System.currentTimeMillis();
        /** Original confirmation key, absent for read-only requests. */
        final UUID key;
        /** Account authorised at admission. */
        final UUID owner;
        /** Exact visit and seller, absent for independent ledger operations. */
        final Market.Contact contact;
        /** Stable seller of the original request, absent for owner-scoped receipt lookup. */
        final String shop;
        /** False during a read-only account check preceding any ledger access. */
        final java.util.concurrent.atomic.AtomicBoolean ledger=new java.util.concurrent.atomic.AtomicBoolean();
        /** Reserved slot, including during backoff. */
        WriteQueue.Job<Market.Outcome> job;
        /** A lookup may fail repeatedly but never launches another purchase. */
        boolean checking;
        /** Monotonic time for the next eligible attempt. */
        long retry;
    }

    /**
     * Capture live limits at admission and revalidate account status on the worker.
     * @param actor active visitor
     * @param owner controlling account
     * @param input immutable request
     * @param now admission time in milliseconds
     * @param contact eligible counter, or null for receipt replay and independent legacy bookings
     * @return independently owned completion
     * @throws IllegalStateException on lost execution authority, unresolved work or saturated or closed admission
     * @throws IllegalArgumentException on malformed identifiers
     */
    public synchronized WriteQueue.Job<Market.Outcome> submit(UUID actor,UUID owner,Struct input,long now,Market.Contact contact) {
        if (!executing.getAsBoolean()) throw new IllegalStateException("Zuständigkeit verloren.");
        String mode=text(input,"mode");
        UUID key=mode.equals("confirm")?UUID.fromString(text(input,"key")):null;
        var market=accounts.getMarket();
        String shop="smith";
        if (contact!=null && contact.authored()!=null) shop=contact.authored().merchant().key();
        else if (contact==null) {
            var offer=key==null?null:market.offered(actor,key);
            if (offer!=null) shop=offer.shop();
            else if (key!=null || mode.equals("receipt")) shop=null;
        }
        var request=market.capture(actor,shop,input,now,contact);
        var existing=active.get(actor);
        if (key!=null && existing!=null && key.equals(existing.key) && !existing.checking
                && owner.equals(existing.owner) && java.util.Objects.equals(contact,existing.contact)) return existing.job;
        requireFree(actor);
        admit();
        if (active.size()>=32) throw new IllegalStateException("Handel ausgelastet.");
        java.util.function.Function<UUID,Accounts.User> lookup=accounts::get;
        var pending=new Pending(key,owner,contact,shop);
        var ledger=pending.ledger;
        var repo=accounts.getPossessions();
        var fence=admission;
        var job=writes.submit(actor,()->market.execute(request,()->{
            var user=lookup.apply(owner);
            if (!user.active() || user.change()) throw new SecurityException("Bitte erneut anmelden.");
            fence.lock();
            try { synchronized (repo) { ledger.set(true); } }
            finally { fence.unlock(); }
        }));
        pending.job=job;
        active.put(actor,pending);
        return job;
    }

    /**
     * Only consume settled jobs while their activation may still publish or follow up. Hold the actor during a delayed lookup or queue saturation.
     */
    public synchronized void collect() {
        deliver();
        for (var iterator=active.entrySet().iterator();iterator.hasNext();) {
            if (writes.stopped() || !executing.getAsBoolean()) return;
            var entry=iterator.next();
            var actor=entry.getKey();
            var pending=entry.getValue();
            if (pending.retry!=0) {
                if (System.nanoTime()-pending.retry<0) continue;
                var key=pending.key;
                var market=accounts.getMarket();
                pending.job=writes.follow(pending.job,()->market.resolve(actor,pending.shop,key));
                pending.retry=0;
                continue;
            }
            if (!pending.job.ready()) continue;
            writes.received(pending.job);
            boolean resolved=true;
            try {
                var response=pending.job.await();
                if (!executing.getAsBoolean()) return;
                accounts.getMarket().publish(response);
                if (response.fresh() && pending.key!=null && pending.contact!=null) {
                    var dispatch=accounts.getPossessions().dispatcher(actor);
                    var seller=pending.contact.counter().seller().value();
                    if (dispatch.enabled(seller,Village.WORKSHOP))
                        dispatch.post(new de.jadventure.world.simulation.Events.Paid(pending.key),java.util.Set.of(seller));
                }
            }
            catch (RuntimeException failure) {
                accounts.getMarket().failed(failure);
                resolved=!pending.checking && !(failure instanceof Market.Unconfirmed);
            }
            if (resolved) {
                writes.delivered(pending.job);
                iterator.remove();
            } else {
                if (!pending.checking) System.err.println("Offene Handelsbuchung. Belegprüfung läuft.");
                pending.checking=true;
                pending.retry=System.nanoTime()+RETRY;
            }
        }
    }

    /**
     * Inspect reserved funds without touching storage.
     * @param actor selected character or null
     * @return true until a definite outcome
     */
    public synchronized boolean pending(UUID actor) { return active.containsKey(actor) || claims.containsKey(actor); }

    /** Identify the applicable waiting notice.
     * @param actor selected character
     * @return report the kind of outstanding reservation */
    public synchronized String notice(UUID actor) {
        return claims.containsKey(actor)?"Inventarbuchung ausstehend.":"Handelsbuchung ausstehend.";
    }

    /**
     * Protect the personal inventory, wallet and visit.
     * @param actor selected character or null
     * @throws IllegalStateException until delivery
     */
    public synchronized void requireFree(UUID actor) {
        if (pending(actor)) throw new IllegalStateException(notice(actor));
    }

    /**
     * Drain admitted operations after stopping admission, with no simulation lock held.
     * Even when reconciliation fails, wait for the other admitted writes before closing storage.
     * @throws IllegalStateException on lost ownership, incomplete writes or an unresolved outcome
     */
    public void finish() {
        try (var queue=writes) {
            try { reconcile(); }
            finally {
                // A concurrent transport cleanup must finish its handoff or see a closed queue.
                synchronized (this) { queue.seal(); }
            }
        }
    }

    /** Select a recovery hint without disclosing any private key.
     * @return message covering every unresolved operation */
    private synchronized String recovery() {
        return claims.isEmpty()?"Zuständigkeit verloren. Handelsbeleg nach Wiederanlauf prüfen.":
                "Zuständigkeit verloren. Offene Belege nach Wiederanlauf prüfen.";
    }

    /** Resolve binding results before closing the shared scheduler to receipt lookups.
     * @throws IllegalStateException on lost ownership, interruption or timeout */
    private void reconcile() {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while (!empty()) {
            if (!executing.getAsBoolean())
                throw new IllegalStateException(recovery());
            collect();
            if (empty()) return;
            if (System.nanoTime()-until>=0 || Thread.currentThread().isInterrupted())
                throw new IllegalStateException("Stopp mit ungeklärter Buchung.");
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    /** Stop accepting further transfers after a second of continuous contention.
     * @throws IllegalStateException until the backlog drains and due work gets its next opportunity */
    private void admit() { turns.admit(System.nanoTime(),occupied()); }

    /** Mark a required effect for the next turn if a worker may own the ledger.
     * @param source writer requiring the effect
     * @return true if no asynchronous transaction can block this write */
    public synchronized boolean due(Demand source) {
        return turns.due(source,System.nanoTime(),occupied());
    }

    /** Clear demands that were cancelled or served this pass.
     * @param source writer that completed this turn */
    public synchronized void finish(Demand source) { turns.finish(source); }

    /** Discard outstanding replenishment when a writer is retired.
     * @param source writer that was removed */
    public synchronized void retire(Demand source) { turns.retire(source); }

    /** Hold the interval from combat decision through payment and settlement.
     * @param source activation requiring payment
     * @return false to retain a still pending attack */
    public synchronized boolean reserveCost(Demand source) {
        if (!due(source)) return false;
        turns.reserve();
        return true;
    }

    /** Release in the level writer's final cleanup even after an interrupted effect. */
    public synchronized void releaseCost() { turns.release(); }

    /** Distinguish ledger operations from account reads.
     * @return true during a possible ownership conflict */
    private boolean occupied() {
        return !claims.isEmpty() || active.values().stream().anyMatch(p->p.ledger.get());
    }

    /** Reject a synchronous ledger writer before it can wait on an admitted database operation.
     * @throws IllegalStateException while another operation may hold the global stock row */
    public synchronized void requireLedger() {
        if (occupied()) throw new IllegalStateException("Bestandsbuchung läuft.");
    }

    /** Inspect before an administrative stop.
     * @return true with no unresolved requests */
    public synchronized boolean empty() { return active.isEmpty() && claims.isEmpty(); }

    /** Advance only scheduled proof lookups. Never submit the original booking again.
     * @param preview upper bound on admission in UTC milliseconds */
    public synchronized void recheck(long preview) {
        long now=System.nanoTime();
        active.values().forEach(p->{ if (p.admitted<=preview && p.checking && p.retry!=0) p.retry=now; });
        claims.values().forEach(p->{ if (p.admitted<=preview && p.retry!=0) p.retry=now; });
    }

    /** Read the uncertain subset separately from ordinary work.
     * @return whether proof is outstanding */
    public synchronized boolean uncertain() {
        return active.values().stream().anyMatch(p->p.checking) || claims.values().stream().anyMatch(p->p.retry!=0);
    }

    /** Inspect receipt recovery without disclosing keys.
     * @return current counts */
    public synchronized String report() {
        return "Inventar offen "+claims.size()+"\nHandel offen "+active.size()+" Belegprüfung "+active.values().stream().filter(p->p.checking).count()+"\n";
    }
}
