package org.jadv.protocol;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Character command or authorised list, carried in field 16 of Account.
 * @param name requested public name
 * @param race requested race
 * @param selected requested or currently bound character, null before selection
 * @param heroes account-scoped characters
 * @param level server-selected account level or empty on requests
 * @param races visible server catalogue
 * @param vocation class choice
 * @param limit roster capacity
 */
public record Roster(String name, String race, UUID selected, List<Hero> heroes, List<Race> races,String level,String vocation,int limit) {
    /** @param name public name
     * @param race available race
     * @param selected character id
     * @param heroes authorised list
     * @param races catalogue
     * @param level current world */
    public Roster(String name,String race,UUID selected,List<Hero> heroes,List<Race> races,String level) {
        this(name,race,selected,heroes,races,level,"",5);
    }

    /** @param choice stable class key
     * @return command with explicit permanent selection */
    public Roster choose(String choice) { return new Roster(name,race,selected,heroes,races,level,choice,limit); }

    /** No character fields on legacy messages. */
    public static final Roster EMPTY = new Roster("","",null,List.of(),List.of(),"");

    /** Snapshot list values before sending them to another thread. */
    public Roster {
        heroes = List.copyOf(heroes);
        races = List.copyOf(races);
    }

    /**
     * @param name public name for creation
     * @param race catalogue key for creation
     * @param id selected character or null
     * @return command without authority fields
     */
    public static Roster command(String name,String race,UUID id) {
        return new Roster(name,race,id,List.of(),List.of(),"");
    }

    /**
     * @return bounded nested message
     * @throws IOException on an encoding failure
     */
    byte[] encode() throws IOException {
        var buffer = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(buffer);
        if (!vocation.isEmpty()) out.writeString(7,vocation);
        if (limit!=5 || !races.isEmpty() || !heroes.isEmpty()) out.writeUInt32(8,limit);
        if (!name.isEmpty()) out.writeString(1,name);
        if (!level.isEmpty()) out.writeString(6,level);
        if (!race.isEmpty()) out.writeString(2,race);
        if (selected!=null) out.writeString(3,selected.toString());
        for (var hero : heroes) {
            var bytes = new ByteArrayOutputStream();
            var item = CodedOutputStream.newInstance(bytes);
            item.writeString(1,hero.id().toString());
            item.writeString(2,hero.name());
            item.writeString(3,hero.race());
            if (!hero.vocation().isEmpty()) item.writeString(4,hero.vocation());
            item.flush();
            out.writeByteArray(4,bytes.toByteArray());
        }
        for (var type : races) {
            var bytes = new ByteArrayOutputStream();
            var item = CodedOutputStream.newInstance(bytes);
            item.writeString(1,type.id());
            item.writeString(2,type.label());
            item.writeString(3,type.description());
            item.writeUInt32(4,type.heightCm());
            item.writeUInt32(5,type.radiusCm());
            item.writeUInt32(6,type.vision());
            item.writeUInt32(7,type.visibility());
            item.writeString(8,type.model());
            item.writeBool(9,type.playable());
            item.flush();
            out.writeByteArray(5,bytes.toByteArray());
        }
        out.flush();
        return buffer.toByteArray();
    }

    /**
     * @param bytes input bounded by the outer envelope
     * @return decoded command or list
     * @throws IOException for invalid fields
     */
    static Roster decode(byte[] bytes) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        var heroes = new ArrayList<Hero>();
        var races = new ArrayList<Race>();
        String name="", race="",level="",vocation="";
        int limit=5;
        UUID selected = null;
        int seen=0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field = tag >>> 3;
            if ((field<=3 || field>=6 && field<=8) && (seen & (1<<field))!=0) throw new IOException("Duplicate roster field");
            if (field<=3 || field>=6 && field<=8) seen |= 1<<field;
            switch (tag) {
                case 10 -> name = in.readStringRequireUtf8();
                case 18 -> race = in.readStringRequireUtf8();
                case 58 -> vocation=in.readStringRequireUtf8();
                case 64 -> limit=in.readUInt32();
                case 50 -> level=in.readStringRequireUtf8();
                case 26 -> selected = uuid(in.readStringRequireUtf8());
                case 34 -> {
                    var item = values(in.readByteArray(),false);
                    heroes.add(new Hero(uuid(item[1]),item[2],item[3],item[4]));
                }
                case 42 -> {
                    var item = values(in.readByteArray(),true);
                    races.add(new Race(item[1],item[2],item[3],Integer.parseInt(item[4]),Integer.parseInt(item[5]),
                            Integer.parseInt(item[6]),Integer.parseInt(item[7]),item[8],"1".equals(item[9])));
                }
                default -> {
                    if (field<=8 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid roster field");
                }
            }
        }
        return new Roster(name,race,selected,heroes,races,level,vocation,limit);
    }

    /**
     * @param bytes bounded character or race
     * @param race whether to decode the extended catalogue fields
     * @return scalar fields by their schema number
     * @throws IOException on invalid input
     */
    private static String[] values(byte[] bytes,boolean race) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        String[] result = {null,"","","",race?"0":"","0","0","0","","0"};
        int seen=0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field = tag >>> 3;
            if (field>(race?9:4)) {
                if ((tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid catalogue field");
                continue;
            }
            if ((seen & (1<<field))!=0) throw new IOException("Duplicate catalogue field");
            seen |= 1<<field;
            boolean text = field<=3 || !race || field==8;
            if ((tag&7)!=(text?2:0)) throw new IOException("Invalid wire type");
            result[field]=text?in.readStringRequireUtf8():field==9?(in.readBool()?"1":"0"):Integer.toString(in.readUInt32());
        }
        return result;
    }

    /**
     * @param text canonical wire ID
     * @return validated UUID
     * @throws IOException on malformed identifiers
     */
    private static UUID uuid(String text) throws IOException {
        try {
            var id = UUID.fromString(text);
            if (id.toString().equals(text)) return id;
        } catch (IllegalArgumentException invalid) { /* Generic protocol error below. */ }
        throw new IOException("Invalid character UUID");
    }
}
