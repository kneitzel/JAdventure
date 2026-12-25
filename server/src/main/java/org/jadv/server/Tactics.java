package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Party;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Actor;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Game;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;

import static org.jadv.protocol.Wizard.*;

/** Per-recipient permissions. No donor inventory, path, remembered terrain or item identifier crosses groups. */
final class Tactics {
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
    private record Symbol(UUID instance,String label,long end) {}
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
    /** Fresh life, never sent to a client. */
    private UUID dragon=UUID.randomUUID();
    /** Desired spacing. */
    private final double gap;

    /** @param groups shared membership authority
     * @param clock server clock
     * @param world loaded simulation
     * @param grants effect store
     * @param gap following distance
     * @param instance current instance or null for a departed body */
    Tactics(Groups groups,Clock clock,Party world,Possessions grants,double gap,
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
    void replaceDragon() { dragon=UUID.randomUUID(); symbols.clear(); }

    /** @param viewer recipient
     * @param candidate possible subject
     * @param frame personal observations only
     * @return permitted current position or null */
    private Point position(UUID viewer,Groups.Member candidate,Frame frame) {
        if (!candidate.connected() || !world.present(candidate.actor().id())) return null;
        if (grants.grant(viewer,"group.position")) return world.point(candidate.actor().id());
        return frame.actors().stream().filter(a->a.name().equals(candidate.actor().name()))
                .map(a->new Point(a.x(),a.y())).findFirst().orElse(null);
    }

    /** @param id departing, interrupted or manually moving character */
    void cancel(UUID id) {
        if (following.remove(id)!=null) world.stop(id);
    }

    /** Expire markers even while the world is idle. */
    private void expire() {
        long now=clock.millis();
        pins.entrySet().removeIf(e->e.getValue().end<=now || !e.getKey().equals(groups.identity(e.getValue().sender)));
        symbols.values().removeIf(s->s.end<=now);
    }

    /** Check every route after effect expiration and before moving. */
    void step() {
        expire();
        for (var id:List.copyOf(following.keySet())) refresh(id);
    }

    /** @param id current follower
     * @return whether the original grant still holds */
    private boolean refresh(UUID id) {
        if (follow(id,following.get(id))) return true;
        cancel(id);
        return false;
    }

    /** @param id following actor
     * @param order proposed route
     * @return true after dispatching a permitted follow operation */
    private boolean follow(UUID id,Follow order) {
        var team=groups.view(id);
        if (team!=null && team.id().equals(order.team)) for (var member:team.members()) {
            if (!member.actor().id().equals(order.target)) continue;
            Point point=position(id,member,world.view(id));
            if (point!=null) {
                world.follow(id,point,gap);
                return true;
            }
        }
        return false;
    }

    /** @param id viewer
     * @return permitted view after cancelling any route to an unavailable position */
    Frame view(UUID id) {
        if (following.containsKey(id)) refresh(id);
        return observation(id,world.view(id));
    }

    /** @param id recipient
     * @param patch camera window of the recipient
     * @return visible union without sharing previous observations */
    Patch terrain(UUID id,Patch patch) {
        if (!grants.grant(id,"group.sight")) return patch;
        var team=groups.view(id);
        if (team==null) return patch;
        for (var member:team.members()) if (member.connected() && world.present(member.actor().id()) && !member.actor().id().equals(id))
            patch=world.knowledge(id).share(world.knowledge(member.actor().id()),patch,grants.grant(id,"group.map"));
        return patch;
    }

    /** @param id recipient
     * @param own original observations
     * @return released NPCs and public equipment only, never targets or paths */
    Frame observation(UUID id,Frame own) {
        if (!grants.grant(id,"group.sight")) return own;
        var team=groups.view(id);
        if (team==null) return own;
        var actors=new ArrayList<>(own.actors());
        for (var member:team.members()) if (member.connected() && world.present(member.actor().id()) && !member.actor().id().equals(id)) {
            for (var npc:world.view(member.actor().id()).actors()) {
                if (!npc.name().equals(Game.ACCOUNT_DRAGON) && !npc.name().startsWith("Wache · ")
                        && !npc.name().equals(Game.SMITH) && !npc.name().equals(Game.FARMER)) continue;
                if (actors.stream().noneMatch(a->a.name().equals(npc.name()) || a.x()==npc.x() && a.y()==npc.y()))
                    actors.add(new Actor(npc.name(),npc.x(),npc.y(),npc.heading(),npc.action(),npc.elapsed(),Set.of(),null));
            }
        }
        return new Frame(own.revision(),actors,own.ground(),own.types(),own.inventory(),own.gait(),own.notice(),own.replyId());
    }

    /** Project only the public vital signs and approved effect descriptions.
     * @param member confirmed seat
     * @return public resources in thousandths, independent of terrain and position permission */
    private Struct status(Groups.Member member) {
        if (!member.connected() || member.reserved()) return Struct.getDefaultInstance();
        var id=member.actor().id();
        var party=instance.apply(id);
        if (party==null || !party.present(id)) return Struct.getDefaultInstance();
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
    Struct act(UUID id,Struct input) {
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
                        if (!follow(id,proposed)) throw new IllegalArgumentException("Position nicht freigegeben.");
                        following.put(id,proposed);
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
                        symbols.put(team.id(),new Symbol(dragon,label,clock.millis()+60_000));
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
            var frame=world.view(id);
            for (var m:team.members()) {
                Point p=position(id,m,frame);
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
            if (mark!=null && dragon.equals(mark.instance) && seesDragon(id)) symbol=mark.label;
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
