package org.jadv.server.social;

import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Effects;
import org.jadv.server.content.Frontier;
import org.jadv.server.inventory.Possessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Per-view grants with stationary actors on a private map. */
@Tag("JADV-85")
final class TacticsTest {
    /** UTC milliseconds. */
    private long now;
    /** Controlled time. */
    private final Clock clock=new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    };

    /** Created by JUnit. */
    TacticsTest() {}

    /** @param category active permission
     * @return source-dependent grant */
    private static Effects.Rule rule(String category) {
        return new Effects.Rule(category,1,category,category,Effects.Basis.PLAY,5000,0,1,
                Effects.Repeat.IGNORE,Effects.Scope.GLOBAL,1,true,true,true);
    }

    /** @param path disposable store */
    @Test void permissions(@TempDir Path path) {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",path.resolve("group").toString()));
        try {
            db.initialize();
            var repo=new Possessions(db);
            var team=new Groups(clock,6);
            var world=new Party(clock,repo,Frontier.ID,Frontier.create(),new Point(17.5,15),new Point(26,15));
            var tactics=new Tactics(team,clock,world,repo,2,id->world);
            var a=UUID.randomUUID();
            var b=UUID.randomUUID();
            var first=new Hero(a,"Amber","human");
            var second=new Hero(b,"Boris","human");
            world.enter(first,new Race("human","Mensch","",180,43,1,100,"human",true),null);
            world.enter(second,new Race("human","Mensch","",180,43,100,100,"human",true),
                    new Party.Location(Frontier.ID,new Point(23,15)));
            team.enter(first);
            team.enter(second);
            var read=data("action","read");
            tactics.act(a,data("action","invite","name","Boris"));
            var invitation=rows(tactics.act(b,read),"offers").getFirst();
            tactics.act(b,data("action","accept","key",text(invitation,"key")));
            var follow=data("action","follow","name","Boris");
            assertThrows(IllegalArgumentException.class,()->tactics.act(a,follow));
            repo.effects(b,0).apply(rule("heal"),b,b);
            repo.effects(b,0).apply(rule("private"),b,b);
            team.combat(b,UUID.randomUUID());
            var status=rows(tactics.act(a,read),"members").getLast();
            assertEquals(java.util.Set.of("name","seat","race","role","state","area","combat","vitals","effects"),
                    status.getFieldsMap().keySet());
            assertEquals("Grenzland",text(status,"area"));
            assertEquals("Im Kampf",text(status,"combat"));
            assertTrue(text(status,"effects").startsWith("Heilung"));
            assertFalse(text(status,"effects").contains("private"));
            var values=rows(status,"vitals");
            assertEquals(java.util.List.of("Leben","Mana","Ausdauer"),values.stream().map(v->text(v,"name")).toList());
            for (var value:values) {
                String pool=text(value,"name");
                assertEquals(world.abilities(b).amount(pool),index(value,"current"));
                assertEquals(world.abilities(b).maximum(pool),index(value,"max"));
            }
            team.combat(b,null);
            world.abilities(b).physical(true);
            assertEquals(2,rows(rows(tactics.act(a,read),"members").getLast(),"vitals").size());
            team.lost(b);
            assertEquals(java.util.Set.of("name","seat","race","role","state"),
                    rows(tactics.act(a,read),"members").getLast().getFieldsMap().keySet());
            team.resume(b);
            tactics.act(b,data("action","pin","x",23,"y",15,"label","Gefahr"));
            var symbol=data("action","symbol","label","2");
            tactics.act(b,symbol);
            assertEquals("",text(tactics.act(a,read),"symbol"));
            assertThrows(IllegalArgumentException.class,()->tactics.act(a,symbol));
            assertEquals(1,rows(tactics.act(a,read),"pins").size());
            var knowledge=world.knowledge(a);
            var patch=knowledge.window(0,0);
            int index=15*Patch.SIDE+23;
            assertEquals('?',tactics.terrain(a,patch).cells().charAt(index));
            var effects=repo.effects(a,0);
            effects.apply(rule("group.sight"),a,b);
            var projected=tactics.project(a,null,true);
            assertFalse(projected.steady());
            assertTrue(tactics.project(a,projected.mark(),true).steady());
            var chart=new org.jadv.protocol.map.PersonalMap();
            chart.replace(tactics.terrain(a,patch));
            char granted=chart.window(null).cells().charAt(index);
            assertNotEquals('?',granted);
            assertTrue(tactics.permitted(a,23,15,granted));
            var other=tactics.project(b,null,true);
            assertTrue(tactics.project(a,projected.mark(),true).steady());
            assertTrue(tactics.project(b,other.mark(),true).steady());
            var tx=new Updates();
            var rx=new Updates();
            var display=tactics.terrain(a,patch);
            var firstRelease=rx.apply(tx.publish(projected,world.step(),0,tactics.survey(a,display,tx),null,knowledge.replacements()));
            var dragon=firstRelease.actors().stream().filter(actor->actor.name().equals(Game.ACCOUNT_DRAGON))
                    .findFirst().orElseThrow();
            assertEquals(0,dragon.reference());
            assertTrue(tactics.project(a,projected.mark(),true).steady());
            effects.lost(b);
            var unshared=tactics.project(a,projected.mark(),true);
            assertFalse(unshared.steady());
            var withdrawn=rx.apply(tx.publish(unshared,world.step(),rx.sequence(),
                    tactics.survey(a,knowledge.window(0,0),tx),null,knowledge.replacements()));
            assertFalse(withdrawn.actors().stream().anyMatch(actor->actor.observation()==dragon.observation()));
            assertTrue(tactics.project(a,unshared.mark(),true).steady());
            assertEquals(world.view(a).actors(),withdrawn.actors());
            assertFalse(tactics.permitted(a,23,15,granted));
            chart.replace(tactics.terrain(a,knowledge.window(0,0)));
            assertEquals('?',chart.window(null).cells().charAt(index));
            assertFalse(knowledge.current(23,15));
            assertEquals('?',knowledge.known(23,15));
            assertEquals("",text(tactics.act(a,read),"symbol"));
            effects.apply(rule("group.sight"),a,b);
            assertEquals("2",text(tactics.act(a,read),"symbol"));
            tactics.replaceDragon();
            assertEquals("",text(tactics.act(a,read),"symbol"));
            effects.apply(rule("group.map"),a,b);
            tactics.terrain(a,patch);
            assertNotEquals('?',knowledge.known(23,15));
            assertFalse(knowledge.current(23,15));
            effects.apply(rule("group.position"),a,b);
            var start=world.point(a);
            tactics.act(a,follow);
            var route=tactics.project(a,null,true);
            var candidates=world.report().split(" ")[1];
            assertTrue(tactics.project(a,route.mark(),true).steady());
            assertEquals(candidates,world.report().split(" ")[1]);
            team.enter(new Hero(UUID.randomUUID(),"Clara","human"));
            assertThrows(IllegalArgumentException.class,()->tactics.act(a,data("action","follow","name","Clara")));
            assertEquals("Folgen aktiv",text(tactics.act(a,read),"following"));
            world.tick(true,tactics::step);
            assertNotEquals(start,world.point(a));
            effects.lost(b);
            assertTrue(tactics.permitted(a,23,15,granted));
            var stopped=world.point(a);
            world.tick(true,tactics::step);
            assertEquals(stopped,world.point(a));
            assertNull(world.view(a).actors().stream().filter(x->x.name().equals("Amber")).findFirst().orElseThrow().target());
            assertEquals("",text(tactics.act(a,read),"following"));
            now=15_000;
            assertTrue(rows(tactics.act(a,read),"pins").isEmpty());
            tactics.act(b,symbol);
            now+=60_000;
            assertEquals("",text(tactics.act(b,read),"symbol"));
        } finally { db.release(); }
    }

    /** A moving group member cannot refresh the wait budget or restart a failed route.
     * @param path disposable account database */
    @Test @Tag("JADV-152") void obstruction(@TempDir Path path) {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",path.resolve("road").toString()));
        try {
            db.initialize();
            var repo=new Possessions(db);
            var team=new Groups(clock,6);
            var terrain=new de.jadventure.world.terrain.ChunkMap(128,8,(x,y)->y>=14 && y<=16?'g':'~');
            var start=new Point(10.5,15.5);
            var world=new Party(clock,repo,Frontier.ID,terrain,start,new Point(95,15.5));
            var tactics=new Tactics(team,clock,world,repo,2,id->world);
            var a=UUID.randomUUID();
            var b=UUID.randomUUID();
            var race=new Race("human","Mensch","",180,43,100,100,"human",true);
            var first=new Hero(a,"Amber","human");
            var second=new Hero(b,"Boris","human");
            world.enter(first,race,null);
            world.enter(second,race,new Party.Location(Frontier.ID,new Point(21,15.5)));
            team.enter(first);
            team.enter(second);
            var read=data("action","read");
            tactics.act(a,data("action","invite","name","Boris"));
            var invitation=rows(tactics.act(b,read),"offers").getFirst();
            tactics.act(b,data("action","accept","key",text(invitation,"key")));
            repo.effects(a,0).apply(rule("group.position"),a,b);
            var order=data("action","follow","name","Boris");
            assertEquals("Folgen aktiv",text(tactics.act(a,order),"following"));
            world.intervene("relocate","dragon",new Point(11.71,15.5),"",ignored->{});
            for (int i=0;i<7;i++) {
                world.land(b,new Point(22+i*.25,15.5));
                tactics.project(a,null,true);
                world.tick(true,tactics::step);
                assertEquals(start,world.point(a));
            }
            assertEquals("Weg blockiert",world.view(a).notice());
            assertEquals("",text(tactics.act(a,read),"following"));
            var work=world.report().split("Wegknoten ")[1];
            assertTrue(work.contains("Warteschritte 5 Umplanungen 2"));
            world.intervene("relocate","dragon",new Point(95,15.5),"",ignored->{});
            for (int i=0;i<12;i++) {
                tactics.project(a,null,true);
                world.tick(true,tactics::step);
            }
            assertEquals(work,world.report().split("Wegknoten ")[1]);
            assertEquals(start,world.point(a));
            tactics.act(a,order);
            world.tick(true,tactics::step);
            assertNotEquals(start,world.point(a));
        } finally { db.release(); }
    }
}
