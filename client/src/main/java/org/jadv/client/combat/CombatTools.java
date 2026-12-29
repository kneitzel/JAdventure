package org.jadv.client.combat;

import com.google.protobuf.Struct;
import java.util.List;
import java.util.UUID;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.jadv.protocol.extension.Wizard.data;

/** Connect one character's confirmed combat state to the two independent tool tabs. */
public final class CombatTools {
    /** Server authority for the current character only. */
    private final AccountSession session;
    /** Prepared rank, filters and quick slot for this admission. */
    private final SkillPanel skills;

    /** @return the active skills form for this visit */
    public ToolForm getSkills() { return skills; }

    /** Private events and personally observed poses. */
    private final BattlePanel battle = new BattlePanel();

    /** @return the active battle form for this visit */
    public ToolForm getBattle() { return battle; }

    /** Input owner for the latest live projection. */
    private Actions actions;
    /** Explicit terrain aim in world coordinates. */
    private Point ground;
    /** Last selected actor before the latest projection. */
    private Actor previous;
    /** Require deliberate reselection after withdrawal instead of silently healing self. */
    private boolean lost;
    /** Whether a pointer gesture owns its original target. */
    private boolean pressed;
    /** Selection at pointer press, possibly empty. */
    private Actor original;
    /** Last network feedback already presented. */
    private String reported = "";

    /** Bind input to one visit without issuing requests from the constructor.
     * @param session authenticated connection
     */
    public CombatTools(AccountSession session) {
        this.session = session;
        skills = new SkillPanel(this::cast, this::message);
    }

    /** Poll visible tools and keep the bound rank current when its tab is hidden.
     * @param desk current layout
     * @param owner active input controller
     * @param now monotonic render time in nanoseconds
     * @return whether the overlay needs repainting
     */
    public boolean update(Tools desk, Actions owner, long now) {
        actions = owner;
        var selected = owner.targets().target();
        if (selected != null) lost = false;
        else if (previous != null) lost = true;
        previous = selected;
        boolean events = desk.active(EVENTS);
        boolean ranks = desk.active(SKILLS) || skills.bound();
        session.pollCombat(now, selected, events, ranks);
        var play = session.world();
        boolean changed = battle.update(events ? session.battle() : null, selected,
                play == null ? List.of() : play.frame().actors());
        changed |= skills.update(ranks ? session.skills() : null);
        var status = session.combatStatus();
        if (!status.equals(reported)) {
            reported = status;
            if (!status.isEmpty()) message(status);
            changed = true;
        }
        return changed;
    }

    /** Discard transient permissions, including ground aim after a view repair. */
    public void withdraw() {
        cancel();
        lost |= previous != null;
        actions = null;
        previous = null;
        ground = null;
        reported = "";
        skills.update(null);
        battle.update(null, null, List.of());
    }

    /** Capture selection for an activation or drag, without issuing an order. */
    public void press() {
        pressed = true;
        original = actions.targets().target();
    }

    /** Finish a click or skill assignment over its original tab.
     * @param body current body
     * @param x design column
     * @param y design row
     */
    public void release(Box body, int x, int y) {
        if (pressed) skills.release(body, x, y);
        cancel();
    }

    /** Discard a pending pointer activation, preserving the bound rank. */
    public void cancel() {
        pressed = false;
        original = null;
        skills.cancel();
    }

    /** Choose a stationary effect centre without initiating movement.
     * @param aim ground under the pointer
     */
    public void aim(Point aim) {
        ground = aim;
        message("Bodenziel " + Math.round(aim.x()) + " / " + Math.round(aim.y()));
    }

    /** Activate the bound rank from the world, once per physical key press. */
    public void quick() {
        if (!skills.bound()) message("Erst unter Fähigkeiten einen Rang auf 5 legen.");
        else skills.quick();
    }

    /** Build the immutable server selection without deriving costs or damage from a clip.
     * @param selection exact rank and source or trained technique
     */
    private void cast(String selection) {
        if (actions == null) return;
        var targets = actions.targets();
        var selected = targets.target();
        if (lost && selected == null || pressed && (original == null ? selected != null : !original.sameObservation(selected))) {
            message("Ziel erneut wählen. S wählt die eigene Figur.");
            return;
        }
        if (session.casting()) {
            message("Fähigkeit wird noch bestätigt.");
            return;
        }
        Struct intent = data("action", "cast", "request", UUID.randomUUID().toString(), "selection", selection,
                "target", Long.toString(targets.attack()), "ally", selected == null ? "" : selected.name(),
                "extra", skills.extra());
        if (ground != null) intent = intent.toBuilder()
                .putAllFields(data("x", ground.x(), "y", ground.y()).getFieldsMap()).build();
        if (session.cast(intent, selected)) {
            if (targets.attack() > 0 && selected.attitude() > 0) actions.friendlyCast();
            reported = "";
            message("Fähigkeit angefordert.");
        } else message("Fähigkeit nicht gesendet. Auswahl und Verbindung prüfen.");
    }

    /** Keep local refusals visible even when the skill tab is closed.
     * @param text local feedback
     */
    private void message(String text) {
        if (actions != null) actions.message(text);
    }

    /** Input operations permitted from the combat tools. */
    public interface Actions {
        /** @return confirmed targeting controls for this visit */
        TargetPanel targets();
        /** Preserve a friendly target after a cast. */
        void friendlyCast();
        /** @param text local input feedback */
        void message(String text);
    }
}
