package org.jadv.client;

import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.Vocation;

import static org.jadv.client.Tools.Tool.CAREER;

/** Keep the career form and its private details bound to one visit. */
final class CareerTools {
    /** Connection for this account application. */
    private final AccountSession session;
    /** Read and confirm the current visit's class decisions. */
    final CareerPanel panel;
    /** Active input owner, null when the view is withdrawn. */
    private PlayerActions actions;

    /** Attach a personal class form after admission.
     * @param session authenticated client
     * @param vocation fixed class
     */
    CareerTools(AccountSession session, Vocation vocation) {
        this.session = session;
        panel = new CareerPanel(vocation, this::submit);
    }

    /** Read development only while the corresponding tool is visible.
     * @param desk current layout
     * @param owner input authority for this release
     * @param now monotonic render time
     * @return whether the overlay needs repainting
     */
    boolean update(Desk desk, PlayerActions owner, long now) {
        actions = owner;
        if (!desk.active(CAREER)) return false;
        session.pollCareer(panel.choice(), now);
        var status = session.careerStatus();
        return panel.update(session.career(panel.choice()), session.practice(),
                AccountConnection.nearbyTrainer(session.world()) != null, session.careerMutation(), status);
    }

    /** Do not retain permissions or trainer controls during a release repair. */
    void withdraw() {
        panel.update(null, null, false, false, "");
        actions = null;
    }

    /** Commit one choice and show local refusals if the server would not see the original preview.
     * @param command last painted choice
     */
    private void submit(CareerPanel.Command command) {
        if (actions == null) return;
        if (!session.career(command)) {
            actions.message("Entwicklung wird geprüft. Wahl erneut bestätigen.");
            return;
        }
        panel.update(null, null, false, true, "");
    }
}
