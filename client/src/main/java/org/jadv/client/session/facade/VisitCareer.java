package org.jadv.client.session.facade;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.session.CareerView;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.Vocation;

import static org.jadv.protocol.extension.Wizard.*;

/** One class annex of the ordered visit. Preserves the selection and training step across a single request. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class VisitCareer {
    /** Minimum spacing between background reads. */
    private static final long INTERVAL = TimeUnit.SECONDS.toNanos(1);

    /** One request captured at admission.
     * @param body single immutable class command
     * @param selection original path and attribute
     * @param generation originally released view
     * @param trainer exact observation for a practice request or null
     * @param contact original receiver contact count
     */
    private record Order(Struct body, CareerView.Selection selection, long generation, Actor trainer, long contact) {
        /** Obtain the operation admitted on the ordered stream.
         * @return command name
         * @throws IllegalArgumentException without an action field
         */
        String action() { return text(body, "action"); }
    }

    /** Original visit authority. */
    private final AccountConnection connection;
    /** Visit identity, independent of replacement views. */
    private final long stay;
    /** Permanent class of this visit's character. */
    private final Vocation vocation;
    /** Requested preview, even while a previous answer is pending. */
    private CareerView.Selection choice;
    /** Most recent complete profile. */
    private CareerView profile;
    /** Training details for this preview only. */
    @Getter(AccessLevel.PACKAGE)
    private CareerView.Practice practice;
    /** Trainer under which the current attempt started. */
    private Actor mentor;
    /** Trainer contact bound to the current practice choice. */
    private long mentorContact;
    /** Original order, cleared on withdrawal without returning the transport slot. */
    private Order order;
    /** Reservation which lives until completion. */
    private CompletableFuture<AccountPacket> pending;
    /** Time of the next periodic read. */
    private long next;
    /** Whether the last view already has an automatic read scheduled. */
    private boolean polled;
    /** Explicit feedback independent of subsequent reads. */
    @Getter(AccessLevel.PACKAGE)
    private String status = "";

    /** Count the transport slot even after a release was withdrawn.
     * @return whether a request is outstanding
     */
    public boolean busy() { return pending != null; }

    /** Keep explicit controls locked while awaiting a mutation response.
     * @return whether the current request changes the character or attempt
     */
    public boolean mutating() { return order != null && !"career".equals(order.action()); }

    /** Keep skill activation and a point or path change from crossing on the ordered stream.
     * @return whether a point or path change still needs to settle
     */
    public boolean changingGrants() {
        return order != null && switch (order.action()) {
            case "specialise", "allocate" -> true;
            default -> false;
        };
    }

    /** The latest profile for the exact choice and authority.
     * @param requested requested preview
     * @param generation current view release
     * @return complete release or null during refresh or after loss
     */
    public CareerView view(CareerView.Selection requested, long generation) {
        return profile != null && profile.selection().equals(requested)
                && connection.currentObservation(stay, generation, null) ? profile : null;
    }

    /** Remove offers, exercise controls and results when authority is lost. */
    public void withdraw() {
        order = null;
        choice = null;
        forget();
        status = "";
        polled = false;
    }

    /** Remove actionable choices without dropping a pending transport reservation. */
    private void forget() {
        profile = null;
        practice = null;
        mentor = null;
    }

    /** Revoke exact trainer contact from an existing attempt or an unanswered command.
     * @param trainer current contact, null outside the practice range
     */
    void observeTrainer(Actor trainer) {
        Actor prior = mentor != null ? mentor : order == null ? null : order.trainer();
        long contact = mentor != null ? mentorContact : order == null ? -1 : order.contact();
        if (prior == null || contact == connection.trainerChanges() && trainer != null && prior.sameObservation(trainer)) return;
        if (order != null && order.trainer() != null) order = null;
        practice = null;
        mentor = null;
        status = "Prüfung verlassen. Beim Bauern neu beginnen.";
    }

    /** Track contact even while the form is closed, without starting a network request.
     * @param play current authorised personal release
     */
    public void observe(org.jadv.protocol.codec.Play play) {
        if (mentor != null || order != null && order.trainer() != null)
            observeTrainer(AccountConnection.nearbyTrainer(play));
    }

    /** Invalidate an old preview on selection and practice after loss of its exact trainer.
     * @param selection currently shown selection
     * @param trainer currently accessible trainer or null
     * @param generation current view release
     * @param now monotonic render time
     * @param room whether a shared slot is available
     */
    public void poll(CareerView.Selection selection, Actor trainer, long generation, long now, boolean room) {
        if (!Objects.equals(selection, choice)) {
            choice = selection;
            forget();
            status = "";
            polled = false;
        }
        observeTrainer(trainer);
        if (busy() || !room || polled && now - next < 0) return;
        polled = true;
        next = now + INTERVAL;
        send(new Order(selection.request("career"), selection, generation, null, 0));
    }

    /** Admit the chosen action against the actual, exact displayed preview.
     * @param command displayed action and its original preview
     * @param trainer exact accessible trainer or null
     * @param generation current view release
     * @return whether admission was confirmed locally
     */
    public boolean submit(CareerView.Command command, Actor trainer, long generation) {
        observeTrainer(trainer);
        var displayed = command.view();
        var button = command.action();
        var attempt = command.practice();
        var move = command.move();
        if (busy() || displayed == null || !displayed.equals(view(choice, generation))) return false;
        var selected = displayed.selection();
        Struct request = switch (button) {
            case SWITCH -> displayed.ready() ? selected.request("specialise") : null;
            case POINT -> displayed.canSpend() ? displayed.allocate() : null;
            case BEGIN -> displayed.training() && trainer != null && (practice == null || practice.moves().isEmpty())
                    && displayed.level() >= 10 && !selected.path().isEmpty() && !displayed.learned()
                    ? data("action", "trial", "path", selected.path()) : null;
            case MOVE -> displayed.training() && mentor != null && trainer != null && mentor.sameObservation(trainer)
                    && attempt != null && attempt.equals(practice) && attempt.moves().contains(move)
                    ? attempt.exercise(selected.path(), move) : null;
            default -> null;
        };
        if (request == null) return false;
        boolean training = button == CareerView.Action.BEGIN || button == CareerView.Action.MOVE;
        long contact = button == CareerView.Action.MOVE ? mentorContact : connection.trainerChanges();
        return send(new Order(request, selected, generation, training ? trainer : null, contact));
    }

    /** Enqueue a request once. Ignore arbitrary error text.
     * @param intent bound selection and authority
     * @return whether the ordered connection accepted the request
     */
    private boolean send(Order intent) {
        try {
            pending = connection.career(intent.body(), stay, intent.generation(), intent.trainer(), intent.contact());
            if (pending != null) {
                order = intent;
                if (!"career".equals(intent.action())) status = "Auftrag gesendet.";
                return true;
            }
        } catch (IOException | IllegalArgumentException rejected) {
            // The connection owns any timeout or disconnect.
        }
        forget();
        status = "Klasse und Entwicklung nicht verfügbar.";
        return false;
    }

    /** Consume the only pending result. Ignore any reply for an obsolete preview.
     * @return false on a terminal session rejection
     */
    public boolean tick() {
        if (!busy() || !pending.isDone()) return true;
        var completed = pending;
        var requested = order;
        pending = null;
        order = null;
        try {
            var answer = completed.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if (requested == null || !requested.selection().equals(choice)) return true;
            if (!connection.currentObservation(stay, requested.generation(), requested.trainer())
                    || requested.trainer() != null && requested.contact() != connection.trainerChanges()) {
                forget();
                status = "Freigabe geändert. Entwicklung erneut prüfen.";
            } else if (!"belongings".equals(answer.operation()) || answer.special() == null) {
                forget();
                status = refusal(answer.message(), requested.action());
            } else {
                accept(requested, answer.special());
            }
        } catch (CompletionException | IllegalArgumentException invalid) {
            forget();
            status = "Entwicklung unbestätigt. Stand prüfen.";
        }
        return true;
    }

    /** Publish only an exact, correlated reply, and refresh after mutations without repeating them.
     * @param intent original request
     * @param body correlated belongings response
     * @throws IllegalArgumentException on an invalid reply
     */
    private void accept(Order intent, Struct body) {
        switch (intent.action()) {
            case "trial", "exercise" -> {
                practice = CareerView.Practice.read(body);
                if (!practice.key().isEmpty()) {
                    boolean start = "trial".equals(intent.action());
                    if (start ? practice.turn() != 0 : !practice.key().equals(text(intent.body(), "key"))
                            || practice.turn() != index(intent.body(), "turn") + 1)
                        throw new IllegalArgumentException("Unpassender Übungsschritt.");
                }
                mentor = practice.key().isEmpty() ? null : intent.trainer();
                mentorContact = intent.contact();
                status = practice.key().isEmpty() ? practice.message() : "Übung läuft.";
                if (mentor == null) {
                    profile = null;
                    polled = false;
                }
            }
            case "allocate" -> {
                // Allocation acknowledges the changed attribute but previews the base path.
                var base = new CareerView.Selection("", intent.selection().attribute());
                var result = CareerView.read(body, base, vocation);
                if (result.level() != index(intent.body(), "atLevel")
                        || result.remaining() + 1 != index(intent.body(), "remaining"))
                    throw new IllegalArgumentException("Unpassende Punktevergabe.");
                forget();
                polled = false;
                status = "Attributspunkt vergeben.";
            }
            case "specialise" -> {
                var confirmed = CareerView.read(body, intent.selection(), vocation);
                if (!intent.selection().path().equals(confirmed.current()))
                    throw new IllegalArgumentException("Unpassende Richtung.");
                forget();
                polled = false;
                status = "Richtungswechsel bestätigt.";
            }
            default -> {
                profile = CareerView.read(body, intent.selection(), vocation);
                if ("Klasse und Entwicklung nicht verfügbar.".equals(status)) status = "";
            }
        }
    }

    /** Display only recognised refusals from the class service.
     * @param message server text
     * @param action original request type
     * @return a localised reason and recovery
     */
    private static String refusal(String message, String action) {
        return switch (message) {
            case "Ausbilder außerhalb des Kampfes aufsuchen", "Stufe 10 erforderlich", "Übung veraltet",
                    "Verteilung erneut prüfen", "Wechsel gesperrt", "Figur ist tot" -> message + ".";
            case "Übungsschritt" -> "Schritt gesperrt. Beim Bauern neu beginnen und je eine Sekunde warten.";
            default -> "career".equals(action) ? "Klasse und Entwicklung nicht verfügbar."
                    : "Auftrag abgewiesen. Entwicklung erneut prüfen.";
        };
    }
}
