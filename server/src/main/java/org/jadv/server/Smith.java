package org.jadv.server;

import java.util.List;
import java.util.Map;

import static org.jadv.server.Conditions.*;

/** Conditional actions shared by the smith's menu and the final eligibility check. */
final class Smith {
    /** Immutable reference rules. */
    private final Conditions rules;
    /** Actions in display order. */
    private final List<Action> actions;

    /** @param extra custom prerequisites by operation */
    Smith(Map<String,Rule> extra) {
        rules = new Conditions(Map.of());
        actions = List.of(action("talk", "Gespräch", Grade.NEUTRAL, extra),
                action("special", "Besondere Waren", Grade.FRIENDLY_II, extra),
                action("discount", "Rabatt", Grade.FRIENDLY_III, extra));
    }

    /** @param code stable operation
     * @param title public label
     * @param minimum lowest eligible relationship
     * @param extra optional content rules
     * @return independent action contract */
    private Action action(String code, String title, Grade minimum, Map<String,Rule> extra) {
        Rule threshold = new Leaf(c -> status(c.relationship(Role.SELF,Role.ACTOR).compareTo(minimum) >= 0));
        if (extra.containsKey(code)) threshold = new Group(Logic.ALL, 0, List.of(threshold,extra.get(code)));
        return new Action(code, title, threshold, "");
    }

    /** @param context preview input
     * @return offers for this visitor only */
    List<Offer> menu(Context context) { return rules.preview(actions, context); }

    /** @param code selected action
     * @param current fresh context inside the action boundary
     * @return whether the server may proceed */
    boolean permits(String code, Context current) {
        return actions.stream().filter(action -> action.code().equals(code))
                .anyMatch(action -> rules.evaluate(action.rule(), current) == Status.PASSED);
    }
}
