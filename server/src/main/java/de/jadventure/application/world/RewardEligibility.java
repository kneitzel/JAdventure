package de.jadventure.application.world;

import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.reward.NpcDefeat;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Track eligible reward circles and witnessed quest effects during one ongoing encounter.
 *
 * <p>The first effective hostile damage opens the circle-admission window. Only an explicitly open dragon extends it. Later effects establish
 * quest witnesses after the window, while reward credit requires a circle that qualified. Contributions retain their
 * first credited circle and update the latest confirmed contributor level.</p>
 *
 * <p>An authorized departure removes the current records for that character. An engaged or credited character cannot
 * regain credit in the same encounter after forfeiting.</p>
 */
final class RewardEligibility {
    /** New hostile circles can join through step 19 after the first effective damage. */
    private static final long OPEN_STEPS = 20;
    /** Earliest step with an effective hostile result. */
    private long firstDamage = -1;
    /** Original first qualifying circle, the only one with an eligible waiver bonus. */
    private Circle firstCircle;
    /** Circles that gained eligibility within the opening window. */
    private final Set<Circle> eligible = new HashSet<>();
    /** Characters that voluntarily left this ongoing encounter. */
    private final Set<String> forfeited = new HashSet<>();
    /** Credited characters in their first effective contribution order. */
    private final Map<String, Credit> credits = new LinkedHashMap<>();
    /** Effective quest witnesses, including circles outside the loot window. */
    private final Set<String> witnesses = new LinkedHashSet<>();

    /**
     * Credit one already evaluated contribution. Only hostile effects open a participant's circle.
     * @param character canonical character ID
     * @param group current group ID, or null for a solo character
     * @param amount actual health lost or effectively healed
     * @param step authoritative combat step
     * @param hostile whether the contribution is effective hostile damage
     */
    void credit(String character, String group, long amount, long step, boolean hostile) {
        credit(character, group, amount, step, hostile, 1);
    }

    /**
     * Credit an effect and remember the contributor's current confirmed level.
     * @param character canonical character ID
     * @param group current group ID, or null for a solo character
     * @param amount actual health lost or effectively healed
     * @param step authoritative combat step
     * @param hostile whether the contribution is effective hostile damage
     * @param level confirmed level
     */
    void credit(String character, String group, long amount, long step, boolean hostile, int level) {
        credit(character, group, amount, step, hostile, level, Profession.WARRIOR, false);
    }

    /**
     * Seal confirmed effect and class under the first applicable circle.
     * @param character canonical character ID
     * @param group current authorized social group or null for a solo character
     * @param amount actual health lost, healed or effective provocation
     * @param step ordered simulation time
     * @param hostile whether this effective action can admit a circle
     * @param level author's confirmed level
     * @param profession author's confirmed class
     * @param openDragon whether the original dragon permits late hostile circles
     */
    void credit(String character, String group, long amount, long step, boolean hostile, int level,
                Profession profession, boolean openDragon) {
        if (amount <= 0 || forfeited.contains(character)) {
            return;
        }
        witnesses.add(character);
        var circle = new Circle(group != null, group == null ? character : group);
        if (hostile) {
            if (firstDamage < 0) {
                firstDamage = step;
                firstCircle = circle;
            }
            if (openDragon || step - firstDamage < OPEN_STEPS) {
                eligible.add(circle);
            }
        }
        if (eligible.contains(circle)) {
            credits.compute(character, (ignored, prior) -> prior == null ? new Credit(circle, level, amount, profession)
                    : new Credit(prior.circle(), level, Math.addExact(prior.amount(), amount), profession));
        }
    }

    /**
     * Credit an observable living nearby member only when their existing group earned this circle.
     * @param character canonical character identity whose current position was checked
     * @param group authorized currently connected group ID
     * @param level confirmed personal level
     * @param profession confirmed permanent class
     */
    void includeNearby(String character, String group, int level, Profession profession) {
        if (group == null || forfeited.contains(character)) {
            return;
        }
        var circle = new Circle(true, group);
        if (eligible.contains(circle)) {
            witnesses.add(character);
            credits.putIfAbsent(character, new Credit(circle, level, 0, profession));
        }
    }

    /** @return original eligible first-circle characters in first confirmation order */
    List<String> firstCircleRecipients() {
        return credits.entrySet().stream().filter(entry -> entry.getValue().circle().equals(firstCircle))
                .map(Map.Entry::getKey).toList();
    }

    /**
     * Remove an existing contributor for the remainder of this exact encounter after an authorized journey.
     * @param character stable character identity
     * @param engaged whether the departed visit was an actual opponent
     */
    void forfeit(String character, boolean engaged) {
        witnesses.remove(character);
        if (credits.remove(character) != null || engaged) {
            forfeited.add(character);
        }
    }

    /** @return distinct personal quest witnesses in their first effective contribution order */
    List<String> witnesses() {
        return List.copyOf(witnesses);
    }

    /** @return distinct eligible contributors with their personal and highest eligible circle levels */
    List<NpcDefeat.Contributor> recipients() {
        var highest = new LinkedHashMap<Circle, Integer>();
        credits.values().forEach(credit -> highest.merge(credit.circle(), credit.level(), Math::max));
        return credits.entrySet().stream().map(entry -> {
            Credit credit = entry.getValue();
            return new NpcDefeat.Contributor(entry.getKey(), credit.level(), highest.get(credit.circle()), credit.amount(),
                    credit.profession(), credit.amount() == 0);
        }).toList();
    }

    /**
     * Actual contribution under the first eligible circle, updating the level on later credited effects.
     * @param circle first credited circle
     * @param level confirmed level of the most recent credited effect
     * @param amount total effective contribution
     * @param profession latest confirmed permanent class while eligible
     */
    private record Credit(Circle circle, int level, long amount, Profession profession) { }

    /**
     * An independently identified group or solo circle.
     * @param group whether this is a shared social group
     * @param id group identifier or the canonical solo character ID
     */
    private record Circle(boolean group, String id) { }
}
