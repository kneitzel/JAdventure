package de.jadventure.application.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/**
 * Provide ordered trainer objectives for each registered direction.
 *
 * <p>Each step combines an action with a delay in server simulation steps. The list expresses the isolated practice
 * task, including exercises whose intervals differ from ordinary one-step objectives. {@link CareerService} owns
 * admission, matching the submitted action and recording successful training.</p>
 */
final class TrainingCourse {
    /** A guardian's consecutive dedicated timed defense steps. */
    private static final int DEFENSE_STEPS = 10;
    /** The exercise catalogue uses the stable specialization IDs. */
    private static final Map<String, List<Step>> COURSES = Map.ofEntries(
            Map.entry("defender", defender()),
            Map.entry("berserker", steps(Action.STRIKE, Action.BIND, Action.STRIKE)),
            Map.entry("arms", steps(Action.BLOCK, Action.STRIKE, Action.STRIKE)),
            Map.entry("fire", steps(Action.AIM, Action.FOCUS, Action.STRIKE)),
            Map.entry("frost", steps(Action.FOCUS, Action.BLOCK, Action.FOCUS)),
            Map.entry("arcane", List.of(new Step(Action.WAIT, 0, "caster"), new Step(Action.INTERRUPT, 20, "caster"))),
            Map.entry("renewal", steps(Action.AID, Action.FOCUS, Action.AID)),
            Map.entry("protection", steps(Action.AID, Action.BLOCK, Action.BLOCK)),
            Map.entry("devotion", steps(Action.FOCUS, Action.AID, Action.BIND)),
            Map.entry("assassin", steps(Action.WAIT, Action.AIM, Action.STRIKE)),
            Map.entry("duelist", steps(Action.STRIKE, Action.BLOCK, Action.STRIKE)),
            Map.entry("ranger", steps(Action.AIM, Action.STRIKE, Action.AIM)),
            Map.entry("guardian", steps(Action.BIND, Action.BLOCK, Action.AID)),
            Map.entry("light", steps(Action.AID, Action.BLOCK, Action.AID)),
            Map.entry("vindicator", steps(Action.STRIKE, Action.FOCUS, Action.AID)));

    /** Read objectives from the shared immutable course definitions. */
    private TrainingCourse() { }

    /**
     * Resolve the server-defined steps for a course the trainee is allowed to enroll in.
     * @param direction registered direction of the selected profession
     * @return immutable steps of that course
     */
    static List<Step> steps(String direction) {
        return COURSES.get(direction);
    }

    /**
     * Construct an exercise with one action per successive server step.
     * @param actions actions expected from the trainee
     * @return immutable ordered objectives
     */
    private static List<Step> steps(Action... actions) {
        return java.util.Arrays.stream(actions).map(action -> new Step(action, 1, switch (action) {
            case BIND, BLOCK -> "guard";
            case AID -> "patient";
            case AIM, STRIKE -> "opponent";
            case FOCUS, WAIT, INTERRUPT -> "focus";
        })).toList();
    }

    /** @return an exercise with two binds and ten paced protection steps */
    private static List<Step> defender() {
        var objectives = new ArrayList<>(List.of(new Step(Action.BIND, 1, "first-guard"),
                new Step(Action.BIND, 1, "second-guard")));
        for (int step = 0; step < DEFENSE_STEPS; step++) {
            objectives.add(new Step(Action.BLOCK, 20, step % 2 == 0 ? "first-guard" : "second-guard"));
        }
        return List.copyOf(objectives);
    }

    /**
     * Instantiate the course's exact target and next interaction from the preceding confirmed action.
     * @param challenge private original challenge identity
     * @param direction exact course ID
     * @param index ordinal of the current objective
     * @param step current step at which the objective is opened
     * @return one private cue for the next trainee response
     */
    static CareerService.Cue cue(UUID challenge, String direction, int index, long step) {
        var objective = steps(direction).get(index);
        String scope = challenge + "/" + direction;
        UUID target = UUID.nameUUIDFromBytes((scope + "/" + objective.role()).getBytes(StandardCharsets.UTF_8));
        UUID interaction = UUID.nameUUIDFromBytes((scope + "/interaction/" + index).getBytes(StandardCharsets.UTF_8));
        boolean casting = objective.action() == Action.INTERRUPT;
        long due = index == 0 ? step : Math.addExact(step, objective.delay());
        String phase = switch (objective.action()) {
            case INTERRUPT -> "CASTING";
            case BLOCK -> "INCOMING_STRIKE";
            case AID -> "NEEDS_HEALING";
            default -> "READY";
        };
        return new CareerService.Cue(interaction, target, direction + "/" + objective.role(), phase,
                casting ? step : due, due, casting ? Math.addExact(step, 60) : Long.MAX_VALUE);
    }

    /** The actions accepted on the trainer's isolated exercise apparatus. */
    enum Action {
        /** Bind the training target. */
        BIND,
        /** Protect the training target. */
        BLOCK,
        /** Hit the training target. */
        STRIKE,
        /** Prepare a shot against the training target. */
        AIM,
        /** Focus on the training target. */
        FOCUS,
        /** Wait for a signal from the training target. */
        WAIT,
        /** Stop the signaled exercise cast. */
        INTERRUPT,
        /** Aid the exercise target. */
        AID
    }

    /**
     * One server-ordered objective and its interval on the existing combat clock.
     * @param action required action
     * @param delay steps after the previous accepted action
     * @param role isolated original target used by this objective
     */
    record Step(Action action, int delay, String role) { }
}
