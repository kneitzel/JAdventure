package org.jadv.client;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Actor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Observer-local attack and focus. */
@Tag("JADV-88")
final class TargetsTest {
    /** Created by JUnit. */
    TargetsTest() {}

    /** @param key alias
     * @param name displayed name
     * @param relation attitude to observer
     * @return one overlap */
    private Actor actor(long key,String name,int relation) {
        return new Actor(name,2,2,0,"idle",0,Set.of(),null,key,relation);
    }

    /** Friendly protection, cycling and invalidation even across missed frames. */
    @Test void visible() {
        var t=new Targets("Ana");
        var first=actor(3,"Wolf",-1);
        t.update(List.of(actor(0,"Ana",0),actor(0,"Fern",-1),first,actor(4,"Bär",-2),actor(5,"Helfer",1)));
        t.select("Fern");
        assertEquals("",t.selected());
        t.cycle(false);
        assertEquals(3,t.attack());
        t.pin();
        t.cycle(true);
        assertEquals(4,t.attack());
        t.select("Helfer");
        assertEquals(0,t.attack());
        t.protect=false;
        assertEquals(5,t.attack());
        t.recall();
        t.inspect("Wolf");
        t.update(List.of(actor(13,"Wolf",-1)));
        assertNull(t.refresh(first));
        t.recall();
        assertEquals(0,t.attack());
        assertFalse(t.status().contains("Wolf"));
        t.select("Wolf");
        t.update(List.of());
        assertEquals(0,t.attack());
        var layout=ToolLayout.GAME;
        assertNotEquals(layout.file(UUID.randomUUID()),layout.file(UUID.randomUUID()));
    }

    /** Only validated, distinct server addresses survive a history rewrite. */
    @org.junit.jupiter.api.Test void serverHistory() {
        var url="ws://127.0.0.1:8080";
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(url),Login.recent(
                java.util.List.of("invalid","wss://user:secret@example.invalid"," "+url,url,"ws://example.invalid")));
    }

    /** A lost reply leaves only private, read-only receipt requests for a replacement screen. */
    @Test void bookingRecovery() {
        var checks=new BookingChecks();
        checks.track(org.jadv.protocol.Wizard.data("action","market","mode","confirm","key","cart"));
        checks.track(org.jadv.protocol.Wizard.data("action","workshop","mode","finish","key","smith","unit",4));
        checks.track(checks.job);
        checks.track(org.jadv.protocol.Wizard.data("action","workshop","mode","menu"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.cart,"mode"));
        assertEquals("cart",org.jadv.protocol.Wizard.text(checks.cart,"key"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.job,"mode"));
        assertEquals(4,org.jadv.protocol.Wizard.index(checks.job,"unit"));
        checks.track(org.jadv.protocol.Wizard.data("action","occupation","mode","gather","key","mine"));
        assertEquals("mine",org.jadv.protocol.Wizard.text(checks.job,"key"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.job,"mode"));
        assertNull(new BookingChecks().job);
    }

    /** Two namesakes remain individually selectable. Neither a replacement nor
     * a borrowed appearance inherits the previous selection or focus. */
    @Test @Tag("JADV-149") void namesakes() {
        var targets=new Targets("Ana");
        var a=actor(1,"Wache",-1);
        var b=actor(2,"Wache",-1);
        targets.update(List.of(a,b));
        targets.select("Wache");
        assertEquals(0,targets.attack());
        targets.select(b.key());
        targets.pin();
        assertEquals(2,targets.attack());
        targets.cycle(false);
        assertEquals(1,targets.attack());
        targets.recall();
        assertEquals(2,targets.attack());
        targets.update(List.of(a,actor(3,"Wache",-1)));
        assertEquals(0,targets.attack());
        targets.recall();
        assertEquals("",targets.key());
        var shared=new Actor("Wache",2,2,0,"idle",0,Set.of(),null,0,0,4);
        targets.update(List.of(shared));
        assertNull(targets.actor(shared.key()));
        assertNull(targets.actor("Wache"));
    }
}
