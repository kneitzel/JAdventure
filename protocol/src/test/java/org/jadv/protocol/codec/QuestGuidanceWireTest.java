package org.jadv.protocol.codec;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Personal quest additions to ordinary full and sparse game views. */
@Tag("JADV-205")
final class QuestGuidanceWireTest {
    private static final QuestGuide EAST=new QuestGuide(QuestGuide.Direction.EAST,null);
    private static final QuestGuide SEEN=new QuestGuide(null,new Point(44.5,53.5));

    @Test void directionHasNoPositionAndCannotBeCombinedWithOne() throws IOException {
        byte[] direction=Protobuf.encode(EAST::write);
        assertArrayEquals(new byte[]{8,3},direction);
        assertEquals(EAST,QuestGuide.read(direction));
        assertEquals(SEEN,QuestGuide.read(Protobuf.encode(SEEN::write)));
        assertThrows(IllegalArgumentException.class,()->new QuestGuide(QuestGuide.Direction.EAST,SEEN.explored()));
        assertThrows(IllegalArgumentException.class,()->new QuestGuide(null,new Point(0,0)));
        assertThrows(IOException.class,()->QuestGuide.read(new byte[]{8,3,16,0}));
        assertThrows(IOException.class,()->QuestGuide.read(new byte[]{8,11}));
        assertThrows(IOException.class,()->Play.decode(Protobuf.encode(out->out.nested(29,EAST::write)),false));
    }

    @Test void withdrawalSurvivesSparseAndFreshViewsWithoutChangingTheInteractionReference() throws IOException {
        var sender=new Updates();
        var receiver=new Updates();
        var marked=wolf(0,true);
        var exact=wolf(.1,false);
        var full=sender.send(frame(1,marked),0,0).guiding(List.of(EAST));
        var accepted=decode(receiver,full);
        assertEquals(List.of(EAST),accepted.questGuides());
        assertEquals(marked,accepted.frame().actors().getFirst());
        assertTrue(marked.sameObservation(exact));
        var sparse=sender.send(frame(2,wolf(.05,true)),1,receiver.sequence()).guiding(List.of(SEEN));
        assertTrue(sparse.frame().actors().isEmpty());
        assertEquals(wolf(.05,true),decode(receiver,sparse).frame().actors().getFirst());
        assertEquals(List.of(SEEN),Play.decode(sparse.encode(),true).questGuides());
        var withdrawn=sender.send(frame(3,exact),2,receiver.sequence());
        var clear=decode(receiver,withdrawn);
        assertTrue(clear.questGuides().isEmpty());
        assertEquals(exact,clear.frame().actors().getFirst());
        var rebuilt=sender.send(frame(4,wolf(.15,true)),3,0).guiding(List.of(SEEN));
        assertEquals(List.of(SEEN),decode(new Updates(),rebuilt).questGuides());
        var borrowed=new Actor("Wolf",2,4,0,"idle",0,Set.of(),null,0,0,18);
        assertThrows(IllegalArgumentException.class,()->borrowed.withQuestSupplier(true));
    }

    private static Play decode(Updates cursor,Play play) throws IOException {
        var released=Play.decode(play.encode(),true);
        return released.merged(cursor.apply(released),null);
    }

    private static Actor wolf(double elapsed,boolean needed) {
        return new Actor("Wolf",2,4,0,"idle",elapsed,Set.of(),null,11,-1,11,null,"",Map.of(),Map.of(),
                AnimalAppearance.WOLF,new Actor.Inspection(4,100,true)).withQuestSupplier(needed);
    }

    private static Frame frame(long revision,Actor actor) {
        return new Frame(revision,List.of(actor),Map.of(),Map.of(),Set.of(),"walk","","");
    }
}
