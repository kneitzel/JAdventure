package org.jadv.client.render.quality;

import com.jme3.renderer.Caps;
import com.jme3.renderer.Renderer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** Poll a fixed frame-query pool without blocking or nesting profiling tasks. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class GpuFrames {
    /** Match a small queue of in-flight frames without allocating more tasks under load. */
    private static final int LIMIT = 6;
    /** Existing render context, owner of the profiling tasks. */
    private final Renderer renderer;
    /** Allocation belongs to this context and lives until its destruction. */
    private int[] ids;
    /** Issue timestamps of active or unread tasks. */
    private final long[] issued = new long[LIMIT];
    /** Epochs identify valid measurement stretches across focus or view changes. */
    private final long[] generations = new long[LIMIT];
    /** Unread task slots. */
    private final boolean[] waiting = new boolean[LIMIT];
    /** Currently measuring slot or -1 outside the renderer. */
    private int active = -1;
    /** Invalidate pending results without reusing unavailable tasks. */
    private long generation;

    /** Exclude timing interrupted by a view or focus transition. */
    public void reset() { generation++; }

    /** Nonblocking collection and start before the renderer is called.
     * @param now monotonic clock at render submission
     * @param samples current interval collector
     * @return whether the timing clock remained continuous
     */
    public boolean start(long now, GraphicsSamples samples) {
        if (!renderer.getCaps().contains(Caps.GpuTimerQuery)) return true;
        if (ids == null) ids = renderer.generateProfilingTasks(LIMIT);
        boolean continuous = !renderer.isGpuTimingDisjoint();
        if (!continuous) {
            reset();
            samples.reset();
        }
        for (int i = 0; i < LIMIT; i++) {
            if (!waiting[i] || !renderer.isTaskResultAvailable(ids[i])) continue;
            if (generations[i] == generation) samples.gpu(issued[i], renderer.getProfilingTime(ids[i]));
            waiting[i] = false;
        }
        if (renderer.isGpuTimingDisjoint()) {
            reset();
            samples.reset();
            return false;
        }
        for (int i = 0; i < LIMIT; i++) {
            if (waiting[i]) continue;
            active = i;
            issued[i] = now;
            generations[i] = generation;
            renderer.startProfiling(ids[i]);
            break;
        }
        return continuous;
    }

    /** Finish before presenting or enforcing the configured frame limit. */
    public void end() {
        if (active < 0) return;
        renderer.stopProfiling();
        waiting[active] = true;
        active = -1;
    }
}
