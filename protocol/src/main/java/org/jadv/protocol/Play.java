package org.jadv.protocol;

import com.google.protobuf.CodedInputStream;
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
 * @param removed observer keys to forget
 * @param items full base or changes to released pieces
 * @param bag full base or changes to private carried pieces
 * @param retired piece keys to remove from all locations
 * @param camera optional client viewport centre
 * @param patch local display window, never sent
 * @param terrain ordered terrain changes or null
 * @param recall independent selection of missing private history or null
 * @param inventoryRevision expected or current private revision, null for older clients
 * @param query optional read-only receipt request
 * @param result historical result, never applied as a view
 * @param tick animation clock in twentieths of a second
 */
public record Play(Command intention, Frame frame,long sequence,long base,List<String> removed,
                   boolean items,boolean bag,long tick,Point camera,Patch patch,
                   Long inventoryRevision,String query,InventoryResult result,TerrainDelta terrain,Recall recall,List<String> retired) {
    /** Keep pending removals immutable across a staged transmission. */
    public Play {
        removed=List.copyOf(removed);
        retired=List.copyOf(retired);
    }

    /** @param version optional revision
     * @param key optional query
     * @param receipt optional result
     * @return enriched input or projection */
    public Play inventory(Long version, String key, InventoryResult receipt) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,version,key,receipt,terrain,recall,retired);
    }

    /**
     * @param command optional command
     * @param acknowledged last reconstructed sequence
     * @return input without any server fields
     */
    public static Play request(Command command,long acknowledged) {
        return new Play(command,null,0,acknowledged,List.of(),false,false,0,null,null,null,null,null,null,null,List.of());
    }

    /**
     * @param centre camera centre or null to follow
     * @return request with an independent viewport
     */
    public Play looking(Point centre) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,centre,patch,inventoryRevision,query,result,terrain,recall,retired);
    }

    /**
     * @param complete reconstructed projection
     * @param current reconstructed display
     * @return client result with wire sequence metadata
     */
    Play merged(Frame complete,Patch current) {
        return new Play(null,complete,sequence,base,removed,items,bag,tick,null,current,inventoryRevision,null,result,terrain,null,retired);
    }

    /** Request personal history without granting access to changes in the world.
     * @param selection absent device memory
     * @return augmented request */
    public Play exploring(Recall selection) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,
                inventoryRevision,query,result,terrain,selection,retired);
    }

    /** Encode the standalone message with its negotiated size bound.
     * @return exact payload
     * @throws IllegalArgumentException on excessive size
     * @throws java.io.UncheckedIOException on encoder failure */
    byte[] encode() { return Protobuf.encode(this::write); }

    /** Traverse this message in protocol order for both passes.
     * @param out local counter or destination
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException on excessive size */
    void write(Protobuf out) throws IOException {
        if (inventoryRevision != null) out.writeUInt64(22, inventoryRevision);
        if (query != null) out.writeString(23, query);
        if (result != null) out.nested(24,result::write);
        if (camera!=null) {
            out.writeDouble(19,camera.x());
            out.writeDouble(20,camera.y());
        }
        if (terrain!=null) out.nested(25,terrain::write);
        if (recall!=null) out.writeBytes(26,recall.encode());
        if (base!=0) out.writeUInt64(14,base);
        if (intention!=null) {
            out.writeString(1,intention.op());
            out.writeString(2,intention.requestId());
            if (intention.item()!=null) out.writeString(3,intention.item());
            out.writeDouble(4,intention.x());
            out.writeDouble(5,intention.y());
        } else if (frame!=null) {
            out.writeUInt64(13,sequence);
            for (var key : retired) out.writeString(27,key);
            for (var key : removed) out.writeString(15,key);
            if (items) out.writeBool(16,true);
            if (bag) out.writeBool(17,true);
            out.writeUInt64(18,tick);
            out.writeUInt64(6,frame.revision());
            out.writeString(7,frame.gait());
            out.writeString(8,frame.notice());
            out.writeString(9,frame.replyId());
            for (var entry : frame.types().entrySet()) {
                out.nested(11,value->{
                    value.writeString(1,entry.getKey());
                    value.writeString(2,entry.getValue());
                    var units=frame.amounts().get(entry.getKey());
                    if (units!=null) value.writeUInt32(5,units);
                    var point=frame.ground().get(entry.getKey());
                    if (point!=null) {
                        value.writeDouble(3,point.x());
                        value.writeDouble(4,point.y());
                    }
                });
            }
            for (var key : frame.inventory()) out.writeString(12,key);
            for (var actor : frame.actors()) out.nested(10,row->writeActor(row,actor));
        }
    }

    /** Traverse one released appearance without materialising a nested array.
     * @param out local counter or destination
     * @param actor visible actor
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException on excessive size */
    private static void writeActor(Protobuf out,Actor actor) throws IOException {
        for (var key : actor.equipped()) out.writeString(9,key);
        out.writeString(1,actor.name());
        if (actor.observation()!=actor.reference()) out.writeUInt64(12,actor.observation());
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
        var retired=new ArrayList<String>();
        var amounts=new LinkedHashMap<String,Integer>();
        boolean items=false,bag=false;
        double cameraX=0,cameraY=0;
        TerrainDelta terrain=null;
        Recall recall=null;
        Long inventoryRevision = null;
        String query = null;
        InventoryResult result = null;
        var actors = new ArrayList<Actor>();
        var types=new LinkedHashMap<String,String>();
        var ground=new LinkedHashMap<String,Point>();
        var inventory=new HashSet<String>();
        int seen=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field = tag >>> 3;
            if (field<=9 || field==13 || field==14 || field>=16 && field<=26) {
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
                case 122 -> {
                    if (removed.size()>=Pieces.ACTORS) throw new IOException("Too many departures");
                    removed.add(key(in));
                }
                case 218 -> {
                    if (!response || retired.size()>=Pieces.LIMIT) throw new IOException("Invalid withdrawal");
                    retired.add(key(in));
                }
                case 128 -> items=in.readBool();
                case 136 -> bag=in.readBool();
                case 144 -> tick=in.readUInt64();
                case 153 -> cameraX=in.readDouble();
                case 161 -> cameraY=in.readDouble();
                case 202 -> {
                    if (!response) throw new IOException("Client terrain");
                    terrain=TerrainDelta.decode(in.readByteArray());
                }
                case 210 -> {
                    if (response) throw new IOException("Server history request");
                    recall=Recall.decode(in.readBytes());
                }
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
                case 90 -> item(in.readByteArray(),types,ground,amounts);
                case 98 -> {
                    if (inventory.size() >= 256 || !inventory.add(key(in)))
                        throw new IOException("Invalid inventory");
                }
                case 82 -> {
                    if (actors.size()>=Pieces.ACTORS) throw new IOException("Too many actors");
                    actors.add(actor(in.readByteArray()));
                }
                default -> {
                    if (field<=27 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid play field");
                }
            }
        }
        if (!response) {
            int pair=seen & ((1<<19)|(1<<20));
            if (pair!=0 && (Integer.bitCount(pair)!=2 || !Double.isFinite(cameraX) || !Double.isFinite(cameraY))) {
                throw new IOException("Invalid camera");
            }
            if (query!=null && recall!=null || (query!=null || recall!=null)
                    && ((seen&62)!=0 || inventoryRevision!=null)) throw new IOException("Mixed read request");
            return request((seen&62)==0?null:new Command(action,id,item,x,y),base)
                    .looking(pair==0?null:new Point(cameraX,cameraY)).inventory(inventoryRevision, query, null).exploring(recall);
        }
        return new Play(null,new Frame(revision,actors,ground,types,inventory,gait,notice,reply,amounts),
                sequence,base,removed,items,bag,tick,null,null,inventoryRevision,null,result,terrain,null,retired);
    }

    /** Read a bounded identifier from the current message.
     * @param in field in a bounded play message
     * @return validated object key or label
     * @throws IOException for empty or oversized values */
    private static String key(CodedInputStream in) throws IOException {
        var value=in.readStringRequireUtf8();
        if (value.isBlank() || value.length()>128) throw new IOException("Invalid object key");
        return value;
    }

    /** Decode exactly one piece and its location.
     * @param amounts private lot contents
     * @param bytes one permitted item
     * @param types instance type projection
     * @param ground loose items only
     * @throws IOException on invalid fields
     */
    private static void item(byte[] bytes,Map<String,String> types,Map<String,Point> ground,
                             Map<String,Integer> amounts) throws IOException {
        if (types.size()>=Pieces.LIMIT) throw new IOException("Too many pieces");
        var in=CodedInputStream.newInstance(bytes);
        String id="",type="";
        double x=0,y=0;
        int seen=0,units=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field=tag>>>3;
            if (field<=5) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate item field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> id=key(in);
                case 18 -> type=key(in);
                case 40 -> units=in.readUInt32();
                case 25 -> x=in.readDouble();
                case 33 -> y=in.readDouble();
                default -> {
                    if (field<=5 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid item field");
                }
            }
        }
        if (seen==38) {
            if (units<1 || units>200) throw new IOException("Invalid stack");
            amounts.put(id,units);
        }
        if (id.isEmpty() || types.put(id,type)!=null || (seen!=6 && seen!=30 && seen!=38)) throw new IOException("Invalid item");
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
        long reference=0,observation=0;
        int attitude=0;
        double[] values = new double[9];
        int seen=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field = tag >>> 3;
            if (field<=8 || field>=10 && field<=12) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate actor field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> name=key(in);
                case 96 -> observation=in.readUInt64();
                case 80 -> reference=in.readUInt64();
                case 88 -> attitude=in.readSInt32();
                case 74 -> {
                    if (equipment.size()>=32 || !equipment.add(key(in))) throw new IOException("Invalid equipment");
                }
                case 42 -> action = key(in);
                case 17,25,33,49,57,65 -> {
                    values[field]=in.readDouble();
                    if (!Double.isFinite(values[field])) throw new IOException("Invalid actor value");
                }
                default -> {
                    if (field<=12 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid actor field");
                }
            }
        }
        if (name.isBlank() || action.isBlank() || values[6]<0 || reference<0 || observation<0
                || (seen&4096)!=0 && (reference!=0 || observation==0)
                || (seen&384)!=0 && ((seen&384)!=384 || reference!=0 || observation!=0))
            throw new IOException("Invalid observation");
        return new Actor(name,values[2],values[3],values[4],action,values[6],equipment,
                (seen&384)==0 ? null : new Point(values[7],values[8]),reference,attitude,observation==0?reference:observation);
    }
}
