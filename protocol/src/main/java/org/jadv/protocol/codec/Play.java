package org.jadv.protocol.codec;

import com.google.protobuf.CodedInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;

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
 * @param returnEnabled whether this visitor can request a private return
 * @param questGuides current independent map hints for this personal visit
 */
public record Play(Command intention, Frame frame,long sequence,long base,List<String> removed,
                   boolean items,boolean bag,long tick,Point camera,Patch patch,
                   Long inventoryRevision,String query,InventoryResult result,TerrainDelta terrain,Recall recall,List<String> retired,boolean returnEnabled,
                   List<QuestGuide> questGuides) {
    /** Keep pending removals immutable across a staged transmission. */
    public Play {
        removed=List.copyOf(removed);
        retired=List.copyOf(retired);
        questGuides=List.copyOf(questGuides);
        if (questGuides.size()>QuestGuide.LIMIT || frame==null && !questGuides.isEmpty())
            throw new IllegalArgumentException("Invalid personal quest guidance");
    }

    /** Preserve the established game projection without map guidance. */
    public Play(Command intention,Frame frame,long sequence,long base,List<String> removed,boolean items,boolean bag,long tick,
                Point camera,Patch patch,Long inventoryRevision,String query,InventoryResult result,TerrainDelta terrain,
                Recall recall,List<String> retired,boolean returnEnabled) {
        this(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,inventoryRevision,query,result,terrain,recall,
                retired,returnEnabled,List.of());
    }

    /** @param guides this recipient's complete current quest guidance, empty to withdraw previous hints
     * @return the same play release with current map hints */
    public Play guiding(List<QuestGuide> guides) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,inventoryRevision,query,result,
                terrain,recall,retired,returnEnabled,guides);
    }

    /** Backward-compatible construction before a private return is available.
     * @param intention game input
     * @param frame authorized projection
     * @param sequence issued view cursor
     * @param base acknowledged view
     * @param removed withdrawn observer keys
     * @param items item change flag
     * @param bag inventory change flag
     * @param tick animation time
     * @param camera optional client viewport
     * @param patch reconstructed local terrain
     * @param inventoryRevision inventory cursor
     * @param query requested receipt
     * @param result historical result
     * @param terrain ordered terrain changes
     * @param recall independent terrain history request
     * @param retired withdrawn pieces */
    public Play(Command intention,Frame frame,long sequence,long base,List<String> removed,boolean items,boolean bag,long tick,
                Point camera,Patch patch,Long inventoryRevision,String query,InventoryResult result,TerrainDelta terrain,
                Recall recall,List<String> retired) {
        this(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,inventoryRevision,query,result,terrain,recall,retired,false);
    }

    /** @param available confirmed option for this visit
     * @return the same projection with its independently authorized return option */
    public Play returnEnabled(boolean available) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,inventoryRevision,query,result,
                terrain,recall,retired,available,questGuides);
    }

    /** @param version optional revision
     * @param key optional query
     * @param receipt optional result
     * @return enriched input or projection */
    public Play inventory(Long version, String key, InventoryResult receipt) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,version,key,receipt,terrain,recall,retired,returnEnabled,questGuides);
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
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,centre,patch,inventoryRevision,query,result,terrain,recall,retired,returnEnabled,questGuides);
    }

    /**
     * @param complete reconstructed projection
     * @param current reconstructed display
     * @return client result with wire sequence metadata
     */
    public Play merged(Frame complete,Patch current) {
        return new Play(null,complete,sequence,base,removed,items,bag,tick,null,current,inventoryRevision,null,result,terrain,null,retired,returnEnabled,questGuides);
    }

    /** Request personal history without granting access to changes in the world.
     * @param selection absent device memory
     * @return augmented request */
    public Play exploring(Recall selection) {
        return new Play(intention,frame,sequence,base,removed,items,bag,tick,camera,patch,
                inventoryRevision,query,result,terrain,selection,retired,returnEnabled,questGuides);
    }

    /** Encode the standalone message with its negotiated size bound.
     * @return exact payload
     * @throws IllegalArgumentException on excessive size
     * @throws java.io.UncheckedIOException on encoder failure */
    public byte[] encode() { return Protobuf.encode(this::write); }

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
            if (returnEnabled) out.writeBool(28,true);
            for (var guide:questGuides) out.nested(29,guide::write);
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
                        var grade=frame.groundGrades().get(entry.getKey());
                        if (grade!=null) value.writeUInt32(6,grade.number());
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
        if (actor.form()!=null) out.writeString(13, actor.form().key());
        if (!actor.vocation().isEmpty()) out.writeString(14, actor.vocation());
        if (actor.animal()!=null) out.writeString(actor.reference()==0?19:17,actor.animal().key());
        if (actor.inspection()!=null) out.nested(18, detail -> {
            detail.writeUInt32(1,actor.inspection().level());
            detail.writeUInt32(2,actor.inspection().lifePercent());
            if (actor.inspection().attackable()) detail.writeUInt32(3,1);
        });
        if (actor.correctionEpoch()!=0) out.writeUInt64(20,actor.correctionEpoch());
        if (actor.recovery()!=null) out.nested(21,recovery->recovery.writeUInt32(1,actor.recovery().lifePercent()));
        if (actor.serviceRole()!=null) out.writeUInt32(22,switch (actor.serviceRole()) {
            case COOK -> 1;
            case MERCHANT -> 2;
        });
        if (actor.questSupplier()) out.writeBool(24,true);
        if (actor.questHint()!=null) out.writeUInt32(23,switch (actor.questHint()) {
            case OFFER -> 1;
            case ACTIVE -> 2;
            case READY -> 3;
        });
        for (var entry : actor.slots().entrySet()) out.nested(15, slot -> {
            slot.writeString(1, entry.getKey());
            slot.writeString(2, entry.getValue());
        });
        for (var entry : actor.gearGrades().entrySet()) out.nested(16, grade -> {
            grade.writeString(1, entry.getKey());
            grade.writeUInt32(2, entry.getValue().number());
        });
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
    public static Play decode(byte[] bytes,boolean response) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String action="", id="", item="", gait="", notice="", reply="";
        double x=0, y=0;
        long revision=0,sequence=0,base=0,tick=0;
        var removed=new ArrayList<String>();
        var retired=new ArrayList<String>();
        var questGuides=new ArrayList<QuestGuide>();
        var amounts=new LinkedHashMap<String,Integer>();
        var groundGrades=new LinkedHashMap<String,ItemGrade>();
        boolean items=false,bag=false,returnEnabled=false;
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
            if (field<=9 || field==13 || field==14 || field>=16 && field<=26 || field==28) {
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
                case 224 -> {
                    if (!response) throw new IOException("Client return option");
                    returnEnabled=in.readBool();
                }
                case 234 -> {
                    if (!response || questGuides.size()>=QuestGuide.LIMIT) throw new IOException("Invalid personal quest guidance");
                    questGuides.add(QuestGuide.read(in.readByteArray()));
                }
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
                case 90 -> item(in.readByteArray(),types,ground,amounts,groundGrades);
                case 98 -> {
                    if (inventory.size() >= 256 || !inventory.add(key(in)))
                        throw new IOException("Invalid inventory");
                }
                case 82 -> {
                    if (actors.size()>=Pieces.ACTORS) throw new IOException("Too many actors");
                    actors.add(actor(in.readByteArray()));
                }
                default -> {
                    if (field<=29 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid play field");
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
        return new Play(null,new Frame(revision,actors,ground,types,inventory,gait,notice,reply,amounts,groundGrades),
                sequence,base,removed,items,bag,tick,null,null,inventoryRevision,null,result,terrain,null,retired,returnEnabled,questGuides);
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
     * @param grades grades for identified loose items only
     * @throws IOException on invalid fields
     */
    private static void item(byte[] bytes,Map<String,String> types,Map<String,Point> ground,
                             Map<String,Integer> amounts,Map<String,ItemGrade> grades) throws IOException {
        if (types.size()>=Pieces.LIMIT) throw new IOException("Too many pieces");
        var in=CodedInputStream.newInstance(bytes);
        String id="",type="";
        double x=0,y=0;
        int seen=0,units=0;
        long gradeNumber=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field=tag>>>3;
            if (field<=6) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate item field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> id=key(in);
                case 18 -> type=key(in);
                case 40 -> units=in.readUInt32();
                case 48 -> gradeNumber=in.readUInt64();
                case 25 -> x=in.readDouble();
                case 33 -> y=in.readDouble();
                default -> {
                    if (field<=6 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid item field");
                }
            }
        }
        boolean graded=(seen & 1<<6)!=0;
        int location=seen & ~(1<<6);
        if (id.isEmpty() || types.put(id,type)!=null || (location!=6 && location!=30 && location!=38))
            throw new IOException("Invalid item");
        if (graded) {
            var grade=gradeNumber<1 || gradeNumber>Integer.MAX_VALUE?null:ItemGrade.listed((int)gradeNumber);
            if (grade==null || location!=30 || !ItemOrder.canonical(id))
                throw new IOException("Invalid ground grade");
            grades.put(id,grade);
        }
        if (location==38) {
            if (units<1 || units>200) throw new IOException("Invalid stack");
            amounts.put(id,units);
        }
        if (location==30) {
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IOException("Invalid item position");
            ground.put(id,new Point(x,y));
        }
    }

    /** Verify an equipment slot independently of field arrival order.
     * @param bytes one slot entry
     * @param slots accumulated visually released slots
     * @throws IOException for an unknown or duplicate slot or missing item reference
     */
    private static void equipmentSlot(byte[] bytes, Map<String, String> slots) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String slot = null, item = null;
        for (int tag; (tag = Lengths.tag(in, bytes)) != 0;) {
            if (tag == 10 && slot == null) slot = key(in);
            else if (tag == 18 && item == null) item = key(in);
            else throw new IOException("Invalid equipment slot");
        }
        if (slot == null || !Actor.VISUAL_SLOTS.contains(slot) || item == null || slots.putIfAbsent(slot, item) != null) {
            throw new IOException("Invalid equipment slot");
        }
    }

    /** Check the bounded equipment-grade entry using the same stable list as ground items.
     * @param bytes one grade entry
     * @param grades current permitted grades
     * @throws IOException for malformed or duplicate entries
     */
    private static void equippedGrade(byte[] bytes, Map<String, ItemGrade> grades) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String item = null;
        ItemGrade grade = null;
        for (int tag; (tag = Lengths.tag(in, bytes)) != 0;) {
            if (tag == 10 && item == null) item = key(in);
            else if (tag == 16 && grade == null) {
                grade = ItemGrade.listed(in.readUInt32());
                if (grade == null) throw new IOException("Invalid equipment grade");
            } else throw new IOException("Invalid equipment grade");
        }
        if (item == null || grade == null || grades.size() >= 32 || grades.putIfAbsent(item, grade) != null) {
            throw new IOException("Invalid equipment grade");
        }
    }

    /** Decode one bounded, personally granted actor detail set.
     * @param bytes one inspection entry
     * @return the complete display and permission details
     * @throws IOException for missing, repeated or out-of-range values */
    private static Actor.Inspection inspection(byte[] bytes) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        long level=0,life=-1,attackable=0;
        int seen=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field=tag>>>3;
            if (field<=3) {
                if ((seen&1<<field)!=0) throw new IOException("Duplicate actor inspection field");
                seen|=1<<field;
            }
            switch (tag) {
                case 8 -> level=in.readUInt64();
                case 16 -> life=in.readUInt64();
                case 24 -> {
                    attackable=in.readUInt64();
                    if (attackable!=0 && attackable!=1) throw new IOException("Invalid actor permission");
                }
                default -> {
                    if (field<=3 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid actor inspection field");
                }
            }
        }
        if (level<1 || level>Integer.MAX_VALUE || life<0 || life>100 || attackable==1 && life==0)
            throw new IOException("Invalid actor inspection");
        return new Actor.Inspection((int)level,(int)life,attackable==1);
    }

    /** @param bytes one personal recovery entry
     * @return the confirmed life percentage while returning
     * @throws IOException for missing, repeated or out-of-range values */
    private static Actor.Recovery recovery(byte[] bytes) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        long life=0;
        boolean seen=false;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            if (tag==8 && !seen) {
                life=in.readUInt64();
                seen=true;
            } else if (tag>>>3<=1 || (tag&7)==3 || !in.skipField(tag)) {
                throw new IOException("Invalid actor recovery field");
            }
        }
        if (life<1 || life>100) throw new IOException("Invalid actor recovery");
        return new Actor.Recovery((int)life);
    }

    /**
     * @param bytes one visible actor
     * @return snapshot with optional target
     * @throws IOException on malformed data
     */
    private static Actor actor(byte[] bytes) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String name="", action="";
        BodyForm form = null;
        AnimalAppearance animal = null;
        Actor.Inspection inspection = null;
        Actor.Recovery recovery = null;
        Actor.ServiceRole serviceRole = null;
        Actor.QuestHint questHint = null;
        boolean questSupplier=false;
        String vocation = "";
        var equipment=new HashSet<String>();
        var slots=new LinkedHashMap<String,String>();
        var gearGrades=new LinkedHashMap<String,ItemGrade>();
        long reference=0,observation=0,correction=0;
        int attitude=0;
        double[] values = new double[9];
        int seen=0;
        for (int tag; (tag=Lengths.tag(in,bytes))!=0;) {
            int field = tag >>> 3;
            if (field<=8 || field>=10 && field<=14 || field>=17 && field<=24) {
                if ((seen & 1<<field)!=0) throw new IOException("Duplicate actor field");
                seen |= 1<<field;
            }
            switch (tag) {
                case 10 -> name=key(in);
                case 96 -> observation=in.readUInt64();
                case 106 -> form=Roster.decodeForm(in.readStringRequireUtf8());
                case 114 -> {
                    try {
                        vocation = Vocation.require(in.readStringRequireUtf8()).key();
                    } catch (IllegalArgumentException error) {
                        throw new IOException("Unknown class appearance", error);
                    }
                }
                case 122 -> equipmentSlot(in.readByteArray(), slots);
                case 130 -> equippedGrade(in.readByteArray(), gearGrades);
                case 138,154 -> {
                    if (animal!=null) throw new IOException("Duplicate animal appearance");
                    animal=AnimalAppearance.find(key(in));
                    if (animal==null) throw new IOException("Unknown animal appearance");
                }
                case 146 -> inspection=inspection(in.readByteArray());
                case 160 -> correction=in.readUInt64();
                case 170 -> recovery=recovery(in.readByteArray());
                case 176 -> serviceRole=switch (in.readUInt32()) {
                    case 1 -> Actor.ServiceRole.COOK;
                    case 2 -> Actor.ServiceRole.MERCHANT;
                    default -> throw new IOException("Invalid actor service role");
                };
                case 184 -> questHint=switch (in.readUInt32()) {
                    case 1 -> Actor.QuestHint.OFFER;
                    case 2 -> Actor.QuestHint.ACTIVE;
                    case 3 -> Actor.QuestHint.READY;
                    default -> throw new IOException("Invalid actor quest hint");
                };
                case 192 -> questSupplier=in.readBool();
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
                    if (field<=24 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid actor field");
                }
            }
        }
        if (name.isBlank() || action.isBlank() || form==null && !vocation.isEmpty() || values[6]<0 || reference<0 || observation<0
                || (seen&1<<17)!=0 && reference==0 || (seen&1<<19)!=0 && (reference!=0 || observation==0)
                || (seen&4096)!=0 && (reference!=0 || observation==0)
                || (seen&384)!=0 && ((seen&384)!=384 || reference!=0 || observation!=0)
                || !equipment.containsAll(slots.values()) || !equipment.containsAll(gearGrades.keySet()))
            throw new IOException("Invalid observation");
        try {
            return new Actor(name,values[2],values[3],values[4],action,values[6],equipment,
                    (seen&384)==0 ? null : new Point(values[7],values[8]),reference,attitude,observation==0?reference:observation,
                    form,vocation,slots,gearGrades,animal,inspection,correction,recovery,serviceRole,questHint,questSupplier);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid observation",invalid);
        }
    }
}
