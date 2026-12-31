package de.jadventure.application.world.authoring;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verify the ordinary authoring command replays confirmed steps without retaining an earlier run. */
@Tag("JADV-219")
final class MovementRehearsalTest {
    /** Both original scenarios can be selected without a folder or running game server. */
    @Test
    void listsBuiltInScenarios() throws IOException {
        String selection = run("movement");
        assertTrue(selection.lines().anyMatch(line -> line.startsWith("detour ")));
        assertTrue(selection.lines().anyMatch(line -> line.startsWith("closing-gate ")));
        assertThrows(IllegalArgumentException.class, () -> run("movement", "unknown", "Mira", "42"));
    }

    /** A closed target is denied, the detour arrives, and the next run can stop at its confirmed cell. */
    @Test
    void repeatsBlockedTargetDetourAndStop() throws IOException {
        String trace = run("movement", "detour", "Mira", "42");
        assertTrue(trace.contains("character=Mira entry=start at 0,1 seed=42"));
        assertTrue(trace.contains("move 2,1 WALK UNREACHABLE"));
        assertFalse(trace.lines().anyMatch(line -> line.endsWith("confirmed 2,1")));
        assertTrue(trace.contains("2500 confirmed 3,1"));
        assertTrue(trace.contains("2500 move 0,0 RUN ACCEPTED"));
        assertTrue(trace.contains("2750 confirmed 3,0"));
        assertTrue(trace.contains("2750 stop requested"));
        assertFalse(trace.lines().anyMatch(line -> line.endsWith("confirmed 0,0")));
        assertTrue(trace.contains("3250 confirmed 3,0"));
        assertEquals(trace, run("movement", "detour", "Mira", "42"));
    }

    /** The gate stops a pending run and reopening it leaves movement waiting for an explicit new order. */
    @Test
    void repeatsAbortedRouteAndNewOrderAfterGateChange() throws IOException {
        String trace = run("movement", "closing-gate", "Mira", "42");
        assertTrue(trace.contains("0250 confirmed 1,0"));
        assertTrue(trace.contains("0250 gate closed"));
        assertTrue(trace.contains("0500 confirmed 1,0"));
        assertTrue(trace.contains("0750 confirmed 1,0"));
        assertTrue(trace.contains("0750 move 3,0 WALK ACCEPTED"));
        assertTrue(trace.contains("1750 confirmed 3,0"));
        run("movement", "detour", "Orin", "71");
        assertEquals(trace, run("movement", "closing-gate", "Mira", "42"));
    }

    /**
     * Exercise the real world-folder entry point and return its trace.
     * @param args author scenario command and arguments
     * @return text emitted by its isolated world
     * @throws IOException if the local tool cannot build a rehearsal
     */
    private static String run(String... args) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var output = new PrintStream(buffer, false, StandardCharsets.UTF_8)) {
            WorldFolderCli.run(args, output);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
