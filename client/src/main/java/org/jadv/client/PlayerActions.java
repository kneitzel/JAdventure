package org.jadv.client;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.protocol.Actor;
import org.jadv.protocol.Command;
import org.jadv.protocol.Play;
import org.jadv.protocol.Point;

import static org.lwjgl.sdl.SDLKeycode.*;

/** Local input for one visible release. Only the server changes movement or combat state. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class PlayerActions {
    /** Stop preferring a local destination after two seconds without a matching response. */
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(2);
    /** Sole authorised connection for this visit. */
    private final AccountSession session;
    /** Selection and focus belong to this release only. */
    @Getter(AccessLevel.PACKAGE)
    private final TargetPanel targets;
    /** Local protection and equipment bindings for this release. */
    private Hotkeys preferences;
    /** Last click still awaiting confirmation. */
    private Command pending;
    /** Ground point at click time, including a pickup that carries only a UUID on the wire. */
    private Point preview;
    /** Teleport feedback can persist until the next command's reply. */
    private boolean alreadyRelocated;
    /** Time on the monotonic clock when the local marker expires. */
    private long deadline;
    /** Current release key for a held move or attack, zero if none. */
    private int held;
    /** A friendly strike may be approaching even after another target is selected. */
    private boolean friendlyStrike;
    /** A friendly technique may be winding up after the selection has changed. */
    private boolean friendlySpell;
    /** Observation captured by the first of two clicks. */
    private Actor first;
    /** Recently displayed local command feedback. */
    private String feedback = "";
    /** End of transient feedback on the monotonic clock. */
    private long until;

    /** Apply the admitted character's preferences before the first toolbar layout.
     * @param keys bindings owned by the active visit
     */
    void restore(Hotkeys keys) {
        preferences = keys;
        if (targets.protect() != keys.protectedNpcs()) targets.toggleProtection();
    }

    /** @param projection current displayed camera
     * @param x design column
     * @param y design row
     * @return true for a closed door hit, even if the request has to wait */
    boolean door(CameraRig projection,double x,double y) {
        var release=session.world();
        if (release==null || release.patch()==null) return false;
        String door=DoorClicks.hit(release.patch(),projection,x,y);
        if (door==null) return false;
        if (!session.play(Link.action("open-door",door))) message("Türanfrage nicht bestätigt.");
        return true;
    }

    /** Send an intention without predicting a step, collision or visibility.
     * @param point requested location on the zero-height plane
     * @param patch current filtered level bounds
     * @param hold stop on key release
     */
    void move(Point point, org.jadv.protocol.Patch patch, boolean hold) {
        first = null;
        if (busy()) return;
        if (patch == null || point == null || !(point.x() >= 0 && point.x() < patch.width()
                && point.y() >= 0 && point.y() < patch.height())) {
            message("Ziel außerhalb der Karte.");
            return;
        }
        var command = new Command("move", UUID.randomUUID().toString(), "", point.x(), point.y());
        if (session.play(command)) {
            held = hold ? SDLK_W : 0;
            mark(command, point);
        } else message("Weg nicht bestätigt. Bitte erneut versuchen.");
    }

    /** Keep an immediate ring separate from the server's destination.
     * @param command admitted movement or pickup
     * @param point clicked position
     */
    private void mark(Command command, Point point) {
        pending = command;
        preview = point;
        var view = session.world();
        alreadyRelocated = view != null && "Versetzt".equals(view.frame().notice());
        deadline = System.nanoTime() + TIMEOUT;
        feedback = "";
    }

    /** Order one piece without replacing a held gesture or changing the visible inventory.
     * @param intent pickup or change of worn equipment
     * @param displayed view used to draw the selection
     * @param point released ground point for a pickup, null otherwise
     */
    void item(Command intent, Play displayed, Point point) {
        first = null;
        if (point != null && busy()) return;
        if (!session.item(intent, displayed)) message("Stückauftrag nicht gesendet.");
        else if (point != null) mark(intent, point);
        else feedback = "";
    }

    /** Return one disc position. The local intention never becomes an actor position.
     * @param play reconstructed view
     * @param self latest confirmed controlled actor
     * @param now monotonic time in nanoseconds
     * @return clicked point until confirmation, otherwise the confirmed destination or null
     */
    Point destination(Play play, Actor self, long now) {
        if (pending == null) return self.target();
        if (now - deadline >= 0 || !session.pending(pending) || pending.requestId().equals(play.frame().replyId())
                || !alreadyRelocated && "Versetzt".equals(play.frame().notice())) {
            pending = null;
            return self.target();
        }
        return preview;
    }

    /** Consume a key release even when an intervening menu captured focus.
     * @param key SDL key code
     */
    void release(int key) {
        if (held != 0 && held == key) stop();
    }

    /** Abort only held gestures and any unfinished selection. */
    void interrupt() {
        first = null;
        targets.dismiss();
        targets.hover(-1, -1);
        if (held != 0) stop();
    }

    /** Clear held input and release a friendly windup before discarding the protection switch. */
    void withdraw() {
        interrupt();
        if (friendlySpell) cancelCast();
        if (friendlyStrike) stop();
    }

    /** Retain the need to interrupt a directed friendly technique across selection changes. */
    void friendlyCast() { friendlySpell = true; }

    /** Avoid overwriting a pending key release with an independent movement or strike.
     * @return true while a held action owns movement
     */
    private boolean busy() {
        if (held == 0) return false;
        message("Zuerst die gehaltene Taste loslassen.");
        return true;
    }

    /** Clear the preview before submitting the release through the dedicated slot. */
    private void stop() {
        held = 0;
        friendlyStrike = false;
        pending = null;
        session.stop();
    }

    /** Retain only the first direct hit for a deliberate double click.
     * @param before prior selection
     * @param clicks native click count
     */
    void direct(Actor before, int clicks) {
        Actor selected = targets.target();
        if (clicks == 2 && !targets.popup() && selected != null && first != null && before != null
                && first.observation() == selected.observation() && first.reference() == selected.reference()
                && before.observation() == selected.observation() && before.reference() == selected.reference()) {
            strike(false);
        }
        first = clicks == 1 && !targets.popup() ? selected : null;
    }

    /** Handle a selected menu command before any other click can change the target. */
    void choice() {
        first = null;
        long reference = targets.requestedAttack();
        if (reference > 0 && reference == targets.attack()) strike(false);
    }

    /** Match a directed attack to a still released observation, with friendly protection.
     * @param repeat true while the attack key is held
     */
    void strike(boolean repeat) {
        if (busy()) return;
        if (targets.attack() <= 0 || !session.strike(targets.target(), repeat)) {
            message("Kein angreifbares Ziel.");
            return;
        }
        pending = null;
        friendlyStrike |= targets.target().attitude() > 0;
        held = repeat ? SDLK_SPACE : 0;
    }

    /** Interrupt an active spell or charge independently of the held movement release. */
    void cancelCast() {
        interrupt();
        session.interruptSpell();
        friendlySpell = false;
    }

    /** Execute a toolbar command or equivalent keyboard shortcut.
     * @param action visible button
     * @throws IllegalArgumentException for controls outside the action bar
     */
    void perform(Desk.Action action) {
        first = null;
        switch (action) {
            case HALT -> stop();
            case STRIKE -> strike(false);
            case PROTECT -> {
                boolean saved = preferences.protection(!targets.protect());
                if (targets.protect() != preferences.protectedNpcs()) targets.toggleProtection();
                if (targets.protect()) {
                    if (friendlySpell) cancelCast();
                    else session.cancelCast();
                    if (friendlyStrike) stop();
                }
                if (saved) message(targets.protect() ? "Freundliche NPCs geschützt." : "Schutz freundlicher NPCs aus.");
            }
            case WALK, RUN, SPRINT, BLOCK -> {
                if (action == Desk.Action.BLOCK && busy()) return;
                String operation = action.name().toLowerCase(java.util.Locale.ROOT);
                if (!session.play(new Command(operation, UUID.randomUUID().toString(), "", 0, 0))) {
                    message("Auftrag nicht bestätigt.");
                }
            }
            default -> throw new IllegalArgumentException("Unbekannte Spielaktion");
        }
    }

    /** Limit visible server feedback to the locally recognised messages.
     * @param play authorised personal view
     * @param now monotonic time in nanoseconds
     * @return a local status message
     */
    String status(Play play, long now) {
        var refusal = session.rejection();
        if (!refusal.isEmpty()) message(refusal);
        if (!feedback.isEmpty() && now - until < 0) return feedback;
        if (session.saving()) return "Satz wird gespeichert …";
        if (session.needsLookup()) return "Beleg unbestätigt. Inventar → Neu wählen.";
        var transfer = session.uncertain();
        if (transfer != null) {
            return "take".equals(transfer.op()) ? "Aufnahme ausstehend …" : "Besitzauftrag ausstehend …";
        }
        String notice = play.frame().notice();
        if ("Versetzt".equals(notice)) return notice;
        String reason = WorldVisit.refusal(notice);
        return reason.isEmpty() ? session.status() : reason;
    }

    /** Display local feedback briefly even if no command was admitted.
     * @param text localised status
     */
    void message(String text) {
        feedback = text;
        until = System.nanoTime() + TIMEOUT;
    }
}
