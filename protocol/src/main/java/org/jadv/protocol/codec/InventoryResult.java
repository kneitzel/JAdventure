package org.jadv.protocol.codec;

import com.google.protobuf.CodedInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A historical result for the controlling character only.
 * @param request original client key
 * @param action original play command or belongings verb
 * @param item source UUID or the gearApply request UUID
 * @param revision resulting inventory revision
 * @param at commit time in UTC milliseconds
 * @param message original feedback
 * @param owned carried UUIDs with equipment flags at commit, excluding bank and socket contents
 * @param amounts original stack quantities including equipped ammunition */
public record InventoryResult(String request, String action, String item, long revision,
                              long at, String message, Map<String,Boolean> owned, Map<String,Integer> amounts) {
    /** Check whether a direct play command produces a durable item receipt.
     * @param action wire action name
     * @return true for a supported item operation
     */
    public static boolean supports(String action) {
        return "take".equals(action) || "equip".equals(action) || "unequip".equals(action);
    }

    /** Identify belongings operations available through private receipt lookup.
     * @param action belongings verb
     * @return true for a management operation with a queryable receipt */
    public static boolean managed(String action) {
        return switch (action) {
            case "drop", "store", "fetch", "destroy", "move", "lock", "split", "merge", "gearApply" -> true;
            case null, default -> false;
        };
    }

    /** Create an individual item receipt without stack quantities.
     * @param request original client key
     * @param action accepted command
     * @param item source UUID or the gearApply request UUID
     * @param revision resulting inventory revision
     * @param at UTC milliseconds
     * @param message original feedback
     * @param owned individual pieces
     * @throws IllegalArgumentException on an invalid receipt */
    public InventoryResult(String request,String action,String item,long revision,long at,String message,
                           Map<String,Boolean> owned) {
        this(request,action,item,revision,at,message,owned,Map.of());
    }
    /** Check the bounded response, including the target.
     * @throws IllegalArgumentException on an invalid target, action, quantity or receipt size */
    public InventoryResult {
        owned = Map.copyOf(owned);
        amounts=Map.copyOf(amounts);
        for (var entry:amounts.entrySet())
            if (!owned.containsKey(entry.getKey()) || entry.getValue()<1 || entry.getValue()>200)
                throw new IllegalArgumentException("Ungültige Menge.");
        Boolean worn=owned.get(item);
        boolean valid=switch (action) {
            case "take" -> Boolean.FALSE.equals(worn) || worn==null && !amounts.isEmpty();
            case "equip" -> Boolean.TRUE.equals(worn);
            case "unequip", "fetch", "move" -> Boolean.FALSE.equals(worn);
            case "drop", "destroy", "store" -> worn==null;
            case "lock" -> worn!=null;
            case "split" -> Boolean.FALSE.equals(worn) && amounts.containsKey(item) && amounts.size()>=2;
            case "merge" -> (worn==null || Boolean.FALSE.equals(worn) && amounts.containsKey(item))
                    && amounts.entrySet().stream().anyMatch(entry->!item.equals(entry.getKey()) && entry.getValue()>1);
            case "gearApply" -> item.equals(request) && owned.containsValue(true);
            case null, default -> false;
        };
        if (request.isBlank() || request.length() > 120 || revision < 1 || at < 0 || !valid
                || !UUID.fromString(item).toString().equals(item)
                || owned.size() > 256 || message.length() > 256)
            throw new IllegalArgumentException("Ungültiger Beleg.");
        for (String id : owned.keySet())
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Ungültige UUID.");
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
        out.writeString(1, request);
        out.writeString(2, action);
        out.writeString(3, item);
        out.writeUInt64(4, revision);
        out.writeUInt64(5, at);
        out.writeString(6, message);
        for (var entry : owned.entrySet()) out.writeString(entry.getValue() ? 8 : 7, entry.getKey());
        for (var entry:amounts.entrySet()) {
            out.nested(9,value->{
                value.writeString(1,entry.getKey());
                value.writeUInt32(2,entry.getValue());
            });
        }
    }

    /** Decode one bounded receipt.
     * @param bytes bounded result
     * @return validated historical result
     * @throws IOException on ambiguous or malformed records */
    public static InventoryResult decode(byte[] bytes) throws IOException {
        var in = CodedInputStream.newInstance(bytes);
        int seen = 0;
        String request = "", action = "", item = "", message = "";
        long revision = 0, at = 0;
        var owned = new HashMap<String,Boolean>();
        var amounts=new HashMap<String,Integer>();
        for (int tag; (tag = Lengths.tag(in,bytes)) != 0;) {
            int field = tag >>> 3;
            if (field <= 6) {
                if ((seen & 1 << field) != 0) throw new IOException("Duplicate receipt field");
                seen |= 1 << field;
            }
            switch (tag) {
                case 10 -> request = in.readStringRequireUtf8();
                case 18 -> action = in.readStringRequireUtf8();
                case 26 -> item = in.readStringRequireUtf8();
                case 32 -> revision = in.readUInt64();
                case 40 -> at = in.readUInt64();
                case 50 -> message = in.readStringRequireUtf8();
                case 58, 66 -> {
                    if (owned.size() >= 256 || owned.put(in.readStringRequireUtf8(), field == 8) != null)
                        throw new IOException("Invalid inventory result");
                }
                case 74 -> {
                    var row=in.readByteArray();
                    var pair=CodedInputStream.newInstance(row);
                    String id=null;
                    Integer units=null;
                    for (int part;(part=Lengths.tag(pair,row))!=0;) {
                        if (part==10 && id==null) id=pair.readStringRequireUtf8();
                        else if (part==16 && units==null) units=pair.readUInt32();
                        else throw new IOException("Invalid material entry");
                    }
                    if (id==null || units==null || amounts.size()>=256 || amounts.put(id,units)!=null)
                        throw new IOException("Invalid quantity");
                }
                default -> {
                    if (field <= 9 || (tag & 7) == 3 || !in.skipField(tag)) throw new IOException("Invalid receipt");
                }
            }
        }
        try {
            return new InventoryResult(request, action, item, revision, at, message, owned, amounts);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid receipt", invalid);
        }
    }
}
