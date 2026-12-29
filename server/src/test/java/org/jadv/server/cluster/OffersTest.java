package org.jadv.server.cluster;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Cross-check each capacity independently of the SQL election. */
@Tag("JADV-154")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class OffersTest {
    /** One additional resident needs no public seat. A slow, nearly empty host still loses. */
    @Test void bottleneck() {
        var route="drachenwiese/first";
        long ceiling=128L*1024*1024;
        var slow=new Registry.Load(1,0,100,.10,20_000_000,4);
        var fast=new Registry.Load(4,2,100,.10,8_000_000,0);
        double fastPeak=Offers.peak(route,fast,ceiling,10,0);
        assertEquals(.6,fastPeak);
        assertEquals(.88,Offers.peak(route,slow,ceiling,10,0),1e-10);
        assertEquals(.7,Offers.peak("drachenwiese",fast,ceiling,10,0));
        assertEquals(1,Offers.peak(route,fast,ceiling,6,0));
        assertTrue(Offers.peak("grenzland",fast,ceiling,6,0)>1);
        assertTrue(Offers.peak(route,slow,ceiling,10,15_000_000)>1);
        assertTrue(Offers.peak(route,fast,ceiling/4,10,0)>1);
        assertTrue(Offers.peak(route,new Registry.Load(0,0,0,.98,0,0),ceiling,10,0)>1);
        assertTrue(Offers.peak(route,new Registry.Load(0,0,0,-1,0,0),ceiling,10,0)>1);
        assertTrue(Offers.peak(route,new Registry.Load(0,0,0,Double.NaN,0,0),ceiling,10,0)>1);
    }

    /** Compare canonical UUID strings even across the sign boundary. */
    @Test void ties() {
        var a=new UUID(0,1);
        var b=new UUID(-1,1);
        var boot=UUID.randomUUID();
        var first=new Offers.Rank(a,boot,1,.6);
        assertTrue(first.compareTo(new Offers.Rank(b,boot,1,.6))<0);
        assertTrue(first.compareTo(new Offers.Rank(b,boot,0,.6))>0);
        assertTrue(first.compareTo(new Offers.Rank(b,boot,0,.61))<0);
    }
}
