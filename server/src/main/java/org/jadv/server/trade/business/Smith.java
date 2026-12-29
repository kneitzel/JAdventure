package org.jadv.server.trade.business;

import de.jadventure.world.simulation.Events;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.server.content.model.Conditions;

import static org.jadv.server.content.model.Conditions.*;

/** Conditional actions shared by the smith's menu and the final eligibility check. */
public final class Smith implements Events.Behavior,Events.Condition,Events.Encounter {
    @Override public Events.Result evaluate(Events.ConditionContext context) {
        return context.grade()>=context.threshold()?Events.Result.PASSED:Events.Result.FAILED;
    }

    @Override public Events.Switch onEncounter(Events.EncounterContext context,Events.Event event) {
        return new Events.Switch("greatsword",context.phase()+1);
    }

    @Override public List<Events.Reaction> onEvent(Events.NpcContext context,Events.Event event) {
        if (event.signal() instanceof Events.Requested request)
            return List.of(new Events.Reaction(0,new Events.Proposal(Set.of(Events.Area.INTERACTION),
                    new Events.Serve(request.visitor()))));
        if (event.signal() instanceof Events.Attacked hit) {
            var help=new Events.Reaction(0,new Events.Proposal(Set.of(Events.Area.SPEECH),new Events.Help(hit.attacker())));
            if (!hit.encounter().alive() || hit.encounter().phase()>0) return List.of(help);
            var weapon=onEncounter(hit.encounter(),event);
            return List.of(new Events.Reaction(0,new Events.Proposal(Set.of(Events.Area.COMBAT,Events.Area.INTERACTION),weapon)),help);
        }
        if (event.signal() instanceof Events.Armed)
            return List.of(new Events.Reaction(20,new Events.Proposal(Set.of(),new Events.Alarm("watch",true))));
        return List.of();
    }

    /** Immutable reference rules. */
    private final Conditions rules;
    /** Actions in display order. */
    private final List<Action> actions;

    /** @param extra custom prerequisites by operation */
    public Smith(Map<String,Rule> extra) {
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
    public List<Offer> menu(Context context) { return rules.preview(actions, context); }

    /** @param code selected action
     * @param current fresh context inside the action boundary
     * @return whether the server may proceed */
    public boolean permits(String code, Context current) {
        return actions.stream().filter(action -> action.code().equals(code))
                .anyMatch(action -> rules.evaluate(action.rule(), current) == Status.PASSED);
    }
}
