package org.jadv.server.simulation;

import de.jadventure.world.movement.Timings;
import de.jadventure.world.simulation.model.TurnPhase;
import java.util.EnumMap;

/** One bounded window per stage and activation. Read by operators under exclusive lifecycle coordination. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class TurnMetrics {
    /** Stages without work do not need a measurement window. */
    private final EnumMap<TurnPhase,Timings> costs=new EnumMap<>(TurnPhase.class);
    /** Most recent phase, absent between turns. */
    private TurnPhase current;
    /** Monotonic time at stage entry. */
    private long began;

    /**
     * Record the previous phase and start the next. Discard only the unfinished phase on restart.
     * @param phase next stage
     */
    public void start(TurnPhase phase) {
        long now=System.nanoTime();
        if (phase!=TurnPhase.INPUT) record(now);
        current=phase;
        began=now;
    }

    /**
     * Save the elapsed interval without ever recording an artificial zero for a skipped stage.
     * @param end monotonic end of current stage
     */
    private void record(long end) {
        if (current!=null) costs.computeIfAbsent(current,key->new Timings()).record(end-began);
    }

    /** Include skill and timer processing in the final stage. */
    void finish() {
        record(System.nanoTime());
        current=null;
    }

    /**
     * Report measured phases in simulation order.
     * @return aggregate phase timing by name
     */
    String report() {
        var result=new StringBuilder();
        costs.forEach((phase,cost)->result.append(cost.report(switch (phase) {
            case INPUT -> "Eingabe";
            case DEADLINES -> "Fristen";
            case INTENTIONS -> "Absichten";
            case MOTION -> "Bewegung";
            case EFFECTS -> "Wirkung";
            case COMPLETION -> "Abschluss";
        })));
        return result.toString();
    }
}
