package de.jadventure.world.combat.model;

import java.util.UUID;

/** @param session existing combat presentation identity, or null when peaceful
 * @param releaseMillis remaining combat aftermath on departure
 * @param logoutMillis remaining independent logout gate */
public record CombatAftermath(UUID session,long releaseMillis,long logoutMillis) {
    /** Reject malformed durable transfer data. */
    public CombatAftermath {
        if (releaseMillis<0 || logoutMillis<0 || session==null && (releaseMillis!=0 || logoutMillis!=0)
                || session!=null && releaseMillis==0)
            throw new IllegalArgumentException("Ungültiger Kampfnachlauf.");
    }
}
