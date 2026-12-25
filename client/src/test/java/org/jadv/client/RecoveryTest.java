package org.jadv.client;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The recovery deadline may interrupt either phase before a credential is sent. */
@Tag("JADV-40")
final class RecoveryTest {
    /** Created by JUnit. */
    RecoveryTest() {}

    /** Exercise cancellation and timeout at the transport boundary.
     * @throws IOException if the active attempt rejects a valid hello */
    @Test void openingAndGreeting() throws IOException {
        var closed=new AtomicInteger();
        var opening=new Login.Recovery();
        long until=System.nanoTime()+TimeUnit.MINUTES.toNanos(1);
        opening.cancel();
        opening.opened(closed::incrementAndGet);
        assertEquals(1,closed.get());
        assertThrows(IOException.class,()->opening.check(until));
        var greeting=new Login.Recovery();
        greeting.opened(closed::incrementAndGet);
        greeting.check(until);
        assertThrows(IOException.class,()->greeting.check(System.nanoTime()));
        greeting.cancel();
        assertThrows(IOException.class,()->greeting.check(until));
        assertEquals(2,closed.get());
    }

    /** A provisional cancellation stores only a lookup for the exact operation. */
    @Test @Tag("JADV-115") void cancellation() {
        for (String action:java.util.List.of("occupation","workshop")) {
            var start=org.jadv.protocol.Wizard.data("action",action,"mode","start","key","a","unit",4,"recipe","white");
            var cancel=BookingChecks.jobRequest(start,"cancel");
            assertEquals("cancel",org.jadv.protocol.Wizard.text(cancel,"mode"));
            if (action.equals("workshop")) assertEquals(4,org.jadv.protocol.Wizard.index(cancel,"unit"));
            else assertFalse(cancel.containsFields("unit"));
            var query=BookingChecks.completion(start);
            assertEquals("a",org.jadv.protocol.Wizard.text(query,"key"));
            assertEquals(action,org.jadv.protocol.Wizard.text(query,"action"));
            assertEquals("receipt",org.jadv.protocol.Wizard.text(query,"mode"));
            assertFalse(query.containsFields("recipe"));
            if (action.equals("workshop")) assertEquals(4,org.jadv.protocol.Wizard.index(query,"unit"));
            else assertFalse(query.containsFields("unit"));
        }
    }
}
