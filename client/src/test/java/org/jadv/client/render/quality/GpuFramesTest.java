package org.jadv.client.render.quality;

import com.jme3.renderer.Caps;
import com.jme3.renderer.Renderer;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Functional query control with a deterministic substitute for the renderer. */
@Tag("JADV-51")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GpuFramesTest {
    /** Use bounded query storage and retain no data from invalidated frames. */
    @Test void boundedAvailability() {
        var driver = new Driver();
        var gpu = new GpuFrames(driver.renderer());
        var samples = new GraphicsSamples();
        samples.render(1, 0, 0);
        for (int i = 0; i < 10; i++) {
            assertTrue(gpu.start(2 + i, samples));
            gpu.end();
        }
        assertEquals(6, driver.starts);
        assertEquals(6, driver.ends);
        assertEquals(0, driver.reads);

        gpu.reset();
        driver.available = true;
        assertTrue(gpu.start(12, samples));
        gpu.end();
        assertEquals(7, driver.starts);
        assertEquals(0, driver.reads);
        assertTrue(gpu.start(13, samples));
        gpu.end();
        assertEquals(1, driver.reads);
        driver.disjoint = true;
        assertFalse(gpu.start(14, samples));
        gpu.end();
        assertEquals(1, driver.reads);
    }

    /** A context without timer support performs no time query. */
    @Test void unsupported() {
        var driver = new Driver();
        driver.supported = false;
        var gpu = new GpuFrames(driver.renderer());
        assertTrue(gpu.start(1, new GraphicsSamples()));
        gpu.end();
        assertEquals(0, driver.starts);
        assertEquals(0, driver.ends);
        assertEquals(0, driver.reads);
    }

    /** Test renderer only exposes timing operations. */
    private static final class Driver {
        /** Whether the renderer advertises a usable GPU timer. */
        boolean supported = true;
        /** Whether the prior tasks may be read. */
        boolean available;
        /** A pending clock failure. */
        boolean disjoint;
        /** Number of native start calls. */
        int starts;
        /** Number of native end calls. */
        int ends;
        /** Number of completed results consumed. */
        int reads;

        /** Create a renderer that detects unavailable reads and excessive allocations.
         * @return deterministic renderer substitute
         */
        Renderer renderer() {
            return Renderer.class.cast(Proxy.newProxyInstance(Renderer.class.getClassLoader(),
                    new Class<?>[]{Renderer.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getCaps" -> supported ? EnumSet.of(Caps.GpuTimerQuery) : EnumSet.noneOf(Caps.class);
                        case "generateProfilingTasks" -> {
                            assertEquals(6, args[0]);
                            yield new int[]{1, 2, 3, 4, 5, 6};
                        }
                        case "isTaskResultAvailable" -> available;
                        case "isGpuTimingDisjoint" -> {
                            boolean interrupted = disjoint;
                            disjoint = false;
                            yield interrupted;
                        }
                        case "getProfilingTime" -> {
                            assertTrue(available);
                            reads++;
                            yield 4_000_000L;
                        }
                        case "startProfiling" -> { starts++; yield null; }
                        case "stopProfiling" -> { ends++; yield null; }
                        default -> throw new AssertionError(method);
                    }));
        }
    }
}
