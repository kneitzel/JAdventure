package de.jadventure.application.account;

import de.jadventure.application.cluster.ClusterAccess.BookingClosed;

import de.jadventure.business.world.trade.TradeRules;
import de.jadventure.facade.game.client.protocol.LocalPassage;
import de.jadventure.business.world.player.PlayerLocation;

import de.jadventure.application.world.CareerService;
import de.jadventure.application.world.CombatService;
import de.jadventure.application.world.CraftService;
import de.jadventure.application.world.EquipmentAppearance;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PersonalViews;
import de.jadventure.application.world.QuestService;
import de.jadventure.application.world.RewardService;
import de.jadventure.business.world.reward.LootBatch;
import de.jadventure.application.world.TownTrade;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.application.world.SocialService;
import de.jadventure.application.world.TravelService;
import de.jadventure.application.world.RunService;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.player.CarryingRules;
import de.jadventure.business.world.player.EquippedBag;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.travel.ClusterJourney;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CareerPreview;
import de.jadventure.facade.game.client.protocol.CareerState;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.EquipmentSlot;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.SavedOutfit;
import de.jadventure.facade.game.client.protocol.CombatAbility;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CombatOutcome;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.PendingCombatAction;
import de.jadventure.facade.game.client.protocol.PersonalEffect;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.LootEntry;
import de.jadventure.facade.game.client.protocol.LootBatchResult;
import de.jadventure.facade.game.client.protocol.LootExchange;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.SocialWire;
import de.jadventure.facade.game.client.protocol.RunExchange;
import de.jadventure.facade.game.client.protocol.RunDoor;
import com.google.protobuf.Struct;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Connect an authenticated account character to the authoritative world services.
 *
 * <p>Use {@link #enter(LocalAccounts.Hero)} after the account authority confirms ownership. Entry restores the
 * canonical player snapshot or initializes a new character, then binds the admitted visit to a personal view. Reconnect
 * and departure act on that exact visit. A failed final save can leave the visit eligible for an exact retry.</p>
 *
 * <h2>Simulation and replies</h2>
 *
 * <p>This adapter schedules independent area work and routes authorized commands to the service responsible for each
 * decision. Frames combine personal observations with confirmed command results. The attached visit controls the
 * perspective and access to private data.</p>
 */
@Singleton
public final class AccountWorld {
    /** Scheduler diagnostics without private client input. */
    private static final System.Logger LOG = System.getLogger(AccountWorld.class.getName());
    /** Bounded number of consecutive logical steps handled per scheduling turn. */
    private static final int CATCH_UP_LIMIT = 12;
    /** Initial map for new or returning account visitors. */
    @ConfigProperty(name = "jadventure.v2.accounts.start-map", defaultValue = "map:fundwiese")
    String startMap = "map:fundwiese";
    /** Named admission point on the initial map. */
    @ConfigProperty(name = "jadventure.v2.accounts.start-entry", defaultValue = "start")
    String startEntry = "start";
    /** Serial-world participants keyed by exact admitted tokens. */
    private final Map<Visit, Participant> active = new LinkedHashMap<>();
    /** Expired visits awaiting a confirmed public return. */
    private final Set<Visit> expiredVisits = new HashSet<>();
    /** One explicitly presented cluster travel price per exact attached visit. */
    private final Map<Visit, TravelQuote> clusterQuotes = new LinkedHashMap<>();
    /** Shared world service. */
    private final WorldMaps worlds;
    /** Visit lifecycle and movement. */
    private final PlayerVisits visits;
    /** Confirmed possessions and historical receipts. */
    private final PossessionService possessions;
    /** Durable character snapshots. */
    private final Persistence persistence;
    /** Authoritative personal views for connections that negotiated the dedicated capabilities. */
    private final PersonalViews personalViews;
    /** Commit public journeys through the same active visits. */
    private final TravelService travel;
    /** Personal dialogue and quest booking through the same active personal view. */
    private final QuestService quests;
    /** Owner-only claims from confirmed arena victories. */
    private final RewardService rewards;
    /** Normal merchant adapter with current scoped actor references. */
    private final TownTrade townTrade;
    /** Monotonic origin shared by movement, travel and view confirmation. */
    private final long clockOrigin = System.nanoTime();
    /** Trust one wall-clock origin so an area's delayed retry keeps its original deadline. */
    private final Instant wallOrigin = Instant.now();
    /** The same ordered combat service that authorizes travel. */
    private final CombatService combat;
    /** Latest global phase for which confirmed social inputs have been captured. */
    private long scheduledStep = -1;
    /** Limit shared clock diagnostics to one unsuccessful retry per server second. */
    private long nextPhaseWarning;
    /** Confirmed group membership epochs still needed by the slowest continuing active area. */
    private final NavigableMap<Long, Map<String, String>> groupEpochs = new TreeMap<>();
    /** Confirmed combat readiness step for newly admitted visits. */
    private final Map<Visit, Long> admissions = new LinkedHashMap<>();
    /** Visit-specific group and message authority. */
    private final SocialService social;
    /** Confirmed personal career and local trainer exercises. */
    private final CareerService careers;
    /** Personal workflow for confirmed craft operations. */
    private final CraftService crafts;
    /** Resolve each comparison input through its original approved source. */
    private final EquipmentInspection equipmentInspection;
    /** Private run admission, seats and per-instance gameplay. */
    private final RunService runs;
    /** Earliest next connected-seat checkpoint. */
    private Instant renewRunsAt = Instant.EPOCH;
    /** Active local account area. */
    private Zone zone;
    /** Last UTC second used for attempted per-area expiration. */
    private long lastGroundSweep = Long.MIN_VALUE;
    /** Increasing view revision and actor references. */
    private long revision;

    /**
     * Wire the existing world services for authenticated play.
     * @param worlds shared map service
     * @param visits visit lifecycle
     * @param possessions authoritative item service
     * @param persistence snapshot store
     * @param personalViews scoped observation authority
     * @param travel authoritative public travel service
     * @param social group and private communications authority
     * @param careers confirmed class and trainer authority
     * @param quests personal assignment and dialogue authority
     * @param combat registered combat authority
     * @param crafts authenticated workshop authority
     * @param runs private run lifecycle
     * @param rewards confirmed victory and original claims
     * @param townTrade personally scoped merchant entry points
     */
    public AccountWorld(WorldMaps worlds, PlayerVisits visits, PossessionService possessions, Persistence persistence,
                        PersonalViews personalViews, TravelService travel, SocialService social, CareerService careers, QuestService quests, CombatService combat, CraftService crafts, RunService runs, RewardService rewards, TownTrade townTrade) {
        this.worlds = worlds;
        this.visits = visits;
        this.possessions = possessions;
        this.persistence = persistence;
        this.personalViews = personalViews;
        this.travel = travel;
        this.social = social;
        this.careers = careers;
        this.quests = quests;
        this.combat = combat;
        this.crafts = crafts;
        equipmentInspection = new EquipmentInspection(possessions, personalViews, rewards, townTrade, quests);
        this.runs = runs;
        this.rewards = rewards;
        this.townTrade = townTrade;
    }

    /**
     * Read the permanent class of a verified roster entry without opening or advancing a world visit.
     * @param hero character already checked against the authenticated account's roster
     * @return confirmed class code, or empty if absent or unavailable
     */
    public String rosterVocation(LocalAccounts.Hero hero) {
        String id = "hero-" + hero.id();
        try {
            var snapshot = persistence.load("player/" + id);
            return snapshot instanceof Player player && id.equals(player.name())
                    ? player.career().map(career -> career.profession().name()).orElse("") : "";
        } catch (IOException unavailable) {
            return "";
        }
    }

    /**
     * Admit the character already checked by the account adapter using its private UUID-derived save address.
     * @param hero verified character identity
     * @return new exact visit token
     * @throws IOException if a snapshot cannot be read or written
     */
    public Visit enter(LocalAccounts.Hero hero) throws IOException {
        String id = "hero-" + hero.id();
        Player player;
        try {
            player = persistence.load("player/" + id);
        } catch (NoSuchFileException absent) {
            player = Player.builder().name(id).inventory(new Inventory(List.of())).build();
        }
        if (!id.equals(player.name())) {
            throw new IOException("Character snapshot does not match the confirmed identity");
        }
        var cluster = persistence.cluster();
        if (cluster.isEmpty()) {
            if (zone == null) {
                Zone loaded = worlds.openZone(startMap);
                persistence.save(loaded);
                zone = loaded;
            }
            return enter(hero, player, new AreaId("zone:" + zone.name()), false);
        }
        Player character = player;
        var pending = travel.pendingCluster(player);
        if (pending.isPresent()) {
            var journey = pending.orElseThrow();
            Instant now = cluster.orElseThrow().now();
            var target = now.isBefore(journey.recoverAt()) ? journey.arrival() : journey.source();
            return persistence.duringArea(target.areaId(), () -> {
                Visit arrival = travel.finishCluster(character, journey);
                try {
                    social.connect(arrival, hero.name(), now);
                } catch (IOException | RuntimeException failure) {
                    visits.leave(arrival);
                    throw failure;
                }
                active.put(arrival, new Participant(character, hero, ++revision));
                long admitted = step(System.nanoTime());
                admissions.put(arrival, admitted);
                combat.admitAt(arrival, admitted);
                return arrival;
            });
        }
        var recovery = runs.clusterRecovery(player, cluster.orElseThrow().now());
        if (recovery.isPresent()) {
            var destination = recovery.orElseThrow();
            return persistence.duringArea(destination.areaId(), () -> {
                runs.recoverCluster(character, destination);
                return enter(hero, character, destination.areaId(), true);
            });
        }
        AreaId area = player.location().map(location -> location.areaId()).or(() -> cluster.orElseThrow().startArea())
                .orElseThrow(() -> new IOException("This node has no authorized public entry"));
        return persistence.duringArea(area, () -> enter(hero, character, area, true));
    }

    /**
     * Admit and publish only a confirmed character within the checked runtime authority.
     * @param hero verified identity
     * @param player restored or newly created player
     * @param start default local public entry
     * @param cluster whether a saved area's route was explicitly checked
     * @return exact active visit
     * @throws IOException if the location or current snapshot cannot be confirmed
     */
    private Visit enter(LocalAccounts.Hero hero, Player player, AreaId start, boolean cluster) throws IOException {
        var location = player.location();
        var savedArea = location.map(saved -> saved.areaId()).orElse(start);
        Visit visit;
        var privateArrival = runs.restore(player, cluster ? persistence.cluster().orElseThrow().now() : Instant.now());
        if (privateArrival.isPresent()) {
            visit = privateArrival.orElseThrow();
        } else if (location.isPresent() && savedArea.zoneMapId().isPresent()
                && (travel.ownsArrival(player, savedArea) || runs.ownsReturn(player, savedArea))) {
            visit = visits.restoreArrival(player);
        } else if (cluster && location.isPresent()) {
            visit = visits.restore(player);
        } else {
            try {
                visit = location.isPresent() && savedArea.equals(start)
                        ? visits.restore(player) : visits.enter(player, start, startEntry);
            } catch (IllegalArgumentException unavailable) {
                visit = visits.enter(player, start, startEntry);
            }
        }
        try {
            persistence.save(player);
            social.connect(visit, hero.name(), Instant.now());
        } catch (IOException | RuntimeException failure) {
            if (privateArrival.isPresent()) {
                try {
                    runs.release(visit, Instant.now(), false);
                } catch (IOException | RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            visits.leave(visit);
            throw failure;
        }
        active.put(visit, new Participant(player, hero, ++revision));
        long admitted = step(System.nanoTime());
        admissions.put(visit, admitted);
        combat.admitAt(visit, admitted);
        return visit;
    }

    /**
     * Retry the final snapshot and release while it is still the exact world binding.
     * @param visit ending visit no longer authorized for transport commands
     * @param now current combat wall clock
     * @param disconnectedAt original involuntary disconnect, or null after explicit departure
     * @return whether the final save and release are complete
     * @throws IOException if the final snapshot cannot be saved
     */
    public boolean finishLeave(Visit visit, Instant now, Instant disconnectedAt) throws IOException {
        if (!active.containsKey(visit)) {
            return true;
        }
        return persistence.duringArea(visit.location().areaId(), () -> confirmLeave(visit, now, disconnectedAt));
    }

    /**
     * Finish an ended visit under its current storage authority.
     * @param visit exact closing visit
     * @param now authoritative close time
     * @param disconnectedAt original involuntary disconnect, or null after explicit departure
     * @return whether the save and release are confirmed
     * @throws IOException if the save could not be completed
     */
    private boolean confirmLeave(Visit visit, Instant now, Instant disconnectedAt) throws IOException {
        if (!active.containsKey(visit)) {
            return true;
        }
        try {
            if (!combat.finishLeaving(visit, now, player -> runs.saveDeparture(visit, now, disconnectedAt))) {
                return false;
            }
        } catch (IllegalStateException unavailable) {
            if (current(visit)) {
                throw unavailable;
            }
        }
        active.remove(visit);
        clusterQuotes.remove(visit);
        expiredVisits.remove(visit);
        admissions.remove(visit);
        revision++;
        return true;
    }

    /**
     * Retract transport-owned state while a previously admitted figure waits to be released.
     * @param visit exact former transport authorization
     * @param now authoritative disconnect time
     */
    public void suspend(Visit visit, Instant now) {
        quests.withdraw(visit);
        townTrade.withdraw(visit);
        social.disconnect(visit, now);
        combat.stopControls(visit);
    }

    /**
     * Rebind fresh private social state to the exact visit held for combat.
     * @param visit checked and retained visit
     * @param now authoritative reconnect time
     * @throws IOException if the character's preferences cannot be restored
     */
    public void reconnect(Visit visit, Instant now) throws IOException {
        var participant = active.get(visit);
        visits.requireCurrent(visit);
        if (participant == null) {
            throw new IllegalStateException("No active account participant");
        }
        social.connect(visit, participant.hero().name(), now);
    }

    /**
     * Preserve the confirmed character state while cancelling the previous connection's controls.
     * @param visit live visit being transferred between connections
     * @throws IllegalStateException if the visit is no longer active
     */
    public void stop(Visit visit) {
        quests.withdraw(visit);
        townTrade.withdraw(visit);
        social.transfer(visit, visit, Instant.now());
        combat.stopControls(visit);
    }

    /**
     * Check the exact world binding before attempting cleanup or movement.
     * @param visit exact previous or current visit
     * @return whether the world registry still recognizes the visit
     */
    public boolean current(Visit visit) {
        try {
            return persistence.duringArea(visit.location().areaId(), () -> {
                visits.requireCurrent(visit);
                return true;
            });
        } catch (IOException | IllegalStateException stale) {
            return false;
        }
    }

    /**
     * Confirm each due logical phase across the active account areas in shared clock order.
     * @param now current monotonic time
     * @return whether the scheduler published a new phase that can affect client state
     */
    public boolean advance(long now) {
        Instant wall = Instant.now();
        var vanished = active.keySet().stream().filter(visit -> !current(visit)).toList();
        vanished.forEach(this::discardStaleRunVisit);
        boolean renew = !wall.isBefore(renewRunsAt);
        boolean announced = false;
        if (renew) {
            var cluster = persistence.cluster();
            if (cluster.isPresent()) {
                var status = cluster.orElseThrow().controlStatus(Optional.empty());
                if (status.ready()) {
                    announced = social.maintenance(status.maintenance());
                }
            }
            renewRunsAt = wall.plusSeconds(5);
            for (Visit visit : active.keySet()) {
                if (!expiredVisits.contains(visit)) {
                    try {
                        persistence.duringArea(visit.location().areaId(), () -> {
                            runs.renew(visit, wall);
                            return null;
                        });
                    } catch (IOException unavailable) {
                        logPhaseFailure("Retrying a private run seat checkpoint");
                    }
                }
            }
        }
        long current = step(now);
        if (active.isEmpty()) {
            scheduledStep = current - 1;
            groupEpochs.clear();
        }
        if (!active.isEmpty()) {
            captureClockInputs(current);
        }
        var anchors = new LinkedHashMap<AreaId, Visit>();
        active.keySet().stream().filter(visit -> ((!expiredVisits.contains(visit) && visits.acceptsGameplay(visit))
                || visit.ammunitionPending()) && admissions.getOrDefault(visit, 0L) <= scheduledStep)
                .forEach(visit -> anchors.putIfAbsent(visit.location().areaId(), visit));
        boolean changed = announced || !vanished.isEmpty();
        long retainFrom = scheduledStep;
        for (Visit anchor : anchors.values()) {
            changed |= advanceArea(anchor);
            retainFrom = Math.min(retainFrom, combat.nextStep(anchor, scheduledStep));
        }
        var keep = groupEpochs.floorKey(retainFrom);
        if (keep != null) {
            groupEpochs.headMap(keep, false).clear();
        }
        changed |= expireGround(wall);
        if (changed) {
            revision++;
        }
        if (renew) {
            try {
                runs.expireDue(wall);
            } catch (IOException unavailable) {
                // Retry the terminal marker at the next checkpoint. Expired deadlines still reject all admission.
            }
        }
        return changed;
    }

    /**
     * Capture every scheduled social decision, storing only changes needed for independent area retries.
     * @param current current monotonic world phase
     */
    private void captureClockInputs(long current) {
        long next = scheduledStep < 0 ? current : scheduledStep + 1;
        for (long due = next; due <= current && due - next < CATCH_UP_LIMIT; due++) {
            Instant wall = phaseTime(due);
            social.tick(wall, due * CombatService.STEP_NANOS);
            var groups = social.activeGroups(wall);
            if (groupEpochs.isEmpty() || !groupEpochs.lastEntry().getValue().equals(groups)) {
                groupEpochs.put(due, groups);
            }
            scheduledStep = due;
        }
    }

    /**
     * Advance one exact area independently with its original due clocks and group snapshots.
     * @param anchor checked current loaded area authority
     * @return whether that area completed one or more phases
     */
    private boolean advanceArea(Visit anchor) {
        long next = combat.nextStep(anchor, scheduledStep);
        boolean changed = false;
        for (long due = next; due <= scheduledStep && due - next < CATCH_UP_LIMIT; due++) {
            var groups = groupEpochs.floorEntry(due);
            try {
                long phase = due;
                persistence.duringArea(anchor.location().areaId(), () -> {
                    combat.advance(anchor, phase, phaseTime(phase), groups == null ? Map.of() : groups.getValue());
                    return null;
                });
            } catch (IOException unavailable) {
                if (combat.completedStep(anchor) < due) {
                    logPhaseFailure("Retrying an unavailable area's ordered combat phase");
                    break;
                }
                logPhaseFailure("Retrying pending rewards after world advancement");
            }
            changed = true;
        }
        return changed;
    }

    /**
     * Report active phase failures without logging each retry or any player or piece information.
     * @param message static failure stage
     */
    private void logPhaseFailure(String message) {
        if (scheduledStep >= nextPhaseWarning) {
            LOG.log(System.Logger.Level.WARNING, message);
            nextPhaseWarning = scheduledStep + 20;
        }
    }

    /**
     * Recover the original wall deadline associated with a confirmed monotonic phase.
     * @param due original phase number
     * @return the same instant even when a storage retry completes later
     */
    private Instant phaseTime(long due) {
        return wallOrigin.plusNanos(due * CombatService.STEP_NANOS);
    }

    /**
     * Expire timed loose pieces at most once per second in each currently visited area.
     * @param now authoritative real time
     * @return whether a ground change was durably confirmed
     */
    private boolean expireGround(Instant now) {
        if (now.getEpochSecond() == lastGroundSweep) {
            return false;
        }
        lastGroundSweep = now.getEpochSecond();
        var seen = new java.util.HashSet<AreaId>();
        boolean changed = false;
        for (Visit visit : active.keySet()) {
            if (!expiredVisits.contains(visit) && seen.add(visit.location().areaId())) {
                try {
                    changed |= persistence.duringArea(visit.location().areaId(), () -> possessions.expireDrops(visit, now));
                } catch (IOException unavailable) {
                    LOG.log(System.Logger.Level.WARNING, "Could not commit expired ground pieces");
                }
            }
        }
        return changed;
    }

    /**
     * Confirm one authenticated movement, item action or read-only receipt request.
     * @param visit exact token authorized by the current connection
     * @param play generated intent
     * @param request connection sequence
     * @return private confirmation
     * @throws IOException if underlying storage fails
     */
    public Account play(Visit visit, Play play, long request) throws IOException {
        return play(visit, play, request, null);
    }

    /**
     * Confirm a command in the optional personal view, retaining ordinary exact-order receipt semantics.
     * @param visit current authorized token
     * @param play generated intent
     * @param request connection sequence
     * @param view current personal-view session or null for the narrow dialect
     * @return private confirmation
     * @throws IOException if underlying storage fails
     */
    public Account play(Visit visit, Play play, long request, PersonalViews.Session view) throws IOException {
        return persistence.duringArea(visit.location().areaId(), () -> scopedPlay(visit, play, request, view));
    }

    /**
     * Execute one exact gameplay action under its area's authorized store scope.
     * @param visit current authorized token
     * @param play generated input
     * @param request connection sequence
     * @param view current personal-view session when negotiated
     * @return confirmed response
     * @throws IOException if the operation cannot complete
     */
    private Account scopedPlay(Visit visit, Play play, long request, PersonalViews.Session view) throws IOException {
        visits.requireCurrent(visit);
        if (view != null && !view.belongsTo(visit)) {
            throw new IllegalArgumentException("VIEW_REQUIRED");
        }
        var answer = Account.newBuilder().setVersion(AccountWire.VERSION).setRequest(request).setOperation("play");
        if (visit.ammunitionPending()) {
            return answer.setMessage("CLOCK_PENDING").build();
        }
        if (play.hasCraft()) {
            if (play.getAllFields().size() != 1) {
                return answer.setMessage("WORK_UNAVAILABLE").build();
            }
            try {
                return answer.setPlay(Play.newBuilder().setCraft(AccountCraft.execute(crafts, visit, play.getCraft(),
                        (selection, now) -> equipmentInspection.piece(visit, view, selection, now)))).build();
            } catch (IllegalArgumentException unavailable) {
                String reason = unavailable.getMessage();
                return answer.setMessage(reason != null && reason.matches("WORK_[A-Z_]{1,28}") ? reason : "WORK_UNAVAILABLE").build();
            }
        }
        if (play.hasCombatOrder()) {
            if (view == null) {
                return answer.setMessage("VIEW_REQUIRED").build();
            }
            if (play.getAllFields().size() != 1) {
                return answer.setMessage("MIXED_COMBAT_ORDER").build();
            }
            return answer.setPlay(Play.newBuilder().setCombatState(combat(visit, view, play.getCombatOrder()))).build();
        }
        if (play.hasCareerOrder()) {
            if (play.getAllFields().size() != 1) {
                return answer.setMessage("MIXED_CAREER_ORDER").build();
            }
            try {
                return answer.setPlay(Play.newBuilder().setCareerState(career(visit, play.getCareerOrder()))
                        .setTick(step(System.nanoTime()))).build();
            } catch (CareerService.Rejected unavailable) {
                return answer.setMessage("CAREER_" + unavailable.reason().name()).build();
            } catch (CareerService.UncertainCommit uncertain) {
                quests.withdraw(visit);
                townTrade.withdraw(visit);
                social.disconnect(visit, Instant.now());
                active.remove(visit);
                admissions.remove(visit);
                revision++;
                throw uncertain;
            }
        }
        if (play.hasSwap()) {
            if (view == null || play.getAllFields().size() != 1) {
                return answer.setMessage("SWAP_UNAVAILABLE").build();
            }
            try {
                return answer.setPlay(Play.newBuilder().setSwap(townTrade.swap(visit, view, play.getSwap(), Instant.now()))).build();
            } catch (IllegalArgumentException | ArithmeticException unavailable) {
                return answer.setMessage("SWAP_UNAVAILABLE").build();
            }
        }
        if ("travel-options".equals(play.getAction())) {
            if (play.getAllFields().size() != 1) {
                return answer.setMessage("TRAVEL_UNAVAILABLE").build();
            }
            return answer.setPlay(publicExits(visit, play.getAction())).build();
        }
        if (play.hasLoot() || play.hasMarket()) {
            if (play.getAllFields().size() != 1) {
                return answer.setMessage("INVALID_ORDER").build();
            }
            Instant now = Instant.now();
            if (play.hasLoot()) {
                return answer.setPlay(Play.newBuilder().setLoot(loot(visit, play.getLoot(), now))).build();
            }
            if (view == null) {
                return answer.setMessage("MARKET_UNAVAILABLE").build();
            }
            try {
                return answer.setPlay(Play.newBuilder().setMarket(townTrade.execute(visit, view, play.getMarket(), now))).build();
            } catch (TradeRules.Rejected rejected) {
                return answer.setMessage("MARKET_" + rejected.reason().name()).build();
            } catch (BookingClosed maintenance) {
                return answer.setMessage(maintenance.getMessage()).build();
            } catch (ArithmeticException overflow) {
                return answer.setMessage("MARKET_PRICE_OVERFLOW").build();
            } catch (IllegalArgumentException unavailable) {
                return answer.setMessage("MARKET_UNAVAILABLE").build();
            }
        }
        if (play.hasQuest() || "quest".equals(play.getAction())) {
            if (view == null || !play.hasQuest() || !"quest".equals(play.getAction()) || play.getAllFields().size() != 2) {
                return answer.setMessage("QUEST_UNAVAILABLE").build();
            }
            try {
                return answer.setPlay(quests.execute(view, play.getQuest())).build();
            } catch (IllegalArgumentException rejected) {
                return answer.setMessage("QUEST_UNAVAILABLE").build();
            }
        }
        if (play.hasReceiptQuery()) {
            if (!play.getAction().isEmpty() || !play.getActionId().isEmpty() || !play.getItem().isEmpty()
                    || play.hasCarryingOrder()) {
                return answer.setMessage("MIXED_RECEIPT_QUERY").build();
            }
            UUID id = UUID.fromString(play.getReceiptQuery());
            var receipt = possessions.receipt(visit, id);
            return receipt.map(value -> answer.setPlay(Play.newBuilder().setReceipt(receipt(value))).build())
                    .orElseGet(() -> answer.setMessage("RECEIPT_UNAVAILABLE").build());
        }
        if ("inventory".equals(play.getAction())) {
            if (play.hasCarryingOrder() || !play.getItem().isEmpty() || !play.getActionId().isEmpty()) {
                return answer.setMessage("MIXED_INVENTORY_QUERY").build();
            }
            return answer.setPlay(Play.newBuilder().setCarryingState(carrying(possessions.inventory(visit)))).build();
        }
        if ("move".equals(play.getAction())) {
            double x = play.getX();
            double y = play.getY();
            var map = visits.map(visit);
            if (!(x >= 0 && x < map.width() && y >= 0 && y < map.height())) {
                return answer.setMessage("INVALID_TARGET").build();
            }
            social.manualMove(visit);
            var cell = new Cell((int) x, (int) y);
            Gait gait = "RUN".equalsIgnoreCase(play.getGait()) ? Gait.RUN : Gait.WALK;
            String outcome = view == null ? visits.requestMove(visit, cell, gait, step(System.nanoTime()) * CombatService.STEP_NANOS).name()
                    : personalViews.walk(view, cell, gait, step(System.nanoTime()) * CombatService.STEP_NANOS) ? "ACCEPTED" : "UNAVAILABLE";
            return answer.setMessage(outcome).build();
        }
        if (view != null && "approach".equals(play.getAction())) {
            social.manualMove(visit);
            boolean accepted = personalViews.approach(view, Long.parseLong(play.getItem()), step(System.nanoTime()) * CombatService.STEP_NANOS);
            return answer.setMessage(accepted ? "ACCEPTED" : "UNAVAILABLE").build();
        }
        Action action = switch (play.getAction()) {
            case "pickup" -> Action.PICKUP;
            case "equip" -> Action.EQUIP;
            case "unequip" -> Action.UNEQUIP;
            case "drop" -> Action.DROP;
            case "destroy" -> Action.DESTROY;
            case "store" -> Action.STORE;
            case "retrieve" -> Action.RETRIEVE;
            case "split" -> Action.SPLIT;
            case "merge" -> Action.MERGE;
            case "equipBag" -> Action.EQUIP_BAG;
            case "unequipBag" -> Action.UNEQUIP_BAG;
            case "pack" -> Action.PACK;
            case "unpack" -> Action.UNPACK;
            case "gearSave" -> Action.SAVE_SET;
            case "gearApply" -> Action.APPLY_SET;
            default -> throw new IllegalArgumentException("UNKNOWN_ACTION");
        };
        if (action == Action.PICKUP && play.hasCarryingOrder()) {
            return answer.setMessage("INVALID_ORDER").build();
        }
        UUID orderId = UUID.fromString(play.getActionId());
        var now = Instant.now();
        var arguments = play.getCarryingOrder();
        Long expected = play.hasInventoryRevision() ? play.getInventoryRevision() : null;
        String handle = "";
        UUID piece;
        if (action == Action.PICKUP && view != null) {
            handle = play.getItem();
            var existing = possessions.receipt(visit, orderId);
            if (existing.isPresent()) {
                var recorded = existing.orElseThrow();
                if (recorded.order().action() != Action.PICKUP || recorded.order().groundHandle().isEmpty()
                        || !recorded.order().groundHandle().equals(handle)
                        || !java.util.Objects.equals(recorded.order().expectedRevision(), expected)) {
                    return answer.setMessage("ORDER_MISMATCH").build();
                }
                var confirmed = possessions.submit(visit, recorded.order(), now);
                return answer.setPlay(Play.newBuilder().setReceipt(receipt(confirmed))).build();
            }
            var target = personalViews.groundTarget(view, play.getItem(), now);
            if (target.isEmpty()) {
                return answer.setMessage("UNAVAILABLE").build();
            }
            piece = target.orElseThrow();
        } else {
            piece = action.equipmentSet() && play.getItem().isEmpty() ? null : UUID.fromString(play.getItem());
        }
        UUID target = arguments.getTarget().isEmpty() ? null : UUID.fromString(arguments.getTarget());
        EquippedBag.Slot slot = arguments.getSlot().isEmpty() ? null : EquippedBag.Slot.valueOf(arguments.getSlot());
        var order = new PossessionReceipt.Order(orderId, action, piece, target, arguments.getAmount(), handle,
                expected, arguments.getOutfit(), slot, arguments.getAcceptLoss());
        var result = possessions.submit(visit, order, now);
        revision++;
        return answer.setPlay(Play.newBuilder().setReceipt(receipt(result))).build();
    }

    /**
     * Project one bounded page of original private rewards or confirm one exact claim order.
     * @param visit current authorized character
     * @param request owner-only query or claim
     * @param now authoritative server time
     * @return private generated request result
     * @throws IOException if a confirmed inbox or result cannot be read or saved
     * @throws IllegalArgumentException if the request contains an invalid operation or mixed fields
     */
    private LootExchange loot(Visit visit, LootExchange request, Instant now) throws IOException {
        var response = LootExchange.newBuilder().setCommand(request.getCommand());
        if (!request.getUnknownFields().asMap().isEmpty()) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
        return switch (request.getCommand()) {
            case LIST -> {
                if (request.getAllFields().size() != (request.getPage() == 0 ? 1 : 2)) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                int pageSize = 32;
                long skip = Integer.toUnsignedLong(request.getPage()) * pageSize;
                var inbox = rewards.inbox(visit, now);
                var claims = inbox.openClaims();
                response.setExperience(inbox.experience()).setCopperBalance(inbox.copperBalance())
                        .setMinimumQuality(inbox.minimumQuality());
                inbox.moreClaims().ifPresent(response::setMoreClaims);
                claims.stream().skip(skip).limit(pageSize).forEach(claim -> {
                    var piece = claim.piece();
                    response.addEntries(LootEntry.newBuilder().setId(piece.pieceId().toString()).setLabel(piece.name())
                            .setUnits(piece.quantity().toString()).setExpiresMs(claim.permanent() ? 0 : claim.expiresAt().toEpochMilli())
                            .setRequired(claim.required()).setQuality(claim.quality().name()));
                });
                if (skip + pageSize < claims.size()) {
                    response.setNextPage(request.getPage() + 1);
                }
                yield response.build();
            }
            case CLAIM -> {
                if (request.getAllFields().size() != 3 || request.getClaim().isEmpty() || request.getOrder().isEmpty()) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                var order = new PossessionReceipt.Order(UUID.fromString(request.getOrder()), Action.CLAIM,
                        UUID.fromString(request.getClaim()));
                var confirmed = rewards.collect(visit, order, now);
                revision++;
                yield response.setResult(receipt(confirmed)).build();
            }
            case CLAIM_BATCH -> {
                if (request.getOrder().isEmpty() || request.getAllFields().size() != (request.getClaimsCount() == 0 ? 2 : 3)
                        || request.getClaimsCount() > LootBatch.LIMIT) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                var selected = request.getClaimsList().stream().map(UUID::fromString).toList();
                var result = rewards.collectBatch(visit, UUID.fromString(request.getOrder()), selected, now);
                revision++;
                yield response.setBatch(lootBatch(result)).build();
            }
            case BATCH_RECEIPT -> {
                if (request.getOrder().isEmpty() || request.getAllFields().size() != 2) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                yield response.setBatch(lootBatch(rewards.batchReceipt(visit, UUID.fromString(request.getOrder())))).build();
            }
            case SET_PREFERENCE -> {
                if (!request.hasMinimumQuality() || request.getAllFields().size() != 2) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                yield response.setMinimumQuality(rewards.minimumQuality(visit, request.getMinimumQuality())).build();
            }
            default -> throw new IllegalArgumentException("INVALID_ORDER");
        };
    }

    /**
     * Project only the exact authorized collector result and its original remaining-claims hint.
     * @param receipt already committed private result or an indistinguishable unavailable receipt
     * @return owner-only generated batch result
     */
    private static LootBatchResult lootBatch(LootBatch receipt) {
        return LootBatchResult.newBuilder().setOrder(receipt.order().toString()).setStatus(receipt.status().name())
                .setMore(receipt.more()).addAllClaimed(receipt.claimed().stream().map(UUID::toString).toList()).build();
    }

    /**
     * Execute a private social action for the currently authorized world visit.
     * @param visit current exact account-controlled visit
     * @param intent generated special payload
     * @param request connection sequence
     * @return private generated answer
     * @throws IOException if a preference write fails
     * @throws IllegalArgumentException if an action or authority is invalid
     * @throws IllegalStateException if the visit is no longer active
     */
    public Account social(Visit visit, Struct intent, long request) throws IOException {
        var answer = persistence.duringArea(visit.location().areaId(), () ->
                social.apply(visit, AccountSocial.read(intent), Instant.now(), step(System.nanoTime()) * CombatService.STEP_NANOS));
        return Account.newBuilder().setVersion(AccountWire.VERSION).setRequest(request).setOperation(SocialWire.OPERATION)
                .setSpecial(AccountSocial.write(answer)).build();
    }

    /**
     * Remove the group seat on an authorized explicit world exit.
     * @param visit current exact account visit
     */
    public void exitSocial(Visit visit) {
        social.exit(visit, Instant.now());
    }

    /**
     * Dispatch one local career command and project only the calling character's confirmed state.
     * @param visit current authorized character
     * @param order generated private command
     * @return own progression and any current exercise objective, or a read-only class proposal
     * @throws IOException if a confirmed career or reward cannot be read or written
     */
    private CareerState career(Visit visit, CareerOrder order) throws IOException {
        Instant now = Instant.now();
        long step = step(System.nanoTime());
        String choice = order.getChoice();
        if (order.getOperation() == CareerOrder.Operation.PREVIEW) {
            Profession proposed = Profession.valueOf(choice.toUpperCase(Locale.ROOT));
            return CareerState.newBuilder().setPreview(CareerPreview.newBuilder().setProfession(proposed.name())
                    .addAllEquipment(careers.previewEquipment(visit, proposed)).addAllDirections(proposed.paths())).build();
        }
        var current = switch (order.getOperation()) {
            case STATUS -> careers.trainingStatus(visit, step, now);
            case CHOOSE -> new CareerService.Practice(careers.choose(visit, Profession.valueOf(
                    choice.toUpperCase(Locale.ROOT)), now), Optional.empty());
            case ALLOCATE -> new CareerService.Practice(careers.allocate(visit, Career.Attribute.valueOf(
                    choice.toUpperCase(Locale.ROOT)), order.getExpectedVersion(), now), Optional.empty());
            case SPECIALIZE -> new CareerService.Practice(careers.specialize(visit,
                    choice, order.getExpectedVersion(), now), Optional.empty());
            case START_EXERCISE -> {
                var exercise = careers.beginTrial(visit, choice, step, now);
                yield new CareerService.Practice(careers.view(visit, now).orElseThrow(), Optional.of(exercise));
            }
            case PRACTICE -> careers.practice(visit, UUID.fromString(order.getExercise()),
                    UUID.fromString(order.getPracticeObjective()), choice, step, now);
            case PREVIEW, UNRECOGNIZED -> throw new IllegalArgumentException("UNKNOWN_CAREER_ORDER");
        };
        if (current.career() == null) {
            return CareerState.newBuilder().addAllProfessions(java.util.Arrays.stream(Profession.values()).map(Profession::name).toList()).build();
        }
        var career = current.career();
        var vitals = careers.vitals(visit);
        var state = CareerState.newBuilder().setProfession(career.profession().name()).setLevel(career.level())
                .setExperience(career.experience()).setExperienceTowardNext(career.rest()).setFreePoints(career.freePoints())
                .setBankedPoints(career.bankedPoints()).setVersion(career.version()).setResource(vitals.resource().name())
                .setResourceAmount(vitals.energy()).setResourceLimit(vitals.resourceLimit())
                .addAllDirections(career.profession().paths()).addAllLearned(career.learned().stream().sorted().toList())
                .setDirection(career.active()).setTechnique(career.profession().technique().value());
        for (var attribute : Career.Attribute.values()) {
            state.putAttributes(attribute.name(), career.stats().get(attribute.ordinal()));
        }
        current.exercise().ifPresent(trial -> {
            var cue = trial.cue();
            state.setExercise(trial.id().toString()).setNextPractice(trial.nextAction())
                    .setPractice(de.jadventure.facade.game.client.protocol.PracticeCue.newBuilder()
                            .setId(cue.id().toString()).setTarget(cue.target().toString()).setLabel(cue.label())
                            .setPhase(cue.phase()).setOpenedStep(cue.opened()).setDueStep(cue.due())
                            .setUntilStep(cue.until() == Long.MAX_VALUE ? 0 : cue.until()));
        });
        return state.build();
    }

    /**
     * Open the view for an exact admitted character and project only public display labels.
     * @param visit token from the authenticated account connection
     * @return personal-view scope with no issued permissions yet
     */
    public PersonalViews.Session observe(Visit visit) {
        return personalViews.open(visit, (target, storedName) ->
                Optional.ofNullable(active.get(target)).map(participant -> new PersonalViews.Appearance(
                        participant.hero().name(), participant.hero().race(), participant.hero().form())));
    }

    /**
     * Release authorized scene changes and the recipient's own confirmed inventory.
     * @param visit exact currently authorized visit
     * @param view negotiated personal view
     * @param base the client-confirmed view sequence
     * @return current frame with private holdings for the receiving account
     * @throws IOException if private exploration cannot be restored or saved
     */
    public Play personalFrame(Visit visit, PersonalViews.Session view, long base) throws IOException {
        return persistence.duringArea(visit.location().areaId(), () -> scopedFrame(visit, view, base));
    }

    /**
     * Release authorized scene data under the current activation, including exploration writes.
     * @param visit current authorized visit
     * @param view exact view for this recipient
     * @param base current client sequence
     * @return personally authorized scene
     * @throws IOException if scene state cannot be restored or written
     */
    private Play scopedFrame(Visit visit, PersonalViews.Session view, long base) throws IOException {
        visits.requireCurrent(visit);
        if (!view.belongsTo(visit)) {
            throw new IllegalArgumentException("VIEW_REQUIRED");
        }
        if (base < 0) {
            throw new IllegalArgumentException("Invalid personal view base");
        }
        var frame = personalViews.frame(view, base, base == 0);
        Instant now = Instant.now();
        return frame.toBuilder().setCombatState(privateCombat(CombatState.newBuilder(),
                combat.personal(visit, null, now, social.activeGroups(now)))).build();
    }

    /**
     * Submit or read a public travel order through the already authenticated V2 protocol.
     * @param visit current exact character visit
     * @param play generated travel command
     * @param request connection sequence
     * @return private confirmation and authoritative visit for future requests
     * @throws IOException if a snapshot cannot be read or committed
     * @throws IllegalArgumentException if the order or typed exit syntax is invalid
     * @throws IllegalStateException if the supplied visit is stale
     */
    public TravelReply travel(Visit visit, Play play, long request) throws IOException {
        long clock = System.nanoTime();
        if ("travel".equals(play.getAction())) {
            advance(clock);
        }
        return persistence.duringArea(visit.location().areaId(), () -> scopedTravel(visit, play, request, step(clock)));
    }

    /**
     * Offer authored public transitions at the actual confirmed current position.
     * @param visit exact currently authorized departure
     * @param action read-only account route name
     * @return bounded route display without a confirmation or mutation
     * @throws IOException if the current visit cannot be resolved
     */
    private Play publicExits(Visit visit, String action) throws IOException {
        var result = Play.newBuilder().setAction(action);
        travel.exits(visit).forEach(exit -> result.addPublicExits(de.jadventure.facade.game.client.protocol.PublicExit.newBuilder()
                .setRoute(exit.route()).setDestination(exit.destination()).setEntry(exit.entry())));
        return result.build();
    }

    /**
     * Validate the authorized source and dispatch a local journey or original receipt query.
     * @param visit current visit
     * @param play generated travel operation
     * @param request connection sequence
     * @param step ordered simulation phase for the request
     * @return confirmed response
     * @throws IOException if a save or load fails
     */
    private TravelReply scopedTravel(Visit visit, Play play, long request, long step) throws IOException {
        var answer = Account.newBuilder().setVersion(AccountWire.VERSION).setRequest(request).setOperation("play");
        boolean historic = play.getAction().equals("travel-receipt");
        boolean hasQuote = play.hasPassageQuote();
        if (hasQuote && (historic || "travel-preview".equals(play.getAction()) || persistence.cluster().isPresent())
                || play.getAllFields().size() != (historic ? 2 : hasQuote ? 4 : 3)
                || historic && !play.getItem().isEmpty() || !historic && play.getItem().isEmpty()) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
        UUID order = UUID.fromString(play.getActionId());
        if (historic) {
            var recorded = travel.clusterReceipt(visit.playerId().substring("player:".length()), order);
            if (recorded.isPresent()) {
                return new TravelReply(visit, clusterAnswer(answer, recorded.orElseThrow()));
            }
            var receipt = travel.receipt(visit, order);
            return new TravelReply(visit, receipt.map(value -> travelAnswer(answer, value))
                    .orElseGet(() -> answer.setMessage("RECEIPT_UNAVAILABLE").build()));
        }
        String[] exit = play.getItem().split("/", -1);
        if (exit.length != 2) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
        if (!"travel-preview".equals(play.getAction()) && (scheduledStep < step || combat.completedStep(visit) < step)) {
            var recorded = travel.receipt(visit, order);
            var expected = new TravelJournal.Order(order, new AreaId(exit[0]), exit[1]);
            if (recorded.isPresent() && !recorded.orElseThrow().order().equals(expected)) {
                throw new IllegalArgumentException("TRAVEL_ORDER_CONFLICT");
            }
            return new TravelReply(visit, recorded.map(value -> travelAnswer(answer, value))
                    .orElseGet(() -> answer.setMessage("CLOCK_PENDING").build()));
        }
        if (persistence.cluster().isPresent() && !Optional.ofNullable(visits.map(visit).transitions().get(exit[1]))
                .map(transition -> transition.destination().equals(visit.location().areaId())).orElse(false)) {
            return clusterTravel(visit, play, order, exit, answer);
        }
        if ("travel-preview".equals(play.getAction())) {
            Instant now = Instant.now();
            var quote = travel.preview(visit, new TravelJournal.Order(order, new AreaId(exit[0]), exit[1]), now, social.activeGroups(now));
            return new TravelReply(visit, answer.setMessage("TRAVEL_QUOTED").setPlay(Play.newBuilder()
                    .setActionId(order.toString()).setItem(play.getItem()).setNotice(Long.toString(quote.passage().fare()))
                    .setX(quote.arrival().cell().x()).setY(quote.arrival().cell().y())
                    .setLocalPassage(passage(quote.passage(), quote.arrival()).setQuoteUntilMs(quote.until().toEpochMilli())
                            .setQuote(quote.id().toString()))).build());
        }
        TravelService.Result result;
        try {
            Instant now = Instant.now();
            result = travel.submit(visit, new TravelJournal.Order(order, new AreaId(exit[0]), exit[1]),
                    hasQuote ? UUID.fromString(play.getPassageQuote()) : null, step, now, social.activeGroups(now));
        } catch (TravelService.UncertainCommit uncertain) {
            quests.withdraw(visit);
            townTrade.withdraw(visit);
            social.disconnect(visit, Instant.now());
            active.remove(visit);
            admissions.remove(visit);
            revision++;
            throw uncertain;
        }
        if (result.visit() != visit) {
            quests.withdraw(visit);
            townTrade.withdraw(visit);
            Participant participant = active.remove(visit);
            admissions.remove(visit);
            long admitted = step(System.nanoTime());
            admissions.put(result.visit(), admitted);
            combat.admitAt(result.visit(), admitted);
            active.put(result.visit(), new Participant(participant.player(), participant.hero(), ++revision));
            social.transfer(visit, result.visit(), Instant.now());
        }
        return new TravelReply(result.visit(), result.receipt().map(value -> travelAnswer(answer, value))
                .orElseGet(() -> answer.setMessage("TRAVEL_UNAVAILABLE").build()));
    }

    /**
     * Dispatch one bounded private instance command on the exact active personal visit.
     * @param visit authenticated character
     * @param play generated private-run command
     * @param request matching connection sequence
     * @return owner-only reply and replacement visit only when a transfer actually committed
     * @throws IOException if a confirmed load or booking cannot be read or written
     */
    public TravelReply run(Visit visit, Play play, long request) throws IOException {
        return persistence.duringArea(visit.location().areaId(), () -> scopedRun(visit, play, request));
    }

    /**
     * Execute one private-run command while holding the source assignment in cluster mode.
     * @param visit authenticated character's exact current visit
     * @param play generated private-run command
     * @param request matching connection sequence
     * @return owner-only private run result
     * @throws IOException if a confirmed load or booking cannot be read or written
     */
    private TravelReply scopedRun(Visit visit, Play play, long request) throws IOException {
        var answer = Account.newBuilder().setVersion(AccountWire.VERSION).setRequest(request).setOperation("play");
        if (visit.ammunitionPending()) {
            return new TravelReply(visit, answer.setMessage("CLOCK_PENDING").build());
        }
        var order = play.getRun();
        if (!play.hasRun() || play.getAllFields().size() != 1 || order.getAllFields().keySet().stream().anyMatch(field -> field.getNumber() > 3)) {
            return new TravelReply(visit, answer.setMessage("RUN_UNAVAILABLE").build());
        }
        var cluster = persistence.cluster();
        Instant now = cluster.isPresent() ? cluster.orElseThrow().now() : Instant.now();
        try {
            if (cluster.isPresent()) {
                if (order.getCommand() == RunExchange.Command.ENTER) {
                    return clusterRunReply(visit, runs.enterCluster(visit, order.getTarget(), UUID.fromString(order.getOrder()),
                            step(System.nanoTime()), social.activeGroups(now)), answer);
                }
                if (order.getCommand() == RunExchange.Command.RETURN) {
                    return clusterRunReply(visit, runs.leaveCluster(visit, UUID.fromString(order.getOrder()),
                            step(System.nanoTime()), social.activeGroups(now)), answer);
                }
            }
            return switch (order.getCommand()) {
                case STATUS -> new TravelReply(visit, runState(answer, runs.status(visit, now)));
                case ENTER -> runTransfer(visit, runs.enter(visit, order.getTarget(), UUID.fromString(order.getOrder()),
                        step(System.nanoTime()), now, social.activeGroups(now)), answer);
                case RETURN -> runTransfer(visit, runs.leave(visit, UUID.fromString(order.getOrder()),
                        step(System.nanoTime()), now, social.activeGroups(now)), answer);
                case OPEN_DOOR -> new TravelReply(visit, runState(answer, runs.openDoor(visit, order.getTarget(), now)));
                case START_ATTEMPT -> new TravelReply(visit, runState(answer, runs.encounter(visit, Optional.empty(), now)));
                case RESET_ATTEMPT -> new TravelReply(visit, runState(answer,
                        runs.encounter(visit, Optional.of(UUID.fromString(order.getTarget())), now)));
                default -> new TravelReply(visit, answer.setMessage("RUN_UNAVAILABLE").build());
            };
        } catch (BookingClosed maintenance) {
            return new TravelReply(visit, answer.setMessage(maintenance.getMessage()).build());
        } catch (IllegalArgumentException unavailable) {
            return new TravelReply(visit, answer.setMessage("RUN_UNAVAILABLE").build());
        } catch (TravelService.UncertainCommit uncertain) {
            retirePrivateVisit(visit);
            throw uncertain;
        }
    }

    /**
     * Freeze controls as soon as the durable private run ends, including when its return cannot yet commit.
     * @param visit exact formerly authorized private visit
     * @param now authoritative decision time
     * @return whether this visit requires a confirmed public return
     * @throws IOException if the private deadline cannot be read
     * @throws IllegalStateException if the visit is no longer active
     */
    public boolean pauseExpiredRun(Visit visit, Instant now) throws IOException {
        if (expiredVisits.contains(visit)) {
            return true;
        }
        if (!runs.isExpired(visit, now)) {
            return false;
        }
        expiredVisits.add(visit);
        quests.withdraw(visit);
        townTrade.withdraw(visit);
        combat.stopControls(visit);
        return true;
    }

    /**
     * Check run expiry before authorizing a new world operation.
     * @param visit admitted exact token
     * @param request original connection sequence
     * @return owner-only forced return with a replacement visit if due
     * @throws IOException if the server cannot confirm the personal return
     */
    public Optional<TravelReply> expiredRun(Visit visit, Account request) throws IOException {
        if (visit.ammunitionPending() || visit.location().areaId().zoneMapId().isPresent()) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        try {
            if (persistence.cluster().isPresent()) {
                return persistence.duringArea(visit.location().areaId(), () -> {
                    if (!runs.isExpired(visit, persistence.cluster().orElseThrow().now())) {
                        return Optional.empty();
                    }
                    var handoff = runs.leaveCluster(visit, UUID.randomUUID(), step(System.nanoTime()), social.activeGroups(now));
                    return Optional.of(clusterRunReply(visit, handoff, Account.newBuilder().setVersion(AccountWire.VERSION)
                            .setRequest(request.getRequest()).setOperation(request.getOperation())));
                });
            }
            var result = runs.expired(visit, step(System.nanoTime()), now, social.activeGroups(now));
            return result.map(returned -> runTransfer(visit, returned, Account.newBuilder().setVersion(AccountWire.VERSION)
                    .setRequest(request.getRequest()).setOperation(request.getOperation()).setMessage("RUN_ENDED")));
        } catch (TravelService.UncertainCommit uncertain) {
            retirePrivateVisit(visit);
            throw uncertain;
        }
    }

    /**
     * Present the exact paid quote or confirm the original cluster booking and release its source controls.
     * @param visit locally authorized source
     * @param play generated preview or confirmation
     * @param order exact client request identity
     * @param exit decoded map and transition keys
     * @param answer authorized response builder
     * @return checked preview or original booking receipt
     * @throws IOException if a save or the original receipt cannot be confirmed
     */
    private TravelReply clusterTravel(Visit visit, Play play, UUID order, String[] exit, Account.Builder answer) throws IOException {
        Instant now = Instant.now();
        var request = new TravelJournal.Order(order, new AreaId(exit[0]), exit[1]);
        var destination = visits.map(visit).transitions().get(exit[1]);
        if ("travel-preview".equals(play.getAction())) {
            if (destination == null || !request.source().equals(visit.location().areaId())
                    || !destination.source().equals(visit.location().cell())
                    || destination.passage().isPresent()
                    || persistence.cluster().orElseThrow().assignment(destination.destination())
                    .filter(assignment -> assignment.ready()).isEmpty()) {
                return new TravelReply(visit, answer.setMessage("TRAVEL_UNAVAILABLE").build());
            }
            clusterQuotes.put(visit, new TravelQuote(request, now.plusSeconds(30)));
            return new TravelReply(visit, answer.setMessage("TRAVEL_QUOTED").setPlay(Play.newBuilder()
                    .setActionId(order.toString()).setItem(play.getItem()).setNotice(Long.toString(TravelService.CLUSTER_PRICE))).build());
        }
        var original = travel.clusterReceipt(visit.playerId().substring("player:".length()), order);
        if (original.isPresent()) {
            var current = travel.departCluster(visit, request, step(System.nanoTime()), now, social.activeGroups(now));
            return new TravelReply(visit, clusterAnswer(answer, current));
        }
        TravelQuote quote = clusterQuotes.get(visit);
        if (quote == null || !quote.order().equals(request) || !now.isBefore(quote.expires())) {
            return new TravelReply(visit, answer.setMessage("TRAVEL_QUOTE_REQUIRED").build());
        }
        try {
            var journey = travel.departCluster(visit, request, step(System.nanoTime()), now, social.activeGroups(now));
            withdrawClusterDeparture(visit, now);
            return new TravelReply(null, clusterAnswer(answer, journey));
        } catch (TravelService.UncertainCommit uncertain) {
            withdrawClusterDeparture(visit, now);
            throw uncertain;
        }
    }

    /**
     * Withdraw only the attached participant after an ambiguous private booking.
     * @param visit exact previous world token
     */
    private void retirePrivateVisit(Visit visit) {
        var area = visit.location().areaId();
        for (Visit participant : List.copyOf(active.keySet())) {
            if (participant.location().areaId().equals(area)) {
                discardStaleRunVisit(participant);
            }
        }
    }

    /**
     * Discard only an invalidated visit after its exact private area had to be withdrawn.
     * @param visit candidate retained by an account connection
     * @return whether the old authority is invalid and should be removed from the connection
     */
    public boolean discardStaleRunVisit(Visit visit) {
        if (current(visit)) {
            return false;
        }
        expiredVisits.remove(visit);
        admissions.remove(visit);
        clusterQuotes.remove(visit);
        if (active.remove(visit) != null) {
            visits.leave(visit);
            quests.withdraw(visit);
            townTrade.withdraw(visit);
            social.disconnect(visit, Instant.now());
            revision++;
        }
        return true;
    }

    /**
     * Publish already confirmed replacement authority and preserve the original receipt on retry.
     * @param original exact old current visit
     * @param result durable private transfer and resulting authority
     * @param answer authorized generated response
     * @return private transfer response
     */
    private TravelReply runTransfer(Visit original, RunService.Result result, Account.Builder answer) {
        if (result.visit() != original) {
            var participant = active.remove(original);
            expiredVisits.remove(original);
            admissions.remove(original);
            long admitted = step(System.nanoTime());
            admissions.put(result.visit(), admitted);
            combat.admitAt(result.visit(), admitted);
            quests.withdraw(original);
            townTrade.withdraw(original);
            active.put(result.visit(), new Participant(participant.player(), participant.hero(), ++revision));
            social.transfer(original, result.visit(), Instant.now());
        }
        var receipt = result.receipt().orElseThrow();
        if (answer.getMessage().isEmpty()) {
            answer.setMessage("RUN_CONFIRMED");
        }
        return new TravelReply(result.visit(), answer.setPlay(Play.newBuilder()
                .setRun(RunExchange.newBuilder().setOrder(receipt.order().id().toString()).setArea(receipt.arrival().areaId().value())))
                .build());
    }

    /**
     * Present the current route or withdraw the previous view after the departure was committed.
     * @param previous exact previous visit
     * @param handoff current original private placement
     * @param answer authorized generated response builder
     * @return route and current visit, if the start is still pending
     */
    private TravelReply clusterRunReply(Visit previous, RunService.Handoff handoff, Account.Builder answer) {
        if (handoff.departed()) {
            withdrawClusterDeparture(previous, Instant.now());
        }
        return new TravelReply(handoff.departed() ? null : previous, answer
                .setMessage(handoff.departed() ? "RUN_DEPARTED" : "RUN_STARTING")
                .setPlay(Play.newBuilder().setRun(RunExchange.newBuilder().setOrder(handoff.order().toString())
                        .setArea(handoff.area().value()).setTargetNode(handoff.node()))).build());
    }

    /**
     * Project only authorized nearby personal doors and confirmed shared stage keys.
     * @param answer matching account reply builder
     * @param state current private state for the requesting visit
     * @return generated private response
     */
    private static Account runState(Account.Builder answer, RunService.State state) {
        var payload = RunExchange.newBuilder().setArea(state.area().value()).setCapacity(state.capacity())
                .setOccupied(state.occupied()).setLifetimeMs(state.lifetime().toEpochMilli()).addAllStages(state.stages());
        state.exitDeadline().ifPresent(time -> payload.setExitUntilMs(time.toEpochMilli()));
        state.attempt().ifPresent(id -> payload.setAttempt(id.toString()));
        state.doors().forEach(door -> payload.addDoors(RunDoor.newBuilder().setGate(door.gate())
                .setPersonal(door.personal()).setOpen(door.open())));
        return answer.setMessage("RUN_STATUS").setPlay(Play.newBuilder().setRun(payload)).build();
    }

    /**
     * Query the existing receipt after a confirmed departure or a lost source acknowledgment.
     * @param hero selected authorized account figure
     * @param play exact receipt query
     * @param request correlation for this response
     * @return original private result
     * @throws IOException if the saved receipt cannot be read
     */
    public Account clusterTravelReceipt(LocalAccounts.Hero hero, Play play, long request) throws IOException {
        var answer = Account.newBuilder().setVersion(AccountWire.VERSION).setRequest(request).setOperation("play");
        if (persistence.cluster().isEmpty() || play.getAllFields().size() != 2 || !play.getAction().equals("travel-receipt")) {
            return answer.setMessage("RECEIPT_UNAVAILABLE").build();
        }
        return travel.clusterReceipt("hero-" + hero.id(), UUID.fromString(play.getActionId()))
                .map(receipt -> clusterAnswer(answer, receipt)).orElseGet(() -> answer.setMessage("RECEIPT_UNAVAILABLE").build());
    }

    /** Withdraw only the old source binding after its confirmed or uncertain departure. */
    private void withdrawClusterDeparture(Visit visit, Instant now) {
        clusterQuotes.remove(visit);
        admissions.remove(visit);
        expiredVisits.remove(visit);
        quests.withdraw(visit);
        townTrade.withdraw(visit);
        social.disconnect(visit, now);
        active.remove(visit);
        revision++;
    }

    /** Publish the exact paid order and its latest authorized disposition. */
    private static Account clusterAnswer(Account.Builder answer, ClusterJourney journey) {
        String status = switch (journey.state()) {
            case PENDING -> "TRAVEL_PENDING";
            case ARRIVED -> "TRAVEL_CONFIRMED";
            case REFUNDED -> "TRAVEL_REFUNDED";
        };
        var location = journey.settledAt().orElseGet(() ->
                journey.state() == ClusterJourney.State.REFUNDED ? journey.source() : journey.arrival());
        return answer.setMessage(status).setPlay(Play.newBuilder().setAction("travel").setActionId(journey.name())
                .setNotice(location.areaId().value()).setX(location.cell().x()).setY(location.cell().y())).build();
    }

    /**
     * Original explicitly presented travel decision and its exclusive confirmation deadline.
     * @param order exact requested exit and order UUID
     * @param expires first instant when confirmation is no longer authorized
     */
    private record TravelQuote(TravelJournal.Order order, Instant expires) { }

    /**
     * Record confirmation arriving under the current wire view before returning another frame.
     * @param visit currently authorized visit
     * @throws IllegalStateException if the visit has already been replaced
     */
    public void confirmTravelView(Visit visit) {
        travel.confirmView(visit, step(System.nanoTime()));
    }

    /**
     * Quantize one relative monotonic clock for world movement and ordered travel.
     * @param now reading of the same monotonic clock as the profile origin
     * @return current nonnegative simulation step
     */
    private long step(long now) {
        return Math.max(0, now - clockOrigin) / CombatService.STEP_NANOS;
    }

    /**
     * Return the original destination and actual arrival cell without projecting it as today's live view.
     * @param answer authorized response builder
     * @param receipt original durable decision
     * @return request-correlated result
     */
    private static Account travelAnswer(Account.Builder answer, TravelJournal.Receipt receipt) {
        var arrival = receipt.arrival();
        var result = Play.newBuilder().setAction("travel")
                .setActionId(receipt.order().id().toString()).setItem(receipt.order().source().value()
                        + "/" + receipt.order().transition()).setNotice(arrival.areaId().value())
                .setX(arrival.cell().x()).setY(arrival.cell().y());
        receipt.passage().ifPresent(booking -> result.setLocalPassage(passage(booking, arrival)));
        return answer.setMessage("TRAVEL_CONFIRMED").setPlay(result).build();
    }

    /**
     * Project already authorized terms of a paid or conditional local route.
     * @param booking quoted or confirmed exact departure and fare
     * @param arrival quoted or confirmed selected destination cell
     * @return the private route details for the matching account response
     */
    private static LocalPassage.Builder passage(TravelJournal.PassageBooking booking, PlayerLocation arrival) {
        return LocalPassage.newBuilder().setSourceVisit(booking.sourceVisit().toString()).setFare(booking.fare())
                .setDestination(arrival.areaId().value()).setEntry(booking.entry()).setAlternative(booking.alternative())
                .setDepartureX(booking.departure().cell().x()).setDepartureY(booking.departure().cell().y());
    }

    /**
     * One private travel result with exact authority for later moves and views.
     * @param visit current authorized visit, changed only by a new commit
     * @param response generated private result
     */
    public record TravelReply(Visit visit, Account response) {
    }

    /**
     * Handle a personally scoped combat request on the normal authenticated game connection.
     * @param visit current authorized character
     * @param view current exact personal view lease
     * @param order generated combat intent or private status query
     * @return response distinguishing acceptance and effects
     * @throws IOException if personal target or persistence authority fails
     */
    private CombatState combat(Visit visit, PersonalViews.Session view, CombatOrder order) throws IOException {
        var result = CombatState.newBuilder();
        var operation = order.getOperation();
        UUID key = order.getOrderId().isEmpty() ? null : UUID.fromString(order.getOrderId());
        if (operation != CombatOrder.Operation.SUBMIT && (order.hasTarget() || !order.getTechnique().isEmpty() || order.getFollowup() || order.hasBinding())) {
            throw new IllegalArgumentException("INVALID_ORDER");
        }
        switch (operation) {
            case STATUS -> { }
            case SUBMIT -> {
                if (key == null) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                CombatActionId technique = CombatActionId.parse(order.getTechnique());
                long observation = order.hasTarget() ? order.getTarget() : 0;
                CombatService.Ability binding = order.hasBinding() ? combatAbility(order.getBinding()) : null;
                if (binding != null && binding.action() != technique) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                var previous = combat.personal(visit, key);
                if (previous.receipt() != null) {
                    var recorded = previous.receipt().order();
                    if (recorded.action() != technique || recorded.observation() != observation || recorded.followup() != order.getFollowup()
                            || !Objects.equals(recorded.binding(), binding)) {
                        result.setDecision(CombatService.Decision.ORDER_CONFLICT.name());
                    } else {
                        combatReceipt(result, previous.receipt());
                    }
                    break;
                }
                if (previous.ammunitionBooked() || previous.practiceBooked()) {
                    result.setDecision(CombatService.Decision.RELEASE_RECORDED.name());
                    break;
                }
                if (!ensureCombatStep(visit)) {
                    result.setDecision("CLOCK_PENDING");
                    break;
                }
                var target = order.hasTarget() ? personalViews.combatTarget(view, observation)
                        : Optional.<CombatService.Target>of(new CombatService.PlayerTarget(visit.playerId()));
                if (target.isEmpty()) {
                    result.setDecision(CombatService.Decision.TARGET.name());
                } else {
                    try {
                        var accepted = combat.submit(visit, new CombatService.Order(key, technique, target.orElseThrow(),
                                order.getFollowup(), observation, binding), social.activeGroups(Instant.now()));
                        combatReceipt(result, accepted);
                    } catch (IllegalStateException unavailable) {
                        result.setDecision("CLOCK_PENDING");
                    }
                }
            }
            case CANCEL -> {
                if (key == null) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                boolean cancelled = combat.completedStep(visit) >= 0 && combat.cancel(visit, key);
                result.setDecision(cancelled ? "CANCELLED" : "UNAVAILABLE");
            }
            case REVIVE -> {
                if (key == null) {
                    throw new IllegalArgumentException("INVALID_ORDER");
                }
                if (!ensureCombatStep(visit)) {
                    result.setDecision("CLOCK_PENDING");
                    break;
                }
                boolean revived = combat.revive(visit, key, social.activeGroups(Instant.now()));
                result.setDecision(revived ? "REVIVED" : "UNAVAILABLE");
            }
            case UNRECOGNIZED -> throw new IllegalArgumentException("INVALID_ORDER");
        }
        if (key != null) {
            result.setOrderId(key.toString());
        }
        Instant now = Instant.now();
        var state = combat.personal(visit, key, now, social.activeGroups(now));
        if (operation == CombatOrder.Operation.STATUS) {
            if (state.receipt() != null) {
                combatReceipt(result, state.receipt());
            } else if (state.ammunitionBooked() || state.practiceBooked()) {
                result.setDecision(CombatService.Decision.RELEASE_RECORDED.name());
            }
        }
        return privateCombat(result, state).build();
    }

    /**
     * Project an original acceptance without revalidating its already used private alias.
     * @param response authorized response
     * @param receipt original exact admission decision
     */
    private static void combatReceipt(CombatState.Builder response, CombatService.Receipt receipt) {
        response.setDecision(receipt.decision().name());
        if (receipt.dueStep() >= 0) {
            response.setDueStep(receipt.dueStep());
        }
    }

    /**
     * Ensure a newly opened, authorized area has reached the account scheduler's last step.
     * @param visit active exact world visit
     * @return whether the exact area's phase has caught up to the authoritative clock
     */
    private boolean ensureCombatStep(Visit visit) {
        visits.requireCurrent(visit);
        long now = System.nanoTime();
        advance(now);
        return combat.completedStep(visit) >= step(now);
    }

    /**
     * Add the authorized owner's resources and events without serializing other actor or item identities.
     * @param response response builder after any control decision
     * @param state authoritative current personal combat projection
     * @return builder with current personal fields
     */
    private static CombatState.Builder privateCombat(CombatState.Builder response, CombatService.PersonalCombat state) {
        var resources = state.resources();
        response.setStep(Math.max(0, state.step())).setLocked(state.locked())
                .setResource(resources.resource().name()).setAvailable(resources.energy()).setCapacity(resources.resourceLimit())
                .setHealth(resources.health()).setHealthLimit(resources.healthLimit());
        if (state.revival() != null) {
            response.setRevivalOffer(state.revival().id().toString()).setRevivalStep(state.revival().earliestStep())
                    .setRevivalReady(state.revivalReady());
        }
        for (var phase : state.pending()) {
            response.addPendingActions(PendingCombatAction.newBuilder().setOrderId(phase.order().toString())
                    .setTechnique(phase.technique().value()).setDueStep(phase.dueStep()).setFollowup(phase.followup()));
        }
        response.putAllRatings(state.ratings()).putAllWeaponPractice(state.practice());
        for (var ability : state.abilities()) {
            response.addAbilities(CombatAbility.newBuilder().setTechnique(ability.action().value())
                    .setSource(ability.source()).setEquipment(ability.equipment()).setOffHand(ability.offHand())
                    .setRankTenths(ability.rankTenths()).setSelfAllowed(ability.selfAllowed()));
        }
        for (var effect : state.effects()) {
            var row = PersonalEffect.newBuilder().setKind(effect.kind().name()).setExpiresAtMs(effect.ends().toEpochMilli())
                    .setSuppressed(effect.suppressed()).setSourceSlot(effect.sourceSlot());
            if (effect.equipment()) {
                row.setSourceKind(PersonalEffect.SourceKind.EQUIPMENT);
            }
            if (effect.ownSource()) {
                row.setSource("SELF");
            }
            response.addEffects(row);
        }
        for (var outcome : state.outcomes()) {
            response.addOutcomes(CombatOutcome.newBuilder().setOrderId(outcome.order().id().toString())
                    .setTechnique(outcome.order().action().value()).setStep(outcome.step()).setDecision(outcome.result().name())
                    .setDamage(outcome.damage()).setHealing(outcome.healing()).setWeapon(outcome.weapon())
                    .setAmmunition(outcome.ammunition()).setWeaponUse(!outcome.weaponUses().isEmpty())
                    .addAllWeaponUsed(outcome.weaponUses()));
        }
        return response;
    }

    /**
     * Decode the exact private ability identity echoed by a shortcut command.
     * @param binding generated source and rank echoed from the owner's projection
     * @return candidate compared with the authorized combat rule
     */
    private static CombatService.Ability combatAbility(CombatAbility binding) {
        return new CombatService.Ability(CombatActionId.parse(binding.getTechnique()), binding.getSource(),
                binding.getEquipment(), binding.getOffHand(), binding.getRankTenths(), binding.getSelfAllowed());
    }

    /**
     * Make the first confirmed local view for its current authorized visit.
     * @param visit exact currently authorized visit
     * @return private owner state and immediately reachable named finds
     */
    public Play frame(Visit visit) {
        try {
            return persistence.duringArea(visit.location().areaId(), () -> narrowFrame(visit));
        } catch (IOException unavailable) {
            throw new IllegalStateException("Area output is no longer authorized", unavailable);
        }
    }

    /**
     * Make the owner-only projection under the checked area's authority.
     * @param visit current authorized visit
     * @return ordinary narrow view
     */
    private Play narrowFrame(Visit visit) {
        visits.requireCurrent(visit);
        Participant owner = active.get(visit);
        var own = owner.player().ownership().possessions();
        var position = visit.location().cell();
        var view = Play.newBuilder().setSequence(revision).setInventoryRevision(own.revision())
                .setInventoryChanged(true).setItemsChanged(true);
        var actor = VisibleActor.newBuilder().setReference(owner.reference()).setName(owner.hero().name())
                .setX(position.x() + .5).setY(position.y() + .5);
        own.hands().forEach((hand, item) -> {
            actor.addEquipment(item.kind().name());
            actor.addSlots(de.jadventure.facade.game.client.protocol.EquipmentSlot.newBuilder()
                    .setSlot(hand.name()).setItem(item.pieceId().toString()));
        });
        view.addActors(actor);
        own.carried().forEach(item -> view.addInventory(item.pieceId().toString()));
        var area = visits.currentArea(visit);
        area.findSites().forEach(site -> site.piece().ifPresent(item -> {
            var cell = site.placement().position();
            long distance = Math.abs((long) cell.x() - position.x()) + Math.abs((long) cell.y() - position.y());
            if (distance <= 1 && area.isCellOpen(cell)) {
                view.addItems(VisibleItem.newBuilder().setId(item.pieceId().toString()).setType(item.kind().name())
                        .setX(cell.x() + .5).setY(cell.y() + .5));
            }
        }));
        area.visibleDrops(visit.playerId(), Instant.now()).forEach(drop -> {
            var cell = drop.cell();
            long distance = Math.abs((long) cell.x() - position.x()) + Math.abs((long) cell.y() - position.y());
            if (distance <= 1 && area.isCellOpen(cell)) {
                view.addItems(VisibleItem.newBuilder().setId(drop.piece().pieceId().toString()).setType(drop.piece().kind().name())
                        .setX(cell.x() + .5).setY(cell.y() + .5));
            }
        });
        return view.build();
    }

    /**
     * Project the exact current loaded inventory without exposing inaccessible personal storage.
     * @param privateInventory current admitted character's confirmed state and contact rights
     * @return generated private inventory response
     */
    private static CarryingState carrying(PossessionService.InventoryView privateInventory) {
        var owned = privateInventory.possessions();
        var grams = owned.carriedGrams();
        var view = CarryingState.newBuilder().setRevision(owned.revision()).setGrams(grams.toString())
                .setCapacityGrams(privateInventory.capacityGrams()).setStorageOpen(privateInventory.storageOpen())
                .setLoad(CarryingRules.load(grams, privateInventory.capacityGrams()).name());
        owned.carried().forEach(item -> view.addPieces(held(item, "carried")
                .setHandEquipAvailable(privateInventory.handEquipAvailable().contains(item.pieceId()))
                .setClothingEquipAvailable(privateInventory.clothingEquipAvailable().contains(item.pieceId()))));
        var slots = owned.equipmentSlots();
        owned.equipped().forEach(item -> view.addPieces(held(item, "equipped").addAllSlots(slots.entrySet().stream()
                .filter(entry -> entry.getValue().equals(item.pieceId())).map(Map.Entry::getKey).sorted().toList())));
        owned.bags().forEach(bag -> {
            view.addPieces(held(bag.bag(), "equipped").addSlots(bag.name()));
            bag.contents().forEach(item -> view.addPieces(held(item, "contained").setParent(bag.bag().pieceId().toString())));
        });
        privateInventory.availableStorage().forEach(item -> view.addPieces(held(item, "stored")));
        owned.equipmentSets().forEach(set -> {
            var outfit = SavedOutfit.newBuilder().setName(set.name()).setActive(owned.matches(set));
            set.entries().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                    outfit.addSlots(EquipmentSlot.newBuilder().setSlot(entry.getKey()).setItem(entry.getValue().toString())));
            view.addOutfits(outfit);
        });
        return view.build();
    }

    /**
     * Encode one confirmed private item and its complete quantity.
     * @param item exact item piece
     * @param location confirmed inventory location
     * @return private piece representation with its recorded template, mass and any assigned grade
     */
    private static HeldPiece.Builder held(ItemPiece item, String location) {
        var result = HeldPiece.newBuilder().setId(item.pieceId().toString()).setName(item.name())
                .setKind(item.kind().name()).setUnits(item.quantity().toString()).setWhere(location)
                .setTemplate(item.templateId()).setUnitGrams(item.unitGrams());
        EquipmentAppearance.grade(item).ifPresent(result::setQualityGrade);
        return result;
    }

    /**
     * Project only historical data recorded in the receipt itself.
     * @param receipt committed result for the authenticated character
     * @return generated private result
     */
    private static InventoryResult receipt(PossessionReceipt receipt) {
        var result = InventoryResult.newBuilder().setRequest(receipt.order().id().toString())
                .setAction(receipt.order().action().name().toLowerCase(java.util.Locale.ROOT))
                .setRevision(receipt.revision()).setAtMs(receipt.decidedAt().toEpochMilli())
                .setMessage(receipt.result().name());
        if (receipt.affectedPiece() != null) {
            result.setItem(receipt.affectedPiece().toString());
        }
        return result.build();
    }

    /**
     * Serial-worker projection of a currently connected character.
     * @param player live player
     * @param hero safe character identity
     * @param reference positive display reference
     */
    private record Participant(Player player, LocalAccounts.Hero hero, long reference) { }
}
