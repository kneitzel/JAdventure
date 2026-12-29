package de.jadventure.world.terrain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.terrain.GroundDraft.*;
import static org.junit.jupiter.api.Assertions.*;

/** JADV-61. Verify local changes independently of any server state. */
@Tag("JADV-61")
final class GroundDraftTest {
    /** Created by JUnit. */
    GroundDraftTest() {}

    /** A local part coordinate has two uses but cannot alter another draft. */
    @Test void scopes() {
        var part=new Scope(Target.PART,4,3,"62/14, 62/94");
        var local=new GroundDraft(part,7);
        var remote=new GroundDraft(new Scope(Target.INSTANCE,4096,4096,"Grenzland"),9);
        remote.paint(rectangle(remote.getScope(),62,14,4,3,'~'));
        local.paint(rectangle(part,0,0,4,3,'w'));
        local.paint(rectangle(part,1,0,1,1,'g'));
        assertEquals('g',local.cells().get(1).value());
        local.history(false);
        assertEquals('w',local.cells().get(1).value());
        local.history(true);
        assertEquals('g',local.cells().get(1).value());
        assertEquals(7,local.getBase());
        assertEquals("62/14, 62/94",local.getScope().uses());
        local.discard();
        local.history(false);
        assertTrue(local.cells().isEmpty());
        assertEquals(12,remote.cells().size());
        assertTrue(remote.cells().stream().allMatch(c->c.y()<17 && c.value()=='~'));
        assertEquals(4,Target.values().length);
    }

    /** Bad paint cannot destroy redo history or bypass bounds. */
    @Test void limits() {
        var target=new Scope(Target.MAP,4096,4096,"Level");
        var draft=new GroundDraft(target,0);
        draft.paint(rectangle(target,0,0,16,16,'w'));
        assertThrows(IllegalArgumentException.class,()->draft.paint(rectangle(target,16,0,1,1,'g')));
        var original=java.util.List.copyOf(draft.cells());
        draft.history(false);
        assertThrows(IllegalArgumentException.class,()->draft.paint(java.util.List.of(new Cell(4096,0,'g'))));
        assertThrows(IllegalArgumentException.class,()->rectangle(target,4095,0,2,1,'g'));
        assertThrows(IllegalArgumentException.class,()->rectangle(target,0,0,1,1,'?'));
        assertThrows(IllegalArgumentException.class,()->rectangle(target,0,0,Integer.MAX_VALUE,4,'g'));
        draft.history(true);
        assertEquals(256,original.size());
        assertEquals(original,draft.cells());
    }

    /** Later instances start from templates while existing ones retain their original fields. */
    @Test void newRun() {
        var map=new Editions(new ChunkMap(4096,8,(x,y)->'g'));
        var original=map.newInstance();
        assertThrows(IndexOutOfBoundsException.class,()->map.read(Target.PART,4,0));
        assertThrows(IndexOutOfBoundsException.class,()->map.read(Target.MAP,4096,0));
        assertThrows(IndexOutOfBoundsException.class,()->original.cell(-.5,0));
        assertThrows(IndexOutOfBoundsException.class,()->original.cell(0,Double.NaN));
        map.publish(map.prepare(Target.PART,0,java.util.List.of(new Cell(0,0,'w')),0,
                java.util.UUID.randomUUID(),1,"Weg"));
        var next=map.newInstance();
        map.publish(map.prepare(Target.LEVEL,1,java.util.List.of(new Cell(62,14,'~')),0,
                java.util.UUID.randomUUID(),2,"Wasser"));
        assertEquals('=',original.cell(62,14));
        assertEquals('w',next.cell(62,14));
        assertEquals('w',next.cell(62,94));
        assertEquals('~',map.newInstance().cell(62,14));
        assertEquals('g',map.cell(62,14));
    }

    /** An equal inherited symbol can still require clearing a stored override. */
    @Test void inherited() {
        var symbol=new char[]{'g'};
        var base=new ChunkMap(32,32,(x,y)->symbol[0]);
        var map=new Editions(base);
        var author=java.util.UUID.randomUUID();
        map.publish(map.prepare(Target.INSTANCE,0,java.util.List.of(new Cell(0,1,'w')),0,author,1,"Weg"));
        assertThrows(IndexOutOfBoundsException.class,()->map.cell(32,0));
        assertThrows(IndexOutOfBoundsException.class,()->map.cell(-.5,1));
        symbol[0]='w';
        base.invalidate();
        var reverse=map.prepare(Target.INSTANCE,1,java.util.List.of(),1,author,2,"Erben");
        assertTrue(reverse.changes().getFirst().clear());
        map.publish(reverse);
        var redo=map.prepare(Target.INSTANCE,2,java.util.List.of(),2,author,3,"Wiederherstellen");
        assertFalse(redo.changes().getFirst().clear());
        map.publish(redo);
        symbol[0]='g';
        base.invalidate();
        assertEquals('w',map.cell(0,1));
        map.publish(map.prepare(Target.INSTANCE,3,java.util.List.of(),3,author,4,"Erben"));
        assertEquals('g',map.cell(0,1));
    }
}
