package org.jadv.client.session;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The recovery deadline may interrupt either phase before a credential is sent. */
@Tag("JADV-40")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class RecoveryTest {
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

    /** Only an explicit disable acknowledgement confirms ending wizard mode. */
    @Test @Tag("JADV-59") void wizardClosure() {
        var denied=new AccountPacket(1,AccountPacket.VERSION,"error",
                "","","","","Eingang ausgelastet.",false,false,false,Roster.EMPTY,null,null);
        assertEquals("Eingang ausgelastet.",Login.disableFailure(denied));
        var reply=AccountPacket.command(2,"wizard","","","","");
        assertFalse(Login.disableFailure(reply).isBlank());
        assertFalse(Login.disableFailure(reply.special(Wizard.data("action","enable"))).isBlank());
        assertEquals("",Login.disableFailure(reply.special(Wizard.data("action","disable"))));
    }

    /** A provisional cancellation stores only a lookup for the exact operation. */
    @Test @Tag("JADV-115") void cancellation() {
        for (String action:java.util.List.of("occupation","workshop")) {
            var start=Wizard.data("action",action,"mode","start","key","a","unit",4,"recipe","white");
            var cancel=BookingChecks.jobRequest(start,"cancel");
            assertEquals("cancel",Wizard.text(cancel,"mode"));
            if (action.equals("workshop")) assertEquals(4,Wizard.index(cancel,"unit"));
            else assertFalse(cancel.containsFields("unit"));
            var query=BookingChecks.completion(start);
            assertEquals("a",Wizard.text(query,"key"));
            assertEquals(action,Wizard.text(query,"action"));
            assertEquals("receipt",Wizard.text(query,"mode"));
            assertFalse(query.containsFields("recipe"));
            if (action.equals("workshop")) assertEquals(4,Wizard.index(query,"unit"));
            else assertFalse(query.containsFields("unit"));
        }
    }
}
