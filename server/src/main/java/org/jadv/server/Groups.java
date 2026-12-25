package org.jadv.server;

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
import org.jadv.protocol.Hero;

/** Adventure groups live for one server process. All seat transitions are serialized here. */
final class Groups {
    /** Stable membership projection without account keys.
     * @param seat one-based position
     * @param actor visible character
     * @param connected currently controlling the character
     * @param reserved only automatic return remains */
    record Member(int seat,Hero actor,boolean connected,boolean reserved) {}
    /** @param id group identity, replaced at every creation
     * @param leader acting captain
     * @param restricted only captain decides admission
     * @param members in admission order */
    record View(UUID id,UUID leader,boolean restricted,List<Member> members) {
        /** @param actor member who earned the credit, possibly offline
         * @return the name at the time this group was observed */
        String name(UUID actor) {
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
    record Offer(UUID id,UUID sender,UUID target,UUID group,boolean request,long expires) {}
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
        final UUID id=UUID.randomUUID();
        /** Insertion order defines succession. */
        final Map<UUID,Integer> seats=new LinkedHashMap<>();
        /** Held positions survive leadership changes and readmission until the original combat ends. */
        final Map<Integer,Lock> locks=new HashMap<>();
        /** Current authority. */
        UUID leader;
        /** Limit admission to captain. */
        boolean restricted;
        /** @param founder first inviter */
        Team(UUID founder) { leader=founder; seats.put(founder,1); }
    }

    /** Testable UTC deadlines. */
    private final Clock clock;
    /** Maximum simultaneous members. */
    private final int limit;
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
    Groups(Clock clock,int limit) {
        if (limit<2 || limit>6) throw new IllegalArgumentException("Gruppengröße 2 bis 6");
        this.clock=clock;
        this.limit=limit;
    }

    /** @param actor entering or resuming character */
    synchronized void enter(Hero actor) {
        expire();
        actors.put(actor.id(),actor);
        resume(actor.id());
    }

    /** @param id character under new control */
    synchronized void resume(UUID id) {
        expire();
        if (!actors.containsKey(id)) return;
        absent.remove(id);
        var team=teams.get(id);
        reservations.remove(id);
        if (team!=null && reserved(team.leader)) succession(team);
    }

    /** @param id disconnected character */
    synchronized void lost(UUID id) {
        if (actors.containsKey(id)) absent.putIfAbsent(id,clock.millis()+30_000);
    }

    /** @param id actor choosing the preference
     * @param suppress block new direct invitations */
    synchronized void suppress(UUID id,boolean suppress) {
        require(id);
        if (suppress) {
            blocked.add(id);
            offers.values().removeIf(o->o.target.equals(id) && !o.request);
        } else blocked.remove(id);
    }

    /** @param id member
     * @param encounter current combat identity or null after recovery */
    synchronized void combat(UUID id,UUID encounter) {
        UUID previous=fighting.get(id);
        if (Objects.equals(previous,encounter)) return;
        if (previous!=null) {
            for (var team:new HashSet<>(teams.values()))
                team.locks.values().removeIf(lock->lock.captain.equals(id) && lock.fight.equals(previous));
            fighting.remove(id);
        }
        if (encounter!=null) fighting.put(id,encounter);
    }

    /** @param a current group member
     * @param b other participant
     * @return common nonempty group */
    synchronized boolean allies(UUID a,UUID b) { return teams.get(a)!=null && teams.get(a)==teams.get(b); }

    /** @param id travelling member
     * @return whether combat or recovery still prevents ordinary travel */
    synchronized boolean fighting(UUID id) { return fighting.containsKey(id); }

    /** @param id current character
     * @return whether the character can receive live messages */
    synchronized boolean connected(UUID id) { return actors.containsKey(id) && !absent.containsKey(id); }

    /** @param id exact character
     * @return currently connected character, without searching by prefix */
    synchronized Hero require(UUID id) {
        if (!actors.containsKey(id) || absent.containsKey(id)) throw denied();
        return actors.get(id);
    }

    /** @param name full display name
     * @return connected character for a direct action only */
    synchronized Hero named(String name) {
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
    synchronized Offer propose(UUID sender,UUID target,boolean request) {
        expire();
        require(sender);
        require(target);
        UUID candidate=request?sender:target;
        Team team=teams.get(request?target:sender);
        if (sender.equals(target) || teams.containsKey(candidate) || !request && blocked.contains(target)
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
    synchronized void decide(UUID actor,UUID id,boolean accept) {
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
    synchronized void leave(UUID id) {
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
    synchronized void exit(UUID id) {
        expire();
        combat(id,null);
        withdraw(id);
    }

    /** End group membership independently of combat.
     * @param id expired social reservation or retired character. A retained body
     * still owns its encounter until the simulation reports combat end. */
    private void withdraw(UUID id) {
        removeSeat(id);
        reservations.remove(id);
        actors.remove(id);
        absent.remove(id);
        blocked.remove(id);
    }

    /** Update leadership and remove ended automatic reservations without resetting combat locks. */
    synchronized void expire() {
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

    /** @param actor character identity
     * @return group identity for routing or null */
    synchronized UUID identity(UUID actor) {
        var team=teams.get(actor);
        return team==null?null:team.id;
    }

    /** @param actor viewer
     * @return private snapshot or null outside a group */
    synchronized View view(UUID actor) {
        expire();
        var team=teams.get(actor);
        if (team==null) return null;
        return new View(team.id,team.leader,team.restricted,team.seats.entrySet().stream()
                .map(e->new Member(e.getValue(),actors.get(e.getKey()),!absent.containsKey(e.getKey()),reserved(e.getKey()))).toList());
    }
}
