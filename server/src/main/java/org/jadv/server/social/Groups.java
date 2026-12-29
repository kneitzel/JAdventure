package org.jadv.server.social;

import org.jadv.server.cluster.SocialFeed;
import com.google.protobuf.Struct;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.server.account.Heroes;
import org.jadv.server.cluster.ZoneTransactions;
import org.jadv.server.cluster.Placement;
import org.jadv.server.cluster.Registry;
import org.jadv.server.config.AuditPolicy.Channel;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.simulation.Worlds;

import static org.jadv.protocol.extension.Wizard.*;

/** A local group authority or the last committed projection of the deployment authority. */
public final class Groups {
    /** Stable membership projection without account keys.
     * @param seat one-based position
     * @param actor visible character
     * @param connected currently controlling the character
     * @param reserved only automatic return remains */
    public record Member(int seat,Hero actor,boolean connected,boolean reserved) {}
    /** @param id group identity, replaced at every creation
     * @param leader acting captain
     * @param restricted only captain decides admission
     * @param members in admission order */
    public record View(UUID id,UUID leader,boolean restricted,List<Member> members) {
        /** @param actor member who earned the credit, possibly offline
         * @return the name at the time this group was observed */
        public String name(UUID actor) {
            return members.stream().map(Member::actor).filter(h->h.id().equals(actor))
                    .findFirst().orElseThrow().name();
        }
    }
    /** @param id opaque invitation
     * @param sender issuing character
     * @param target addressed character
     * @param group original group or null when founding
     * @param request true when sender seeks admission
     * @param expires exclusive UTC deadline */
    public record Offer(UUID id,UUID sender,UUID target,UUID group,boolean request,long expires) {}
    /** @param sender proposer
     * @param target recipient */
    private record Pair(UUID sender,UUID target) {}
    /** @param actor only permitted returnee
     * @param captain leader when the actor left
     * @param fight identity of the original leader's ongoing combat */
    private record Lock(UUID actor,UUID captain,UUID fight) {}

    /** One party with stable positions independent of seniority. */
    private static final class Team {
        /** Fresh encounter eligibility boundary. */
        final UUID id;
        /** Insertion order defines succession. */
        final Map<UUID,Integer> seats=new LinkedHashMap<>();
        /** Held positions survive leadership changes and readmission until the original combat ends. */
        final Map<Integer,Lock> locks=new HashMap<>();
        /** Current authority. */
        UUID leader;
        /** Limit admission to captain. */
        boolean restricted;
        /** @param founder first inviter */
        Team(UUID founder) { this(UUID.randomUUID(),founder); seats.put(founder,1); }

        /** Restore the same team without assigning its first seat again.
         * @param id group key
         * @param leader current captain */
        Team(UUID id,UUID leader) { this.id=id; this.leader=leader; }
    }

    /** Optional shared coordinator for clustered account worlds. */
    private Fellowship service;
    /** Serving identities from the same authoritative read as the seat assignments. */
    final Map<UUID,Registry.Owner> servers=new HashMap<>();
    /** Optional unicast channel. */
    SocialFeed feed;

    /** @param value optional unicast channel */
    public void connect(SocialFeed value) { feed=value; }
    /** Last public remote vitals for a still-live membership, never terrain or positions.
     * @param team group granting access
     * @param expires UTC expiry
     * @param body approved fields */
    private record Presence(UUID team,long expires,Struct body) {}
    /** One projection per character, removed at the next membership change. */
    private final Map<UUID,Presence> presence=new HashMap<>();
    /** Short deduplication window. */
    private final Map<UUID,Long> delivered=new LinkedHashMap<>();

    /** Last successfully installed deployment revision. */
    private long revision;
    /** Serving activation per visitor or retained combat body, even after social expiry. */
    private final Map<UUID,UUID> owners=new HashMap<>();
    /** Testable UTC deadlines. */
    private final Clock clock;
    /** Maximum simultaneous members. */
    private final int limit;
    /** Names ignored by connected visitors. Cluster entries also live in the visitor's account store. */
    final Map<UUID,Set<String>> ignored=new HashMap<>();

    /** Apply the same Unicode normalization as character creation.
     * @param receiver target
     * @param sender display name
     * @return whether private contact is blocked */
    synchronized boolean muted(UUID receiver,String sender) {
        return ignored.getOrDefault(receiver,Set.of()).contains(Heroes.nameKey(sender));
    }

    /** Update a personal ban under the same lock as proposals.
     * @param actor author
     * @param name normalized target
     * @param enabled block direct contact
     * @throws IllegalArgumentException on a full list or changed authority */
    synchronized void ignore(UUID actor,String name,boolean enabled) {
        if (service!=null) {
            apply(actor,g->g.ignore(actor,name,enabled),false);
            return;
        }
        var names=ignored.computeIfAbsent(actor,k->new HashSet<>());
        if (enabled) {
            if (names.size()>=100 && !names.contains(name)) throw new IllegalArgumentException("Ignorierliste voll.");
            names.add(name);
            offers.values().removeIf(o->o.target.equals(actor) && actors.containsKey(o.sender)
                    && muted(actor,actors.get(o.sender).name()));
        } else names.remove(name);
        if (names.isEmpty()) ignored.remove(actor);
    }

    /** Drop only the local projection after permanent deletion. The database uses a cascading key.
     * @param actor removed character */
    synchronized void forget(UUID actor) { ignored.remove(actor); }

    /** Read preferences only for characters represented in this transaction.
     * @return temporary array of active keys */
    UUID[] visitors() { return actors.keySet().toArray(UUID[]::new); }

    /** Connected or reserved character identities. */
    private final Map<UUID,Hero> actors=new HashMap<>();
    /** Deadline of the first reconnect interval. */
    private final Map<UUID,Long> absent=new HashMap<>();
    /** Characters already moved into automatic return status. */
    private final Set<UUID> reservations=new HashSet<>();
    /** Single membership index. */
    private final Map<UUID,Team> teams=new HashMap<>();
    /** Unaccepted intentions. */
    private final Map<UUID,Offer> offers=new LinkedHashMap<>();
    /** Directional refusal cooldown. */
    private final Map<Pair,Long> refused=new HashMap<>();
    /** Session preferences. */
    private final Set<UUID> blocked=new HashSet<>();
    /** Combat identities including recovery, supplied by encounter control. */
    private final Map<UUID,UUID> fighting=new HashMap<>();

    /** @param clock server clock
     * @param limit configured group size */
    public Groups(Clock clock,int limit) {
        if (limit<2 || limit>6) throw new IllegalArgumentException("Gruppengröße 2 bis 6");
        this.clock=clock;
        this.limit=limit;
    }

    /** Enable deployment-wide admission without attaching a simulated participant to a second world.
     * @param db common fenced account store */
    public synchronized void coordinate(ZoneTransactions db) {
        if (db.getSettings().getMode()==ServerSettings.Mode.CLUSTER) service=new Fellowship(db,clock,limit);
    }

    /** Return a revision that the caller can include with a later decision.
     * @return most recently confirmed revision */
    public synchronized long revision() { return revision; }

    /** Update from a confirmed revision while holding the same lifecycle boundary as local group changes.
     * @param expected optional revision from an earlier response
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws IllegalStateException if the store cannot confirm the transaction */
    public synchronized void refresh(String expected) {
        if (service==null) return;
        settle();
        install(service.read(revision));
        if (!expected.isEmpty() && !Long.toString(revision).equals(expected)) throw denied();
    }

    /** Coalesce combat changes locally while the simulation owns its turn. */
    private final Map<UUID,UUID> pending=new HashMap<>();
    /** Departure obligations survive unavailable storage until replay or loss of the activation.
     * Zero means final departure, positive values are original reconnect deadlines. */
    private final Map<UUID,Long> departures=new LinkedHashMap<>();
    /** Next lifecycle reconciliation in UTC milliseconds. */
    private long nextPoll;

    /** Keep remote departures and reservation expiry current without storage in simulation callbacks. */
    public synchronized void poll() {
        if (service==null) return;
        settle();
        if (clock.millis()<nextPoll || nextPoll!=0 && owners.isEmpty()) return;
        nextPoll=clock.millis()+1000;
        refresh("");
    }

    /** Publish combat locks only at an exclusive lifecycle boundary. Retry an unconfirmed transition. */
    private void settle() {
        for (var id:List.copyOf(departures.keySet())) {
            long until=departures.get(id);
            install(service.change(id,Fellowship.REPLAY,g->{
                if (until==0) g.exit(id);
                else g.absent.merge(id,until,Math::min);
            }));
            departures.remove(id);
        }
        for (var id:List.copyOf(pending.keySet())) {
            var fight=pending.get(id);
            if (service.local(owners.get(id))) install(service.change(id,Fellowship.REPLAY,g->g.combat(id,fight)));
            pending.remove(id);
        }
    }

    /** Treat only a confirmed nonlocal visitor as a peer recipient.
     * @param id connected character
     * @return remote ownership */
    synchronized boolean remote(UUID id) { return service!=null && owners.containsKey(id) && !service.local(owners.get(id)); }

    /** Send an immutable one-recipient observation from an authorized local actor.
     * @param sender local actor
     * @param recipient remote actor
     * @param type group, whisper or vitals
     * @param body approved text
     * @param status public party details */
    synchronized void forward(UUID sender,UUID recipient,String type,String body,List<Struct> status) {
        if (feed==null || !service.local(owners.get(sender)) || !remote(recipient)) return;
        feed.offer(servers.get(owners.get(sender)),servers.get(owners.get(recipient)),
                data("from",sender.toString(),"to",recipient.toString(),"type",type,"revision",Long.toString(revision),
                        "body",body,"status",status));
    }

    /** Publish only fields already available to a local member of the same group.
     * @param worlds local levels */
    public synchronized void publish(Worlds worlds) {
        if (feed==null || !departures.isEmpty()) return;
        for (var entry:teams.entrySet()) {
            UUID actor=entry.getKey();
            if (!service.local(owners.get(actor)) || !connected(actor)) continue;
            var team=entry.getValue();
            for (var recipient:team.seats.keySet()) if (connected(recipient) && remote(recipient)) {
                var member=new Member(team.seats.get(actor),require(actor),true,false);
                var fields=worlds.area(actor).tactics().status(member);
                forward(actor,recipient,"STATUS","",List.of(fields));
            }
        }
    }

    /** Retrieve only fresh information for a still-authorized team.
     * @param id remote character
     * @return public vitals or absent */
    synchronized Struct status(UUID id) {
        var value=presence.get(id);
        return value!=null && value.expires>clock.millis() && value.team.equals(identity(id))?
                value.body:Struct.getDefaultInstance();
    }

    /** Reject missing ownership, duplicate, stale and late messages before delivery.
     * @param request signed-channel envelope
     * @param body live payload
     * @param chat recipient service
     * @throws IllegalArgumentException on invalid, late, duplicate or unauthorized delivery
     * @throws IllegalStateException if the store cannot confirm the transaction */
    public synchronized void receive(Placement.Request request,Struct body,Chat chat) {
        refresh(text(body,"revision"));
        var from=key(body,"from");
        var to=key(body,"to");
        long now=clock.millis();
        delivered.values().removeIf(until->until<=now);
        if (!remote(from) || !service.local(owners.get(to)) || !connected(from) || !connected(to)
                || !request.sender().equals(servers.get(owners.get(from))) || !request.target().equals(servers.get(owners.get(to)))
                || request.until()<=now || request.until()>now+5000 || delivered.size()>=1024
                || delivered.putIfAbsent(request.operation(),request.until())!=null) throw denied();
        String type=text(body,"type");
        if (!type.equals("WHISPER") && !allies(from,to)) throw denied();
        if (type.equals("STATUS")) {
            var status=rows(body,"status");
            if (status.size()!=1 || !text(body,"body").isEmpty()) throw denied();
            var fields=status.getFirst();
            if (!fields.getFieldsMap().keySet().equals(Set.of("area","vitals","combat","effects"))) throw denied();
            presence.put(from,new Presence(identity(from),request.until(),fields));
            return;
        }
        if (!rows(body,"status").isEmpty()) throw denied();
        var channel=Channel.valueOf(type);
        var message=text(body,"body");
        if (channel!=Channel.GROUP && channel!=Channel.WHISPER || message.isBlank()
                || message.codePointCount(0,message.length())>500 || message.codePoints().anyMatch(Character::isISOControl)) throw denied();
        var line=new Chat.Line(now,from,require(from).name(),channel,message,channel==Channel.GROUP?identity(to):null);
        chat.enqueue(to,line);
    }

    /** Project only a committed result. Late snapshots can never restore earlier membership.
     * @param next confirmed snapshot or null for unchanged */
    private void install(Fellowship.Snapshot next) {
        if (next==null) return;
        if (next.revision()<revision) throw denied();
        var board=next.groups();
        var changed=new HashSet<>(teams.keySet());
        changed.addAll(board.teams.keySet());
        changed.removeIf(id->Objects.equals(identity(id),board.identity(id)));
        ignored.clear(); ignored.putAll(board.ignored);
        servers.clear(); servers.putAll(board.servers);
        presence.clear();
        actors.clear(); actors.putAll(board.actors);
        owners.clear(); owners.putAll(board.owners);
        teams.clear(); teams.putAll(board.teams);
        offers.clear(); offers.putAll(board.offers);
        refused.clear(); refused.putAll(board.refused);
        absent.clear(); absent.putAll(board.absent);
        blocked.clear(); blocked.addAll(board.blocked);
        reservations.clear(); reservations.addAll(board.reservations);
        fighting.clear(); fighting.putAll(board.fighting);
        revision=next.revision();
        for (var id:changed) if (service.local(owners.get(id)) || !owners.containsKey(id))
            admitted.accept(id,identity(id));
    }

    /** Execute a validated command against the sole mutable deployment copy.
     * @param actor requester
     * @param command transition
     * @param admission true to register a new local visitor */
    private void apply(UUID actor,java.util.function.Consumer<Groups> command,boolean admission) {
        settle();
        install(service.change(actor,admission?Fellowship.ENTER:revision,command));
    }

    /** @param actor entering or resuming character */
    public synchronized void enter(Hero actor) {
        if (service!=null) {
            apply(actor.id(),g->g.enter(actor),true);
            return;
        }
        expire();
        actors.put(actor.id(),actor);
        resume(actor.id());
    }

    /** Restore a visitor within the existing reconnect interval.
     * @param id character under new control
     * @throws IllegalArgumentException on a changed owner
     * @throws IllegalStateException if the store cannot confirm the transaction */
    public synchronized void resume(UUID id) {
        if (service!=null) {
            settle();
            if (!service.local(owners.get(id))) throw denied();
            long until=absent.getOrDefault(id,clock.millis()+30_000);
            try { install(service.change(id,Fellowship.LIFECYCLE,g->g.resume(id))); }
            catch (IllegalStateException unavailable) {
                departures.put(id,until);
                throw unavailable;
            }
            return;
        }
        expire();
        if (!actors.containsKey(id)) return;
        absent.remove(id);
        var team=teams.get(id);
        reservations.remove(id);
        if (team!=null && reserved(team.leader)) succession(team);
    }

    /** @param id disconnected character */
    public synchronized void lost(UUID id) {
        if (service!=null) {
            depart(id,clock.millis()+30_000);
            return;
        }
        if (actors.containsKey(id)) absent.putIfAbsent(id,clock.millis()+30_000);
    }

    /** @param id actor choosing the preference
     * @param suppress block new direct invitations */
    synchronized void suppress(UUID id,boolean suppress) {
        if (service!=null) { apply(id,g->g.suppress(id,suppress),false); return; }
        require(id);
        if (suppress) {
            blocked.add(id);
            offers.values().removeIf(o->o.target.equals(id) && !o.request);
        } else blocked.remove(id);
    }

    /** @param id member
     * @param encounter current combat identity or null after recovery */
    public synchronized void combat(UUID id,UUID encounter) {
        UUID previous=fighting.get(id);
        if (Objects.equals(previous,encounter)) return;
        if (service!=null && service.local(owners.get(id))) pending.put(id,encounter);
        if (previous!=null) {
            for (var team:new HashSet<>(teams.values()))
                team.locks.values().removeIf(lock->lock.captain.equals(id) && lock.fight.equals(previous));
            fighting.remove(id);
        }
        if (encounter!=null) fighting.put(id,encounter);
        else if (service==null && !actors.containsKey(id)) owners.remove(id);
    }

    /** @param a current group member
     * @param b other participant
     * @return common nonempty group */
    public synchronized boolean allies(UUID a,UUID b) { return teams.get(a)!=null && teams.get(a)==teams.get(b); }

    /** @param id active or recovering member
     * @return whether the character still has a combat session */
    public synchronized boolean fighting(UUID id) { return fighting.containsKey(id); }

    /** @param id current character
     * @return whether the character can receive live messages */
    public synchronized boolean connected(UUID id) { return actors.containsKey(id) && !absent.containsKey(id); }

    /** @param id exact character
     * @return currently connected character, without searching by prefix */
    public synchronized Hero require(UUID id) {
        if (!actors.containsKey(id) || absent.containsKey(id)) throw denied();
        return actors.get(id);
    }

    /** @param name full display name
     * @return connected character for a direct action only */
    public synchronized Hero named(String name) {
        String key=Heroes.nameKey(name);
        return actors.values().stream().filter(h->Heroes.nameKey(h.name()).equals(key) && !absent.containsKey(h.id()))
                .findFirst().orElseThrow(Groups::denied);
    }

    /** @return indistinguishable denial of a private action */
    private static IllegalArgumentException denied() { return new IllegalArgumentException("Gruppenaktion nicht möglich."); }

    /** @param id member
     * @return true after the normal reconnect interval */
    private boolean reserved(UUID id) { return absent.getOrDefault(id,Long.MAX_VALUE)<=clock.millis(); }

    /** @param team current group
     * @param member authority
     * @return whether the connected member can act on invitations */
    private boolean admits(Team team,UUID member) {
        return team!=null && teams.get(member)==team && !absent.containsKey(member)
                && (!team.restricted || member.equals(team.leader));
    }

    /** @param team current group
     * @param id candidate
     * @return preferred returning or first genuinely available seat */
    private int free(Team team,UUID id) {
        if (team==null) return 2;
        for (var entry:team.locks.entrySet()) if (entry.getValue().actor.equals(id)) return entry.getKey();
        for (int i=1;i<=limit;i++) if (!team.seats.containsValue(i) && !team.locks.containsKey(i)) return i;
        throw denied();
    }

    /** @param sender proposer
     * @param target addressee
     * @param request true to ask for admission through a member
     * @return expiring non-reserving offer */
    public synchronized Offer propose(UUID sender,UUID target,boolean request) {
        if (service!=null) {
            var result=new java.util.concurrent.atomic.AtomicReference<Offer>();
            apply(sender,g->result.set(g.propose(sender,target,request)),false);
            return result.get();
        }
        expire();
        require(sender);
        require(target);
        UUID candidate=request?sender:target;
        Team team=teams.get(request?target:sender);
        if (sender.equals(target) || muted(target,require(sender).name()) || teams.containsKey(candidate) || !request && blocked.contains(target)
                || request && team==null || !request && team!=null && !admits(team,sender)
                || refused.containsKey(new Pair(sender,target))
                || offers.values().stream().anyMatch(o->o.sender.equals(sender) && o.target.equals(target))
                || offers.values().stream().filter(o->o.target.equals(target)).count()>=5) throw denied();
        free(team,candidate);
        var offer=new Offer(UUID.randomUUID(),sender,target,team==null?null:team.id,request,clock.millis()+60_000);
        offers.put(offer.id,offer);
        return offer;
    }

    /** @param actor current responder
     * @param offer previously issued invitation or request
     * @return current permission independent of available places */
    private boolean allowed(UUID actor,Offer offer) {
        if (!offer.request) {
            var sponsor=teams.get(offer.sender);
            return actor.equals(offer.target) && Objects.equals(offer.group,sponsor==null?null:sponsor.id)
                    && (sponsor==null || admits(sponsor,offer.sender));
        }
        var team=teams.get(actor);
        return admits(team,actor) && team.id.equals(offer.group) && teams.get(offer.target)==team;
    }

    /** @param actor responder
     * @return actionable offers, including requests via other members */
    synchronized List<Offer> inbox(UUID actor) {
        expire();
        require(actor);
        return offers.values().stream().filter(o->allowed(actor,o)).toList();
    }

    /** @param actor authenticated respondent
     * @param id identified invitation
     * @param accept consent */
    public synchronized void decide(UUID actor,UUID id,boolean accept) {
        if (service!=null) { apply(actor,g->g.decide(actor,id,accept),false); return; }
        expire();
        require(actor);
        var offer=offers.get(id);
        if (offer==null || !allowed(actor,offer)) throw denied();
        offers.remove(id);
        if (!accept) {
            refused.put(new Pair(offer.sender,offer.target),clock.millis()+30_000);
            return;
        }
        require(offer.sender);
        UUID sponsor=offer.request?actor:offer.sender;
        UUID candidate=offer.request?offer.sender:actor;
        Team team=teams.get(sponsor);
        if (teams.containsKey(candidate) || !Objects.equals(offer.group,team==null?null:team.id)
                || team!=null && !admits(team,sponsor)) throw denied();
        int slot=free(team,candidate);
        if (team==null) {
            team=new Team(sponsor);
            teams.put(sponsor,team);
            admitted.accept(sponsor,team.id);
            UUID founded=team.id;
            offers.values().removeIf(o->o.target.equals(sponsor) || o.sender.equals(sponsor) && o.request);
            offers.replaceAll((key,o)->o.sender.equals(sponsor)
                    ? new Offer(o.id,o.sender,o.target,founded,false,o.expires) : o);
        }
        cancel(candidate);
        team.seats.put(candidate,slot);
        teams.put(candidate,team);
        admitted.accept(candidate,team.id);
    }

    /** @param id actor whose prior offers can no longer be valid */
    private void cancel(UUID id) { offers.values().removeIf(o->o.sender.equals(id) || o.target.equals(id)); }

    /** @param actor authenticated leader
     * @param op administrative action
     * @param id target member for transfer or removal */
    synchronized void lead(UUID actor,String op,UUID id) {
        if (service!=null) { apply(actor,g->g.lead(actor,op,id),false); return; }
        expire();
        require(actor);
        var team=teams.get(actor);
        if (team==null || !actor.equals(team.leader)) throw denied();
        switch (op) {
            case "restrict" -> team.restricted=true;
            case "open" -> team.restricted=false;
            case "dissolve" -> dissolve(team);
            case "delegate" -> {
                if (team!=teams.get(id)) throw denied();
                require(id);
                team.leader=id;
            }
            case "remove" -> {
                if (id.equals(actor) || team!=teams.get(id)) throw denied();
                leave(id);
            }
            default -> throw denied();
        }
    }

    /** @param team group losing a leader */
    private void succession(Team team) {
        team.leader=team.seats.keySet().stream().filter(id->!absent.containsKey(id))
                .findFirst().orElseGet(()->team.seats.keySet().iterator().next());
    }

    /** @param team terminated identity */
    private void dissolve(Team team) {
        team.seats.keySet().forEach(id->{
            teams.remove(id);
            admitted.accept(id,null);
        });
        offers.values().removeIf(o->team.id.equals(o.group));
    }

    /** @param id departing character */
    public synchronized void leave(UUID id) {
        if (service!=null) { apply(id,g->g.leave(id),false); return; }
        expire();
        removeSeat(id);
    }

    /** @param id departing character after processing pending time boundaries */
    private void removeSeat(UUID id) {
        cancel(id);
        var team=teams.remove(id);
        if (team==null) return;
        admitted.accept(id,null);
        int seat=team.seats.remove(id);
        UUID fight=fighting.get(team.leader);
        if (!reservations.contains(id) && fight!=null) team.locks.putIfAbsent(seat,new Lock(id,team.leader,fight));
        if (team.seats.size()<2) dissolve(team);
        else if (team.leader.equals(id)) succession(team);
    }

    /** @param id character explicitly leaving the world */
    public synchronized void exit(UUID id) {
        if (service!=null) {
            pending.remove(id);
            depart(id,0);
            return;
        }
        expire();
        combat(id,null);
        withdraw(id);
    }

    /** Never strand a retired body on an ambiguous social commit. Settle before the next admission.
     * @param id departing character
     * @param until original reconnect deadline, zero on final departure */
    private void depart(UUID id,long until) {
        departures.merge(id,until,Math::min);
        try { settle(); }
        catch (IllegalStateException unavailable) {
            // Keep the obligation. No remote projection may be delivered without refreshing it first.
            if (until==0) {
                withdraw(id);
                fighting.remove(id);
            } else if (actors.containsKey(id)) absent.merge(id,until,Math::min);
        }
    }

    /** End group membership independently of combat.
     * @param id expired social reservation or retired character. A retained body
     * still owns its encounter until the simulation reports combat end. */
    private void withdraw(UUID id) {
        removeSeat(id);
        reservations.remove(id);
        actors.remove(id);
        if (!fighting.containsKey(id)) owners.remove(id);
        absent.remove(id);
        blocked.remove(id);
    }

    /** Update leadership and remove ended automatic reservations without resetting combat locks. */
    public synchronized void expire() {
        if (service!=null) return;
        long now=clock.millis();
        refused.values().removeIf(until->until<=now);
        offers.values().removeIf(o->o.expires<=now);
        if (absent.isEmpty()) return;
        var due=absent.keySet().stream().filter(id->absent.get(id)<=now)
                .sorted(java.util.Comparator.<UUID>comparingLong(absent::get).thenComparing(UUID::compareTo)).toList();
        var captains=new HashMap<Team,UUID>();
        long batch=-1;
        for (var id:due) {
            long until=absent.get(id);
            if (until!=batch) {
                captains.clear();
                batch=until;
            }
            var team=teams.get(id);
            if (now>=until && team!=null && reservations.add(id)) {
                var captain=captains.computeIfAbsent(team,t->t.leader);
                var fight=fighting.get(captain);
                if (fight!=null) team.locks.putIfAbsent(team.seats.get(id),new Lock(id,captain,fight));
                if (id.equals(team.leader)) succession(team);
            }
            if (now>=until+300_000) withdraw(id);
        }
    }

    /** Membership admission published under the session monitor. */
    java.util.function.BiConsumer<UUID,UUID> admitted=(actor,group)->{};

    /** @param value membership admission published under the session monitor */
    public void onAdmission(java.util.function.BiConsumer<UUID,UUID> value) { admitted=value; }

    /** @param actor character identity
     * @return group identity for routing or null */
    public synchronized UUID identity(UUID actor) {
        var team=teams.get(actor);
        return team==null?null:team.id;
    }

    /** @param actor viewer
     * @return private snapshot or null outside a group */
    public synchronized View view(UUID actor) {
        expire();
        var team=teams.get(actor);
        if (team==null) return null;
        return new View(team.id,team.leader,team.restricted,team.seats.entrySet().stream()
                .map(e->new Member(e.getValue(),actors.get(e.getKey()),!absent.containsKey(e.getKey()),reserved(e.getKey()))).toList());
    }

    /** Withdraw every actor whose simulation has no live execution grant.
     * @param live authoritatively active writer identities */
    void reconcile(Set<UUID> live) {
        expire();
        for (var entry:List.copyOf(owners.entrySet())) if (!live.contains(entry.getValue())) exit(entry.getKey());
    }

    /** Compare only the prior owner to make departure retries idempotent.
     * @param id character
     * @param activation submitting simulation
     * @return whether the same simulation is still responsible */
    boolean owned(UUID id,UUID activation) { return activation.equals(owners.get(id)); }

    /** Only the serving activation may change the state of a player.
     * @param actor affected actor
     * @param activation fenced caller
     * @param enter register a new arrival
     * @throws IllegalArgumentException on a stale or competing identity */
    void checkOwner(UUID actor,UUID activation,boolean enter) {
        if (enter) owners.putIfAbsent(actor,activation);
        if (!activation.equals(owners.get(actor))) throw denied();
    }

    /** Versioned booking-store representation. Private group members never become a public data model. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    public static final class Codec {
        /** Persist only public character identities, non-secret group references and seat coordination.
         * @param board detached group state
         * @return bounded versioned protobuf message in base64
         * @throws IllegalArgumentException if the encoded roster exceeds four MiB */
        static String encode(Groups board) {
            var visitors=new ArrayList<Struct>();
            for (var id:new java.util.TreeSet<>(board.actors.keySet())) {
                var actor=board.actors.get(id);
                visitors.add(data("id",id.toString(),"owner",board.owners.get(id).toString(),"name",actor.name(),"race",actor.race(),
                        "vocation",actor.vocation(),"form",actor.form().key(),"until",board.absent.getOrDefault(id,0L),"held",board.reservations.contains(id)?1:0,
                        "blocked",board.blocked.contains(id)?1:0,"fight",Objects.toString(board.fighting.get(id),"")));
            }
            var parties=new java.util.TreeMap<UUID,Team>();
            board.teams.values().forEach(team->parties.put(team.id,team));
            var partiesData=new ArrayList<Struct>();
            for (var team:parties.values()) {
                var seats=new ArrayList<Struct>();
                team.seats.forEach((id,seat)->seats.add(data("id",id.toString(),"seat",seat)));
                var locks=new ArrayList<Struct>();
                new java.util.TreeMap<>(team.locks).forEach((seat,lock)->locks.add(data("seat",seat,"id",lock.actor.toString(),
                        "captain",lock.captain.toString(),"fight",lock.fight.toString())));
                partiesData.add(data("id",team.id.toString(),"leader",team.leader.toString(),"restricted",team.restricted?1:0,
                        "seats",seats,"locks",locks));
            }
            var proposals=board.offers.values().stream().map(o->data("id",o.id.toString(),"from",o.sender.toString(),
                    "to",o.target.toString(),"team",Objects.toString(o.group,""),"request",o.request?1:0,"until",o.expires)).toList();
            var refusals=board.refused.entrySet().stream().sorted(Map.Entry.comparingByKey(java.util.Comparator.comparing(Pair::sender)
                    .thenComparing(Pair::target))).map(e->data("from",e.getKey().sender.toString(),
                            "to",e.getKey().target.toString(),"until",e.getValue())).toList();
            var retained=board.owners.keySet().stream().filter(id->!board.actors.containsKey(id)).sorted()
                    .map(id->data("id",id.toString(),"owner",board.owners.get(id).toString(),
                            "fight",board.fighting.get(id).toString())).toList();
            var record=data("format",1,"capacity",board.limit,"visitors",visitors,"retained",retained,
                    "teams",partiesData,"offers",proposals,"refused",refusals);
            if (record.getSerializedSize()>4*1024*1024) throw denied();
            return java.util.Base64.getEncoder().encodeToString(record.toByteArray());
        }

        /** Decode a fixture with an unchanged capacity.
         * @param clock server clock
         * @param limit expected capacity
         * @param encoded recorded roster
         * @return detached state
         * @throws java.sql.SQLException on malformed data */
        public static Groups restore(Clock clock,int limit,String encoded) throws java.sql.SQLException {
            return restore(clock,limit,encoded,null);
        }

        /** Read a verified local aggregate, never a client-provided object.
         * @param clock deployment clock
         * @param limit approved team size
         * @param encoded versioned state
         * @param live live activations or null for strict capacity comparison
         * @return independent mutable authority for one transaction
         * @throws java.sql.SQLException on malformed data or inconsistent configuration */
        static Groups restore(Clock clock,int limit,String encoded,Set<UUID> live) throws java.sql.SQLException {
            var board=new Groups(clock,limit);
            if (encoded.isEmpty()) return board;
            if (encoded.length()>6*1024*1024) throw Registry.stale();
            try {
                var record=Struct.parseFrom(java.util.Base64.getDecoder().decode(encoded));
                if (index(record,"format")!=1) throw Registry.stale();
                var retained=record.containsFields("retained")?rows(record,"retained"):List.<Struct>of();
                if (live!=null && java.util.stream.Stream.concat(rows(record,"visitors").stream(),retained.stream())
                        .noneMatch(r->live.contains(key(r,"owner")))) return board;
                if (index(record,"capacity")!=limit) throw Registry.stale();
                for (var row:rows(record,"visitors")) {
                    var id=key(row,"id");
                    String race = text(row, "race");
                    var form = row.containsFields("form") ? BodyForm.require(text(row, "form")) : BodyForm.defaultFor(race);
                    if (!form.race().equals(race)) throw Registry.stale();
                    board.actors.put(id,new Hero(id,text(row,"name"),race,text(row,"vocation"),form));
                    board.owners.put(id,key(row,"owner"));
                    if (number(row,"until")!=0) board.absent.put(id,(long)number(row,"until"));
                    if (index(row,"held")==1) board.reservations.add(id);
                    if (index(row,"blocked")==1) board.blocked.add(id);
                    if (!text(row,"fight").isEmpty()) board.fighting.put(id,key(row,"fight"));
                }
                for (var row:retained) {
                    var id=key(row,"id");
                    if (board.owners.putIfAbsent(id,key(row,"owner"))!=null) throw Registry.stale();
                    board.fighting.put(id,key(row,"fight"));
                }
                for (var row:rows(record,"teams")) {
                    var team=new Team(key(row,"id"),key(row,"leader"));
                    team.restricted=index(row,"restricted")==1;
                    for (var seat:rows(row,"seats")) {
                        var id=key(seat,"id");
                        int slot=index(seat,"seat");
                        if (!board.actors.containsKey(id) || board.teams.put(id,team)!=null || slot<1 || slot>limit
                                || team.seats.containsValue(slot)) throw Registry.stale();
                        team.seats.put(id,slot);
                    }
                    if (!team.seats.containsKey(team.leader) || team.seats.size()<2) throw Registry.stale();
                    for (var l:rows(row,"locks"))
                        team.locks.put(index(l,"seat"),new Lock(key(l,"id"),key(l,"captain"),key(l,"fight")));
                }
                for (var row:rows(record,"offers")) {
                    var id=key(row,"id");
                    board.offers.put(id,new Offer(id,key(row,"from"),key(row,"to"),text(row,"team").isEmpty()?null:key(row,"team"),
                            index(row,"request")==1,(long)number(row,"until")));
                }
                for (var row:rows(record,"refused"))
                    board.refused.put(new Pair(key(row,"from"),key(row,"to")),(long)number(row,"until"));
            } catch (IllegalArgumentException | java.io.IOException malformed) { throw Registry.stale(); }
            return board;
        }
    }

    /** Read a required identity.
     * @param row group record
     * @param field field name
     * @return stored key */
    private static UUID key(Struct row,String field) { return UUID.fromString(text(row,field)); }
}
