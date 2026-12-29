package org.jadv.server.social;

import com.google.protobuf.Struct;
import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.content.Frontier;
import org.jadv.server.inventory.Possessions;

import static org.jadv.protocol.extension.Wizard.*;

/** Per-recipient permissions. No donor inventory, path, remembered terrain or item identifier crosses groups. */
public final class Tactics {
    /** @param team original identity
     * @param target exact tracked member */
    private record Follow(UUID team,UUID target) {}
    /** @param sender author
     * @param point intentional map position
     * @param label controlled purpose
     * @param end exclusive deadline */
    private record Pin(UUID sender,Point point,String label,long end) {}
    /** @param instance unique lifetime of this hostile actor
     * @param label controlled priority
     * @param end exclusive deadline */
    private record Symbol(de.jadventure.world.simulation.model.CharacterId instance,String label,long end) {}
    /** Membership authority. */
    private final Groups groups;
    /** Time source. */
    private final Clock clock;
    /** Current loaded world. */
    private final Party world;
    /** Grant authority. */
    private final Possessions grants;
    /** Live group members can belong to different loaded levels. */
    private final java.util.function.Function<UUID,Party> instance;
    /** Follow intents keyed by actor. */
    private final Map<UUID,Follow> following=new HashMap<>();
    /** One active rendezvous per group. */
    private final Map<UUID,Pin> pins=new HashMap<>();
    /** The meadow currently has one hostile. */
    private final Map<UUID,Symbol> symbols=new HashMap<>();
    /** Desired spacing. */
    private final double gap;

    /** @param groups shared membership authority
     * @param clock server clock
     * @param world loaded simulation
     * @param grants effect store
     * @param gap following distance
     * @param instance current instance or null for a departed body */
    public Tactics(Groups groups,Clock clock,Party world,Possessions grants,double gap,
            java.util.function.Function<UUID,Party> instance) {
        this.instance=instance;
        this.groups=groups;
        this.clock=clock;
        this.world=world;
        this.grants=grants;
        if (!(gap>=1 && gap<=10)) throw new IllegalArgumentException("Folgeabstand 1 bis 10 m");
        this.gap=gap;
    }

    /** Invalidate the hostile's individual identity at death or world replacement. */
    void replaceDragon() { symbols.clear(); }

    /** @param viewer recipient
     * @param candidate possible subject
     * @return permitted current position or null */
    private Point position(UUID viewer,Groups.Member candidate) {
        var target=candidate.actor().id();
        if (!candidate.connected() || !world.present(target)) return null;
        return grants.grant(viewer,"group.position")?world.point(target):world.identified(viewer,target);
    }

    /** @param id departing, interrupted or manually moving character */
    public void cancel(UUID id) {
        if (following.remove(id)!=null) world.stop(id);
    }

    /**
     * Ends both sides of any route tied to the old stay, even on an immediate return.
     * @param id departing character
     */
    public void depart(UUID id) {
        cancel(id);
        for (var follower:List.copyOf(following.keySet()))
            if (following.get(follower).target.equals(id)) cancel(follower);
    }

    /** Expire markers even while the world is idle. */
    private void expire() {
        long now=clock.millis();
        pins.entrySet().removeIf(e->e.getValue().end<=now || !e.getKey().equals(groups.identity(e.getValue().sender)));
        symbols.values().removeIf(s->s.end<=now);
    }

    /** Check every route after effect expiration and before moving. */
    public void step() {
        expire();
        for (var id:List.copyOf(following.keySet())) refresh(id);
    }

    /** Revoke a lost grant and retire a terminal route before the next projection.
     * @param id current follower */
    private void refresh(UUID id) {
        var point=destination(id,following.get(id));
        if (point==null) cancel(id);
        else if (!world.track(id,point,gap)) following.remove(id);
    }

    /** Resolve permission before replacing another active order.
     * @param id following actor
     * @param order proposed route
     * @return permitted point or null */
    private Point destination(UUID id,Follow order) {
        var team=groups.view(id);
        if (team!=null && team.id().equals(order.team)) for (var member:team.members()) {
            if (member.actor().id().equals(order.target)) return position(id,member);
        }
        return null;
    }

    /** Recheck time-limited group grants on every projection. An active overlay
     * has independent donors and must never establish a private reuse proof.
     * @param id verified recipient
     * @param prior permission identity from the issuing connection
     * @param running allow the follow controller to adjust the private route
     * @return authorised rows or a stationary observation */
    org.jadv.protocol.sync.Updates.Observation project(UUID id,org.jadv.protocol.sync.Updates.Mark prior,boolean running) {
        return project(id,prior,running,Set.of());
    }

    /** @param suppliers source definitions needed by this recipient only */
    public org.jadv.protocol.sync.Updates.Observation project(UUID id,org.jadv.protocol.sync.Updates.Mark prior,boolean running,
                                                 Set<UUID> suppliers) {
        if (running && following.containsKey(id)) refresh(id);
        return world.observation(id,prior,donors(id),suppliers);
    }

    /** Resolve membership and grant expiry on every request.
     * @param id verified receiver
     * @return permitted local sources, excluding the receiver */
    private List<UUID> donors(UUID id) {
        var team=grants.grant(id,"group.sight")?groups.view(id):null;
        return team==null?List.of():team.members().stream().filter(member->donor(id,member))
                .map(member->member.actor().id()).toList();
    }

    /** Check whether a group member can supply observations in this instance.
     * @param id recipient
     * @param member potential donor
     * @return true for another connected member present here */
    private boolean donor(UUID id,Groups.Member member) {
        var other=member.actor().id();
        return member.connected() && !id.equals(other) && world.present(other);
    }

    /** Check whether a material remains available without importing any observation.
     * @param id recipient
     * @param x absolute column
     * @param y absolute row
     * @param symbol version previously included in the projection
     * @return true for private knowledge or an active shared observation */
    public boolean permitted(UUID id,int x,int y,char symbol) {
        var own=world.knowledge(id);
        if (own.known(x,y)==symbol) return true;
        if (own.current(x,y) || !grants.grant(id,"group.sight")) return false;
        var team=groups.view(id);
        if (team==null) return false;
        for (var member:team.members()) {
            if (!donor(id,member)) continue;
            var other=world.knowledge(member.actor().id());
            if (other.current(x,y) && other.known(x,y)==symbol) return true;
        }
        return false;
    }

    /** @param id recipient
     * @param patch camera window of the recipient
     * @return visible union without sharing previous observations */
    public Patch terrain(UUID id,Patch patch) {
        if (!grants.grant(id,"group.sight")) return patch;
        var team=groups.view(id);
        if (team==null) return patch;
        for (var member:team.members()) if (donor(id,member))
            patch=world.knowledge(id).share(world.knowledge(member.actor().id()),patch,grants.grant(id,"group.map"));
        return patch;
    }

    /** Refresh each layer from current authority even when the camera leaves the observer behind.
     * @param id recipient
     * @param display current authorised viewport
     * @param updates last issued observation
     * @return current observation and display in their own coordinate systems */
    public org.jadv.protocol.sync.TerrainSurvey survey(UUID id,Patch display,org.jadv.protocol.sync.Updates updates) {
        var knowledge=world.knowledge(id);
        var eye=knowledge.eye();
        var bounds=updates.anchor(eye,display);
        if (bounds==null) {
            // A 39.9 metre radius fits even at either end of the camera alignment interval.
            bounds=knowledge.strength()<=133 && !grants.grant(id,"group.sight")
                    ?Frontier.window(knowledge,eye):display;
        }
        var mixed=bounds.left()==display.left() && bounds.top()==display.top()
                ?display:terrain(id,knowledge.window(bounds.left(),bounds.top()));
        // A mapping grant may have changed the underlying memory during projection.
        var personal=knowledge.window(bounds.left(),bounds.top());
        return new org.jadv.protocol.sync.TerrainSurvey(eye,knowledge.strength(),personal,mixed,display);
    }

    /** @param id recipient
     * @param own original observations
     * @return released NPCs and public equipment only, never targets or paths */
    Frame observation(UUID id,Frame own) {
        return world.borrow(id,own,donors(id));
    }

    /** Project only the public vital signs and approved effect descriptions.
     * @param member confirmed seat
     * @return public resources in thousandths, independent of terrain and position permission */
    Struct status(Groups.Member member) {
        if (!member.connected() || member.reserved()) return Struct.getDefaultInstance();
        var id=member.actor().id();
        var party=instance.apply(id);
        if (party==null || !party.present(id)) return groups.status(id);
        var book=party.abilities(id);
        var vitals=new ArrayList<Struct>();
        for (String key:List.of("Leben","Mana","Ausdauer")) {
            if (key.equals("Mana") && !book.primary().equals(key)) continue;
            vitals.add(data("name",key,"current",book.amount(key),"max",book.maximum(key)));
        }
        String area=switch (party.level()) {
            case "drachenwiese" -> "Drachenwiese";
            case Frontier.ID -> "Grenzland";
            default -> "";
        };
        return data("area",area,"vitals",vitals,"combat",groups.fighting(id)?"Im Kampf":"Außer Kampf",
                "effects",String.join(" · ",grants.visible(id)));
    }

    /** @param id character under current game control
     * @param input action or poll
     * @return permitted group status, offers and coordination only */
    public Struct act(UUID id,Struct input) {
        var actor=groups.require(id);
        String action=text(input,"action");
        var team=groups.view(id);
        switch (action) {
            case "invite","request" -> groups.propose(id,groups.named(text(input,"name")).id(),action.equals("request"));
            case "accept","decline" -> groups.decide(id,UUID.fromString(text(input,"key")),action.equals("accept"));
            case "leave" -> groups.leave(id);
            case "suppress","allow" -> groups.suppress(id,action.equals("suppress"));
            case "restrict","open","dissolve" -> groups.lead(id,action,null);
            case "delegate","remove" -> groups.lead(id,action,groups.named(text(input,"name")).id());
            case "stop" -> cancel(id);
            case "read" -> { }
            default -> {
                if (team==null) throw new IllegalArgumentException("Keine Gruppe.");
                switch (action) {
                    case "follow" -> {
                        var target=groups.named(text(input,"name"));
                        if (target.id().equals(id)) throw new IllegalArgumentException("Andere Figur wählen.");
                        var proposed=new Follow(team.id(),target.id());
                        var point=destination(id,proposed);
                        if (point==null) throw new IllegalArgumentException("Position nicht freigegeben.");
                        if (world.follow(id,point,gap)) following.put(id,proposed);
                        else following.remove(id);
                    }
                    case "pin" -> {
                        String meaning=text(input,"label");
                        double x=number(input,"x"),y=number(input,"y");
                        if (x<0 || y<0 || x>=world.terrain().width() || y>=world.terrain().height()
                                || !Set.of("Treffen","Gefahr","Hier").contains(meaning))
                            throw new IllegalArgumentException("Ungültiger Hinweis");
                        pins.put(team.id(),new Pin(id,new Point(x,y),meaning,clock.millis()+15_000));
                    }
                    case "symbol" -> {
                        String label=text(input,"label");
                        if (!Set.of("1","2","3").contains(label) || !seesDragon(id))
                            throw new IllegalArgumentException("Kein sichtbarer Gegner.");
                        symbols.put(team.id(),new Symbol(world.dragonId(),label,clock.millis()+60_000));
                    }
                    default -> throw new IllegalArgumentException("Unbekannte Aktion.");
                }
            }
        }
        expire();
        if (!action.equals("follow") && following.containsKey(id)) refresh(id);
        team=groups.view(id);
        var offers=new ArrayList<Struct>();
        for (var offer:groups.inbox(id)) {
            try {
                offers.add(data("key",offer.id().toString(),"name",groups.require(offer.sender()).name(),
                        "kind",offer.request()?"Aufnahme":"Einladung"));
            } catch (IllegalArgumentException disconnected) { /* unavailable until reconnected */ }
        }
        var members=new ArrayList<Struct>();
        var pinsHere=new ArrayList<Struct>();
        String symbol="";
        if (team!=null) {
            for (var m:team.members()) {
                Point p=position(id,m);
                var role=m.actor().id().equals(team.leader())?"Leitung":"Mitglied";
                var row=data("seat",m.seat(),"name",m.actor().name(),"race",m.actor().race(),"role",role,
                        "state",m.reserved()?"Reserviert":m.connected()?"Online":"Getrennt");
                if (p!=null) row=row.toBuilder().putAllFields(data("x",p.x(),"y",p.y()).getFieldsMap()).build();
                members.add(row.toBuilder().putAllFields(status(m).getFieldsMap()).build());
            }
            var pin=pins.get(team.id());
            if (pin!=null && world.present(pin.sender)) for (var member:team.members()) if (member.actor().id().equals(pin.sender))
                pinsHere.add(data("name",member.actor().name(),"label",pin.label,"x",pin.point.x(),"y",pin.point.y()));
            var mark=symbols.get(team.id());
            if (mark!=null && mark.instance.equals(world.dragonId()) && seesDragon(id)) symbol=mark.label;
        }
        return data("members",members,"offers",offers,"pins",pinsHere,"symbol",symbol,"self",actor.name(),
                "following",following.containsKey(id)?"Folgen aktiv":"");
    }

    /** @param id recipient
     * @return whether the current hostile is individually recognized */
    private boolean seesDragon(UUID id) {
        return observation(id,world.view(id)).actors().stream().anyMatch(a->a.name().equals(Game.ACCOUNT_DRAGON));
    }
}
