package de.jadventure.application.world;

import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.quest.FactionIncident;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Queue faction incidents produced by an identified effective combat event.
 *
 * <p>Combat supplies an exact witness and encounter. This service owns retrying the original
 * private book update after a store failure. A successful book write or a positive read of the
 * same event clears the pending entry. A deleted owner is checked separately from a missing book.</p>
 */
@Singleton
final class FactionReports {
    /** Existing personal book and snapshot authority. */
    private final Persistence persistence;
    /** Pending reports in their observed order. */
    private final Map<ReportKey, FactionIncident> pending = new LinkedHashMap<>();

    /**
     * Connect reports to the ordinary store and atomically versioned quest book.
     * @param persistence current single-server persistence service
     */
    @Inject
    FactionReports(Persistence persistence) {
        this.persistence = persistence;
    }

    /**
     * Capture one event only after the simulation confirmed recognition and an effective offence.
     * @param source exact visit of the identified offender at the release
     * @param witness original protected resident before any lethal impact or replacement
     * @param encounter exact NPC encounter or static resident incarnation
     * @param now confirmed release time
     */
    synchronized void observed(PlayerVisits.Visit source, Npc witness, UUID encounter, Instant now) {
        witness.factionProtection().ifPresent(terms -> {
            var key = new ReportKey(source.playerId(), witness.npcId(), encounter);
            pending.computeIfAbsent(key, ignored -> new FactionIncident(UUID.randomUUID(), witness.npcId(), encounter,
                    source.location().areaId(), terms, now, Optional.empty()));
        });
    }

    /** Offer pending reports to the store once per call in their original observation order. */
    synchronized void publish() {
        var entries = pending.entrySet().iterator();
        var unavailable = new HashSet<String>();
        while (entries.hasNext()) {
            var entry = entries.next();
            String owner = entry.getKey().owner();
            if (unavailable.contains(owner)) {
                continue;
            }
            try {
                try {
                    persistence.load("player/" + owner.substring("player:".length()));
                } catch (NoSuchFileException deleted) {
                    entries.remove();
                    continue;
                }
                var previous = persistence.questBook(owner);
                var staged = previous.report(entry.getValue());
                if (staged != previous) {
                    persistence.commitQuest(staged, null);
                }
                entries.remove();
            } catch (IOException retry) {
                unavailable.add(owner);
            }
        }
    }

    /**
     * Exact idempotence key sent by the authoritative simulation.
     * @param owner canonical player who produced a recognized offence
     * @param target original resident
     * @param encounter original attempt
     */
    private record ReportKey(String owner, UUID target, UUID encounter) { }
}
