package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.cluster.ClusterAccess.MaintenanceWindow;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.social.IgnoredCharacters;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinate local group membership, consent, follow controls and private messages.
 *
 * <p>Connect the current visit before issuing social commands. Group membership can survive a temporary disconnect
 * while transient controls are invalidated with the old visit. Transfer reconnects the character's social presence to a
 * new authorized visit.</p>
 *
 * <p>The service serializes membership and routing decisions and builds snapshots for the recipient. The view and
 * combat services use the relevant membership facts within their own authority boundaries.</p>
 */
@Singleton
public final class SocialService {
    /** Open slots in a single-player-process group. */
    private static final int CAPACITY = 6;
    /** Time an absent leader keeps the role. */
    private static final Duration LEADER_GRACE = Duration.ofSeconds(30);
    /** Normal session recovery followed by five more minutes of seat reservation. */
    private static final Duration RESERVATION = Duration.ofSeconds(330);
    /** Offers are transient and reserve no place. */
    private static final Duration OFFER_LIFETIME = Duration.ofMinutes(1);
    /** Bound offers to or from a particular character. */
    private static final int OFFER_LIMIT = 5;
    /** Bound the per-visit queue and a single response's message size. */
    private static final int INBOX_LIMIT = 16;
    /** Maximum sent chat messages per rolling ten seconds. */
    private static final int CHAT_LIMIT = 5;
    /** Time window kept across connection changes within the process. */
    private static final Duration CHAT_WINDOW = Duration.ofSeconds(10);
    /** Bound local speech by perception as well as range. */
    private static final int SPEECH_RANGE = 20;
    /** Deterministic candidates around the follow target, including the follower's own possible cell. */
    private static final List<Cell> ADJACENT = List.of(new Cell(0, -1), new Cell(-1, 0), new Cell(1, 0), new Cell(0, 1));
    /** Exact visit and movement authority. */
    private final PlayerVisits visits;
    /** Current combat resource and participation authority. */
    private final CombatService combat;
    /** Owner-specific persisted mute preferences only. */
    private final Persistence persistence;
    /** Live participating endpoints by canonical player address. */
    private final Map<String, Actor> actors = new LinkedHashMap<>();
    /** Shared group membership lookup, including held seats. */
    private final Map<String, Team> membership = new HashMap<>();
    /** Outstanding proposals by one-use identifier. */
    private final Map<UUID, Offer> offers = new LinkedHashMap<>();
    /** Server routes that exist only while this exact endpoint has consent. */
    private final Map<String, Follow> follows = new HashMap<>();
    /** Latest confirmed cluster announcement, delivered to each newly connected visit. */
    private Optional<MaintenanceWindow> maintenance = Optional.empty();
    /** Kept separately from reconnectable seats and incoming messages. */
    private final Map<String, ArrayDeque<Instant>> rates = new HashMap<>();

    /**
     * Share the regular visit, combat and snapshot services.
     * @param visits authoritative world visits
     * @param combat logical battle state
     * @param persistence owner preferences store
     */
    public SocialService(PlayerVisits visits, CombatService combat, Persistence persistence) {
        this.visits = visits;
        this.combat = combat;
        this.persistence = persistence;
    }

    /**
     * Register a freshly authorized character endpoint and recover its held seat if valid.
     * @param visit exact newly admitted visit
     * @param name authorized full character name from the account roster
     * @param now server wall clock
     * @throws IOException if the owner's ignore preferences cannot be restored
     * @throws IllegalStateException if the visit is no longer current
     */
    public synchronized void connect(Visit visit, String name, Instant now) throws IOException {
        visits.requireCurrent(visit);
        expire(now);
        String player = visit.playerId();
        String key = player.substring("player:".length());
        IgnoredCharacters ignore;
        try {
            ignore = persistence.load("ignore/" + key);
        } catch (NoSuchFileException absent) {
            ignore = new IgnoredCharacters(key);
        }
        visits.requireCurrent(visit);
        invalidateControls(player);
        var actor = new Actor(visit, name, ignore);
        actors.put(player, actor);
        maintenance.ifPresent(window -> notice(actor, maintenanceNotice(window)));
        Team team = membership.get(player);
        if (team != null) {
            team.seats.put(player, new Seat(name, null));
            electAfterGrace(team, now);
        }
    }

    /**
     * Discard visit-specific grants and messages on a connection or public-zone handoff.
     * @param old previous exact visit, possibly the same object on transport takeover
     * @param next replacement current visit for the very same character
     * @param now server wall clock
     * @throws IllegalStateException if the destination visit is not current
     * @throws IllegalArgumentException if the character identity differs
     */
    public synchronized void transfer(Visit old, Visit next, Instant now) {
        visits.requireCurrent(next);
        if (!old.playerId().equals(next.playerId())) {
            throw denied();
        }
        expire(now);
        Actor actor = actors.get(old.playerId());
        if (actor == null || actor.visit != old) {
            return;
        }
        invalidateControls(old.playerId());
        actor.visit = next;
        actor.sharing = false;
        actor.inbox.clear();
    }

    /**
     * Withdraw only the exact departed endpoint and reserve its group seat temporarily.
     * @param visit ending exact visit
     * @param now server wall clock
     */
    public synchronized void disconnect(Visit visit, Instant now) {
        String id = visit.playerId();
        Actor actor = actors.get(id);
        if (actor == null || actor.visit != visit) {
            return;
        }
        invalidateControls(id);
        actors.remove(id);
        offers.values().removeIf(offer -> offer.sender().equals(id) || offer.target().equals(id));
        Team team = membership.get(id);
        if (team != null) {
            team.seats.put(id, new Seat(actor.name, now));
        }
    }

    /**
     * An explicit departure gives up the seat instead of holding it for resumption.
     * @param visit currently authorized character
     * @param now server wall clock
     */
    public synchronized void exit(Visit visit, Instant now) {
        Actor actor = actors.get(visit.playerId());
        if (actor != null && actor.visit == visit) {
            removeMember(visit.playerId());
            disconnect(visit, now);
        }
    }

    /**
     * Read eligible group identities before a caller acquires any area or combat monitor.
     * @param now server wall clock
     * @return detached stable group IDs by active canonical player address
     */
    public synchronized Map<String, String> activeGroups(Instant now) {
        expire(now);
        var groups = new HashMap<String, String>();
        actors.forEach((id, actor) -> {
            Team team = membership.get(id);
            if (team != null && current(actor.visit)) {
                groups.put(id, team.id.toString());
            }
        });
        return Map.copyOf(groups);
    }

    /**
     * Cancel only the exact current endpoint's follow route before a manual movement.
     * @param visit current actor performing movement
     */
    public synchronized void manualMove(Visit visit) {
        Actor actor = actors.get(visit.playerId());
        if (actor != null && actor.visit == visit) {
            cancel(visit.playerId());
        }
    }

    /**
     * Update time-bounded social state and routes before server movement advances.
     * @param now server wall clock
     * @param nowNanos movement time in the same clock used by PlayerVisits
     */
    public synchronized void tick(Instant now, long nowNanos) {
        expire(now);
        for (Actor actor : List.copyOf(actors.values())) {
            if (!current(actor.visit)) {
                disconnect(actor.visit, now);
            }
        }
        for (String id : List.copyOf(follows.keySet())) {
            Follow follow = follows.get(id);
            Actor from = actors.get(id);
            Actor to = actors.get(follow.target());
            if (!canFollow(from, to) || !to.visit.location().cell().equals(follow.cell())
                    && !startFollowing(from, to, nowNanos)) {
                cancel(id);
            }
        }
    }

    /**
     * Validate one social intent against the current exact endpoint and return its private projection.
     * @param visit current authenticated visit
     * @param command translated operation
     * @param now server wall clock
     * @param nowNanos current game movement time
     * @return authorized group state and newly delivered live messages
     * @throws IOException if a preference write fails
     * @throws IllegalArgumentException if requested authority or content is invalid
     * @throws IllegalStateException if the visit is no longer current
     */
    public synchronized Snapshot apply(Visit visit, Command command, Instant now, long nowNanos) throws IOException {
        visits.requireCurrent(visit);
        expire(now);
        String id = visit.playerId();
        Actor actor = requireActor(id);
        if (actor.visit != visit) {
            throw denied();
        }
        switch (command.action()) {
            case READ -> { }
            case INVITE, REQUEST -> propose(actor, named(command.name()), command.action() == Action.REQUEST, now);
            case ACCEPT, DECLINE -> decide(actor, command.offer(), command.action() == Action.ACCEPT);
            case LEAVE -> {
                removeMember(id);
                notice(actor, "GROUP_LEFT");
            }
            case DELEGATE, REMOVE, DISSOLVE, RESTRICT, OPEN -> lead(actor, command.action(), command.name());
            case SUPPRESS -> actor.suppress = true;
            case ALLOW -> actor.suppress = false;
            case SHARE -> {
                if (!membership.containsKey(id)) {
                    throw denied();
                }
                actor.sharing = true;
            }
            case UNSHARE -> {
                actor.sharing = false;
                clearFollowers(id);
            }
            case FOLLOW -> {
                Actor target = named(command.name());
                if (!canFollow(actor, target) || !startFollowing(actor, target, nowNanos)) {
                    throw denied();
                }
            }
            case STOP -> cancel(id);
            case IGNORE, UNIGNORE -> {
                if (IgnoredCharacters.nameKey(command.name()).equals(IgnoredCharacters.nameKey(actor.name))) {
                    throw denied();
                }
                var staged = actor.ignore.with(command.name(), command.action() == Action.IGNORE);
                if (staged != actor.ignore) {
                    persistence.save(staged);
                    actor.ignore = staged;
                }
            }
            case CHAT -> dispatch(actor, command.channel(), command.name(), command.body(), now);
        }
        return snapshot(actor);
    }

    /**
     * Issue a private non-reserving proposal.
     * @param sender proposer
     * @param target addressed online actor
     * @param request whether sender asks to join an existing group's member
     * @param now server time
     */
    private void propose(Actor sender, Actor target, boolean request, Instant now) {
        String from = sender.visit.playerId();
        String to = target.visit.playerId();
        Team team = membership.get(request ? to : from);
        if (sender == target || target.ignore.contains(sender.name) || membership.containsKey(request ? from : to)
                || (request && team == null) || (!request && target.suppress)
                || (team != null && (team.seats.size() >= CAPACITY || (!request && !canAdmit(team, from))))
                || offers.values().stream().anyMatch(offer -> offer.sender().equals(from) && offer.target().equals(to))
                || offers.values().stream().filter(offer -> offer.target().equals(to)).count() >= OFFER_LIMIT
                || offers.values().stream().filter(offer -> offer.sender().equals(from)).count() >= OFFER_LIMIT) {
            throw denied();
        }
        var offer = new Offer(UUID.randomUUID(), from, to, team == null ? null : team.id, request, now.plus(OFFER_LIFETIME));
        offers.put(offer.id(), offer);
    }

    /**
     * Consume an exact offer and recheck all current admission constraints.
     * @param responder authorized answering actor
     * @param offerId exact private offer key
     * @param accept whether to accept or decline
     */
    private void decide(Actor responder, UUID offerId, boolean accept) {
        String actor = responder.visit.playerId();
        Offer offer = offers.get(offerId);
        if (offer == null || !canAnswer(actor, offer)) {
            throw denied();
        }
        offers.remove(offerId);
        if (!accept) {
            return;
        }
        String sponsor = offer.request() ? actor : offer.sender();
        String candidate = offer.request() ? offer.sender() : actor;
        Actor member = requireActor(candidate);
        Actor inviter = requireActor(sponsor);
        Actor addressed = requireActor(offer.target());
        Actor proposer = requireActor(offer.sender());
        Team team = membership.get(sponsor);
        if (membership.containsKey(candidate) || !Objects.equals(offer.team(), team == null ? null : team.id)
                || (team != null && (team.seats.size() >= CAPACITY || !canAdmit(team, sponsor)))
                || (!offer.request() && member.suppress) || addressed.ignore.contains(proposer.name)) {
            throw denied();
        }
        if (team == null) {
            team = new Team(sponsor, inviter.name);
            membership.put(sponsor, team);
            UUID founded = team.id;
            offers.replaceAll((key, prior) -> prior.sender().equals(sponsor) && !prior.request()
                    ? new Offer(prior.id(), prior.sender(), prior.target(), founded, false, prior.expires()) : prior);
        }
        offers.values().removeIf(prior -> prior.sender().equals(candidate) || prior.target().equals(candidate));
        team.seats.put(candidate, new Seat(member.name, null));
        membership.put(candidate, team);
        noticeGroup(team, "GROUP_UPDATED");
    }

    /**
     * Check current responder authority independently of seat availability.
     * @param actor responder ID
     * @param offer pending proposal
     * @return whether the proposal is currently actionable
     */
    private boolean canAnswer(String actor, Offer offer) {
        Actor sender = actors.get(offer.sender());
        Actor target = actors.get(offer.target());
        if (sender == null || target == null || !current(sender.visit) || !current(target.visit)) {
            return false;
        }
        Team team = membership.get(offer.request() ? offer.target() : offer.sender());
        if (!Objects.equals(offer.team(), team == null ? null : team.id)) {
            return false;
        }
        return offer.request() ? canAdmit(team, actor) : actor.equals(offer.target())
                && (team == null || canAdmit(team, offer.sender()));
    }

    /**
     * Authorize an active member under the group's current admission policy.
     * @param team current team or null
     * @param id requesting actor
     * @return whether the actor can answer or issue proposals
     */
    private boolean canAdmit(Team team, String id) {
        return team != null && membership.get(id) == team && actors.containsKey(id)
                && (!team.restricted || team.leader.equals(id));
    }

    /**
     * Apply leadership control with the currently confirmed leader.
     * @param actor active requester
     * @param action typed leadership command
     * @param name named member for removal or delegation
     */
    private void lead(Actor actor, Action action, String name) {
        String id = actor.visit.playerId();
        Team team = membership.get(id);
        if (team == null || !team.leader.equals(id)) {
            throw denied();
        }
        switch (action) {
            case RESTRICT -> team.restricted = true;
            case OPEN -> team.restricted = false;
            case DISSOLVE -> dissolve(team);
            case DELEGATE, REMOVE -> {
                String key = IgnoredCharacters.nameKey(name);
                String target = team.seats.entrySet().stream()
                        .filter(entry -> IgnoredCharacters.nameKey(entry.getValue().name()).equals(key))
                        .map(Map.Entry::getKey).findFirst().orElseThrow(SocialService::denied);
                if (target.equals(id)) {
                    throw denied();
                }
                if (action == Action.DELEGATE) {
                    requireActor(target);
                    team.leader = target;
                } else {
                    removeMember(target);
                }
            }
            default -> throw denied();
        }
        noticeGroup(team, "GROUP_UPDATED");
    }

    /**
     * Withdraw a seat, applying succession or dissolution immediately.
     * @param player removed exact character ID
     */
    private void removeMember(String player) {
        offers.values().removeIf(offer -> offer.sender().equals(player) || offer.target().equals(player));
        Team team = membership.remove(player);
        invalidateControls(player);
        if (team == null) {
            return;
        }
        team.seats.remove(player);
        if (team.seats.size() < 2) {
            dissolve(team);
        } else {
            if (team.leader.equals(player)) {
                elect(team);
            }
            noticeGroup(team, "GROUP_UPDATED");
        }
    }

    /**
     * Choose the earliest active member, or hold the earliest absent seat if everyone is away.
     * @param team group requiring succession
     */
    private void elect(Team team) {
        team.leader = team.seats.keySet().stream().filter(actors::containsKey).findFirst()
                .orElseGet(() -> team.seats.keySet().iterator().next());
    }

    /**
     * Dissolve every membership and revoke its temporary permissions.
     * @param team ending group
     */
    private void dissolve(Team team) {
        team.seats.keySet().forEach(id -> {
            membership.remove(id);
            invalidateControls(id);
        });
        team.seats.clear();
        offers.values().removeIf(offer -> team.id.equals(offer.team()));
    }

    /**
     * Remove expired offers and seats independently of polling order.
     * @param now server time
     */
    private void expire(Instant now) {
        offers.values().removeIf(offer -> !now.isBefore(offer.expires()));
        for (Team team : new HashSet<>(membership.values())) {
            var ended = new ArrayList<String>();
            team.seats.forEach((id, seat) -> {
                if (seat.missingSince() != null && !now.isBefore(seat.missingSince().plus(RESERVATION))) {
                    ended.add(id);
                }
            });
            ended.forEach(this::removeMember);
            electAfterGrace(team, now);
        }
        rates.values().forEach(times -> trim(times, now));
        rates.values().removeIf(ArrayDeque::isEmpty);
    }

    /**
     * Try succession at the same deadline whether an actor reconnects or membership is polled.
     * @param team affected group
     * @param now authoritative group time
     */
    private void electAfterGrace(Team team, Instant now) {
        Seat leader = team.seats.get(team.leader);
        if (leader != null && leader.missingSince() != null && !now.isBefore(leader.missingSince().plus(LEADER_GRACE))) {
            elect(team);
        }
    }

    /**
     * Check that both exact endpoints still share a zone, a group and current consent.
     * @param follower actor holding the route
     * @param leader actor sharing a position
     * @return whether tracking is authorized now
     */
    private boolean canFollow(Actor follower, Actor leader) {
        if (follower == null || leader == null || follower == leader || !leader.sharing) {
            return false;
        }
        Team team = membership.get(follower.visit.playerId());
        return team != null && membership.get(leader.visit.playerId()) == team
                && follower.visit.location().areaId().equals(leader.visit.location().areaId())
                && current(follower.visit) && current(leader.visit);
    }

    /**
     * Route towards a personally visible free cell next to the released current position.
     * @param follower authorized follower
     * @param leader authorized current position source
     * @param nowNanos current movement time
     * @return whether the route is usable
     */
    private boolean startFollowing(Actor follower, Actor leader, long nowNanos) {
        try {
            return visits.duringVisit(follower.visit, (player, area, location) -> {
                var target = visits.observing(follower.visit).stream().filter(member -> member.visit() == leader.visit)
                        .map(PlayerVisits.ObservedPlayer::cell).findFirst();
                if (target.isEmpty()) {
                    return false;
                }
                Cell destination = target.orElseThrow();
                var sight = new TerrainSight(area, location.cell());
                var candidates = ADJACENT.stream().map(offset -> new Cell(destination.x() + offset.x(),
                        destination.y() + offset.y())).filter(cell -> area.isCellOpen(cell)
                        && sight.sees(cell, TerrainSight.RANGE))
                        .sorted(Comparator.comparingLong(sight::distanceSquared)).toList();
                for (Cell candidate : candidates) {
                    if (visits.requestMove(follower.visit, candidate, Gait.WALK, nowNanos,
                            cell -> sight.sees(cell, TerrainSight.RANGE)) == PlayerVisits.MoveResult.ACCEPTED) {
                        follows.put(follower.visit.playerId(), new Follow(leader.visit.playerId(), destination));
                        return true;
                    }
                }
                return false;
            });
        } catch (IOException | IllegalStateException unavailable) {
            return false;
        }
    }

    /**
     * Cancel tracking granted by, or executing on, a character.
     * @param player canonical character ID
     */
    private void invalidateControls(String player) {
        cancel(player);
        clearFollowers(player);
        Actor actor = actors.get(player);
        if (actor != null) {
            actor.sharing = false;
        }
    }

    /**
     * Stop every route tracking this character.
     * @param target tracked character ID
     */
    private void clearFollowers(String target) {
        follows.entrySet().stream().filter(entry -> entry.getValue().target().equals(target))
                .map(Map.Entry::getKey).toList().forEach(this::cancel);
    }

    /**
     * Remove a follow binding before touching its live route.
     * @param player follower ID
     */
    private void cancel(String player) {
        Actor actor = actors.get(player);
        if (follows.remove(player) != null && actor != null && current(actor.visit)) {
            try {
                visits.stop(actor.visit);
            } catch (IllegalStateException stale) {
                // A former visit cannot continue its world route.
            }
        }
    }

    /**
     * Classify and enqueue a message only for currently authorized endpoints.
     * @param sender author and exact visit
     * @param channel requested live channel
     * @param name full direct-message target
     * @param content user-supplied body
     * @param now server wall clock
     */
    private void dispatch(Actor sender, Channel channel, String name, String content, Instant now) {
        String body = content.strip();
        if (channel == Channel.SYSTEM || body.isEmpty() || body.codePointCount(0, body.length()) > 500
                || content.codePoints().anyMatch(Character::isISOControl)) {
            throw denied();
        }
        String from = sender.visit.playerId();
        Team team = membership.get(from);
        if (channel == Channel.GROUP && team == null) {
            throw denied();
        }
        String direct = channel == Channel.WHISPER ? IgnoredCharacters.nameKey(name) : "";
        var times = rates.computeIfAbsent(from, ignored -> new ArrayDeque<>());
        trim(times, now);
        if (times.size() >= CHAT_LIMIT) {
            throw new IllegalArgumentException("CHAT_RATE_LIMIT");
        }
        times.addLast(now);
        UUID group = channel == Channel.GROUP ? team.id : null;
        var line = new Message(channel, sender.name, body);
        inbox(sender, new Pending(line, group, sender.visit.location().areaId().value()));
        for (var entry : actors.entrySet()) {
            Actor recipient = entry.getValue();
            if (recipient == sender || recipient.ignore.contains(sender.name) || !current(recipient.visit)) {
                continue;
            }
            boolean permitted = switch (channel) {
                case GROUP -> membership.get(entry.getKey()) == team;
                case WHISPER -> IgnoredCharacters.nameKey(recipient.name).equals(direct);
                case SAY -> hears(recipient, sender);
                case SYSTEM -> false;
            };
            if (permitted) {
                inbox(recipient, new Pending(line, group, sender.visit.location().areaId().value()));
            }
        }
    }

    /**
     * Verify the exact speaker is perceptible to the listener using the personal identity range.
     * @param listener proposed recipient
     * @param sender live speaker
     * @return whether local speech can be attributed and heard
     */
    private boolean hears(Actor listener, Actor sender) {
        if (!listener.visit.location().areaId().equals(sender.visit.location().areaId())) {
            return false;
        }
        try {
            return visits.duringVisit(listener.visit, (player, area, location) ->
                    visits.observing(listener.visit).stream().filter(entry -> entry.visit() == sender.visit)
                            .anyMatch(entry -> new TerrainSight(area, location.cell())
                                    .sees(entry.cell(), Math.min(SPEECH_RANGE, PersonalViews.IDENTITY_RANGE))));
        } catch (IOException | IllegalStateException unavailable) {
            return false;
        }
    }

    /**
     * Remove elapsed chat timestamps before admission.
     * @param times timestamps in oldest-first order
     * @param now server wall clock
     */
    private static void trim(ArrayDeque<Instant> times, Instant now) {
        while (!times.isEmpty() && !times.getFirst().isAfter(now.minus(CHAT_WINDOW))) {
            times.removeFirst();
        }
    }

    /**
     * Deliver a confirmed cluster announcement or the closing transition to currently authorized visits.
     * @param window latest PostgreSQL decision for the current process
     * @return whether a new notice reached any live endpoints
     */
    public synchronized boolean maintenance(Optional<MaintenanceWindow> window) {
        if (window.equals(maintenance)) {
            return false;
        }
        maintenance = window;
        if (window.isEmpty()) {
            return false;
        }
        String message = maintenanceNotice(window.orElseThrow());
        var active = actors.values().stream().filter(actor -> current(actor.visit)).toList();
        active.forEach(actor -> notice(actor, message));
        return !active.isEmpty();
    }

    /** @return bounded system text using the same displayed deadline in either transition */
    private static String maintenanceNotice(MaintenanceWindow window) {
        return (window.closed() ? "CLUSTER_MAINTENANCE_CLOSED " : "CLUSTER_MAINTENANCE_ANNOUNCED ") + window.cutoff();
    }

    /**
     * Deliver a service-owned notice to current members only.
     * @param team recipient group
     * @param message trusted bounded message
     */
    private void noticeGroup(Team team, String message) {
        team.seats.keySet().stream().map(actors::get).filter(Objects::nonNull).forEach(actor ->
                inbox(actor, new Pending(new Message(Channel.SYSTEM, "", message), team.id, "")));
    }

    /**
     * Queue a trusted notice for one character.
     * @param recipient exact endpoint
     * @param message server-owned message
     */
    private void notice(Actor recipient, String message) {
        inbox(recipient, new Pending(new Message(Channel.SYSTEM, "", message), null, ""));
    }

    /**
     * Keep a bounded private live mailbox without storing any history.
     * @param actor current mailbox owner
     * @param message already-authorized line
     */
    private void inbox(Actor actor, Pending message) {
        if (actor.inbox.size() == INBOX_LIMIT) {
            actor.inbox.removeFirst();
        }
        actor.inbox.addLast(message);
    }

    /**
     * Project only the requesting member's current allowed state.
     * @param actor authorized observer
     * @return detached private snapshot
     */
    private Snapshot snapshot(Actor actor) {
        String id = actor.visit.playerId();
        Team team = membership.get(id);
        List<Member> people = team == null ? List.of() : team.seats.entrySet().stream()
                .map(entry -> member(actor, team, entry.getKey(), entry.getValue())).toList();
        List<Proposal> proposals = offers.values().stream().filter(proposal -> canAnswer(id, proposal))
                .map(proposal -> new Proposal(proposal.id(), actors.get(proposal.sender()).name, proposal.request())).toList();
        var messages = new ArrayList<Message>();
        while (!actor.inbox.isEmpty()) {
            Pending message = actor.inbox.removeFirst();
            if ((message.team() == null || team != null && message.team().equals(team.id))
                    && (message.line().channel() != Channel.SAY || message.area().equals(actor.visit.location().areaId().value()))
                    && (message.line().channel() == Channel.SYSTEM || !actor.ignore.contains(message.line().sender()))) {
                messages.add(message.line());
            }
        }
        Follow follow = follows.get(id);
        Actor target = follow == null ? null : actors.get(follow.target());
        return new Snapshot(team == null ? "" : team.id.toString(), team != null && team.restricted, actor.sharing,
                actor.suppress, target == null ? "" : target.name, people, proposals, messages, actor.ignore.entries());
    }

    /**
     * Give a grouped observer bounded live facts and a separately released position.
     * @param viewer authorized recipient
     * @param team shared group
     * @param id character addressed by the seat
     * @param seat name and reservation state
     * @return private member projection
     */
    private Member member(Actor viewer, Team team, String id, Seat seat) {
        Actor actor = actors.get(id);
        if (actor == null || !current(actor.visit)) {
            return new Member(seat.name(), id.equals(team.leader), false, "", null, null, false);
        }
        var location = actor.visit.location();
        Cell hint = actor != viewer && actor.sharing && location.areaId().equals(viewer.visit.location().areaId())
                ? location.cell() : null;
        String publicArea = location.areaId().zoneMapId().isPresent() ? location.areaId().value() : "instance";
        try {
            return new Member(seat.name(), id.equals(team.leader), true, publicArea, actor.visit.player().combatVitals(),
                    hint, combat.inCombat(actor.visit));
        } catch (IllegalStateException unloaded) {
            return new Member(seat.name(), id.equals(team.leader), false, "", null, null, false);
        }
    }

    /**
     * Obtain one online character by stable complete name without enumeration.
     * @param name complete displayed name
     * @return currently authorized endpoint
     */
    private Actor named(String name) {
        String key = IgnoredCharacters.nameKey(name);
        return actors.values().stream().filter(actor -> IgnoredCharacters.nameKey(actor.name).equals(key) && current(actor.visit))
                .findFirst().orElseThrow(SocialService::denied);
    }

    /**
     * Obtain an existing current endpoint by canonical identity.
     * @param id canonical character address
     * @return the active trusted actor
     */
    private Actor requireActor(String id) {
        Actor actor = actors.get(id);
        if (actor == null || !current(actor.visit)) {
            throw denied();
        }
        return actor;
    }

    /**
     * Treat unloaded, departed and reassigned handles as inactive authorities.
     * @param visit exact previously admitted visit
     * @return whether the world registry still recognizes the token
     */
    private boolean current(Visit visit) {
        try {
            visits.requireCurrent(visit);
            return true;
        } catch (IllegalStateException stale) {
            return false;
        }
    }

    /** @return indistinguishable denial of a private action */
    private static IllegalArgumentException denied() {
        return new IllegalArgumentException("SOCIAL_DENIED");
    }

    /** Accepted social requests, independently of any generated message binding. */
    public enum Action {
        /** Poll the recipient’s current state and live inbox. */
        READ,
        /** Offer admission to another character. */
        INVITE,
        /** Ask through an existing member to join a group. */
        REQUEST,
        /** Accept an exact pending offer. */
        ACCEPT,
        /** Decline that offer. */
        DECLINE,
        /** Release the member’s seat. */
        LEAVE,
        /** Transfer leadership. */
        DELEGATE,
        /** Remove another member as leader. */
        REMOVE,
        /** Release every seat as leader. */
        DISSOLVE,
        /** Reserve admission decisions to the leader. */
        RESTRICT,
        /** Allow members to act on admission. */
        OPEN,
        /** Block direct invitations to the current endpoint. */
        SUPPRESS,
        /** Allow direct invitations again. */
        ALLOW,
        /** Release an exact position to group members in the same area. */
        SHARE,
        /** Revoke the position release. */
        UNSHARE,
        /** Request active consent-based movement. */
        FOLLOW,
        /** Cancel own group-follow movement. */
        STOP,
        /** Send on an authorized live channel. */
        CHAT,
        /** Persist a mute preference. */
        IGNORE,
        /** Explicitly remove a mute preference. */
        UNIGNORE
    }

    /** Authorized message channels. SYSTEM is service-owned. */
    public enum Channel {
        /** Current group members. */
        GROUP,
        /** Perceptible characters within local speech range. */
        SAY,
        /** The exact named recipient and sender. */
        WHISPER,
        /** Trusted group or personal notices. */
        SYSTEM
    }

    /**
     * Parsed request for one exact social action.
     * @param action operation discriminator
     * @param name complete target name when required
     * @param offer invitation key when required
     * @param channel message channel when required
     * @param body free text when sending chat
     */
    public record Command(Action action, String name, UUID offer, Channel channel, String body) { }

    /**
     * Authorized group status and live material available to this endpoint.
     * @param group opaque current group ID or empty
     * @param restricted whether only the leader can handle admission
     * @param sharing whether this actor releases a position
     * @param suppress whether this actor blocks direct offers
     * @param following name of followed member, otherwise empty
     * @param members scoped group projection
     * @param offers current authorized proposals
     * @param messages new live deliveries
     * @param ignored owner's private name keys
     */
    public record Snapshot(String group, boolean restricted, boolean sharing, boolean suppress, String following,
                           List<Member> members, List<Proposal> offers, List<Message> messages, List<String> ignored) { }

    /**
     * Group-only facts about one reserved seat.
     * @param name displayed character name
     * @param leader whether the member controls the group
     * @param connected whether live facts are available
     * @param area public area name or private area category
     * @param vitals confirmed health and energy when connected
     * @param position released exact cell in the recipient's current area, or null
     * @param inCombat confirmed combat status
     */
    public record Member(String name, boolean leader, boolean connected, String area, CombatVitals vitals,
                         Cell position, boolean inCombat) { }

    /**
     * One actionable private proposal.
     * @param id one-use acceptance key
     * @param sender proposer name
     * @param request whether the sender asks for admission rather than invites the recipient
     */
    public record Proposal(UUID id, String sender, boolean request) { }

    /**
     * One pending live message allowed for its receiving endpoint.
     * @param channel audience type
     * @param sender sender's complete visible name or empty for a trusted notice
     * @param body bounded message text
     */
    public record Message(Channel channel, String sender, String body) { }

    /** One exact endpoint and the preferences loaded for this account-owned character. */
    private static final class Actor {
        /** Current world authority. */
        private Visit visit;
        /** Complete roster display name. */
        private final String name;
        /** Confirmed durable preferences. */
        private IgnoredCharacters ignore;
        /** Temporary position release. */
        private boolean sharing;
        /** Temporary invitation suppression. */
        private boolean suppress;
        /** Pending strictly live delivery. */
        private final ArrayDeque<Pending> inbox = new ArrayDeque<>();

        /**
         * Start a private connection endpoint.
         * @param visit current world authority
         * @param name exact roster name
         * @param ignore confirmed private preferences
         */
        private Actor(Visit visit, String name, IgnoredCharacters ignore) {
            this.visit = visit;
            this.name = name;
            this.ignore = ignore;
        }
    }

    /** One transient group with admission ordered independently from connection state. */
    private static final class Team {
        /** Stable within this server process. */
        private final UUID id = UUID.randomUUID();
        /** Earliest-first membership. */
        private final Map<String, Seat> seats = new LinkedHashMap<>();
        /** Current leader ID. */
        private String leader;
        /** Whether admission is restricted to the leader. */
        private boolean restricted;

        /**
         * Start with the founding member.
         * @param founder canonical player ID
         * @param name founding player's roster name
         */
        private Team(String founder, String name) {
            leader = founder;
            seats.put(founder, new Seat(name, null));
        }
    }

    /**
     * @param name confirmed display name
     * @param missingSince disconnect time, if absent
     */
    private record Seat(String name, Instant missingSince) { }

    /**
     * @param id one-use key
     * @param sender original proposer
     * @param target addressed character
     * @param team observed group ID or null for a founding offer
     * @param request whether the proposer wants to join
     * @param expires exclusive deadline
     */
    private record Offer(UUID id, String sender, String target, UUID team, boolean request, Instant expires) { }

    /**
     * @param target tracked character ID
     * @param cell last routed shared cell
     */
    private record Follow(String target, Cell cell) { }

    /**
     * @param line delivered live message
     * @param team required current group when present
     * @param area source area for another local check before delivery
     */
    private record Pending(Message line, UUID team, String area) { }
}
