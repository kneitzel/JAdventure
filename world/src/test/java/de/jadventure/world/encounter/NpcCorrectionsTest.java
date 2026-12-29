package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks aggregate frequency, distinct actors and expiry on the simulation clock. */
@Tag("JADV-188")
final class NpcCorrectionsTest {
    /** Counts repeated corrections separately and drops reporting windows as simulation time advances. */
    @Test void groupsWithinOneMetreAndMinute() {
        var first=new UUID(0,1);
        var second=new UUID(0,2);
        var origin=new Point(4.05,9.95);
        var summary=new NpcCorrections();
        summary.record(1,origin,"return",first);
        summary.record(6,new Point(4.95,9.05),"return",first);
        summary.record(8,origin,"return",second);
        summary.record(12,origin,"return","unplaceable",second);
        summary.record(13,origin,"patrol",second);
        summary.record(14,new Point(5,9),"return",first);
        summary.record(1201,origin,"return",first);

        var latest=new NpcCorrections.Entry(60,4,9,"return","corrected",1,1);
        assertEquals(List.of(latest,new NpcCorrections.Entry(0,4,9,"patrol","corrected",1,1),
                new NpcCorrections.Entry(0,4,9,"return","corrected",3,2),
                new NpcCorrections.Entry(0,4,9,"return","unplaceable",1,1),
                new NpcCorrections.Entry(0,5,9,"return","corrected",1,1)),summary.entries(1201));
        assertEquals(List.of(latest),summary.entries(2400));
        assertEquals(List.of(),summary.entries(3600));
    }
    /** Counts exact successful corrections and unions incarnations across metres and activities. */
    @Test void groupsAcrossTheHourAndExpiresBySimulationTime() {
        var summary=new NpcCorrections();
        var first=new UUID(0,1);
        var second=new UUID(0,2);
        var a=new Point(4.05,9.95);
        var b=new Point(5.05,9.95);
        long end=3600L*Body.HZ;
        summary.record(1,a,"return",first);
        summary.record(2,b,"patrol",first);
        summary.record(3,a,"return","unplaceable",new UUID(0,3));
        summary.record(end-2,a,"patrol",second);
        summary.record(end-1,b,"return",second);
        summary.record(end,a,"return",first);
        var snapshot=summary.hourly(end);
        assertEquals(List.of(new NpcCorrections.Hour(1,1,1),new NpcCorrections.Hour(0,4,2)),snapshot.hours());
        assertEquals(List.of(new NpcCorrections.HourCell(1,4,9,1,1),new NpcCorrections.HourCell(0,4,9,2,2),
                new NpcCorrections.HourCell(0,5,9,2,2)),snapshot.cells());
        assertEquals(List.of(new NpcCorrections.Hour(1,1,1)),summary.hourly(end*2).hours());
        assertEquals(List.of(),summary.hourly(end*3).hours());
        assertEquals(2,snapshot.hours().size());
    }
}
