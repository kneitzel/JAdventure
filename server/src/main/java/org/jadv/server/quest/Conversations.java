package org.jadv.server.quest;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.content.Releases;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.port.Transactions;
import org.jadv.server.social.Factions;

import static org.jadv.protocol.extension.Wizard.*;

/** Farmer dialogue. The chosen character and the speaker incarnation are never supplied by a client. */
@lombok.RequiredArgsConstructor
public final class Conversations {
    /** Farm story across versions. */
    public static final String FARM="finde_bauer";
    /** @param speaker visible incarnation
     * @param key personal offer
     * @param until exclusive expiry
     * @param run frozen task
     * @param offer exact definition offered before starting a quest
     * @param standing directed membership context
     * @param choices permitted replies
     * @param selected previewed action */
    public record Menu(UUID speaker,UUID key,long until,Quests.Run run,Quests.Definition offer,Factions.State standing,Map<String,String> choices,String selected) {}

    /** One outstanding conversation per character under the session monitor. */
    private final Map<UUID,Menu> menus=new HashMap<>();

    /** @param hero visitor leaving the session */
    public void cancel(UUID hero) { menus.remove(hero); }

    /** @param now server time
     * @param eligible current contact in the simulation */
    public void expire(long now,java.util.function.Function<UUID,UUID> eligible) {
        menus.entrySet().removeIf(entry->now>=entry.getValue().until()
                || !entry.getValue().speaker().equals(eligible.apply(entry.getKey())));
    }

    /** @return read-only current state */
    public Map<UUID,Menu> getMenus() { return java.util.Collections.unmodifiableMap(menus); }

    /** Transaction service. */
    @lombok.Getter
    private final Transactions db;

    /** @return original story template */
    public static Quests.Definition farm() {
        var talk=new Quests.Phase("Sprich mit dem Bauern",Map.of(),0,Map.of("letter","smith","help","mill"));
        var smith=new Quests.Phase("Brief zum Schmied bringen",Map.of("DELIVER:letter",1),1,Map.of());
        var mill=new Quests.Phase("Hilfe an der Mühle holen",Map.of("VISIT:help",1),1,Map.of());
        var clue=new Quests.Phase("Suche den Mühlenhinweis beim Bauern",Map.of("VISIT:clue",1),1,Map.of("next","farmer"));
        return new Quests.Definition(FARM,3,"Finde den Bauern","clue",
                Map.of("clue",clue,"farmer",talk,"smith",smith,"mill",mill),75,false);
    }

    /** @param choices destinations frozen when the quest was accepted
     * @return supported routes in menu order */
    static Map<String,String> routes(Map<String,String> choices) {
        var routes=new LinkedHashMap<String,String>();
        for (String id:List.of("letter","help")) {
            var destination=choices.get(id);
            if ("smith".equals(destination))
                routes.put(id,"Ich bringe deine Nachricht zum Schmied. Der Briefweg bleibt gewählt.");
            else if ("mill".equals(destination))
                routes.put(id,"Ich hole Hilfe an der Mühle. Der Mühlenweg bleibt gewählt.");
        }
        return routes;
    }

    /** @param c active transaction
     * @param hero visitor
     * @param state standing
     * @param run active story
     * @return public choices only
     * @throws SQLException on read failure */
    private Map<String,String> choices(Connection c,UUID hero,Factions.State state,Quests.Run run) throws SQLException {
        var actions=new LinkedHashMap<String,String>();
        if (run==null && !Quests.completed(c,hero,FARM)) actions.put("accept","Finde den Bauern annehmen");
        if (run!=null && run.phase().equals("clue")) actions.put("clue","Mühlenhinweis untersuchen");
        if (run!=null && run.phase().equals("farmer") && run.achieved()) {
            actions.putAll(routes(run.current().choices()));
        }
        String member=member(state);
        if (!member.isEmpty()) actions.put("leave","Austreten aus "+member+". Rang und Mitgliedsrechte entfallen, Ruf bleibt.");
        for (String name:List.of("dorf","räuber")) if (!member.equals(name))
            actions.put(name,(member.isEmpty()?"":member+" verlassen und Rang verlieren. ")
                    +"Als Anwärter beitreten bei "+name+". Ruf bleibt. Neue Haltung des Dorfs "
                    +(Factions.propose(state,change(state,name),0).resolve("dorf",0).ordinal()-3));
        return actions;
    }

    /** @param state visitor context
     * @return incompatible current allegiance */
    private String member(Factions.State state) {
        return state.get("dorf").rank()!=null?"dorf":state.get("räuber").rank()!=null?"räuber":"";
    }

    /** @param state current context
     * @param code selected faction or leave
     * @return atomic switch */
    private Factions.Action change(Factions.State state,String code) {
        return new Factions.Action("farmer",Map.of(),member(state),code.equals("leave")?"":code);
    }

    /** @param hero authenticated character
     * @param speaker current accessible farmer, absent on combat or distance failure
     * @param input menu, selection or approval
     * @param now server instant
     * @return filtered reply */
    public Struct respond(UUID hero,UUID speaker,Struct input,long now) {
        return respond(hero,speaker,input,now,()->java.util.Set.of(hero));
    }

    /** @param hero authenticated actor
     * @param speaker incarnation
     * @param input selection
     * @param now server instant
     * @param nearby verified recipients at the moment of discovery
     * @return private reply */
    public Struct respond(UUID hero,UUID speaker,Struct input,long now,java.util.function.Supplier<java.util.Set<UUID>> nearby) {
        String mode=text(input,"mode");
        try {
            var response=db.transaction(c->{
                var ticket=mode.equals("menu")?UUID.randomUUID():UUID.fromString(text(input,"key"));
                if (mode.equals("confirm") || mode.equals("receipt")) {
                    var reply=receipt(c,hero,ticket);
                    if (mode.equals("receipt") || reply!=null)
                        return reply==null?data("state","absent","key",ticket.toString(),"message","Keine Gesprächsbestätigung."):reply;
                }
                if (speaker==null) {
                    menus.remove(hero);
                    throw new IllegalArgumentException("Bauer nicht erreichbar");
                }
                var prior=menus.get(hero);
                var run=Quests.open(c,hero,FARM);
                var state=Factions.read(c,hero);
                var choices=choices(c,hero,state,run);
                var offer=choices.containsKey("accept")?Quests.find(c,FARM,0):null;
                if (offer==null && choices.containsKey("accept")) offer=farm();
                if (mode.equals("menu")) {
                    menus.put(hero,new Menu(speaker,ticket,now+30000,run,offer,state,choices,""));
                    return data("state","menu","message",run==null?"Der Bauer grüßt dich.":run.current().title(),
                            "key",ticket.toString(),"validFor",30000,"rows",choices.entrySet().stream()
                                    .map(e->data("id",e.getKey(),"label",e.getValue())).toList());
                }
                if (prior==null || !ticket.equals(prior.key) || !speaker.equals(prior.speaker) || now>=prior.until
                        || !java.util.Objects.equals(run,prior.run) || !state.equals(prior.standing)
                        || !java.util.Objects.equals(offer,prior.offer) || !choices.equals(prior.choices)) throw new IllegalArgumentException("Gespräch abgelaufen");
                if (mode.equals("preview")) {
                    String choice=text(input,"id");
                    if (!choices.containsKey(choice)) throw new IllegalArgumentException("Antwort fehlt");
                    var key=UUID.randomUUID();
                    menus.put(hero,new Menu(speaker,key,prior.until,run,offer,state,choices,choice));
                    return data("message","Verbindliche Wahl · "+choices.get(choice),"state","preview","key",key.toString(),
                            "replaces",ticket.toString(),"id",choice,"validFor",prior.until-now);
                }
                var selected=prior.selected;
                if (!mode.equals("confirm") || selected.isEmpty()) throw new IllegalArgumentException("Bestätigung fehlt");
                switch (selected) {
                    case "accept" -> {
                        if (Quests.find(c,FARM,0)==null) Quests.publish(c,farm());
                        var accepted=Quests.accept(c,hero,FARM,ticket,Conditions.Status.PASSED,0);
                        if (!accepted.definition().equals(prior.offer)) throw new IllegalArgumentException("Auftrag geändert");
                    }
                    case "clue" -> Objectives.apply(c,Releases.shared(c,run)?nearby.get():java.util.Set.of(hero),new Objectives.Event(ticket,Objectives.Kind.VISIT,"clue",1,now));
                    case "letter","help" -> {
                        var chosen=Quests.save(c,run.choose(selected));
                        if (chosen.phase().equals("smith")) Delivery.letter(c,chosen);
                    }
                    default -> Factions.apply(c,hero,ticket,change(state,selected),now);
                }
                String message="Bestätigt · "+choices.get(selected);
                try (var put=c.prepareStatement("INSERT INTO game_world.answer VALUES(?,?,?)")) {
                    put.setObject(1,hero);
                    put.setObject(2,ticket);
                    put.setString(3,message);
                    put.executeUpdate();
                }
                return data("message",message,"state","done","key",ticket.toString());
            });
            if (mode.equals("confirm")) menus.computeIfPresent(hero,(id,menu)->
                    menu.key.toString().equals(text(input,"key"))?null:menu);
            return response;
        } catch (SQLException failure) {
            if (!mode.equals("receipt")) menus.remove(hero);
            throw new IllegalStateException("Gespräch nicht gesichert",failure);
        }
    }

    /** Look up a committed answer for this hero without requiring a current offer.
     * @param connection current transaction
     * @param hero authenticated visitor
     * @param ticket original preview identity
     * @return exact committed choice, or null if none exists
     * @throws SQLException on a failed lookup
     */
    private static Struct receipt(Connection connection,UUID hero,UUID ticket) throws SQLException {
        try (var find=connection.prepareStatement("SELECT message FROM game_world.answer WHERE hero_id=? AND ticket=?")) {
            find.setObject(1,hero);
            find.setObject(2,ticket);
            try (var row=find.executeQuery()) {
                return row.next()?data("message",row.getString(1),"state","done","key",ticket.toString()):null;
            }
        }
    }
}
