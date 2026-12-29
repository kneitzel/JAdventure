package org.jadv.client.career;

import java.util.function.Consumer;
import org.jadv.client.session.CareerView;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.client.workspace.tools.ToolForm;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.model.Vocation;

import static org.jadv.client.workspace.tools.Tools.Tool.CAREER;

/** Keep the career form and its private details bound to one visit. */
public final class CareerTools {
    /** Connection for this account application. */
    private final AccountSession session;
    /** Read and confirm the current visit's class decisions. */
    private final CareerPanel panel;

    /** @return the active panel form for this visit */
    public ToolForm getPanel() { return panel; }

    /** @return currently selected career path and attribute */
    public CareerView.Selection choice() { return panel.choice(); }

    /** Active input owner, null when the view is withdrawn. */
    private Consumer<String> actions;

    /** Attach a personal class form after admission.
     * @param session authenticated client
     * @param vocation fixed class
     */
    public CareerTools(AccountSession session, Vocation vocation) {
        this.session = session;
        panel = new CareerPanel(vocation, this::submit);
    }

    /** Read development only while the corresponding tool is visible.
     * @param desk current layout
     * @param owner input authority for this release
     * @param now monotonic render time
     * @return whether the overlay needs repainting
     */
    public boolean update(Tools desk, Consumer<String> owner, long now) {
        actions = owner;
        if (!desk.active(CAREER)) return false;
        session.pollCareer(panel.choice(), now);
        var status = session.careerStatus();
        return panel.update(session.career(panel.choice()), session.practice(),
                AccountConnection.nearbyTrainer(session.world()) != null, session.careerMutation(), status);
    }

    /** Do not retain permissions or trainer controls during a release repair. */
    public void withdraw() {
        panel.update(null, null, false, false, "");
        actions = null;
    }

    /** Commit one choice and show local refusals if the server would not see the original preview.
     * @param command last painted choice
     */
    private void submit(CareerView.Command command) {
        if (actions == null) return;
        if (!session.career(command)) {
            actions.accept("Entwicklung wird geprüft. Wahl erneut bestätigen.");
            return;
        }
        panel.update(null, null, false, true, "");
    }
}
