package org.jadv.client;

import org.jadv.protocol.Actor;

/** The display never extrapolates beyond a pair of released positions. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
final class Motion {
    /** Bound interpolation to one or two simulation steps.
     * @param steps elapsed simulation steps
     * @return bounded display delay in seconds */
    static double interval(long steps) { return Math.clamp(steps,1,2)/20.0; }

    /** Stop the animation at the last confirmed endpoint.
     * @param age time since delivery in seconds
     * @param interval measured interpolation interval
     * @return progress between the two known endpoints */
    static double fraction(double age,double interval) { return Math.clamp(age/interval,0,1); }

    /** Never run a pose ahead of a confirmed stop or through a restart.
     * @param prior previous approved animation
     * @param current latest approved animation
     * @param progress interpolation within that interval
     * @return confirmed phase in seconds */
    static double phase(Actor prior,Actor current,double progress) {
        if (!prior.action().equals(current.action()) || current.elapsed()<prior.elapsed()) return current.elapsed();
        return prior.elapsed()+(current.elapsed()-prior.elapsed())*Math.clamp(progress,0,1);
    }

    /** Detect a position correction too large to interpolate.
     * @param prior previously released position
     * @param current new observation
     * @return whether the gap exceeds the normal interpolation distance */
    static boolean jump(Actor prior,Actor current) {
        return Math.hypot(prior.x()-current.x(),prior.y()-current.y())>2;
    }
}
