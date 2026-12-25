package org.jadv.server;

import de.jadventure.world.Party;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Patch;
import org.jadv.protocol.Point;
import org.jadv.protocol.Race;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.Wizard.*;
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
            assertNotEquals('?',tactics.terrain(a,patch).cells().charAt(index));
            var remote=world.view(a);
            var withoutFarmer=new org.jadv.protocol.Frame(remote.revision(),remote.actors().stream()
                    .filter(actor->!actor.name().equals(org.jadv.protocol.Game.FARMER)).toList(),
                    remote.ground(),remote.types(),remote.inventory(),remote.gait(),remote.notice(),remote.replyId());
            var shared=tactics.observation(a,withoutFarmer);
            assertEquals(0,shared.actors().stream().filter(actor->actor.name().equals(org.jadv.protocol.Game.FARMER))
                    .findFirst().orElseThrow().reference());
            assertEquals("2",text(tactics.act(a,read),"symbol"));
            effects.lost(b);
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
            team.enter(new Hero(UUID.randomUUID(),"Clara","human"));
            assertThrows(IllegalArgumentException.class,()->tactics.act(a,data("action","follow","name","Clara")));
            assertEquals("Folgen aktiv",text(tactics.act(a,read),"following"));
            world.tick(true,tactics::step);
            assertNotEquals(start,world.point(a));
            effects.lost(b);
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
}
