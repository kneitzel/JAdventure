package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.level.AuthoredArea;
import de.jadventure.world.content.level.AuthoredHomes;
import de.jadventure.world.content.level.AuthoredSafety;
import de.jadventure.world.encounter.EncounterPlan;
import de.jadventure.world.encounter.model.NpcBudget;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Project encounter policy and validate the actual slot homes against the checked level geometry. */
final class AuthoredEncounters {
    private static final BigDecimal STEPS_PER_SECOND=BigDecimal.valueOf(1000/Party.STEP_MILLIS);
    private static final BigDecimal MAX_STEPS=BigDecimal.valueOf(Integer.MAX_VALUE);

    private final WorldProject project;
    private final ContentGraph graph;
    private final String language;
    private final NpcBudget budget;

    /**
     * @param project checked project definitions
     * @param graph checked effective definitions and slot bindings
     * @param language locale of authored body names
     * @param budget shared checked NPC combat values, when active
     */
    AuthoredEncounters(WorldProject project,ContentGraph graph,String language,NpcBudget budget) {
        this.project=project;
        this.graph=graph;
        this.language=language;
        this.budget=budget;
    }

    /**
     * @param level referring level definition
     * @param terrain level geometry
     * @param safety protected settlement ground
     * @param arrivals verified player arrivals in this map
     * @param privateLevel whether the level belongs to a private run
     * @param population already checked complete population
     * @param problems collector for edit and release diagnostics
     * @return checked encounters in authored declaration order
     */
    List<EncounterPlan> resolve(WorldProject.Definition level,Terrain terrain,AuthoredSafety safety,Set<Point> arrivals,
                                boolean privateLevel,List<Population.Slot> population,Set<String> problems) {
        var bindings=graph.encounters(level.id());
        if (bindings.isEmpty()) return List.of();
        var slots=new HashMap<EncounterPlan.Slot,Population.Slot>();
        var occupied=new ArrayList<AuthoredHomes.Occupied>();
        arrivals.forEach(point->occupied.add(new AuthoredHomes.Occupied(point,Game.PLAYER_RADIUS)));
        for (var body:population) {
            slots.put(new EncounterPlan.Slot(body.placement(),body.slot()),body);
            occupied.add(new AuthoredHomes.Occupied(body.home(),body.kind().footprint()));
        }
        var result=new ArrayList<EncounterPlan>();
        for (var binding:bindings) {
            var fields=graph.effective(binding.definition().id()).values();
            try {
                result.add(plan(binding,fields,terrain,safety,privateLevel,slots,occupied));
            } catch (IllegalArgumentException invalid) {
                problems.add(level.path()+" encounters["+binding.index()+"] → "+binding.definition().path()+": "+invalid.getMessage());
            }
        }
        return List.copyOf(result);
    }

    private EncounterPlan plan(ContentGraph.EncounterBinding binding,JsonNode fields,Terrain terrain,AuthoredSafety safety,
                               boolean privateLevel,Map<EncounterPlan.Slot,Population.Slot> slots,
                               List<AuthoredHomes.Occupied> occupied) {
        var scope=EncounterPlan.Scope.valueOf(fields.path("lock").asText("OPEN"));
        if (scope==EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE && !privateLevel)
            throw new IllegalArgumentException("lock: Instanzsperre benötigt ein privates Gebiet.");
        AuthoredArea area=null;
        if (fields.has("area")) {
            area=AuthoredArea.read(fields.get("area"));
            if (!area.on(terrain)) throw new IllegalArgumentException("area: Begegnungsfläche liegt außerhalb der Karte.");
        } else if (scope==EncounterPlan.Scope.AREA_WHILE_ACTIVE) {
            throw new IllegalArgumentException("area: Bereichssperre benötigt eine geschlossene Fläche.");
        }
        var reward=EncounterPlan.SummonReward.valueOf(fields.path("summonReward").asText("NONE"));
        String behavior=fields.path("behavior").asText("STANDARD");
        if (!"STANDARD".equals(behavior))
            throw new IllegalArgumentException("behavior: Unbekanntes Begegnungsverhalten "+behavior+".");
        var anchor=checkHome(binding.anchor(),"anchor",slots,area);
        for (var participant:binding.participants()) checkHome(participant,"participants",slots,area);
        var summonSpace=new SummonSpace(terrain,safety,area,new ArrayList<>(occupied));
        var summons=summons(binding.definition().id(),fields.path("summons"),summonSpace);
        if (reward==EncounterPlan.SummonReward.BUDGETED && (summons.isEmpty() || anchor.kind().reward()==null)) {
            throw new IllegalArgumentException("summonReward: BUDGETED benötigt Beschwörungen und ein freigegebenes Bossbudget.");
        }
        return new EncounterPlan(binding.definition().id(),scope,area==null?null:new Region(area),
                EncounterPlan.Reset.valueOf(fields.path("reset").asText("RETURN_HOME")),
                steps(fields,"rescueSeconds",15),steps(fields,"preparationSeconds",10),
                EncounterPlan.Draws.valueOf(fields.path("preserveRolls").asText("WITHIN_RUN")),
                binding.anchor(),binding.participants(),reward,summons);
    }

    private static Population.Slot checkHome(EncounterPlan.Slot slot,String context,Map<EncounterPlan.Slot,Population.Slot> slots,
                                             AuthoredArea area) {
        String label=slot.placement()+"["+slot.slot()+"]";
        var body=slots.get(slot);
        if (body==null) throw new IllegalArgumentException(context+": Platz konnte nicht erzeugt werden: "+label);
        if (area!=null && !area.contains(body.home()))
            throw new IllegalArgumentException(context+": Platz liegt außerhalb der Begegnungsfläche: "+label);
        return body;
    }

    private List<EncounterPlan.Summon> summons(UUID encounter,JsonNode authored,SummonSpace space) {
        var result=new ArrayList<EncounterPlan.Summon>();
        for (var binding:graph.summons(encounter)) {
            var fields=authored.get(binding.index());
            try {
                result.add(summon(encounter,binding,fields,space));
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("summons["+binding.index()+"]: "+invalid.getMessage(),invalid);
            }
        }
        return result;
    }

    private EncounterPlan.Summon summon(UUID encounter,ContentGraph.EncounterSummon binding,JsonNode fields,SummonSpace space) {
        var rank=fields.path("level");
        if (!rank.isIntegralNumber() || !rank.canConvertToInt() || rank.intValue()<1)
            throw new IllegalArgumentException("level: Positive NPC-Stufe erforderlich.");
        var level=new Population.LevelWeight(rank.intValue(),1);
        var kind=AuthoredPopulation.summoned(binding.npc(),graph,project,language,budget,level);
        var position=AuthoredArea.coordinate(fields.path("position"));
        space.reserve(position,kind.footprint(),"position");
        var placement=new Population.Slot("summon:"+encounter+":"+binding.key(),0,kind,position,null,0,
                List.of(level),0,0,false,null);
        var obstacles=new ArrayList<Obstacle>();
        for (var item:fields.path("obstacles")) {
            var point=AuthoredArea.coordinate(item.path("position"));
            double radius=radius(item,4);
            space.reserve(point,radius,"obstacles");
            obstacles.add(new Obstacle("rock",point.x(),point.y(),radius));
        }
        var pulses=new ArrayList<EncounterPlan.Pulse>();
        for (var item:fields.path("pulses")) {
            var point=AuthoredArea.coordinate(item.path("position"));
            double radius=radius(item,8);
            space.contain(point,radius,"pulses");
            if (!Navigation.supportsPlacement(space.terrain(),point,0))
                throw new IllegalArgumentException("pulses: Pulszentrum liegt im blockierten Gelände.");
            pulses.add(new EncounterPlan.Pulse(point,radius,steps(item,"periodSeconds",1),item.path("count").asInt()));
        }
        return new EncounterPlan.Summon(binding.key(),binding.parent(),steps(fields,"delaySeconds",0),placement,obstacles,pulses);
    }

    private static double radius(JsonNode fields,double maximum) {
        double radius=AuthoredArea.number(fields.path("radius"));
        if (!(radius>0 && radius<=maximum)) throw new IllegalArgumentException("radius: Ungültiger Radius.");
        return radius;
    }

    /** Geometry reserved for this attempt before dynamic actors enter it. */
    private record SummonSpace(Terrain terrain,AuthoredSafety safety,AuthoredArea area,List<AuthoredHomes.Occupied> occupied) {
        private void contain(Point point,double radius,String field) {
            if (!new AuthoredArea.Circle(point,radius).on(terrain)
                    || area!=null && !area.permits(point,point,radius)
                    || safety.protectedSegment(point,point,radius))
                throw new IllegalArgumentException(field+": Beschwörungsfläche außerhalb der Karte, ihres Bereichs oder im Schutzgebiet.");
        }

        private void reserve(Point point,double radius,String field) {
            contain(point,radius,field);
            if (!AuthoredHomes.fits(point,radius,false,terrain,safety,occupied))
                throw new IllegalArgumentException(field+": Fester Beschwörungsplatz ist blockiert oder belegt.");
            occupied.add(new AuthoredHomes.Occupied(point,radius));
        }
    }

    private static int steps(JsonNode fields,String key,int fallback) {
        var value=fields.get(key);
        if (value==null) return fallback*STEPS_PER_SECOND.intValueExact();
        if (!value.isNumber()) throw new IllegalArgumentException(key+": Dauer in Sekunden erforderlich.");
        try {
            var count=value.decimalValue().multiply(STEPS_PER_SECOND);
            if (count.signum()<0 || count.compareTo(MAX_STEPS)>0) throw new ArithmeticException();
            if (count.compareTo(BigDecimal.ONE)<0) return count.signum();
            return count.setScale(0,RoundingMode.CEILING).intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException(key+": Dauer muss in die Schrittzählung passen.");
        }
    }

    private record Region(AuthoredArea area) implements EncounterPlan.Region {
        @Override public boolean contains(Point point) { return area.contains(point); }
        @Override public boolean crosses(Point from,Point to,double radius) { return area.crosses(from,to,radius); }
    }
}
