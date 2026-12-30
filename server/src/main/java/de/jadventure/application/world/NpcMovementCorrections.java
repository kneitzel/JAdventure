package de.jadventure.application.world;

import de.jadventure.business.world.area.Map.Cell;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Summarize due NPC movement corrections within the latest two simulation hours.
 *
 * <p>Record the attempt's origin cell, pursuit or return reason, and whether a legal correction was applied. Actor IDs
 * are retained within the current buckets only for distinct counts. Export returns deterministic aggregate CSV for
 * eligible hours and includes no actor identifiers.</p>
 */
final class NpcMovementCorrections {
    /** Stable aggregate export columns. */
    static final String HEADER = "hour,minute,x,y,movement,corrected,refused,distinct_npcs";
    /** Logical steps per simulation minute at the normal 50 ms cadence. */
    private static final long MINUTE = 1_200;
    /** Keep the current and previous hour by logical world time. */
    private static final long HOUR = 60 * MINUTE;
    /** Latest two hourly buckets in this live area. */
    private final Map<Long, Hour> hours = new HashMap<>();

    /**
     * Record the result of a correction threshold on one due movement attempt.
     * @param step current simulation step
     * @param at old position of the moving NPC
     * @param npc internal deduplication identity, never included in the exported text
     * @param chase whether the movement was trying to engage a valid target
     * @param applied whether a legal correction was confirmed
     */
    void record(long step, Cell at, UUID npc, boolean chase, boolean applied) {
        long hour = step / HOUR;
        hours.keySet().removeIf(previous -> previous < hour - 1);
        var bucket = hours.computeIfAbsent(hour, ignored -> new Hour());
        bucket.npcs.add(npc);
        bucket.fields.computeIfAbsent(at, ignored -> new Count()).record(npc, applied);
        bucket.movements.computeIfAbsent(new Movement(at, step / MINUTE, chase), ignored -> new Count()).record(npc, applied);
    }

    /**
     * Export deterministic counts per hour, cell and movement minute without actor identities.
     * @param step latest simulation step of the requested area
     * @return data-only CSV text with no NPC identity field
     */
    String export(long step) {
        var report = new StringBuilder(HEADER).append('\n');
        long latest = Math.max(0, step / HOUR);
        for (long number = Math.max(0, latest - 1); number <= latest; number++) {
            Hour bucket = hours.get(number);
            if (bucket == null) {
                continue;
            }
            int applied = bucket.fields.values().stream().mapToInt(count -> count.applied).sum();
            int refused = bucket.fields.values().stream().mapToInt(count -> count.refused).sum();
            report.append(number).append(",,,,,").append(applied).append(',').append(refused).append(',').append(bucket.npcs.size()).append('\n');
            for (var cell : bucket.fields.keySet().stream().sorted(java.util.Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x)).toList()) {
                Count count = bucket.fields.get(cell);
                report.append(number).append(",,").append(cell.x()).append(',').append(cell.y()).append(",all,")
                        .append(count.applied).append(',').append(count.refused).append(',').append(count.npcs.size()).append('\n');
            }
            for (var movement : bucket.movements.keySet().stream().sorted(java.util.Comparator.comparingLong(Movement::minute)
                    .thenComparingInt(item -> item.at().y()).thenComparingInt(item -> item.at().x())
                    .thenComparing(Movement::chase)).toList()) {
                Count count = bucket.movements.get(movement);
                report.append(number).append(',').append(movement.minute()).append(',').append(movement.at().x()).append(',')
                        .append(movement.at().y()).append(',').append(movement.chase() ? "chase" : "return").append(',')
                        .append(count.applied).append(',').append(count.refused).append(',').append(count.npcs.size()).append('\n');
            }
        }
        return report.toString();
    }

    /** Aggregate hour with distinct actors counted privately at every grouping level. */
    private static final class Hour {
        /** Distinct corrected or refused NPCs in this entire area and hour. */
        private final Set<UUID> npcs = new HashSet<>();
        /** Hourly totals by one-metre cell, deduplicated across minutes. */
        private final Map<Cell, Count> fields = new HashMap<>();
        /** Detailed split by simulation minute and movement reason. */
        private final Map<Movement, Count> movements = new HashMap<>();
    }

    /** Result counts and private deduplication for one reporting group. */
    private static final class Count {
        /** Confirmed moves. */
        private int applied;
        /** Attempts for which the legal repair conditions could not be met. */
        private int refused;
        /** Distinct actor IDs used solely to count the group. */
        private final Set<UUID> npcs = new HashSet<>();

        /**
         * Include one observed correction outcome in this group.
         * @param npc private distinct identity
         * @param moved whether a new position was confirmed
         */
        private void record(UUID npc, boolean moved) {
            npcs.add(npc);
            if (moved) {
                applied++;
            } else {
                refused++;
            }
        }
    }

    /**
     * Exact diagnostic grouping without a raw NPC field.
     * @param at original one-metre cell
     * @param minute simulation minute
     * @param chase whether the movement was pursuit, otherwise return
     */
    private record Movement(Cell at, long minute, boolean chase) { }
}
