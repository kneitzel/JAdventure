package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.sync.TerrainReader;
import org.jadv.protocol.sync.TerrainSurvey;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Independent range examples and complete local displays compared after binary delivery. */
@Tag("JADV-148")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TerrainDeltaTest {
    /** Synthetic frame without any object changes. */
    private static final Frame VIEW=new Frame(1,List.of(),Map.of(),Map.of(),Set.of(),"walk","","");
    /** Complete area concealed by default. */
    private static final String DARK="?".repeat(9216);
    /** One connection per case. */
    private final Updates writer=new Updates();
    /** Replacements of previously known cells in the synthetic world. */
    private final MemoryChanges replacements=new MemoryChanges();
    /** Reader must receive only the bytes of this connection. */
    private final Updates reader=new Updates();

    /** Transmit one real protobuf change without passing the source reference.
     * @param survey filtered personal layers
     * @param recall explicitly requested history
     * @return actual change
     * @throws IOException on invalid encoding */
    private Play send(TerrainSurvey survey,Recall recall) throws IOException {
        var next=writer.project(VIEW,writer.sequence()+1,reader.sequence(),survey,recall,replacements);
        var wire=Play.decode(next.encode(),true);
        assertNull(wire.patch());
        assertEquals(VIEW,reader.apply(wire));
        return wire;
    }

    /** Generate a disc with exactly three metres of sight on a level with no cover.
     * @param centre observer column
     * @param left first window column
     * @param previous prior observation, for grey cells only
     * @return independent reference */
    private TerrainSurvey disc(int centre,int left,int previous) {
        var cells=DARK.toCharArray();
        var memory=new BitSet();
        for (int i=0;i<cells.length;i++) {
            int x=left+i%96,y=i/96;
            int dy=y-31;
            if ((x-centre)*(x-centre)+dy*dy<=9) cells[i]='w';
            else if ((x-previous)*(x-previous)+dy*dy<=9) {
                cells[i]='w';
                memory.set(i);
            }
        }
        var view=new Patch(left,0,new String(cells),TerrainDelta.bytes(memory));
        return new TerrainSurvey(new Point(centre+.5,31.5),10,view,view,view);
    }

    /** Cross a terrain page while also changing the origin. No exit list is necessary.
     * @throws IOException on malformed data */
    @Test void boundary() throws IOException {
        var first=disc(63,8,63);
        var start=send(first,null);
        assertEquals(first.view(),reader.terrain());
        assertEquals(29,start.terrain().count());
        assertEquals(first.eye(),start.terrain().eye());
        assertEquals(10,start.terrain().strength());
        assertNull(send(first,null).terrain());
        var next=disc(64,24,63);
        var play=send(next,null);
        var change=play.terrain();
        assertEquals(next.view(),reader.terrain());
        assertEquals(7,change.count());
        assertTrue(change.hide().isEmpty() && change.show().isEmpty());
        assertEquals(-1,change.strength());
        var entries=change.own().asReadOnlyByteBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] columns={64,66,66,67,66,66,64};
        for (int i=0;i<columns.length;i++) {
            assertEquals((28+i)*96+columns[i]-24,entries.getShort());
            assertEquals('w',entries.getChar());
        }
        assertTrue(change.encode().length<next.view().encode().length);
        System.out.printf("P144 initial=%d/%d step=%d/%d reference=%d/%d%n",
                start.terrain().count(),start.terrain().encode().length,change.count(),change.encode().length,
                next.view().cells().length(),next.view().encode().length);
    }

    /** Edge changes and withdrawals travel independently of terrain symbols.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-164")
    void fieldEdgeGrants() throws IOException {
        var ground = row("gw");
        var wall = new FieldEdge("wall",0,1,0,"straight-wall",true,true);
        var view = new Patch(0,0,ground.cells(),ground.memory(),ground.width(),ground.height(),List.of(wall));
        assertEquals(view,Patch.decode(view.encode()));
        assertEquals(List.of(wall),send(survey(view,view),null).terrain().edges());
        assertEquals(List.of(wall),reader.terrain().edges());
        assertNull(send(survey(view,view),null).terrain());

        var noEdge = writer.fork().project(VIEW,writer.sequence()+1,reader.sequence(),survey(ground,ground),null);
        assertTrue(writer.critical(noEdge));
        var withdrawal = send(survey(ground,ground),null).terrain();
        assertTrue(withdrawal.edges().isEmpty());
        assertEquals(0,withdrawal.count());
        assertEquals(ground,reader.terrain());
    }

    /** Hidden doors retain a position without granting a live edge or click authority.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-57")
    void recalledDoorPositions() throws IOException {
        var door = new FieldEdge("door",0,1,0,"door",true,true);
        var position = door.segments().getFirst();
        var plain = row("gw");
        var live = new Patch(0,0,plain.cells(),plain.memory(),plain.width(),plain.height(),List.of(door));
        send(survey(live,live),null);
        var known = row("g",0).rememberDoors(List.of(position));
        assertEquals(known,Patch.decode(known.encode()));
        var hidden = new TerrainSurvey(new Point(.5,.5),0,known,known,known);
        var delta = send(hidden,null).terrain();
        assertEquals(List.of(position),delta.rememberedDoors());
        assertTrue(delta.edges().isEmpty());
        assertEquals(List.of(position),reader.terrain().rememberedDoors());
        assertFalse(reader.terrain().released(Map.of()).edgeBarrier(new Point(.5,.5),new Point(.5,1.5),0,true));
        assertNull(send(hidden,null).terrain());
        var blank = row("g",0);
        var withdrawal = send(new TerrainSurvey(new Point(.5,.5),0,blank,blank,blank),null);
        assertEquals(List.of(),withdrawal.terrain().rememberedDoors());
        assertTrue(reader.terrain().rememberedDoors().isEmpty());
        reader.clear();
        assertNull(reader.terrain());
    }

    /** Build a one-row personal release.
     * @param row observed prefix
     * @param grey remembered cells
     * @return private window */
    private static Patch row(String row,int... grey) {
        var mask=new BitSet();
        for (int i:grey) mask.set(i);
        return new Patch(0,0,row+DARK.substring(row.length()),TerrainDelta.bytes(mask));
    }

    /** Attach a confirmed eye to the personal and optional shared projection.
     * @param personal private window
     * @param mixed full view
     * @return survey at normal strength */
    private static TerrainSurvey survey(Patch personal,Patch mixed) {
        return new TerrainSurvey(new Point(.5,.5),100,personal,mixed,mixed);
    }

    /** An unreported bridge change stays old until the first new observation.
     * @throws IOException on invalid data */
    @Test void bridge() throws IOException {
        var bridge=row("w=w=",3);
        send(survey(bridge,bridge),null);
        var changed=row("w~w=",3);
        assertEquals(1,send(survey(changed,changed),null).terrain().count());
        assertEquals(changed,reader.terrain());
        assertNull(send(survey(changed,changed),null).terrain());
        var explored=row("w~w~");
        assertEquals(1,send(survey(explored,explored),null).terrain().count());
        assertEquals(explored,reader.terrain());
    }

    /** Hidden overhangs require targeted corrections only.
     * @throws IOException on invalid data */
    @Test void uncertain() throws IOException {
        var before=row("www");
        send(survey(before,before),null);
        var covered=row("www",2);
        var negative=send(survey(covered,covered),null).terrain();
        assertEquals(0,negative.count());
        assertEquals(ByteString.copyFrom(new byte[]{4}),negative.hide());
        assertEquals(covered,reader.terrain());
        var visible=row("w#w");
        var positive=send(survey(visible,visible),null).terrain();
        assertEquals(2,positive.count());
        assertEquals(ByteString.copyFrom(new byte[]{4}),positive.show());
        assertEquals(visible,reader.terrain());
        var overlay=row("w#wg");
        send(survey(visible,overlay),null);
        assertEquals(overlay,reader.terrain());
        send(survey(visible,visible),null);
        assertEquals(visible,reader.terrain());
        var blind=new TerrainSurvey(new Point(.5,.5),0,row("w#w",0,1,2),row("w#w",0,1,2),row("w#w",0,1,2));
        var zero=send(blind,null).terrain();
        assertEquals(0,zero.strength());
        assertEquals(0,zero.count());
        assertEquals(blind.view(),reader.terrain());
    }

    /** A shared current symbol must not replace the earlier private version.
     * @throws IOException on invalid data */
    @Test void withdraw() throws IOException {
        var personal=row("w=",1);
        var shared=row("w~g");
        send(survey(personal,shared),null);
        assertEquals(shared,reader.terrain());
        assertNull(send(survey(personal,shared),null).terrain());
        var gone=send(survey(personal,personal),null).terrain();
        assertEquals(0,gone.count());
        assertEquals(personal,reader.terrain());
    }

    /** A camera-only transition and a separate missing-history request have different costs.
     * @throws IOException on invalid data */
    @Test void camera() throws IOException {
        var first=disc(63,8,63);
        send(first,null);
        var remote=new Patch(496,0,"="+DARK.substring(1),ByteString.copyFrom(new byte[]{1}));
        var far=new TerrainSurvey(first.eye(),10,first.personal(),first.mixed(),remote);
        assertEquals(0,send(far,null).terrain().count());
        assertEquals(DARK,reader.terrain().cells());
        var request=reader.missing();
        assertNotNull(request);
        assertEquals(request,Play.decode(Play.request(null,2).exploring(request).encode(),false).recall());
        assertEquals(1,send(far,request).terrain().count());
        assertNull(reader.missing());
        assertEquals(remote,reader.terrain());
        assertEquals(0,send(first,null).terrain().count());
        assertEquals(first.view(),reader.terrain());
        assertEquals(0,send(far,null).terrain().count());
        assertEquals(remote,reader.terrain());
        assertEquals(0,send(far,reader.missing()).terrain().count());
        assertNull(send(far,null).terrain());
    }

    /** A brief personal sighting between two polls must replace the older memory.
     * @throws IOException on invalid delivery */
    @Test void skippedObservation() throws IOException {
        var old=row("w=",1);
        send(survey(old,old),null);
        var recent=row("w~g",1,2);
        var change=send(survey(recent,recent),null).terrain();
        assertTrue(change.own().isEmpty() && change.shared().isEmpty());
        assertEquals(2,change.count());
        assertEquals(recent,reader.terrain());
        assertNull(send(survey(recent,recent),null).terrain());
    }

    /** A replaced bridge outside the current observation must be recalled on return.
     * @throws IOException on invalid delivery */
    @Test void acrossWindows() throws IOException {
        var bridge=row("w=",1);
        send(survey(bridge,bridge),null);
        var far=new Patch(4000,4000,"g"+DARK.substring(1));
        var away=new TerrainSurvey(new Point(4000.5,4000.5),1000,far,far,far);
        send(away,null);
        replacements.replaced(1,0);
        var invalidation=send(away,null).terrain();
        assertEquals(0,invalidation.count());
        assertEquals(4,invalidation.expired().size());
        long expired=reader.sequence();
        send(away,null);
        assertEquals(expired,reader.mapReset());
        var water=row("w~",1);
        var home=survey(water,water);
        send(home,null);
        assertEquals('?',reader.terrain().cells().charAt(1));
        assertTrue(reader.missing().needs(1));
        assertEquals(1,send(home,reader.missing()).terrain().count());
        assertEquals(water,reader.terrain());
        send(away,null);
        replacements.replaced(1,0);
        send(survey(bridge,bridge),null);
        assertEquals(bridge,reader.terrain());
        for (int i=0;i<=MemoryChanges.LIMIT;i++) replacements.replaced(1,0);
        assertEquals(0,send(home,null).base());
        assertEquals(reader.sequence(),reader.mapReset());
        assertEquals(water,reader.terrain());
    }

    /** A private discovery outside the observation arrives even with the same camera and eye.
     * @throws IOException on invalid delivery */
    @Test void excursion() throws IOException {
        var away=new Patch(4000,4000,"g"+DARK.substring(1));
        var eye=new Point(4000.5,4000.5);
        var dark=new TerrainSurvey(eye,100,away,away,row(""));
        send(dark,null);
        var memory=row("=",0);
        var back=new TerrainSurvey(eye,100,away,away,memory);
        var change=send(back,null).terrain();
        assertNull(change.recalled());
        assertEquals(1,change.count());
        assertEquals(memory,reader.terrain());
        assertNull(send(back,null).terrain());
        replacements.replaced(0,0);
        var recent=row("~",0);
        var water=new TerrainSurvey(eye,100,away,away,recent);
        assertEquals(1,send(water,new Recall(0,0,ByteString.copyFrom(new byte[]{1}))).terrain().count());
        assertEquals(recent,reader.terrain());
    }

    /** Even at maximum sight the current region survives a pan across unknown ground.
     * @throws IOException on invalid delivery */
    @Test void distantPan() throws IOException {
        var here=row("w");
        var group=row("wg");
        var eye=new Point(.5,.5);
        var first=new TerrainSurvey(eye,1000,here,group,group);
        send(first,null);
        var remote=new Patch(4000,4000,DARK);
        assertEquals(here,writer.anchor(eye,remote));
        var away=new TerrainSurvey(eye,1000,here,group,remote);
        assertEquals(0,send(away,null).terrain().count());
        assertEquals(here,writer.anchor(eye,group));
        assertEquals(0,send(first,null).terrain().count());
        assertEquals(group,reader.terrain());
        assertNull(writer.anchor(eye,new Patch(4000,4000,here.cells())));
    }

    /** Round-trip the longest, narrowest map and reject a release in its padding.
     * @throws IOException on invalid delivery */
    @Test void rectangle() throws IOException {
        var edge=new Patch(32672,0,"?".repeat(95)+"w"+DARK.substring(96),ByteString.EMPTY,32768,1);
        var survey=new TerrainSurvey(new Point(32767.5,.5),100,edge,edge,edge);
        var first=send(survey,null);
        assertEquals(edge,reader.terrain());
        assertEquals(32767,first.terrain().extent());
        var data=first.terrain();
        var invalid=new TerrainDelta(data.origin(),data.viewport(),data.extent(),data.eye(),100,
                ByteString.copyFrom(new byte[]{96,0,119,0}),ByteString.EMPTY,ByteString.EMPTY,ByteString.EMPTY,
                ByteString.EMPTY,ByteString.EMPTY,ByteString.EMPTY,ByteString.EMPTY,ByteString.EMPTY);
        var decoded=TerrainDelta.decode(invalid.encode());
        assertThrows(IllegalArgumentException.class,()->new TerrainReader().apply(decoded,true));
        var noSize=new TerrainDelta(data.origin(),data.viewport(),-1,data.eye(),100,
                data.own(),data.shared(),data.mapped(),data.recalled(),data.show(),data.hide(),data.departed(),data.expired(),data.discovered());
        assertThrows(IllegalArgumentException.class,()->new TerrainReader().apply(TerrainDelta.decode(noSize.encode()),true));
    }

    /** Reject oversized layers, direction mismatches and invalid symbols.
     * @throws IOException on failure to construct valid input */
    @Test void malformed() throws IOException {
        var first=send(disc(63,8,63),null);
        var data=first.terrain().encode();
        assertThrows(IOException.class,()->TerrainDelta.decode(Arrays.copyOf(data,data.length-1)));
        assertThrows(IOException.class,()->TerrainDelta.decode(new byte[160000]));
        assertThrows(IOException.class,()->TerrainDelta.decode(new byte[]{8,0,16,0,58,4,0,0,63,0}));
        assertThrows(IOException.class,()->TerrainDelta.decode(new byte[]{8,0,16,0,58,8,0,0,119,0,0,0,119,0}));
        assertThrows(IOException.class,()->TerrainDelta.decode(new byte[]{8,0,16,0,8,0}));
        assertThrows(IOException.class,()->Play.decode(first.encode(),false));
        assertThrows(IOException.class,()->Play.decode(new byte[]{(byte)170,1,0},true));
        var request=new Recall(0,0,ByteString.copyFrom(new byte[]{1}));
        assertThrows(IOException.class,()->Play.decode(Play.request(null,1).inventory(null,"query",null)
                .exploring(request).encode(),false));
        var mixed=AccountPacket.command(1,"play","","","","").withPlay(Play.request(null,1).exploring(request));
        assertThrows(IOException.class,()->AccountPacket.decode(mixed.encode()));
        assertThrows(IOException.class,()->Recall.decode(ByteString.copyFrom(new byte[1157])));
    }
}
