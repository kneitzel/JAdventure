package de.jadventure.world.content.level;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Interprets settlement protection and ordinary enemy reach from effective authoring values. */
public record AuthoredSafety(List<AuthoredArea> protection,List<AuthoredSafety.Enemy> enemies,double arrivalClearance) {
    /** Required room beyond ordinary aggression at a safe arrival, in metres. */
    private static final double DEFAULT_CLEARANCE=10;

    /**
     * @param field owning placement field for diagnostics
     * @param placement authored area or stationary position
     * @param roam additional ordinary movement beyond the placement shape
     * @param proactive whether the enemy can acquire an unprovoked target
     * @param aggro effective acquisition radius in metres
     */
    public record Enemy(String field,AuthoredArea placement,double roam,boolean proactive,double aggro) {}

    /**
     * @param protection safe shapes
     * @param enemies effective hostile placements
     * @param arrivalClearance required metres beyond ordinary aggression
     */
    public AuthoredSafety {
        protection=List.copyOf(protection);
        enemies=List.copyOf(enemies);
    }

    /**
     * @param level definition owning protection, services and enemy placements
     * @param fields effective level values
     * @param graph checked authoring references and effective NPC overrides
     * @param ground level dimensions
     * @param transitions whether the level participates in a portal connection
     * @param problems collector for contextual activation diagnostics
     * @return the immutable settlement geometry and threat projection
     */
    public static AuthoredSafety read(WorldProject.Definition level,JsonNode fields,ContentGraph graph,Terrain ground,
                               boolean transitions,Set<String> problems) {
        var owner=level.path()+" ";
        var protection=new ArrayList<AuthoredArea>();
        if (fields.has("safeArea")) readProtection(fields.get("safeArea"),owner+"safeArea",ground,protection,problems);
        var shapes=fields.path("safeAreas");
        for (int i=0;i<shapes.size();i++) readProtection(shapes.get(i),owner+"safeAreas["+i+"]",ground,protection,problems);

        var enemies=new ArrayList<Enemy>();
        if (!protection.isEmpty() || transitions || fields.has("arrivalClearance")) {
            for (var service:fields.path("services")) {
                var key=service.path("key").asText();
                var effective=graph.placement(level.id(),key).orElse(null);
                if (effective!=null) readService(service,effective.values(),owner+"services."+key,protection,enemies,problems);
            }
            for (var area:fields.path("areas")) {
                var key=area.path("key").asText();
                var effective=graph.placement(level.id(),key).orElse(null);
                if (effective!=null) readEnemyArea(area,effective.values(),owner+"areas."+key,ground,enemies,problems);
            }
        }
        for (var enemy:enemies) {
            if (protection.stream().anyMatch(area->enemy.placement().distance(area)<=enemy.roam()+AuthoredArea.EPSILON)) {
                problems.add(enemy.field()+": Gegner-Aufenthaltsbereich berührt eine Schutzzone.");
            }
        }
        double clearance=DEFAULT_CLEARANCE;
        if (fields.has("arrivalClearance")) {
            try {
                clearance=AuthoredArea.number(fields.get("arrivalClearance"));
                if (clearance<=0) throw new IllegalArgumentException("Positiver Abstand erforderlich.");
            } catch (IllegalArgumentException invalid) {
                problems.add(owner+"arrivalClearance: "+invalid.getMessage());
            }
        }
        return new AuthoredSafety(protection,enemies,clearance);
    }

    /**
     * @param fields single protection shape
     * @param field location in the definition
     * @param ground playable dimensions
     * @param protection validated shapes for this level
     * @param problems collector for contextual activation diagnostics
     */
    private static void readProtection(JsonNode fields,String field,Terrain ground,List<AuthoredArea> protection,
                                         Set<String> problems) {
        try {
            var area=AuthoredArea.read(fields);
            if (area instanceof AuthoredArea.Circle circle && circle.radius()==0) {
                throw new IllegalArgumentException("Schutzkreis benötigt einen positiven Radius.");
            }
            if (!area.on(ground)) throw new IllegalArgumentException("Schutzzone liegt außerhalb der Karte.");
            protection.add(area);
        } catch (IllegalArgumentException invalid) {
            problems.add(field+": "+invalid.getMessage());
        }
    }

    /**
     * @param placement local service metadata
     * @param npc effective service NPC with its placement overrides
     * @param field location in the definition
     * @param protection validated shapes for this level
     * @param enemies hostile placements participating in validation
     * @param problems collector for contextual activation diagnostics
     */
    private static void readService(JsonNode placement,JsonNode npc,String field,List<AuthoredArea> protection,
                                    List<Enemy> enemies,Set<String> problems) {
        try {
            var point=AuthoredArea.coordinate(placement.path("position"));
            String mode=aggression(npc);
            boolean passive=mode.equals("PASSIVE");
            String role=npc.path("role").asText("");
            boolean guarded=npc.path("protected").asBoolean();
            boolean central=placement.has("vendor") || role.equals("MERCHANT") || role.equals("COOK");
            if (!protection.isEmpty()) {
                if ((central || passive || guarded) && (!guarded || !passive)) {
                    problems.add(field+": Siedlungsdienst muss friedlich und geschützt sein.");
                }
                if (central && protection.stream().noneMatch(area->area.contains(point))) {
                    problems.add(field+": Zentraler Dienst liegt außerhalb der Schutzzone.");
                }
            }
            if (!passive) enemies.add(enemy(field,new AuthoredArea.Circle(point,0),npc,false,mode));
        } catch (IllegalArgumentException invalid) {
            problems.add(field+": "+invalid.getMessage());
        }
    }

    /**
     * @param placement local NPC area metadata
     * @param npc effective placed NPC with its overrides
     * @param field location in the definition
     * @param ground playable dimensions
     * @param enemies hostile placements participating in validation
     * @param problems collector for contextual activation diagnostics
     */
    private static void readEnemyArea(JsonNode placement,JsonNode npc,String field,Terrain ground,List<Enemy> enemies,
                                      Set<String> problems) {
        String mode=aggression(npc);
        if (mode.equals("PASSIVE")) return;
        try {
            var shape=AuthoredArea.read(placement);
            if (!shape.on(ground)) throw new IllegalArgumentException("Gegner-Aufenthaltsbereich liegt außerhalb der Karte.");
            enemies.add(enemy(field,shape,npc,placement.path("confined").asBoolean(),mode));
        } catch (IllegalArgumentException invalid) {
            problems.add(field+": "+invalid.getMessage());
        }
    }

    /** @param npc effective NPC fields @return the proactive, retaliatory or passive policy */
    public static String aggression(JsonNode npc) {
        return npc.path("aggro").asText(npc.has("behavior") ? "PROXIMITY" : "PASSIVE");
    }

    /**
     * @param field location in the definition
     * @param shape placement geometry before roaming
     * @param npc effective NPC fields
     * @param confined whether the placement shape limits ordinary roaming
     * @param mode the effective acquisition policy
     * @return ordinary hostile reach, excluding pursuit
     */
    private static Enemy enemy(String field,AuthoredArea shape,JsonNode npc,boolean confined,String mode) {
        double roam=confined || !npc.has("roam") ? 0 : AuthoredArea.number(npc.get("roam"));
        boolean proactive=mode.equals("PROXIMITY");
        double aggro=proactive && npc.has("radius") ? AuthoredArea.number(npc.get("radius")) : 0;
        return new Enemy(field,shape,roam,proactive,aggro);
    }

    /** @return whether the author declared effective settlement protection */
    public boolean hasProtection() { return !protection.isEmpty(); }

    /** @param point local position @return whether the point is protected, including its boundary */
    public boolean protectedAt(Point point) { return point!=null && protection.stream().anyMatch(area->area.contains(point)); }

    /**
     * @param from segment start
     * @param to segment end
     * @param radius moving footprint in metres
     * @return whether the closed protected area is touched
     */
    public boolean protectedSegment(Point from,Point to,double radius) {
        return from!=null && to!=null && protection.stream().anyMatch(area->area.crosses(from,to,radius));
    }

    /**
     * @param point proposed arrival
     * @param field field referring to the arrival
     * @param exception explicit allowance for a dangerous portal destination
     * @throws IllegalArgumentException when ordinary acquisition is too close
     */
    public void checkArrival(Point point,String field,boolean exception) {
        if (exception) return;
        for (var enemy:enemies) {
            if (!enemy.proactive()) continue;
            double distance=Math.max(0,enemy.placement().distance(point)-enemy.roam()-enemy.aggro());
            if (distance+AuthoredArea.EPSILON<arrivalClearance) {
                String measured=String.format(Locale.ROOT,"%.2f",distance);
                String required=BigDecimal.valueOf(arrivalClearance).stripTrailingZeros().toPlainString();
                throw new IllegalArgumentException(field+": "+enemy.field()+" lässt "+measured
                        +" m Abstand zum Aggressionsbereich, erforderlich sind "+required+" m.");
            }
        }
    }

    /**
     * @param exit activation rectangle in the departing level
     * @throws IllegalArgumentException when ordinary aggression covers the exit
     */
    public void checkDeparture(AuthoredArea exit) {
        for (var enemy:enemies) {
            if (enemy.proactive() && enemy.placement().distance(exit)<=enemy.roam()+enemy.aggro()+AuthoredArea.EPSILON) {
                throw new IllegalArgumentException("Ausgang berührt den Aggressionsbereich von "+enemy.field()+".");
            }
        }
    }
}
