package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Career.Attribute;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Confirm a current character's class, training and persistent progression.
 *
 * <p>A class choice is confirmed once, outside combat. The service stages the starter equipment and applies the
 * resulting limits to character resources before publishing the save. {@link StarterKits} owns the class-to-equipment
 * mapping.</p>
 *
 * <p>For a training direction, start a trial at the trainer and supply its challenge ID with each proposed action.
 * {@link TrainingCourse} supplies the ordered objectives. The service accepts advancement only after the current visit
 * has met the required timing and instructor checks.</p>
 */
@Singleton
public final class CareerService {
    /** A local solitary exercise expires when its original visit or time budget ends. */
    private static final Duration EXERCISE_LIFETIME = Duration.ofMinutes(10);
    /** Active character and position authority. */
    private final PlayerVisits visits;
    /** Ordered combat and its out-of-combat training boundary. */
    private final CombatService combat;
    /** Confirms the same immutable ownership basis as ordinary possession bookings. */
    private final PossessionService possessions;
    /** Source of durable cumulative experience. */
    private final RewardService rewards;
    /** Atomic player snapshots addressed by their existing save IDs. */
    private final Persistence persistence;
    /** One current transient matching exercise per active character. */
    private final ConcurrentMap<String, Trial> trials = new ConcurrentHashMap<>();

    /**
     * Connect class decisions to current character, combat and storage authorities.
     * @param visits current membership service
     * @param combat ordered combat service
     * @param possessions authoritative base ownership snapshots
     * @param rewards confirmed experience service
     * @param persistence normal attribute storage
     */
    public CareerService(PlayerVisits visits, CombatService combat, PossessionService possessions,
                         RewardService rewards, Persistence persistence) {
        this.visits = Objects.requireNonNull(visits, "visits");
        this.combat = Objects.requireNonNull(combat, "combat");
        this.possessions = Objects.requireNonNull(possessions, "possessions");
        this.rewards = Objects.requireNonNull(rewards, "rewards");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
    }

    /**
     * Choose the permanent class once and commit all starter holdings together.
     * @param visit current authorized character
     * @param profession selected allowed class
     * @param now authoritative decision time
     * @return the confirmed class, including the original selection on an equivalent retry
     * @throws IllegalStateException if the visit is stale
     * @throws Rejected if the selection is blocked by combat, death, a confirmed class or insufficient capacity
     * @throws IOException if a snapshot cannot be read or committed
     */
    public Career choose(Visit visit, Profession profession, Instant now) throws IOException {
        Objects.requireNonNull(profession, "profession");
        Objects.requireNonNull(now, "server time");
        return visits.duringVisit(visit, (player, area, location) -> {
            Player saved = possessions.committedPlayer(player);
            var prior = saved.career();
            if (prior.isPresent()) {
                Career career = prior.orElseThrow();
                if (career.profession() != profession) {
                    throw new Rejected(Refusal.ALREADY_CONFIRMED);
                }
                return career;
            }
            requireOutsideCombat(visit);
            var career = new Career(profession).advance(rewards.inbox(visit, now).experience());
            var old = saved.ownership();
            var stocked = stageStarterKit(persistence, old.possessions(), profession, visit.playerId());
            if (!player.acceptsCarriedSlots(old.possessions(), stocked, career.carryingCapacityGrams())) {
                throw new Rejected(Refusal.CAPACITY);
            }
            var ownership = new Player.Ownership(Math.incrementExact(old.snapshotVersion()), stocked);
            var adjusted = player.combatVitals().scaleTo(career.fullVitals());
            return commit(visit, player, saved.name(), ownership, career, adjusted);
        });
    }

    /**
     * Assemble the same starter holdings used by class confirmation in detached possessions.
     *
     * <p>Local author trials use an isolated persistence store and a synthetic
     * owner. Account confirmation still validates capacity and commits through
     * {@link #choose}; assembling the holdings performs no save.</p>
     * @param persistence item template loader
     * @param possessions prior ownership state
     * @param profession selected class
     * @param owner binding of starter items
     * @return staged possessions with the class kit
     * @throws IOException if a starter template is unavailable
     */
    public static Possessions stageStarterKit(Persistence persistence, Possessions possessions,
                                              Profession profession, String owner) throws IOException {
        return StarterKits.grant(persistence, possessions, profession, owner);
    }

    /**
     * Return the current personal class, refreshing it from durable experience exactly once.
     * @param visit current authorized recipient
     * @param now authoritative reading used for the reward projection
     * @return career if the character has selected a class
     * @throws IllegalStateException if the visit is stale
     * @throws IOException if a present career cannot be read or progressed
     */
    public Optional<Career> view(Visit visit, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            Player saved = possessions.committedPlayer(player);
            var current = saved.career();
            if (current.isEmpty()) {
                return Optional.empty();
            }
            var career = current.orElseThrow();
            var adjusted = career.advance(rewards.inbox(visit, now).experience());
            if (adjusted == career) {
                return current;
            }
            CombatVitals next = player.combatVitals();
            CombatVitals limits = adjusted.fullVitals();
            next = combat.trainingAvailable(visit) ? next.scaleTo(limits) : limits.withValues(
                    Math.min(next.health(), limits.healthLimit()), Math.min(next.energy(), limits.resourceLimit()));
            return Optional.of(commit(visit, player, saved.name(), nextVersion(saved), adjusted, next));
        });
    }

    /**
     * List starter equipment before a permanent class choice has been made.
     * @param visit current authorized character
     * @param profession proposed class whose starter equipment is requested
     * @return labels from the same equipment templates read by {@link #choose}
     * @throws Rejected if the character already has a permanent class
     * @throws IOException if confirmed ownership or an equipment template cannot be read
     */
    public List<String> previewEquipment(Visit visit, Profession profession) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            if (possessions.committedPlayer(player).career().isPresent()) {
                throw new Rejected(Refusal.ALREADY_CONFIRMED);
            }
            return StarterKits.equipment(persistence, profession);
        });
    }

    /**
     * Read current progress and any still live private objective at the reachable trainer.
     * The exercise is attached to the exact visit and remains server-owned across the desktop's tool closures.
     * @param visit current authorized character
     * @param step current server simulation step
     * @param now authoritative reading used for the reward projection and exercise expiry
     * @return confirmed progression and the still usable issued objective, when present
     * @throws IOException if personal progression cannot be read or refreshed
     */
    public Practice trainingStatus(Visit visit, long step, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            Career current = view(visit, now).orElse(null);
            Trial trial = trials.get(visit.playerId());
            if (trial == null || !trial.visit().equals(visit.token()) || !now.isBefore(trial.expiresAt())
                    || step >= trial.cue().until() || !combat.trainingAvailable(visit) || !trainerReachable(area, location.cell())) {
                return new Practice(current, Optional.empty());
            }
            return new Practice(current, Optional.of(trial));
        });
    }

    /**
     * Read the current combat resources for the authorized recipient's private projection.
     * @param visit current authorized character
     * @return current confirmed resources
     * @throws IOException if the visit cannot be resolved
     */
    public CombatVitals vitals(Visit visit) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> player.combatVitals());
    }

    /**
     * Prepare one independent, time-bounded exercise at a named local trainer.
     * @param visit current exact trainee
     * @param direction registered direction of the selected class
     * @param step first eligible server simulation step
     * @param now authoritative time before the exercise starts
     * @return new exact exercise identity and valid practice objective
     * @throws IllegalStateException if the visit is stale
     * @throws Rejected if the trainer, class, level or proposed course is unavailable
     * @throws IOException if confirmed progress cannot be read
     */
    public Trial beginTrial(Visit visit, String direction, long step, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            requireTrainer(visit, area, location.cell());
            Career current = requireCareer(visit, now);
            int index = current.profession().paths().indexOf(direction);
            if (step < 0 || current.level() < Career.TRAINING_LEVEL || index < 0 || current.learned().contains(direction)) {
                throw new Rejected(Refusal.COURSE_UNAVAILABLE);
            }
            trials.values().removeIf(trial -> !now.isBefore(trial.expiresAt()));
            var course = TrainingCourse.steps(direction);
            UUID challenge = UUID.randomUUID();
            var cue = TrainingCourse.cue(challenge, direction, 0, step);
            var trial = new Trial(challenge, visit.token(), direction, 0, cue.due(), now.plus(EXERCISE_LIFETIME),
                    course.getFirst().action().name(), cue);
            trials.put(visit.playerId(), trial);
            return trial;
        });
    }

    /**
     * Evaluate one intention in the current trainee's isolated exercise and record completion if due.
     * @param visit currently authorized trainee at the trainer
     * @param challenge exact issued exercise UUID
     * @param action chosen practice action
     * @param step current server simulation step
     * @param now authoritative time
     * @return current confirmed career and the next allowed exercise action if the practice continues
     * @throws IllegalStateException if the visit is stale
     * @throws Rejected if the exercise is unavailable, the action is out of order or it is too early
     * @throws IOException if the class snapshot cannot be read or written
     */
    Practice practice(Visit visit, UUID challenge, String action, long step, Instant now) throws IOException {
        return practice(visit, challenge, null, action, step, now);
    }

    /**
     * Act on the exact current trainer objective. A previous cue cannot satisfy a later repeated action.
     * @param visit current authorized trainee
     * @param challenge exact issued exercise UUID
     * @param objective exact current response identity, or null for a server-local check
     * @param action chosen action on the current target
     * @param step current simulation step
     * @param now authoritative time
     * @return confirmed career and new isolated objective, if any
     * @throws Rejected if the exercise, target, phase or action cannot be confirmed
     * @throws IOException if a confirmed career or response cannot be saved
     */
    public Practice practice(Visit visit, UUID challenge, UUID objective, String action, long step, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            requireTrainer(visit, area, location.cell());
            Trial trial = trials.get(visit.playerId());
            if (trial == null || !trial.id().equals(challenge) || !trial.visit().equals(visit.token())
                    || !now.isBefore(trial.expiresAt())) {
                throw new Rejected(Refusal.EXERCISE_EXPIRED);
            }
            Player saved = possessions.committedPlayer(player);
            Career career = saved.career().orElseThrow(() -> new Rejected(Refusal.CLASS_REQUIRED));
            if (step < trial.nextStep()) {
                throw new Rejected(Refusal.PRACTICE_EARLY);
            }
            if (objective != null && !trial.cue().id().equals(objective)) {
                throw new Rejected(Refusal.PRACTICE_TARGET);
            }
            if (step >= trial.cue().until()) {
                trials.remove(visit.playerId(), trial);
                throw new Rejected(Refusal.PRACTICE_PHASE_ENDED);
            }
            if (!trial.nextAction().equals(action)) {
                throw new Rejected(Refusal.PRACTICE_ACTION);
            }
            var course = TrainingCourse.steps(trial.direction());
            int reached = trial.completed() + 1;
            if (reached < course.size()) {
                var next = course.get(reached);
                var cue = TrainingCourse.cue(challenge, trial.direction(), reached, step);
                var continuation = new Trial(challenge, visit.token(), trial.direction(), reached, cue.due(),
                        trial.expiresAt(), next.action().name(), cue);
                trials.put(visit.playerId(), continuation);
                return new Practice(career, Optional.of(continuation));
            }
            Career updated = career.learn(trial.direction());
            Career confirmed = commit(visit, player, saved.name(), nextVersion(saved), updated, player.combatVitals());
            trials.remove(visit.playerId(), trial);
            return new Practice(confirmed, Optional.empty());
        });
    }

    /**
     * Confirm the selected trained direction against exactly the displayed state.
     * @param visit current authorized character at the trainer
     * @param direction learned direction to activate
     * @param version displayed training version
     * @param now authoritative time when reading confirmed progression
     * @return confirmed career with the chosen direction
     * @throws IllegalStateException if the visit is stale
     * @throws Rejected if the trainer, preview or direction is unavailable
     * @throws IOException if the confirmation cannot be saved
     */
    public Career specialize(Visit visit, String direction, long version, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            requireTrainer(visit, area, location.cell());
            Career current = requireCurrentPreview(visit, version, now);
            Player saved = possessions.committedPlayer(player);
            if (!direction.isEmpty() && !current.learned().contains(direction)) {
                throw new Rejected(Refusal.COURSE_UNAVAILABLE);
            }
            Career next = current.specialize(direction, version);
            return next == current ? current : commit(visit, player, saved.name(), nextVersion(saved), next, player.combatVitals());
        });
    }

    /**
     * Use one point from the exact career state displayed to this active character.
     * @param visit current authorized character at the trainer
     * @param attribute chosen fixed attribute
     * @param version exact displayed revision reflecting level and available points
     * @param now authoritative time when reading confirmed progression
     * @return updated class progression after the commit
     * @throws IllegalStateException if the visit is stale
     * @throws Rejected if the trainer, displayed version or unallocated point is unavailable
     * @throws IOException if the change cannot be saved
     */
    public Career allocate(Visit visit, Attribute attribute, long version, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            requireTrainer(visit, area, location.cell());
            Career current = requireCurrentPreview(visit, version, now);
            Player saved = possessions.committedPlayer(player);
            if (current.freePoints() == 0) {
                throw new Rejected(Refusal.POINTS_UNAVAILABLE);
            }
            var changed = current.spend(attribute, version);
            return commit(visit, player, saved.name(), nextVersion(saved), changed,
                    player.combatVitals().scaleTo(changed.fullVitals()));
        });
    }

    /**
     * Check the preview after incorporating any newly booked experience.
     * @param visit current authorized character
     * @param expected version from the last displayed projection
     * @param now authoritative time when reading confirmed progression
     * @return class state agreeing with the displayed version
     * @throws Rejected if no class or the display is stale
     * @throws IOException if confirmed progress cannot be read or saved
     */
    private Career requireCurrentPreview(Visit visit, long expected, Instant now) throws IOException {
        Career current = requireCareer(visit, now);
        if (current.version() != expected) {
            throw new Rejected(Refusal.VERSION);
        }
        return current;
    }

    /**
     * Load or refresh already confirmed progress for an authorized class.
     * @param visit current authorized character
     * @param now authoritative time when reading confirmed progression
     * @return confirmed class state
     * @throws Rejected if the character has no class
     * @throws IOException if progress cannot be read or saved
     */
    private Career requireCareer(Visit visit, Instant now) throws IOException {
        return view(visit, now).orElseThrow(() -> new Rejected(Refusal.CLASS_REQUIRED));
    }

    /**
     * Keep new training decisions away from in-progress harmful phases and from defeated characters.
     * @param visit current exact character
     * @throws Rejected if the character is defeated or still in combat
     * @throws IllegalStateException if the player no longer has the current visit
     */
    private void requireOutsideCombat(Visit visit) {
        if (!combat.trainingAvailable(visit)) {
            throw new Rejected(Refusal.COMBAT);
        }
    }

    /**
     * Validate the character's exact location at a named, currently reachable trainer.
     * @param visit currently authorized trainee
     * @param area current loaded area
     * @param position confirmed source cell
     * @throws Rejected if the trainee cannot use the trainer
     * @throws IllegalStateException if the player no longer has the current visit
     */
    private void requireTrainer(Visit visit, Area area, Cell position) {
        requireOutsideCombat(visit);
        if (!trainerReachable(area, position)) {
            throw new Rejected(Refusal.TRAINER_REQUIRED);
        }
    }

    /**
     * Test the shared trainer-cell boundary for an action or a read-only private practice projection.
     * @param area current loaded area
     * @param position confirmed source cell
     * @return whether the registered trainer is currently reachable
     */
    private static boolean trainerReachable(Area area, Cell position) {
        var entry = area.map().entry("trainer");
        if (entry.isEmpty()) {
            return false;
        }
        Cell cell = entry.orElseThrow();
        return area.isCellOpen(cell) && Math.abs((long) cell.x() - position.x()) + Math.abs((long) cell.y() - position.y()) <= 1;
    }

    /**
     * Advance the common durability version without reporting a fictitious inventory change.
     * @param player currently saved character
     * @return next version and previous holdings
     */
    private static Player.Ownership nextVersion(Player player) {
        var current = player.ownership();
        return new Player.Ownership(Math.incrementExact(current.snapshotVersion()), current.possessions());
    }

    /**
     * Commit a complete snapshot before publishing training and associated starter items to the live actor.
     * @param visit current exact visit
     * @param player currently admitted player
     * @param displayName previously saved display spelling
     * @param ownership staged version and holdings
     * @param career staged training result
     * @param resources staged matching resource limits and values
     * @return confirmed training result
     * @throws IOException if neither a successful commit nor equivalent durable outcome can be identified
     */
    private Career commit(Visit visit, Player player, String displayName, Player.Ownership ownership, Career career,
                          CombatVitals resources) throws IOException {
        try {
            persistence.commitCareer(player, ownership, displayName, career, resources);
        } catch (IOException failed) {
            Player observed;
            try {
                observed = persistence.load(PersistenceId.getId(player));
            } catch (NoSuchFileException missing) {
                throw failed;
            } catch (IOException | RuntimeException unreadable) {
                var uncertain = fence(visit, failed);
                uncertain.addSuppressed(unreadable);
                throw uncertain;
            }
            if (!persistence.snapshot(observed).equals(
                    persistence.snapshotCareer(player, ownership, displayName, career, resources))) {
                if (observed.ownership().snapshotVersion() >= ownership.snapshotVersion()) {
                    throw fence(visit, failed);
                }
                throw failed;
            }
        }
        visits.publishCareer(visit, career, resources, ownership);
        return career;
    }

    /**
     * Withdraw only the exact old admission if no durable selection can be asserted.
     * @param visit actively changed character
     * @param failure original unconfirmed write
     * @return operation-specific failure for the account adapter
     */
    private UncertainCommit fence(Visit visit, IOException failure) {
        trials.remove(visit.playerId());
        visits.withdrawUnconfirmedCareer(visit);
        return new UncertainCommit(failure);
    }

    /** Stable private outcomes for unavailable class actions at the trainer. */
    public enum Refusal {
        /** The class had already been chosen. */
        ALREADY_CONFIRMED,
        /** The full starter kit does not fit. */
        CAPACITY,
        /** The character lacks a confirmed class. */
        CLASS_REQUIRED,
        /** The character is fighting or defeated. */
        COMBAT,
        /** The course requirements are unmet. */
        COURSE_UNAVAILABLE,
        /** The exercise is absent, expired or belongs to a prior visit. */
        EXERCISE_EXPIRED,
        /** The trainee has no free points to spend. */
        POINTS_UNAVAILABLE,
        /** The selected exercise action fails its current objective. */
        PRACTICE_ACTION,
        /** The next practice step is too early. */
        PRACTICE_EARLY,
        /** The originally displayed target interaction no longer belongs to the course step. */
        PRACTICE_TARGET,
        /** The announced cast completed before the confirmed response. */
        PRACTICE_PHASE_ENDED,
        /** The current trainer is out of reach or unavailable. */
        TRAINER_REQUIRED,
        /** The confirmation was based on an outdated preview. */
        VERSION
    }

    /** Expected refusal a private client can interpret without interpreting exception text. */
    public static final class Rejected extends IllegalArgumentException {
        /** Serial version for the exception contract. */
        private static final long serialVersionUID = 1L;
        /** Stable bounded reason for the account adapter. */
        @lombok.Getter
        @lombok.experimental.Accessors(fluent = true)
        private final Refusal reason;

        /** @param reason specific unavailable precondition */
        private Rejected(Refusal reason) {
            super("CAREER_" + reason.name());
            this.reason = reason;
        }
    }

    /** A possible class change requires a fresh admission before accepting any more commands. */
    public static final class UncertainCommit extends IOException {
        /** Normal serialized exception contract. */
        private static final long serialVersionUID = 1L;

        /** @param failure original write failure */
        private UncertainCommit(IOException failure) {
            super("Career commit could not be reconciled", failure);
        }
    }

    /**
     * Exact time-bounded local practice objective, owned by a current server visit.
     * @param id exercise UUID
     * @param visit exact current trainee token
     * @param direction selected course
     * @param completed already accepted objectives in the current exercise
     * @param nextStep earliest simulation step for the upcoming objective
     * @param expiresAt exclusive wall-clock deadline
     * @param nextAction training apparatus action expected next
     * @param cue exact private interaction and its current target and timing
     */
    public record Trial(UUID id, UUID visit, String direction, int completed, long nextStep, Instant expiresAt,
                        String nextAction, Cue cue) { }

    /**
     * Private target state of one original objective. Course targets exist only on the owning trainee's apparatus.
     * @param id exact response identity, unique within the course even when targets repeat
     * @param target original target identity within this exact course
     * @param label authored course and target role
     * @param phase current training target phase
     * @param opened first step of the presented phase
     * @param due earliest accepted response step
     * @param until exclusive response deadline, or maximum long for an untimed objective
     */
    public record Cue(UUID id, UUID target, String label, String phase, long opened, long due, long until) { }

    /**
     * Result of an exercise action on the server-owned apparatus.
     * @param career confirmed career of the trainee
     * @param exercise present until the final objective is confirmed
     */
    public record Practice(Career career, Optional<Trial> exercise) { }
}
