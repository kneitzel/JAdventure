package org.jadv.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One finite, non-renewing stock owned by a single level activation. No durable or personal quota here. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class LocalSupply {
    /** First offer fixes the pool size until unloading. */
    private final Map<String,Integer> limits=new HashMap<>();
    /** Remaining stock by local offer. */
    private final Map<String,Integer> units=new HashMap<>();
    /** A successful cart consumes at least one unit, bounding this history by local stock. */
    private final Map<UUID,Claim> claims=new HashMap<>();

    /** Personal binding of the local decision.
     * @param hero buyer
     * @param lines exact local quantities */
    private record Claim(UUID hero,Map<String,Integer> lines) {}

    /** Register a local pool on first use and inspect its balance.
     * @param type released local offer
     * @param maximum opening quantity
     * @return remaining stock
     * @throws IllegalArgumentException on redefinition */
    int available(String type,int maximum) {
        if (maximum<1 || limits.computeIfAbsent(type,k->maximum)!=maximum)
            throw new IllegalArgumentException("Lokaler Bestand geändert.");
        return units.getOrDefault(type,maximum);
    }

    /** Reserve a complete cart on its sole writer. A failed settlement may lose the allocation.
     * @param hero buyer
     * @param key single proposal
     * @param lines requested local units
     * @throws IllegalArgumentException for missing stock or a contradictory replay */
    void take(UUID hero,UUID key,Map<String,Integer> lines) {
        var claim=new Claim(hero,Map.copyOf(lines));
        var previous=claims.get(key);
        if (previous!=null) {
            if (!previous.equals(claim)) throw new IllegalArgumentException("Lokale Zuteilung widersprüchlich.");
            return;
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("Leerer Warenkorb");
        claim.lines.forEach((type,count)->{
            if (count<1 || count>units.getOrDefault(type,limits.getOrDefault(type,0)))
                throw new IllegalArgumentException("Vorrat erschöpft");
        });
        claim.lines.forEach((type,count)->units.put(type,units.getOrDefault(type,limits.get(type))-count));
        claims.put(key,claim);
    }
}
