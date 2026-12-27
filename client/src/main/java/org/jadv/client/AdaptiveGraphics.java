package org.jadv.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Per-process run state. Only a deliberate change replaces the saved choices. */
@Accessors(fluent = true)
final class AdaptiveGraphics {
    /** Common frame budget used by the game and diagnostics. */
    static final int TARGET = 60;
    /** A burst only counts if the whole second exceeds this p95. */
    private static final long SLOW = 19_000_000;
    /** Largest stable render interval for recovery, allowing about one millisecond of jitter. */
    private static final long STEADY = 17_500_000;
    /** Both active measurements need this reserve before increasing a tier. */
    private static final long RESERVE = 13_000_000;
    /** Minimum active work to support one cause at the frame budget. */
    private static final long BUSY = 15_000_000;
    /** Avoid classifying two overlapping engines when their timing differs little. */
    private static final long SEPARATION = 2_000_000;
    /** Relevant minimum measured pose work for a CPU adjustment. */
    private static final long POSE_PRESSURE = 4_000_000;
    /** Required warm-up seconds after an invalid interval or manual change. */
    private static final int WARM_UP = 2;
    /** Stable observed seconds before another automatic adjustment. */
    private static final int OBSERVE = 3;
    /** Active profile selected by the player. */
    @Getter(AccessLevel.PACKAGE)
    private ModelQuality modelLimit;
    /** Active pose limit selected by the player. */
    @Getter(AccessLevel.PACKAGE)
    private AnimationQuality animationLimit;
    /** Runtime geometry, never written without user intent. */
    @Getter(AccessLevel.PACKAGE)
    private ModelQuality model;
    /** Runtime pose tier, never written without user intent. */
    @Getter(AccessLevel.PACKAGE)
    private AnimationQuality animation;
    /** Whether automatic changes may run. */
    @Getter(AccessLevel.PACKAGE)
    private boolean automatic;
    /** Most recent complete eligible time interval. */
    private Times current;
    /** Consecutive eligible intervals above target. */
    private int slow;
    /** Consecutive stable intervals with both sources showing reserve. */
    private int stable;
    /** Remaining initial measurement windows without adjustment. */
    private int warm = WARM_UP;
    /** Remaining whole intervals after a change. */
    private int observe;
    /** Last evidence classification. */
    @Getter(AccessLevel.PACKAGE)
    private Cause cause = Cause.UNKNOWN;
    /** Direction history, keeping one entry for at most one change per tier. */
    private final ArrayDeque<Cause> lowered = new ArrayDeque<>();
    /** The last actual runtime or manual change. */
    private String change = "Start mit Benutzervorgaben";
    /** Current adjustment state, distinct from the last change. */
    private String reason = "Aufwärmen";

    /** Evidence strict enough to choose one adjustment axis. */
    enum Cause {
        /** Measured animation work dominates a busy render thread. */
        CPU,
        /** Asynchronous GPU timer shows a dominant active interval. */
        GPU,
        /** Samples conflict, are absent, or fail to explain the delay. */
        UNKNOWN
    }

    /** p95 values for one eligible second. A negative active measurement is unavailable.
     * @param frame time between completed render callbacks, in nanoseconds
     * @param cpu render-thread wall time excluding buffer swap and configured pacing
     * @param pose measured Java clip and armature work
     * @param gpu asynchronous OpenGL profiling time
     */
    record Times(long frame, long cpu, long pose, long gpu) { }

    /** Start with explicit limits and no accumulated history.
     * @param model selected model ceiling
     * @param animation selected animation ceiling
     * @param automatic whether automatic adjustment starts enabled
     */
    AdaptiveGraphics(ModelQuality model, AnimationQuality animation, boolean automatic) {
        this.modelLimit = model;
        this.animationLimit = animation;
        this.automatic = automatic;
        this.model = model;
        this.animation = animation;
    }

    /** Reset a run to its new user choices. No automatic decision persists across windows.
     * @param model new model ceiling
     * @param animation new animation ceiling
     * @param automatic new automation preference
     */
    void select(ModelQuality model, AnimationQuality animation, boolean automatic) {
        modelLimit = this.model = model;
        animationLimit = this.animation = animation;
        this.automatic = automatic;
        lowered.clear();
        observe = 0;
        change = "Benutzervorgaben übernommen";
        pause("Aufwärmen");
    }

    /** Discard incomplete eligibility and require a fresh warm-up.
     * @param reason neutral diagnostic explanation
     */
    void pause(String reason) {
        current = null;
        stable = slow = 0;
        warm = WARM_UP;
        cause = Cause.UNKNOWN;
        this.reason = reason;
    }

    /** Consume one complete eligible second and change no more than one axis.
     * @param times measured samples for this window
     */
    void accept(Times times) {
        current = times;
        cause = classify(times);
        if (!automatic) {
            reason = "Manuell";
            return;
        }
        if (warm > 0) {
            warm--;
            reason = "Aufwärmen";
            return;
        }
        if (observe > 0) {
            observe--;
            reason = "Stufenwechsel beobachten";
            return;
        }
        if (times.frame() > SLOW) {
            stable = 0;
            if (cause == Cause.CPU && animation == AnimationQuality.SIMPLE
                    || cause == Cause.GPU && model == ModelQuality.SIMPLE) {
                slow = 0;
                reason = "Untergrenze erreicht";
            } else {
                slow++;
                reason = "Bildziel verfehlt";
                if (slow >= 2) reduce();
            }
            return;
        }
        slow = 0;
        stable = times.frame() <= STEADY && times.cpu() >= 0 && times.cpu() < RESERVE
                && times.gpu() >= 0 && times.gpu() < RESERVE ? stable + 1 : 0;
        reason = "Stufe halten";
        if (stable >= 10 && !lowered.isEmpty()) restore();
    }

    /** Classify only matched active measurements with meaningful separation.
     * @param times one complete interval
     * @return the supported dominant cause
     */
    private static Cause classify(Times times) {
        if (times.cpu() < 0 || times.gpu() < 0) return Cause.UNKNOWN;
        if (times.gpu() >= BUSY && times.gpu() - times.cpu() >= SEPARATION) return Cause.GPU;
        if (times.cpu() >= BUSY && times.cpu() - times.gpu() >= SEPARATION
                && times.pose() >= POSE_PRESSURE && times.pose() >= times.cpu() / 3) return Cause.CPU;
        return Cause.UNKNOWN;
    }

    /** Apply one evidenced reduction. Unknown causes and exhausted axes remain explicit. */
    private void reduce() {
        slow = 0;
        if (cause == Cause.CPU && animation != AnimationQuality.SIMPLE) {
            animation = animation.next();
            changed(cause, "CPU · Animation → " + animation.label);
        } else if (cause == Cause.GPU && model != ModelQuality.SIMPLE) {
            model = model.next();
            changed(cause, "GPU · Modelle → " + model.label);
        } else {
            reason = cause == Cause.UNKNOWN ? "Ursache unbekannt · Stufe halten" : "Untergrenze erreicht";
        }
    }

    /** Record a reduction with its cause and start a bounded observation period.
     * @param axis changed budget
     * @param message last actual change
     */
    private void changed(Cause axis, String message) {
        lowered.addLast(axis);
        change = message;
        reason = "Stufenwechsel beobachten";
        observe = OBSERVE;
    }

    /** Restore one previously reduced axis. The other axis keeps its current level. */
    private void restore() {
        var axis = lowered.removeLast();
        if (axis == Cause.CPU) {
            animation = AnimationQuality.values()[animation.ordinal() - 1];
            change = "Reserve · Animation → " + animation.label;
        } else {
            model = ModelQuality.values()[model.ordinal() - 1];
            change = "Reserve · Modelle → " + model.label;
        }
        observe = OBSERVE;
        stable = 0;
        reason = "Stufenwechsel beobachten";
    }

    /** Display exact scope and any missing timing value.
     * @param skinning observed renderer mode, or unknown
     * @return short diagnosis rows for the dock
     */
    List<String> report(String skinning) {
        var times = current;
        return List.of("Bildintervall p95 · " + ms(times == null ? -1 : times.frame()),
                "CPU aktiv · " + ms(times == null ? -1 : times.cpu()),
                "Posen · " + ms(times == null ? -1 : times.pose()),
                "GPU aktiv · " + ms(times == null ? -1 : times.gpu()),
                "Modelle · " + modelLimit.label + " → " + model.label,
                "Animation · " + animationLimit.label + " → " + animation.label,
                (automatic ? "Automatik an · " : "Automatik aus · ") + TARGET + " FPS",
                "Skinning · " + skinning,
                "Ursache · " + (cause == Cause.UNKNOWN ? "unbekannt" : cause.name()),
                "Renderziel · " + (times == null ? "keine Wertung" : times.frame() > STEADY ? "verfehlt" : "im Takt"),
                reason, "Letzte Änderung · " + change, "Bildschirmausgabe ungemessen");
    }

    /** Format a measured value without converting an unavailable duration to zero.
     * @param duration nanoseconds, or a negative sentinel
     * @return local readable metric
     */
    private static String ms(long duration) {
        return duration < 0 ? "unbekannt" : String.format(Locale.GERMAN, "%.1f ms", duration / 1_000_000.0);
    }

    /** Locate the independently stored opt-out.
     * @return local automation preference pathname
     */
    static Path preference() {
        return Path.of(System.getProperty("user.home"), ".jadventure", "jme", "automatic-graphics.txt");
    }

    /** Use automation for absent or invalid preferences.
     * @param file bounded settings file
     * @return whether automatic adjustment is requested
     */
    static boolean read(Path file) {
        try {
            return !"off".equals(new String(ProfileFile.read(file, 8), StandardCharsets.UTF_8).strip());
        } catch (IOException failure) {
            return true;
        }
    }

    /** Persist only an explicit user toggle.
     * @param file local preference
     * @param enabled chosen toggle
     * @throws IOException if the local atomic write fails
     */
    static void save(Path file, boolean enabled) throws IOException {
        ProfileFile.write(file, (enabled ? "on\n" : "off\n").getBytes(StandardCharsets.UTF_8));
    }
}
