package org.jadv.server.inventory;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.sql.SQLException;
import org.jadv.server.port.Transactions;

/**
 * Immutable, server-authorised inventory replacement. No reference to a live party crosses the queue.
 * @param before validated ledger
 * @param next full replacement
 * @param order immutable command with its original receipt key
 * @param now admission time in UTC milliseconds
 * @param notice success notice
 * @param limits derived carrying limits at admission
 */
public record InventoryWrite(ItemLedger.State before,ItemStock next,InventoryOrder order,long now,String notice,Packing.Limits limits) {
    /** One definite outcome, including a confirmed absence after recovery.
     * @param state authoritative full ledger
     * @param receipt committed result, absent on rejection
     * @param reason public rejection text
     * @param fresh true for this reservation's first successful change */
    public record Outcome(ItemLedger.State state,InventoryReceipt receipt,String reason,boolean fresh) {}

    /** Retain independent owners when the global version advanced during the wait.
     * @param current locked full stock
     * @return exact proposed changes alongside unrelated updates, null on a conflict */
    private ItemStock merge(ItemStock current) {
        var old=before.stock();
        if (current==old) return next;
        var owner=order.hero().toString();
        if (!old.spawns().equals(current.spawns())) return null;
        var pieces=new java.util.HashMap<>(current.pieces());
        var keys=new java.util.HashSet<>(old.pieces().keySet());
        keys.addAll(current.pieces().keySet());
        keys.addAll(next.pieces().keySet());
        for (var key:keys) {
            var was=old.pieces().get(key);
            var proposed=next.pieces().get(key);
            var actual=current.pieces().get(key);
            boolean changed=!java.util.Objects.equals(was,proposed);
            if ((changed || was!=null && owner.equals(was.owner()) || actual!=null && owner.equals(actual.owner()))
                    && !java.util.Objects.equals(was,actual)) return null;
            if (changed) {
                if (proposed==null) pieces.remove(key);
                else pieces.put(key,proposed);
            }
        }
        var vacant=new java.util.HashMap<>(current.vacant());
        for (var site:old.spawns().keySet()) {
            var due=next.vacant().get(site);
            if (java.util.Objects.equals(old.vacant().get(site),due)) continue;
            if (!java.util.Objects.equals(old.vacant().get(site),vacant.get(site))) return null;
            if (due==null) vacant.remove(site);
            else vacant.put(site,due);
        }
        return new ItemStock(current.spawns(),pieces,vacant);
    }

    /** Perform at most one write. Never repeat it after a lost reply.
     * @param database authoritative account database
     * @return result with confirmed state
     * @throws IllegalStateException while a definite result cannot be obtained */
    public Outcome execute(Transactions database) {
        try {
            return database.transaction(c->{
                c.setNetworkTimeout(Runnable::run,5000);
                ItemActions.lock(c,order.hero());
                var prior=ItemActions.find(c,order.hero(),order.request());
                var current=ItemLedger.refresh(c,before);
                if (prior!=null) return new Outcome(current,prior.match(order),"",false);
                var merged=merge(current.stock());
                if (merged==null) return new Outcome(current,null,"Bestand veraltet. Neu laden.",false);
                var bound=Possessions.bind(c,merged,order);
                var result=ItemActions.write(c,current,bound,order,now,notice,limits);
                return new Outcome(current.advance(bound),result.receipt(),"",true);
            });
        } catch (IllegalArgumentException conflict) {
            return new Outcome(before,null,conflict.getMessage(),false);
        } catch (SQLException failure) {
            return resolve(database);
        }
    }

    /** Serialize with an uncertain commit before reading proof. A failed read retains the reservation.
     * @param database authoritative account database
     * @return proof or definitive rejection, with reconciled stock
     * @throws IllegalStateException on an unavailable receipt */
    public Outcome resolve(Transactions database) {
        try {
            return database.transaction(c->{
                c.setNetworkTimeout(Runnable::run,5000);
                var state=ItemLedger.refresh(c,before);
                var proof=ItemActions.find(c,order.hero(),order.request());
                if (proof==null) return new Outcome(state,null,"Buchung nicht bestätigt.",false);
                try { return new Outcome(state,proof.match(order),"",true); }
                catch (IllegalArgumentException conflict) { return new Outcome(state,null,conflict.getMessage(),false); }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Belegprüfung fehlgeschlagen.",failure);
        }
    }
}
