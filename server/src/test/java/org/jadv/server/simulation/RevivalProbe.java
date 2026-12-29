package org.jadv.server.simulation;

import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.inventory.ItemInstance;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.jadv.server.social.Groups;

import static org.junit.jupiter.api.Assertions.*;

/** Two simultaneous rescue offers, disconnection and removal of the second corpse. */
public final class RevivalProbe {
    /** Test race. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Fixed time at the beginning of the isolated trial. */
    private static final Clock CLOCK=Clock.fixed(Instant.ofEpochMilli(1000),ZoneOffset.UTC);

    /** Static fixture only. */
    private RevivalProbe() {}

    /** @param db disposable cluster
     * @param blade equipped, bound item
     * @return actor removed while dead
     * @throws Exception on failed concurrent acceptance */
    public static Hero write(Database db,ItemInstance blade) throws Exception {
        var accounts=new Accounts(db);
        var groups=new Groups(CLOCK,6);
        var worlds=new Worlds(accounts,groups,CLOCK,8,2);
        var id=UUID.fromString(blade.owner());
        var hero=new Hero(id,"Wolke","human");
        groups.enter(hero);
        worlds.enter(hero,HUMAN);
        var party=worlds.party(id);
        party.boss(true);
        party.intervene("relocate","dragon",new Point(21,15),"",change->{});
        party.intervene("teleport",id.toString(),new Point(19.5,15),"",change->{});
        var target=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(id,new org.jadv.protocol.message.Command("once","start",Long.toString(target.reference()),0,0));
        for (int i=0;i<8;i++) worlds.tick(true);
        assertTrue(party.sealed());
        assertNull(party.victory());
        party.abilities(id).adjust("Leben",-150000,1000);
        worlds.tick(true);
        assertTrue(party.choices(id).isEmpty());
        assertFalse(party.canLeave(id));
        assertEquals(Revival.Phase.DEAD,party.abilities(id).life().phase());
        assertThrows(IllegalArgumentException.class,()->party.command(id,new org.jadv.protocol.message.Command("move","x","",12,12)));
        assertThrows(IllegalArgumentException.class,()->party.offer(id,"Tempel",Revival.Route.TEMPLE));
        party.offer(id,"Alma",Revival.Route.COMBAT);
        party.offer(id,"Uta",Revival.Route.COMBAT);
        var choices=party.choices(id);
        assertEquals(2,choices.size());
        try (var pool=new ProbeTasks()) {
            var tasks=choices.stream().map(choice->pool.submit(()->{
                synchronized (worlds) {
                    try { return worlds.revive(id,choice.id()); }
                    catch (IllegalArgumentException expired) { return false; }
                }
            })).toList();
            assertNotEquals(pool.read(tasks.getFirst()),pool.read(tasks.getLast()));
        }
        var winner=party.abilities(id).life().saved().accepted();
        assertFalse(worlds.revive(id,winner));
        assertTrue(party.sealed());
        assertEquals(30000,party.abilities(id).amount("Leben"));
        assertEquals(12000,party.abilities(id).amount("Mana"));
        assertEquals(24000,party.abilities(id).amount("Ausdauer"));
        assertEquals(new Point(19.5,15),party.point(id));
        party.abortEncounter();
        party.abilities(id).adjust("Leben",-30000,1000);
        worlds.tick(true);
        assertThrows(IllegalArgumentException.class,()->worlds.revive(id,winner));
        assertTrue(party.canLeave(id));
        worlds.leave(id);
        return hero;
    }

    /** @param db restarted pool
     * @param hero removed body
     * @param blade original sword */
    public static void read(Database db,Hero hero,ItemInstance blade) {
        var accounts=new Accounts(db);
        var id=hero.id();
        assertEquals(0,accounts.getSkills().load(id,1000).amount("Leben"));
        var worlds=new Worlds(accounts,new Groups(CLOCK,6),CLOCK,8,2);
        worlds.enter(hero,HUMAN);
        var party=worlds.party(id);
        assertEquals(Frontier.ROAD,party.point(id));
        assertEquals(Frontier.ROAD,accounts.getPositions().load(id).point());
        var book=accounts.getSkills().load(id,1000);
        assertEquals(75000,book.amount("Leben"));
        assertEquals(61000,book.life().saved().weakUntil());
        assertEquals(4000,book.life().saved().safeUntil());
        assertEquals(blade.craft().maximum()-2*Math.ceilDiv(blade.craft().maximum(),20),
                party.inventoryState(id).pieces().get(blade.id()).craft().durability());
    }
}
