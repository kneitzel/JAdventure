package org.jadv.client.social;

import com.google.protobuf.Struct;
import java.awt.Graphics2D;
import java.util.Objects;
import java.util.function.Consumer;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.workspace.tools.ToolPaint.*;
import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.jadv.protocol.extension.Wizard.*;

/** One visit's group and chat tools share an ordered channel and use the common native editor. */
public final class SocialTools {
    /** Current owner of these drafts and of the received history. */
    private final AccountSession session;
    /** Membership controls and current grants. */
    @lombok.Getter
    private final GroupPanel group;
    /** Local draft and received messages. */
    @lombok.Getter
    private final ChatPanel chat;
    /** Keep receiving live traffic after the first opening, even behind another tab. */
    private boolean listening;
    /** A receiver handover suppresses old controls until the render thread has applied the reply. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private boolean replacing;
    /** Last displayed authority, never a source of restored rights. */
    private Struct displayed;
    /** Latest response status already reported. */
    private String previous = "";
    /** Earliest display time of the next acknowledgement in a burst, in monotonic nanoseconds. */
    private long nextResult;
    /** Local feedback to show once on the next display. */
    private String feedback = "";
    /** Context-derived name until edited or no longer observed. */
    private Actor suggested;
    /** Current dragon pose, never carried across an observation gap. */
    private Actor dragon;

    /** Bind drafts to this workspace.
     * @param session authenticated user
     */
    public SocialTools(AccountSession session) {
        this.session = session;
        group = new GroupPanel(this::send, text -> feedback = text);
        chat = new ChatPanel(this::send, text -> feedback = text);
    }

    /** Recognise an independent social tool.
     * @param tool active body or null
     * @return whether the body has its own form controls
     */
    public static boolean handles(Tool tool) { return tool == CHAT || tool == GROUP; }

    /** Admit a command only from the same authority that presented it.
     * @param intent single explicit action
     * @return whether the order entered the local queue
     */
    private boolean send(Struct intent) {
        String action = text(intent, "action");
        Actor observed = null;
        if ("symbol".equals(action)) {
            if (dragon == null) return false;
            observed = dragon;
        } else if (suggested != null && group.preview(suggested.name())
                && ("invite".equals(action) || "request".equals(action))) observed = suggested;
        if (displayed != null && displayed.equals(session.group()) && session.social(intent, observed)) return true;
        feedback = "Nicht gesendet. Freigabe und Warteschlange prüfen.";
        return false;
    }

    /** Reconcile pending chat and the current group, including hidden tabs.
     * @param desk current layout
     * @param actions current feedback channel
     * @param now monotonic display time
     * @return whether to repaint
     */
    public boolean update(Tools desk, Consumer<String> actions, long now) {
        listening |= desk.active(GROUP) || desk.active(CHAT);
        if (!listening) return false;
        session.pollSocial(now);
        var state = session.group();
        boolean changed = !Objects.equals(displayed, state);
        boolean handover = state == null && session.replacingGroup();
        var view = session.world();
        if (suggested != null && !group.preview(suggested.name())) suggested = null;
        if (suggested != null && (view == null
                || view.frame().actors().stream().noneMatch(suggested::sameObservation))) {
            retire();
            changed = true;
        }
        Actor visible = state == null || view == null ? null : view.frame().actors().stream()
                .filter(a -> Game.ACCOUNT_DRAGON.equals(a.name())).findFirst().orElse(null);
        // Only a new reply can authorise a new observation, even if the public name is unchanged.
        if (state == displayed && visible != null && !visible.sameObservation(dragon)) visible = null;
        boolean controlsChanged = replacing || state != displayed || (visible == null) != (dragon == null);
        changed |= !Objects.equals(visible, dragon);
        dragon = visible;
        displayed = state;
        replacing = handover;
        if (controlsChanged && !handover) {
            var controls = state == null || dragon != null ? state : state.toBuilder().removeFields("symbol").build();
            changed |= group.update(controls);
        }
        if (!handover) changed |= chat.update(state);
        changed |= chat.history(session.messages());
        if (state == null && !handover) chat.blur();
        String status = session.socialStatus();
        if (feedback.isEmpty() && (nextResult == 0 || now - nextResult >= 0)) {
            feedback = session.socialResult();
            if (!feedback.isEmpty()) nextResult = now + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(1500);
            else if (!previous.equals(status)) feedback = status;
            previous = status;
        }
        if (!feedback.isEmpty()) {
            actions.accept(feedback);
            feedback = "";
            changed = true;
        }
        return changed;
    }

    /** Discard an address copied from a target that is no longer available. */
    private void retire() {
        if (suggested != null) group.retire(suggested.name());
        suggested = null;
    }

    /** Remove displayed rights and editor focus immediately on loss of the personal view. */
    public void withdraw() {
        retire();
        displayed = null;
        replacing = false;
        dragon = null;
        nextResult = 0;
        feedback = previous = "";
        group.update(null);
        chat.update(null);
        chat.history(java.util.List.of());
    }

    /** Preselect a personal observation, leaving the invitation to explicit confirmation.
     * @param observed personally released player
     */
    public void suggest(Actor observed) {
        suggested = observed;
        group.suggest(observed.name());
    }

    /** Send an intentional location independently of any terrain observation.
     * @param point absolute ground position
     */
    public void pin(Point point) {
        if (!send(data("action", "pin", "label", group.pin(), "x", point.x(), "y", point.y())))
            feedback = "Hinweis nicht gesendet. Gruppe prüfen.";
    }

    /** Draw ephemeral markers without writing to exploration memory.
     * @param g absolute design graphics clipped to the world
     * @param camera current projection
     */
    public void markers(Graphics2D g, CameraRig camera) {
        if (displayed == null || !displayed.equals(session.group())) return;
        for (var pin : rows(displayed, "pins")) {
            var point = camera.screen(number(pin, "x"), number(pin, "y"), 0);
            int x = (int) point.x(), y = (int) point.y();
            g.setColor(GOLD);
            g.drawOval(x - 9, y - 5, 18, 10);
            label(g, text(pin, "label") + " · " + text(pin, "name"), x + 12, y + 5, 13, GOLD);
        }
        if (dragon != null && !text(displayed, "symbol").isEmpty()) {
            var point = camera.screen(dragon.x(), dragon.y(), 2);
            int x = (int) point.x(), y = (int) point.y();
            g.setColor(GOLD);
            g.fillPolygon(new int[]{x, x + 16, x, x - 16}, new int[]{y - 16, y, y + 16, y}, 4);
            label(g, text(displayed, "symbol"), x - 4, y + 5, 14, DARK);
        }
    }
}
