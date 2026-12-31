package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CareerOrder.Operation;
import de.jadventure.facade.game.client.protocol.CareerPreview;
import de.jadventure.facade.game.client.protocol.CareerState;
import de.jadventure.facade.game.client.protocol.Play;

/**
 * Keep the native class tool bound to the current character's confirmed progression and issued exercise.
 *
 * <p>Open the tool to request an owner-only status, then use an exact rendered preview or status as the
 * expected value of a confirmation. Clicking an attribute supplies the progression version that includes
 * the shown level and free-point total. A course interaction supplies the original challenge and current cue.
 * The server owns every training requirement and all saved effects.</p>
 *
 * <p>A mutation withdraws the previous local action grants immediately. They return only after a readable
 * class status and a strictly later, successfully applied personal combat projection. A rejected or malformed
 * response clears the class proposal and requires a fresh status. All state belongs to one exact issued visit
 * and is cleared by {@link #reset()} when that visit changes.</p>
 */
final class DesktopCareer {
    /** Whether the native sheet is visible. */
    private boolean open;
    /** Latest readable private progression or selectable class list. */
    private CareerState state;
    /** Exact candidate returned in response to the selected profession. */
    private CareerPreview preview;
    /** Next intention to dispatch and the identity used to correlate the response. */
    private CareerOrder queued;
    /** Currently issued command, cleared only when the account view resolves it. */
    private CareerOrder sent;
    /** Localized selector key for the most recent validated outcome. */
    private String notice = "";
    /** Whether older action grants must stay unavailable across view updates. */
    private boolean suspended;
    /** Server step of the post-transaction status, absent until a readable status arrives. */
    private Long confirmedStep;

    /** Request a new read before displaying any confirmed class controls. */
    void open() {
        open = true;
        refresh();
    }

    /** Close the sheet between operations while retaining any action grant barrier. */
    void close() {
        if (!busy()) {
            open = false;
            state = null;
            preview = null;
            notice = "";
        }
    }

    /** Reset the complete projection on visit withdrawal or replacement. */
    void reset() {
        open = false;
        state = null;
        preview = null;
        queued = null;
        sent = null;
        notice = "";
        suspended = false;
        confirmedStep = null;
    }

    /** Reload the current character's status, clearing the former proposal. */
    void refresh() {
        if (queue(Operation.STATUS, "")) {
            state = null;
            preview = null;
        }
    }

    /**
     * Request equipment and possible directions for the exact published, unchosen profession.
     * @param profession selected member of the confirmed class catalogue
     */
    void preview(String profession) {
        if (state != null && state.getProfessionsList().contains(profession) && queue(Operation.PREVIEW, profession)) {
            preview = null;
        }
    }

    /**
     * Submit the permanent class in the exact displayed proposal.
     * @param displayed server's read-only proposal shown with this control
     */
    void choose(CareerPreview displayed) {
        if (displayed != null && displayed.equals(preview)) {
            queue(Operation.CHOOSE, displayed.getProfession());
        }
    }

    /**
     * Spend a single point against the version of the displayed level, points and attributes.
     * @param attribute selected registered attribute currently in the private projection
     * @param displayed exact status attached to this rendered button
     */
    void allocate(String attribute, CareerState displayed) {
        if (current(displayed) && displayed.getFreePoints() > 0 && displayed.containsAttributes(attribute)) {
            queue(order(Operation.ALLOCATE, attribute).setExpectedVersion(displayed.getVersion()).build());
        }
    }

    /**
     * Train a published direction or activate a previously learned direction on the same status.
     * @param direction exact direction in the selected class catalogue
     * @param displayed exact status attached to this rendered control
     */
    void direction(String direction, CareerState displayed) {
        if (!current(displayed) || !displayed.getDirectionsList().contains(direction)
                || direction.equals(displayed.getDirection())) {
            return;
        }
        var operation = displayed.getLearnedList().contains(direction) ? Operation.SPECIALIZE : Operation.START_EXERCISE;
        queue(order(operation, direction).setExpectedVersion(displayed.getVersion()).build());
    }

    /**
     * Submit the original exercise, exact issued interaction and published action together.
     * @param displayed exact personal status currently showing the practice cue
     */
    void practice(CareerState displayed) {
        if (current(displayed) && displayed.hasPractice()) {
            queue(order(Operation.PRACTICE, displayed.getNextPractice()).setExercise(displayed.getExercise())
                    .setPracticeObjective(displayed.getPractice().getId()).build());
        }
    }

    /**
     * Record a later already applied private combat frame, allowing its fresh action grants to be used.
     * @param step current combat step from the exact authorized personal view
     */
    void observe(long step) {
        if (suspended && confirmedStep != null && Long.compareUnsigned(step, confirmedStep) > 0) {
            suspended = false;
            confirmedStep = null;
        }
    }

    /** {@return whether old class actions are suspended until the server confirms the new status and view} */
    boolean blocksAbilities() {
        return suspended;
    }

    /** {@return one exact authorized account request, or null until the sheet queues an action} */
    Account.Builder next() {
        if (queued == null || sent != null) {
            return null;
        }
        sent = queued;
        queued = null;
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setCareerOrder(sent));
    }

    /**
     * Reconcile a reply already matched to the exact account command and visit.
     * @param reply matching generated result or stable refusal
     */
    void receive(Account reply) {
        if (sent == null) {
            return;
        }
        CareerOrder command = sent;
        sent = null;
        if (!reply.getMessage().isEmpty() || !reply.getPlay().hasCareerState()) {
            rejected(reply.getMessage().isEmpty() ? "CAREER_UNREADABLE" : reply.getMessage());
            return;
        }
        CareerState result = reply.getPlay().getCareerState();
        if (command.getOperation() == Operation.PREVIEW) {
            if (!result.hasPreview() || !result.getPreview().getProfession().equals(command.getChoice())
                    || result.getPreview().getEquipmentCount() == 0) {
                rejected("CAREER_UNREADABLE");
                return;
            }
            preview = result.getPreview();
            notice = "CAREER_PREVIEW";
        } else if (readable(result) && (command.getOperation() != Operation.CHOOSE
                || result.getProfession().equals(command.getChoice()))) {
            state = result;
            preview = null;
            if (suspended) {
                confirmedStep = reply.getPlay().getTick();
            }
            notice = command.getOperation() == Operation.STATUS ? "" : "CAREER_CONFIRMED";
        } else {
            rejected("CAREER_UNREADABLE");
        }
    }

    /** {@return current graphical state without exposing writable career data} */
    Snapshot snapshot() {
        return new Snapshot(open, state, preview, busy(), notice);
    }

    /** {@return whether a queued or in-flight command owns the active sheet} */
    private boolean busy() {
        return queued != null || sent != null;
    }

    /**
     * Compare a rendered authority to the latest usable local progression.
     * @param displayed previously rendered projection
     * @return whether the requested state is the current chosen profession
     */
    private boolean current(CareerState displayed) {
        return displayed != null && displayed.equals(state) && !displayed.getProfession().isEmpty();
    }

    /**
     * Submit a command without extra correlation fields.
     * @param operation typed route
     * @param choice optional registered choice
     * @return whether the tool could queue this operation
     */
    private boolean queue(Operation operation, String choice) {
        return queue(order(operation, choice).build());
    }

    /**
     * Stage one input and immediately withdraw previously usable action grants for any mutation.
     * @param order exact typed intention
     * @return whether the open idle tool accepted the input
     */
    private boolean queue(CareerOrder order) {
        if (!open || busy()) {
            return false;
        }
        queued = order;
        if (order.getOperation() != Operation.STATUS && order.getOperation() != Operation.PREVIEW) {
            suspended = true;
            confirmedStep = null;
        }
        notice = "";
        return true;
    }

    /**
     * Clear unusable data while retaining the precise observed refusal and the current action barrier.
     * @param reason localized failure key from the typed route or local verification
     */
    private void rejected(String reason) {
        state = null;
        preview = null;
        notice = reason;
    }

    /**
     * Distinguish a valid unchosen state or confirmed career from a damaged or unavailable projection.
     * @param result private status received from the current visit
     * @return whether the tool can display its claims about the current character
     */
    private static boolean readable(CareerState result) {
        if (result.hasPreview()) {
            return false;
        }
        if (result.getProfession().isEmpty()) {
            return result.getProfessionsCount() > 0 && result.getLevel() == 0 && !result.hasPractice();
        }
        return result.getLevel() > 0 && result.getVersion() > 0 && result.getAttributesCount() > 0
                && (!result.hasPractice() || !result.getExercise().isEmpty() && !result.getPractice().getId().isEmpty());
    }

    /**
     * Prepare one generated, authenticated career intention.
     * @param operation exact typed route
     * @param choice registered profession, direction, attribute or practice action, when used
     * @return builder accepting fields specific to that operation
     */
    private static CareerOrder.Builder order(Operation operation, String choice) {
        return CareerOrder.newBuilder().setOperation(operation).setChoice(choice);
    }

    /**
     * One renderable state of the class tool.
     * @param open whether the class sheet is visible
     * @param state current usable owner status or null while unavailable
     * @param preview matching read-only class proposal or null
     * @param busy whether a request owns the controls
     * @param notice current outcome key, empty during ordinary browsing
     */
    record Snapshot(boolean open, CareerState state, CareerPreview preview, boolean busy, String notice) { }
}
