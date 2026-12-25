package org.jadv.protocol;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashSet;

/**
 * Direction-specific fields in account.proto. No client-supplied snapshot is trusted.
 * @param intention client input or null on response
 * @param frame recipient snapshot or null on request
 * @param sequence connection-local view sequence
 * @param base acknowledged view or zero for a fresh snapshot
 * @param removed public actor names to forget
 * @param items replace the type and ground maps, including when empty
 * @param bag replace the inventory, including when empty
 * @param camera optional client viewport centre
 * @param patch changed server terrain or null
 * @param inventoryRevision expected or current private revision, null for older clients
 * @param query optional read-only receipt request
 * @param result historical result, never applied as a view
 * @param tick animation clock in twentieths of a second
 */
public record Play(Command intention, Frame frame,long sequence,long base,List<String> removed,
                   boolean items,boolean bag,long tick,Point camera,Patch patch,
                   Long inventoryRevision,String query,InventoryResult result) {
    /** @param version optional revision
     * @param key optional query
     * @param receipt optional result
     * @return enriched input or projection */
    public Play inventory(Long version, String key, InventoryResult receipt) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,version,key,receipt);
    }

    /**
     * @param command optional command
     * @param acknowledged last reconstructed sequence
     * @return input without any server fields
     */
    public static Play request(Command command,long acknowledged) {
        return new Play(command,null,0,acknowledged,List.of(),false,false,0,null,null,null,null,null);
    }

    /**
     * @param centre camera centre or null to follow
     * @return request with an independent viewport
     */
    public Play looking(Point centre) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,centre,patch,inventoryRevision,query,result);
    }

    /**
     * @param complete reconstructed projection
     * @return client result with wire sequence metadata
     */
    Play merged(Frame complete) {
        return new Play(null,complete,sequence,base,removed,items,bag,tick,null,patch,inventoryRevision,null,result);
    }

    /**
     * @return nested protobuf message
     * @throws IOException on encoder failure
     */
    byte[] encode() throws IOException {
        var buffer = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(buffer);
        if (inventoryRevision != null) out.writeUInt64(22, inventoryRevision);
        if (query != null) out.writeString(23, query);
        if (result != null) out.writeByteArray(24, result.encode());
        if (camera!=null) {
            out.writeDouble(19,camera.x());
            out.writeDouble(20,camera.y());
        }
        if (patch!=null) out.writeByteArray(21,patch.encode());
        if (base!=0) out.writeUInt64(14,base);
        if (intention!=null) {
            out.writeString(1,intention.op());
            out.writeString(2,intention.requestId());
            if (intention.item()!=null) out.writeString(3,intention.item());
            out.writeDouble(4,intention.x());
            out.writeDouble(5,intention.y());
        } else if (frame!=null) {
            out.writeUInt64(13,sequence);
            for (var key : removed) out.writeString(15,key);
            if (items) out.writeBool(16,true);
            if (bag) out.writeBool(17,true);
            out.writeUInt64(18,tick);
            out.writeUInt64(6,frame.revision());
            out.writeString(7,frame.gait());
            out.writeString(8,frame.notice());
            out.writeString(9,frame.replyId());
            for (var entry : frame.types().entrySet()) {
                var bytes = new ByteArrayOutputStream();
                var value = CodedOutputStream.newInstance(bytes);
                value.writeString(1,entry.getKey());
                value.writeString(2,entry.getValue());
                var point=frame.ground().get(entry.getKey());
                if (point!=null) {
                    value.writeDouble(3,point.x());
                    value.writeDouble(4,point.y());
                }
                value.flush();
                out.writeByteArray(11,bytes.toByteArray());
            }
            for (var key : frame.inventory()) out.writeString(12,key);
            for (var actor : frame.actors()) out.writeByteArray(10,encodeActor(actor));
        }
        out.flush();
        return buffer.toByteArray();
    }

    /**
     * @param actor visible actor
     * @return nested message
     * @throws IOException on encoder failure
     */
    private static byte[] encodeActor(Actor actor) throws IOException {
        var buffer = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(buffer);
        for (var key : actor.equipped()) out.writeString(9,key);
        out.writeString(1,actor.name());
        if (actor.reference()!=0) out.writeUInt64(10,actor.reference());
        if (actor.attitude()!=0) out.writeSInt32(11,actor.attitude());
        out.writeDouble(2,actor.x());
        out.writeDouble(3,actor.y());
        out.writeDouble(4,actor.heading());
        out.writeString(5,actor.action());
        out.writeDouble(6,actor.elapsed());
        if (actor.target()!=null) {
            out.writeDouble(7,actor.target().x());
            out.writeDouble(8,actor.target().y());
        }
        out.flush();
        return buffer.toByteArray();
    }

    /**
     * @param bytes bounded game payload
     * @param response true on the client
     * @return game data
     * @throws IOException for malformed fields or a direction mismatch
     */
    static Play decode(byte[] bytes,boolean response) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String action="", id="", item="", gait="", notice="", reply="";
        double x=0, y=0;
        long revision=0,sequence=0,base=0,tick=0;
        var removed=new ArrayList<String>();
        boolean items=false,bag=false;
        double cameraX=0,cameraY=0;
        Patch patch=null;
        Long inventoryRevision = null;
        String query = null;
        InventoryResult result = null;
        var actors = new ArrayList<Actor>();
        var types=new LinkedHashMap<String,String>();
        var ground=new LinkedHashMap<String,Point>();
        var inventory=new HashSet<String>();
        int seen=0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field = tag >>> 3;
            if (field<=9 || field==13 || field==14 || field>=16 && field<=24) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate play field");
                seen |= 1<<field;
            }
            if (field<=21 && field!=14 && (field>5 && field!=19 && field!=20)!=response) throw new IOException("Invalid play direction");
            switch (tag) {
                case 10 -> action = in.readStringRequireUtf8();
                case 18 -> id = in.readStringRequireUtf8();
                case 26 -> item = in.readStringRequireUtf8();
                case 33 -> x = in.readDouble();
                case 41 -> y = in.readDouble();
                case 104 -> sequence=in.readUInt64();
                case 112 -> base=in.readUInt64();
                case 122 -> removed.add(in.readStringRequireUtf8());
                case 128 -> items=in.readBool();
                case 136 -> bag=in.readBool();
                case 144 -> tick=in.readUInt64();
                case 153 -> cameraX=in.readDouble();
                case 161 -> cameraY=in.readDouble();
                case 170 -> patch=Patch.decode(in.readByteArray());
                case 176 -> {
                    inventoryRevision = in.readUInt64();
                    if (inventoryRevision < 0) throw new IOException("Invalid inventory revision");
                }
                case 186 -> {
                    query = in.readStringRequireUtf8();
                    if (response || query.isBlank() || query.length() > 120) throw new IOException("Invalid query");
                }
                case 194 -> {
                    if (!response) throw new IOException("Client receipt");
                    result = InventoryResult.decode(in.readByteArray());
                }
                case 48 -> revision = in.readUInt64();
                case 58 -> gait = in.readStringRequireUtf8();
                case 66 -> notice = in.readStringRequireUtf8();
                case 74 -> reply = in.readStringRequireUtf8();
                case 90 -> item(in.readByteArray(),types,ground);
                case 98 -> {
                    if (inventory.size() >= 256 || !inventory.add(in.readStringRequireUtf8()))
                        throw new IOException("Invalid inventory");
                }
                case 82 -> actors.add(actor(in.readByteArray()));
                default -> {
                    if (field<=24 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid play field");
                }
            }
        }
        if (!response) {
            int pair=seen & ((1<<19)|(1<<20));
            if (pair!=0 && (Integer.bitCount(pair)!=2 || !Double.isFinite(cameraX) || !Double.isFinite(cameraY))) {
                throw new IOException("Invalid camera");
            }
            if (query != null && ((seen & 62) != 0 || inventoryRevision != null))
                throw new IOException("Mixed receipt query");
            return request((seen&62)==0?null:new Command(action,id,item,x,y),base)
                    .looking(pair==0?null:new Point(cameraX,cameraY)).inventory(inventoryRevision, query, null);
        }
        return new Play(null,new Frame(revision,actors,ground,types,inventory,gait,notice,reply),
                sequence,base,removed,items,bag,tick,null,patch,inventoryRevision,null,result);
    }

    /**
     * @param bytes one permitted item
     * @param types instance type projection
     * @param ground loose items only
     * @throws IOException on invalid fields
     */
    private static void item(byte[] bytes,Map<String,String> types,Map<String,Point> ground) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        String id="",type="";
        double x=0,y=0;
        int seen=0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field=tag>>>3;
            if (field<=4) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate item field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> id=in.readStringRequireUtf8();
                case 18 -> type=in.readStringRequireUtf8();
                case 25 -> x=in.readDouble();
                case 33 -> y=in.readDouble();
                default -> {
                    if (field<=4 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid item field");
                }
            }
        }
        if (id.isEmpty() || types.put(id,type)!=null || (seen!=6 && seen!=30)) throw new IOException("Invalid item");
        if (seen==30) {
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IOException("Invalid item position");
            ground.put(id,new Point(x,y));
        }
    }

    /**
     * @param bytes one visible actor
     * @return snapshot with optional target
     * @throws IOException on malformed data
     */
    private static Actor actor(byte[] bytes) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String name="", action="";
        var equipment=new HashSet<String>();
        long reference=0;
        int attitude=0;
        double[] values = new double[9];
        int seen=0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field = tag >>> 3;
            if (field<=8 || field==10 || field==11) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate actor field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> name = in.readStringRequireUtf8();
                case 80 -> reference=in.readUInt64();
                case 88 -> attitude=in.readSInt32();
                case 74 -> equipment.add(in.readStringRequireUtf8());
                case 42 -> action = in.readStringRequireUtf8();
                case 17,25,33,49,57,65 -> {
                    values[field]=in.readDouble();
                    if (!Double.isFinite(values[field])) throw new IOException("Invalid actor value");
                }
                default -> {
                    if (field<=11 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid actor field");
                }
            }
        }
        if ((seen&384)!=0 && (seen&384)!=384) throw new IOException("Incomplete destination");
        return new Actor(name,values[2],values[3],values[4],action,values[6],equipment,
                (seen&384)==0 ? null : new Point(values[7],values[8]),reference,attitude);
    }
}
