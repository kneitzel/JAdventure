package org.jadv.client.exploration;

import org.jadv.protocol.message.Actor;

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

    /**
     * Follow the shortest turn between two confirmed poses. Only the position,
     * heading and continuous animation phase can come from the earlier release.
     * @param prior pose from the preceding release of this observation
     * @param current current approved observation
     * @param progress fraction of the interval already displayed
     * @return display pose with the current permissions, action and destination
     */
    static Actor between(Actor prior, Actor current, double progress) {
        if (progress >= 1 || prior == current) return current;
        double turn = Math.IEEEremainder(current.heading() - prior.heading(), 360);
        return new Actor(current.name(), prior.x() + (current.x() - prior.x()) * progress,
                prior.y() + (current.y() - prior.y()) * progress, prior.heading() + turn * progress,
                current.action(), phase(prior, current, progress), current.equipped(), current.target(),
                current.reference(), current.attitude(), current.observation(), current.form(), current.vocation(), current.slots(),
                current.gearGrades(),current.animal(),current.inspection(),current.correctionEpoch(),current.recovery(),
                current.serviceRole(),current.questHint(),current.questSupplier());
    }

    /** Detect a confirmed discontinuity or a gap too large to interpolate.
     * @param prior previously released position
     * @param current new observation
     * @return whether the latest confirmed position must be shown immediately */
    static boolean jump(Actor prior,Actor current) {
        return prior.correctionEpoch()!=current.correctionEpoch() || Math.hypot(prior.x()-current.x(),prior.y()-current.y())>2;
    }
}
