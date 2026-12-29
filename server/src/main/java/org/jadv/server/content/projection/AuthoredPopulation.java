package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.BundledAnimalMedia;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.content.level.AuthoredHomes;
import de.jadventure.world.content.level.AuthoredPosition;
import de.jadventure.world.content.level.AuthoredSafety;
import de.jadventure.world.encounter.model.NpcBudget;
import de.jadventure.world.encounter.model.Population;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Resolves and places a whole authored population before an edition may become active. */
public final class AuthoredPopulation {
    /** @param base regular delay @param minimum shortest configured delay @param dynamic whether shortening is enabled */
    private record Respawn(long base,long minimum,boolean dynamic) {}

    /**
     * @param key stable local placement
     * @param kind resolved character definition and placement overrides
     * @param shape area containing the selected homes
     * @param count number of independent slots
     * @param spacing minimum centre-to-centre distance
     * @param confinement optional limit on ordinary movement
     * @param levels configured level choices
     * @param respawn configured timing for each slot
     */
    private record Group(String key,Population.Kind kind,AuthoredArea shape,int count,double spacing,
                         Population.Range confinement,List<Population.LevelWeight> levels,Respawn respawn) {
        AuthoredHomes.Request request() {
            return new AuthoredHomes.Request(shape,count,spacing,confinement!=null,kind.footprint(),kind.protectedBody());
        }
    }

    /** @param source reward-bearing NPC blueprint @param area authored search area, independent of generated homes */
    public record Ground(UUID source,AuthoredArea area) {}

    /** @param slots validated runtime population @param grounds validated quest-supplier geography */
    record Resolved(List<Population.Slot> slots,List<Ground> grounds) {
        static final Resolved EMPTY=new Resolved(List.of(),List.of());

        Resolved {
            slots=List.copyOf(slots);
            grounds=List.copyOf(grounds);
        }
    }

    /**
     * Resolves all placements after starts and passages have reserved their exact arrival points.
     * @param level definition owning local placement names
     * @param graph effective NPC placements, including inheritance and overrides
     * @param project authored definitions and stable references
     * @param locale default language of the authored world
     * @param terrain level-local geometry used in the active simulation
     * @param safety effective settlement protection
     * @param arrivals start, revival and portal landing points already reserved for players
     * @param loot effective ordinary personal reward projection
     * @param budget active combat rating, null on old profiles
     * @param problems collector for diagnostics belonging to the candidate edition
     * @return the complete, immutable population, or no population when any placement fails validation
     */
    static Resolved resolve(WorldProject.Definition level,ContentGraph graph,WorldProject project,String locale,
                                         Terrain terrain,AuthoredSafety safety,Set<Point> arrivals,AuthoredLoot.Projection loot,
                                         NpcBudget budget,Set<String> problems) {
        var fields=graph.effective(level.id()).values();
        var world=project.definitions().getFirst().id();
        var occupied=new ArrayList<AuthoredHomes.Occupied>();
        arrivals.forEach(point->occupied.add(new AuthoredHomes.Occupied(point,Game.PLAYER_RADIUS)));
        var slots=new ArrayList<Population.Slot>();
        var grounds=new ArrayList<Ground>();
        var localProblems=new ArrayList<String>();
        for (var service:fields.path("services")) {
            var key=service.path("key").asText();
            try {
                var levels=List.of(new Population.LevelWeight(1,1));
                var kind=kind(world,level,service,graph,project,locale,loot,budget,levels);
                var home=AuthoredArea.coordinate(service.path("position"));
                if (!AuthoredHomes.fits(home,kind.footprint(),kind.protectedBody(),terrain,safety,occupied)) {
                    throw new IllegalArgumentException("Fester Platz ist blockiert, belegt oder unerlaubt.");
                }
                var facing=AuthoredPosition.heading(service.path("position").get("facing"));
                occupied.add(new AuthoredHomes.Occupied(home,kind.footprint()));
                slots.add(new Population.Slot(key,0,kind,home,facing,0,levels,0,0,false,null));
                if (kind.reward()!=null) grounds.add(new Ground(kind.blueprint(),new AuthoredArea.Circle(home,2)));
            } catch (IllegalArgumentException invalid) {
                localProblems.add(level.path()+" services."+key+": "+invalid.getMessage());
            }
        }
        var groups=new ArrayList<Group>();
        for (var placement:fields.path("areas")) {
            var key=placement.path("key").asText();
            try {
                var levels=levels(placement.path("levels"));
                var kind=kind(world,level,placement,graph,project,locale,loot,budget,levels);
                var shape=AuthoredArea.read(placement);
                if (!shape.on(terrain)) throw new IllegalArgumentException("Aufenthaltsbereich liegt außerhalb der Karte.");
                var confinement=placement.path("confined").asBoolean() ? (Population.Range)shape::permits : null;
                groups.add(new Group(key,kind,shape,positiveInt(placement.path("count")),distance(placement,"spacing"),
                        confinement,levels,respawn(placement.path("respawn"))));
            } catch (IllegalArgumentException invalid) {
                localProblems.add(level.path()+" areas."+key+": "+invalid.getMessage());
            }
        }
        groups.sort(Comparator.<Group>comparingDouble(group->group.request().room()).thenComparing(Group::key));
        for (var group:groups) {
            var homes=AuthoredHomes.place(group.request(),terrain,safety,occupied);
            if (homes.size()!=group.count()) {
                localProblems.add(level.path()+" areas."+group.key()+": Nur "+homes.size()+" von "+group.count()
                        +" freien Plätzen mit dem geforderten Abstand gefunden.");
                continue;
            }
            if (group.kind().reward()!=null) grounds.add(new Ground(group.kind().blueprint(),group.shape()));
            for (int i=0;i<homes.size();i++) {
                var home=homes.get(i);
                occupied.add(new AuthoredHomes.Occupied(home,group.kind().footprint()));
                slots.add(new Population.Slot(group.key(),i,group.kind(),home,null,group.spacing(),group.levels(),
                        group.respawn().base(),group.respawn().minimum(),group.respawn().dynamic(),group.confinement(),
                        group.shape()::contains));
            }
        }
        problems.addAll(localProblems);
        if (!localProblems.isEmpty()) return Resolved.EMPTY;
        slots.sort(Comparator.comparing(Population.Slot::placement).thenComparingInt(Population.Slot::slot));
        return new Resolved(slots,grounds);
    }

    /**
     * @param world world whose media package has been checked
     * @param level owning level definition
     * @param placement local service or area
     * @param graph effective NPC values after overrides
     * @param project authored definitions
     * @param locale default label language
     * @param loot released reward tables
     * @param budget active combat rating, null on old profiles
     * @param levels configured levels for this placement
     * @return resolved runtime NPC kind
     */
    private static Population.Kind kind(UUID world,WorldProject.Definition level,JsonNode placement,ContentGraph graph,
                                        WorldProject project,String locale,AuthoredLoot.Projection loot,NpcBudget budget,
                                        List<Population.LevelWeight> levels) {
        var ref=project.resolve(WorldProject.Kind.NPCS,placement.path("npc").asText()).definition();
        var effective=graph.placement(level.id(),placement.path("key").asText()).orElseThrow(()->
                new IllegalArgumentException("NPC-Platzierung ist unvollständig."));
        return blueprint(world,ref,effective.values(),graph,project,locale,loot,budget,levels);
    }

    /**
     * Resolve the same combat and appearance fields for a generated body without a separate loot table.
     * @param blueprint checked concrete NPC definition
     * @param graph checked effective definitions
     * @param project authored world
     * @param locale default label language
     * @param budget released NPC combat budget, when configured
     * @param level fixed authored level
     * @return the summon body with no independent reward
     */
    static Population.Kind summoned(WorldProject.Definition blueprint,ContentGraph graph,WorldProject project,String locale,
                                    NpcBudget budget,Population.LevelWeight level) {
        return blueprint(project.definitions().getFirst().id(),blueprint,graph.effective(blueprint.id()).values(),graph,project,
                locale,null,budget,List.of(level));
    }

    private static Population.Kind blueprint(UUID world,WorldProject.Definition ref,JsonNode values,ContentGraph graph,
                                             WorldProject project,String locale,AuthoredLoot.Projection loot,NpcBudget budget,
                                             List<Population.LevelWeight> levels) {
        String role=values.path("role").asText();
        String species=switch (role) {
            case "HARE","RAT","WOLF","ALPHA" -> role.toLowerCase(Locale.ROOT);
            default -> "civilian";
        };
        var behavior=Population.Behavior.find(values.path("behavior").asText(Population.Behavior.ROAM_MELEE.name()));
        if (behavior==null) throw new IllegalArgumentException("Unbekanntes NPC-Verhalten: "+values.path("behavior").asText());
        boolean protectedBody=values.path("protected").asBoolean();
        Population.Reward reward=null;
        if (loot!=null && values.has("loot")) {
            var source=project.resolve(WorldProject.Kind.LOOT_TABLES,values.path("loot").asText()).definition();
            if (source==null) throw new IllegalArgumentException("Beutetabelle fehlt.");
            reward=loot.reward(source.id(),role,protectedBody,levels);
        }
        var aggression=Population.Aggression.valueOf(AuthoredSafety.aggression(values));
        double roam=distance(values,"roam"),chase=distance(values,"chase"),aggro=distance(values,"radius"),reach=distance(values,"range");
        double call=distance(values,"callRadius");
        int helpers=helpers(values);
        var combat=new HashMap<Integer,NpcBudget.Stats>();
        var assessments=new HashMap<Integer,NpcBudget.Assessment>();
        if (!protectedBody && budget!=null) {
            var facts=new NpcBudget.Behavior(behavior.name(),role,roam,chase,
                    aggression==Population.Aggression.PROXIMITY?aggro:0,reach,helpers,call);
            var shares=new HashMap<String,BigDecimal>();
            values.path("allocationPercent").properties().forEach(entry->{
                var value=entry.getValue();
                if (!value.isNumber() || value.isFloatingPointNumber() && !value.isBigDecimal() && !Double.isFinite(value.doubleValue()))
                    throw new IllegalArgumentException("Ungültiger Gegnerbudget-Anteil: "+entry.getKey());
                shares.put(entry.getKey(),value.decimalValue());
            });
            for (var candidate:levels) {
                var assessment=budget.assess(candidate.level(),shares,facts);
                combat.put(candidate.level(),assessment.stats());
                assessments.put(candidate.level(),assessment);
            }
        }
        return new Population.Kind(ref.id(),values.path("name").path(locale).asText(),role,species,
                protectedBody,Game.PLAYER_RADIUS,aggression,roam,chase,aggro,reach,
                standardArtwork(world,values.path("model").asText(),species,project,graph),behavior,helpers,call,reward,combat,assessments);
    }

    /** @param fields effective NPC data @return nonnegative representable number of direct helpers */
    private static int helpers(JsonNode fields) {
        var value=fields.path("helpers");
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<0)
            throw new IllegalArgumentException("helpers: Ungültige Helferzahl.");
        return value.intValue();
    }

    /** @param world checked world ID
     * @param model effective asset path or model definition reference
     * @param species role-derived species
     * @param project authored definitions
     * @param graph effective model fields
     * @return whether the model has an approved client mapping for this species */
    private static boolean standardArtwork(UUID world,String model,String species,WorldProject project,ContentGraph graph) {
        if (model.isEmpty()) return false;
        if (!model.startsWith("Assets/")) {
            var definition=project.resolve(WorldProject.Kind.MODELS,model).definition();
            model=graph.effective(definition.id()).values().path("file").asText();
        }
        try {
            String family=BundledAnimalMedia.family(world,model);
            if (family==null) return false;
            if (!family.equals(species)) {
                throw new IllegalArgumentException("Das Tiermodell "+model+" passt nicht zur Rolle.");
            }
            return true;
        } catch (IOException invalid) {
            throw new IllegalArgumentException(invalid.getMessage(),invalid);
        }
    }

    /** @param fields effective authoring settings @param key optional distance @return finite metres */
    private static double distance(JsonNode fields,String key) {
        if (!fields.has(key)) return 0;
        double result=AuthoredArea.number(fields.get(key));
        if (result<0) throw new IllegalArgumentException(key+": Negativer Abstand.");
        return result;
    }

    /** @param raw authored level list @return positive runtime draw weights */
    private static List<Population.LevelWeight> levels(JsonNode raw) {
        var result=new ArrayList<Population.LevelWeight>();
        for (var level:raw) {
            if (level.isObject()) result.add(new Population.LevelWeight(positiveInt(level.path("level")),positiveInt(level.path("weight"))));
            else result.add(new Population.LevelWeight(positiveInt(level),1));
        }
        if (result.isEmpty()) throw new IllegalArgumentException("Stufen fehlen.");
        return List.copyOf(result);
    }

    /** @param value integral count, level or weight @return a positive runtime integer */
    private static int positiveInt(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<=0) {
            throw new IllegalArgumentException("Positive Ganzzahl erforderlich.");
        }
        return value.intValue();
    }

    /** @param fields authored base/minimum seconds and dynamic flag @return validated milliseconds */
    private static Respawn respawn(JsonNode fields) {
        long base=millis(fields.path("seconds"));
        long minimum=fields.has("minSeconds")?millis(fields.get("minSeconds")):base;
        if (minimum>base) throw new IllegalArgumentException("respawn.minSeconds darf die Grundzeit nicht überschreiten.");
        return new Respawn(base,minimum,fields.path("dynamic").asBoolean());
    }

    /** @param seconds nonnegative authored seconds @return milliseconds rounded up */
    private static long millis(JsonNode seconds) {
        if (!seconds.isNumber() || seconds.decimalValue().signum()<0) throw new IllegalArgumentException("Ungültige Wiederkehrzeit.");
        try {
            return seconds.decimalValue().movePointRight(3).setScale(0,RoundingMode.CEILING).longValueExact();
        } catch (ArithmeticException invalid) {
            throw new IllegalArgumentException("Wiederkehrzeit ist zu groß.",invalid);
        }
    }

    /** Only static authoring operations. */
    private AuthoredPopulation() {}
}
