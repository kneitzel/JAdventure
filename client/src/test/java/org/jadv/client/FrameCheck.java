package org.jadv.client;

import com.jme3.app.state.AbstractAppState;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Run desktop test operations on the render thread, one per fully painted frame. */
abstract class FrameCheck extends AbstractAppState {
    /** One read or action per complete frame. */
    private final java.util.Queue<FutureTask<?>> work = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** {@inheritDoc} */
    @Override public void postRender() {
        var task = work.poll();
        if (task != null) task.run();
    }

    /** Confine access to the game thread after it has painted the frame.
     * @param <T> immutable result
     * @param action inspection or input
     * @return result from the displayed scene
     * @throws Exception on render failure or timeout
     */
    final <T> T rendered(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        work.add(task);
        return task.get(20, TimeUnit.SECONDS);
    }
}
