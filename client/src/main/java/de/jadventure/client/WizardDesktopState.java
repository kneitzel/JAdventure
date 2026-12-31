package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;

/**
 * Reduce role-gated wizard ground operations for one active visit and window.
 *
 * <p>Open at an identified region and send at most one exact request at a time through
 * {@link #next()}. Apply the corresponding server response with {@link #receive(Account)}.
 * The snapshot exposes the released region, outstanding proposal and confirmed
 * receipt. Preview and commit use the server's exact proposal rather than the
 * current pointer location.
 * Closing or revoking the tool retires its outstanding visual state. Coordinates
 * and geometry are selected separately by {@link WizardGroundSelection}.</p>
 */
final class WizardDesktopState {
    /** Generated account operation carrying only typed ground edits. */
    static final String OPERATION = "wizard-ground";
    /** Whether the current editor generation still accepts visual replies. */
    private boolean open;
    /** Changes at modal lifetime boundaries and fences late replies. */
    private long generation;
    /** At most one user or read-only refresh command, awaiting the ordered account worker. */
    private WizardGround queued;
    /** Currently dispatched command and the editor generation that owned it. */
    private Pending pending;
    /** Cancellation still owed to the visit after closing an editor with a prospective draft. */
    private boolean cancelOnClose;
    /** Most recent authorized read-only camera region. */
    private WizardGroundView region;
    /** Explicitly selected target, retained across camera windows of the same area and revision. */
    private String selected = "";
    /** Exact server proposal presented to the operator. */
    private WizardGroundProposal preview;
    /** Latest committed receipt, retained during a read-only refresh. */
    private WizardGroundProposal receipt;
    /** Last matched wizard status shown in the modal. */
    private String status = "";

    /**
     * Start a fresh editor generation and queue its first map window.
     * @param x west origin of the requested camera region
     * @param y north origin of the requested camera region
     */
    void open(int x, int y) {
        if (!open && x >= 0 && y >= 0) {
            generation++;
            open = true;
            status = "";
            queued = WizardGround.newBuilder().setAction(Action.REGION).setX(x).setY(y).build();
        }
    }

    /** Hide all data and cancel an unconfirmed proposal in the still active visit. */
    void close() {
        if (open) {
            cancelOnClose |= preview != null || pending != null && prepares(pending.order().getAction());
            end();
        }
    }

    /** Erase the entire editor state after the current visit has lost authority. */
    void revoke() {
        end();
        pending = null;
        cancelOnClose = false;
    }

    /** Invalidate visible data, queued commands, and any visual reply from this editor generation. */
    private void end() {
        generation++;
        open = false;
        queued = null;
        clearView("");
    }

    /**
     * Accept one unresolved command from the graphical editor.
     * @param order exact typed intention selected by the operator
     */
    void request(WizardGround order) {
        if (open && !busy() && accepts(order)) {
            queued = order;
        }
    }

    /**
     * Remember the exact released row the operator selected before panning the camera.
     * @param object current published ground object, or null to clear the selection
     */
    void select(WizardGroundObject object) {
        if (open && !busy() && region != null) {
            if (object == null) {
                selected = "";
            } else if (region.getObjectsList().contains(object)) {
                selected = object.getId();
            }
        }
    }

    /**
     * Admit only commands supported by the current visible region or proposal.
     * @param order exact typed intention selected by the operator
     * @return whether the intention belongs to the shown state
     */
    private boolean accepts(WizardGround order) {
        Action action = order.getAction();
        if (preview != null) {
            return action == Action.CANCEL || action == Action.CONFIRM && sameArea(order)
                    && preview.getId().equals(order.getProposal());
        }
        if (action == Action.REGION) {
            return true;
        }
        if (!sameArea(order)) {
            return false;
        }
        if (action == Action.RECEIPT) {
            return !order.getProposal().isEmpty();
        }
        return prepares(action) && order.hasRevision() && order.getRevision() == region.getRevision()
                && (action == Action.PREPARE_CREATE || !order.getTarget().isEmpty()
                && (selected.equals(order.getTarget()) || region.getObjectsList().stream()
                .anyMatch(object -> object.getId().equals(order.getTarget()))));
    }

    /**
     * Check the selected area's identity against the last checked visual region.
     * @param order request bearing the current area identity
     * @return whether the request is scoped to the released current area
     */
    private boolean sameArea(WizardGround order) {
        return region != null && region.getArea().equals(order.getArea());
    }

    /**
     * Reserve the next wizard exchange ahead of ordinary scene polling.
     * @return command to dispatch once on the current visit, or null
     */
    WizardGround next() {
        if (pending != null) {
            return null;
        }
        if (cancelOnClose) {
            cancelOnClose = false;
            var cancel = WizardGround.newBuilder().setAction(Action.CANCEL).build();
            pending = new Pending(generation, cancel, true);
            return cancel;
        }
        if (queued == null) {
            return null;
        }
        var order = queued;
        queued = null;
        pending = new Pending(generation, order, false);
        return order;
    }

    /**
     * Apply the matched reply once, preserving only permitted data of the current open generation.
     * @param response matched account reply validated by the visit owner
     */
    void receive(Account response) {
        var exchange = pending;
        pending = null;
        if (exchange == null || !open || exchange.cleanup() || exchange.generation() != generation) {
            return;
        }
        status = response.getMessage();
        if (!OPERATION.equals(response.getOperation()) || !apply(exchange.order(), response)) {
            clearView("WIZARD_UNCERTAIN".equals(status) ? status : "WIZARD_UNAVAILABLE");
        }
    }

    /**
     * Match response shape to the exact generated operation without treating a reply as a new intention.
     * @param order dispatched command
     * @param response matched private account reply
     * @return whether that response was valid in the current state
     */
    private boolean apply(WizardGround order, Account response) {
        var view = response.getWizardGroundView();
        Action action = order.getAction();
        return switch (status) {
            case "WIZARD_GROUND_REGION" -> action == Action.REGION && showRegion(order, view);
            case "WIZARD_CONFIRM_REQUIRED" -> prepares(action) && showPreview(order, view);
            case "WIZARD_APPLIED" -> (action == Action.CONFIRM || action == Action.RECEIPT) && showReceipt(order, view);
            case "WIZARD_CANCELLED" -> {
                if (action == Action.CANCEL) {
                    preview = null;
                }
                yield action == Action.CANCEL;
            }
            default -> false;
        };
    }

    /**
     * Adopt an authorized map region for the independently controlled camera.
     * @param order exact camera intention
     * @param view current bounded area data
     * @return whether the associated region is suitable for display
     */
    private boolean showRegion(WizardGround order, WizardGroundView view) {
        if (view.getArea().isEmpty() || view.getWidth() <= 0 || view.getHeight() <= 0
                || !order.getArea().isEmpty() && !order.getArea().equals(view.getArea())) {
            return false;
        }
        if (region == null || !region.getArea().equals(view.getArea()) || region.getRevision() != view.getRevision()) {
            selected = "";
        }
        region = view;
        return true;
    }

    /**
     * Bind the displayed draft to the action and object the operator selected.
     * @param order exact proposed action and target
     * @param view response private to the current editor generation
     * @return whether the preview matches that original intention
     */
    private boolean showPreview(WizardGround order, WizardGroundView view) {
        var draft = view.getProposal();
        if (!order.getArea().equals(view.getArea()) || draft.getId().isEmpty() || draft.getUntil().isEmpty()
                || draft.getAction() != order.getAction()
                || order.getAction() != Action.PREPARE_CREATE && !order.getTarget().equals(draft.getTarget())
                || !order.getTemplate().isEmpty() && !order.getTemplate().equals(draft.getTemplate())
                || order.hasX() && (!draft.hasX() || order.getX() != draft.getX())
                || order.hasY() && (!draft.hasY() || order.getY() != draft.getY())) {
            return false;
        }
        preview = draft;
        return true;
    }

    /**
     * Show the original durable result and refresh the view after explicit confirmation.
     * @param order confirmation or original receipt request
     * @param view private response containing the committed receipt
     * @return whether the displayed result matches the original pending proposal
     */
    private boolean showReceipt(WizardGround order, WizardGroundView view) {
        var committed = view.getProposal();
        if (!order.getArea().equals(view.getArea()) || !order.getProposal().equals(committed.getId())
                || !committed.getUntil().isEmpty()) {
            return false;
        }
        if (order.getAction() == Action.CONFIRM) {
            queued = WizardGround.newBuilder().setAction(Action.REGION).setArea(region.getArea())
                    .setX(region.getX()).setY(region.getY()).build();
            region = null;
            selected = "";
        }
        receipt = committed;
        preview = null;
        return true;
    }

    /**
     * Forget all private response fields.
     * @param nextStatus safe local status to show without private data
     */
    private void clearView(String nextStatus) {
        region = null;
        selected = "";
        preview = null;
        receipt = null;
        status = nextStatus;
    }

    /** {@return whether the ordered worker already owns or owes an editor exchange} */
    private boolean busy() {
        return queued != null || pending != null || cancelOnClose;
    }

    /** {@return immutable visual state of the current editor generation} */
    Snapshot snapshot() {
        return new Snapshot(open, busy(), region, preview, receipt, status);
    }

    /**
     * Identify typed commands that can leave a draft on the current visit.
     * @param action typed wizard action
     * @return whether the operation asks the server to prepare a draft
     */
    private static boolean prepares(Action action) {
        return switch (action) {
            case PREPARE_CREATE, PREPARE_MOVE, PREPARE_CHANGE, PREPARE_REMOVE -> true;
            default -> false;
        };
    }

    /**
     * One in-flight wizard request whose visual lifetime is independent of its execution.
     * @param generation requesting editor generation
     * @param order exact request sent once
     * @param cleanup whether the request was spawned by closing a previous editor
     */
    private record Pending(long generation, WizardGround order, boolean cleanup) { }

    /**
     * Renderable snapshot without any normal scene controls or protocol worker ownership.
     * @param open whether the modal is active
     * @param busy whether a wizard request needs a reply
     * @param region checked private camera region, or null
     * @param preview displayed proposal, or null
     * @param receipt committed result, or null
     * @param status last safe message code, or empty before the first reply
     */
    record Snapshot(boolean open, boolean busy, WizardGroundView region, WizardGroundProposal preview,
                    WizardGroundProposal receipt, String status) { }
}
