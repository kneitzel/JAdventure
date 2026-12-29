package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** Per-area aggregates on the simulation clock, retaining the current and previous minute and hour. */
public final class NpcCorrections {
    /** Length of a reporting window on the simulation clock. */
    private static final int WINDOW_SECONDS=60;
    /** Simulated steps between adjacent reporting windows. */
    private static final int WINDOW_TICKS=WINDOW_SECONDS*Body.HZ;
    private static final int HOUR_TICKS=60*WINDOW_TICKS;

    /** @param hour zero-based simulation hour @param x column @param y row @param count successful corrections
     * @param actors distinct NPC incarnations contributing in this cell */
    public record HourCell(long hour,int x,int y,long count,int actors) {}

    /** @param hour zero-based simulation hour @param count successful corrections
     * @param actors distinct NPC incarnations across the level */
    public record Hour(long hour,long count,int actors) {}

    /** @param cells correction counts by hour and cell @param hours correction counts by hour across the level */
    public record Report(List<HourCell> cells,List<Hour> hours) {
        /** Freeze aggregate details for readers beyond this turn. */
        public Report { cells=List.copyOf(cells); hours=List.copyOf(hours); }
    }

    private record Position(int x,int y) {}

    private static final class HourBucket {
        private final Totals whole=new Totals();
        private final Map<Position,Totals> cells=new HashMap<>();
    }

    /** @param x horizontal metre containing the obstructed NPC
     * @param y vertical metre containing the obstructed NPC
     * @param movement activity at the attempted correction
     * @param outcome placement result */
    private record Cell(int x,int y,String movement,String outcome) {}

    /**
     * @param windowStart first simulation second in the reporting minute
     * @param x horizontal metre containing the obstructed NPC
     * @param y vertical metre containing the obstructed NPC
     * @param movement activity at the attempted correction
     * @param outcome placement result
     * @param count recorded attempts in this cell, activity and outcome
     * @param actors distinct NPC incarnations contributing to this row
     */
    public record Entry(long windowStart,int x,int y,String movement,String outcome,long count,int actors) {}

    /** Totals for a single cell, activity and outcome in one reporting window. */
    private static final class Totals {
        /** Stable incarnations counted once in this bucket. */
        private final Set<UUID> actors=new HashSet<>();
        /** All recorded attempts within this bucket. */
        private long count;

        void record(UUID actor) {
            count++;
            actors.add(actor);
        }
    }

    /** Current and prior window indexed by their number on the simulation clock. */
    private final Map<Long,Map<Cell,Totals>> windows=new HashMap<>();
    private final Map<Long,HourBucket> hours=new HashMap<>();

    /** Creates empty diagnostics for a fresh activation. */
    public NpcCorrections() {}

    /**
     * Records one successful correction at the cell where normal movement was obstructed.
     * @param tick current simulation step
     * @param point obstructed NPC position before correction
     * @param movement activity being corrected
     * @param incarnation identity of the NPC being moved
     */
    public void record(long tick,Point point,String movement,UUID incarnation) {
        record(tick,point,movement,"corrected",incarnation);
    }

    /**
     * Adds an outcome without retaining an individual event log.
     * @param tick current simulation step
     * @param point obstructed NPC position
     * @param movement activity being corrected
     * @param outcome result of the placement search
     * @param incarnation identity of the NPC for the distinct count
     */
    public synchronized void record(long tick,Point point,String movement,String outcome,UUID incarnation) {
        long minute=tick/WINDOW_TICKS;
        expire(minute);
        var cell=new Cell((int)Math.floor(point.x()),(int)Math.floor(point.y()),movement,outcome);
        var totals=windows.computeIfAbsent(minute,ignored->new HashMap<>()).computeIfAbsent(cell,ignored->new Totals());
        totals.record(incarnation);
        if (!"corrected".equals(outcome)) return;
        long hour=tick/HOUR_TICKS;
        expireHours(hour);
        var bucket=hours.computeIfAbsent(hour,ignored->new HourBucket());
        bucket.whole.record(incarnation);
        bucket.cells.computeIfAbsent(new Position(cell.x(),cell.y()),ignored->new Totals()).record(incarnation);
    }

    /** @param tick current simulation step @return immutable aggregate rows for the two retained minutes */
    public synchronized List<Entry> entries(long tick) {
        expire(tick/WINDOW_TICKS);
        var summary=new ArrayList<Entry>();
        windows.forEach((minute,cells)->cells.forEach((cell,totals)->summary.add(new Entry(minute*WINDOW_SECONDS,
                cell.x(),cell.y(),cell.movement(),cell.outcome(),totals.count,totals.actors.size()))));
        summary.sort(Comparator.comparingLong(Entry::windowStart).reversed().thenComparingInt(Entry::x)
                .thenComparingInt(Entry::y).thenComparing(Entry::movement).thenComparing(Entry::outcome));
        return List.copyOf(summary);
    }

    /** @param tick current simulation step @return a consistent snapshot of exact hourly correction totals */
    public synchronized Report hourly(long tick) {
        expireHours(tick/HOUR_TICKS);
        var cells=new ArrayList<HourCell>();
        var sums=new ArrayList<Hour>();
        hours.forEach((hour,bucket)->{
            sums.add(new Hour(hour,bucket.whole.count,bucket.whole.actors.size()));
            bucket.cells.forEach((position,totals)->cells.add(new HourCell(hour,position.x(),position.y(),totals.count,totals.actors.size())));
        });
        cells.sort(Comparator.comparingLong(HourCell::hour).reversed().thenComparingInt(HourCell::x).thenComparingInt(HourCell::y));
        sums.sort(Comparator.comparingLong(Hour::hour).reversed());
        return new Report(cells,sums);
    }

    private void expireHours(long hour) { hours.keySet().removeIf(previous->previous<hour-1); }

    /** @param minute current simulation minute, beyond which only the previous minute remains */
    private void expire(long minute) {
        windows.keySet().removeIf(previous->previous<minute-1);
    }
}
