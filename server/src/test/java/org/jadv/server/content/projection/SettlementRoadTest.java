package org.jadv.server.content.projection;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.nio.file.Path;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks a walkable route away from each square and clear of defined proactive placements. */
@Tag("JADV-184")
final class SettlementRoadTest {
    /** Verifies the two bundled authored roads before the crossing and population systems activate.
     * @throws IOException if the authoring world cannot be projected */
    @Test
    void roadsReachTheirOwnEdgesWithoutAProactiveEncounter() throws IOException {
        var project=WorldProject.read(Path.of("..","content","JAdventure"));
        var graph=ContentGraph.check(project);
        var startup=AuthoredStartup.check(project);
        checkRoad(project,graph,startup.start("human"),"Humans",127.5);
        checkRoad(project,graph,startup.start("orc"),"Orcs",.5);
    }

    /** @param project authored level identities
     * @param graph effective placements
     * @param level checked settlement
     * @param racePath authoring directory for the settlement
     * @param edge traversable centre close to the map boundary */
    private static void checkRoad(WorldProject project,ContentGraph graph,AuthoredStartup.Level level,
                                  String racePath,double edge) {
        var terrain=level.newTerrain();
        var start=level.start();
        var junction=new Point(start.x(),62.5);
        var end=new Point(edge,junction.y());
        var definition=project.resolve(WorldProject.Kind.LEVELS,"level:"+racePath+"/StartingVillage").definition();
        var areas=graph.effective(definition.id()).values().path("areas");
        for (var area:areas) {
            var npc=graph.placement(definition.id(),area.path("key").asText()).orElseThrow().values();
            if (!npc.path("aggro").asText().equals("PROXIMITY")) continue;
            var centre=area.path("center");
            double x=centre.get(0).asDouble(),y=centre.get(1).asDouble();
            double closeX=Math.clamp(x,Math.min(start.x(),edge),Math.max(start.x(),edge));
            double closeY=Math.clamp(y,Math.min(start.y(),junction.y()),Math.max(start.y(),junction.y()));
            double road=Math.min(Math.hypot(closeX-x,junction.y()-y),Math.hypot(start.x()-x,closeY-y));
            double roam=area.path("confined").asBoolean()?0:npc.path("roam").asDouble();
            double radius=area.path("radius").asDouble()+roam+npc.path("radius").asDouble();
            assertTrue(road>radius+Game.PLAYER_RADIUS,area.path("key").asText());
        }
        for (var corridor : java.util.List.of(new Point[]{start,junction},new Point[]{junction,end})) {
            Point from=corridor[0],to=corridor[1];
            int steps=(int)Math.ceil(4*Math.hypot(to.x()-from.x(),to.y()-from.y()));
            for (int step=0;step<=steps;step++) {
                double progress=step/(double)steps;
                var point=new Point(Math.fma(to.x()-from.x(),progress,from.x()),
                        Math.fma(to.y()-from.y(),progress,from.y()));
                assertTrue(Navigation.supportsPlacement(terrain,point,Game.PLAYER_RADIUS),point.toString());
            }
        }
    }
}
