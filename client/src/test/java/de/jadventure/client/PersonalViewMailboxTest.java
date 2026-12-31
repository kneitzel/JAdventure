package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Transport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reproduce an old render tick arriving after the socket has offered the new visit's baseline. */
@Tag("JADV-227")
final class PersonalViewMailboxTest {
    /** The new visit can still obtain the only baseline after stale attempts to consume it. */
    @Test
    void oldRendererCannotConsumeReplacementBaseline() {
        var mailbox = new PersonalViewMailbox();
        var old = Transport.newBuilder().setVisit(6).setRelease(8).build();
        var replacement = Transport.newBuilder().setVisit(9).setRelease(10).build();
        assertTrue(mailbox.offer(old));
        mailbox.clear();
        assertTrue(mailbox.offer(replacement));
        assertNull(mailbox.take(6, 8));
        assertNull(mailbox.take(9, 8));
        assertFalse(mailbox.offer(old));
        assertSame(replacement, mailbox.take(9, 10));
        assertNull(mailbox.take(9, 10));
    }
}
