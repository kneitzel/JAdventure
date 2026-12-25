package org.jadv.protocol;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Small bounded codec for account.proto. One packet occupies exactly one WebSocket message.
 * @param request strictly increasing request number, echoed by the server
 * @param version negotiated protocol version
 * @param operation command or reply
 * @param login private account login
 * @param password current password
 * @param replacement replacement password
 * @param token resume credential
 * @param message public failure description
 * @param change password replacement required
 * @param wizard editor access
 * @param registration server registration policy
 * @param special special operation on a separate channel or null
 * @param play optional game intention or snapshot
 * @param roster character command or result
 */
public record AccountPacket(long request, int version, String operation, String login, String password,
                            String replacement, String token, String message, boolean change, boolean wizard,
                            boolean registration, Roster roster, Play play, com.google.protobuf.Struct special) {
    /** First binary protocol, independent of the legacy JSON version. */
    public static final int VERSION = 1;

    /**
     * @param id request number
     * @param op operation
     * @param login private account name
     * @param password supplied password
     * @param replacement new password
     * @param token credential on resume
     * @return request without server state
     */
    public static AccountPacket command(long id,String op,String login,String password,String replacement,String token) {
        return new AccountPacket(id,VERSION,op,login,password,replacement,token,"",false,false,false,Roster.EMPTY,null,null);
    }

    /**
     * @param data new roster fields
     * @return copy containing the roster
     */
    public AccountPacket withRoster(Roster data) {
        return new AccountPacket(request,version,operation,login,password,replacement,token,message,change,wizard,
                registration,data,play,null);
    }

    /** @param caller original caller's request number after an internal resync
     * @return the validated response associated with the caller */
    AccountPacket forRequest(long caller) {
        return new AccountPacket(caller,version,operation,login,password,replacement,token,message,change,wizard,
                registration,roster,play,special);
    }

    /**
     * @param data intention or recipient-specific frame
     * @return copy containing game fields
     */
    public AccountPacket withPlay(Play data) {
        return new AccountPacket(request,version,operation,login,password,replacement,token,message,change,wizard,
                registration,roster,data,null);
    }

    /**
     * @param body request or response body
     * @return separate dialogue, resource or privileged envelope without movement data
     */
    public AccountPacket special(com.google.protobuf.Struct body) {
        return new AccountPacket(request,version,operation,"","","","","",false,false,false,Roster.EMPTY,null,body);
    }

    /** @return Protobuf encoding without a separate length prefix */
    public byte[] encode() {
        var buffer = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(buffer);
        try {
            out.writeUInt64(1,request);
            out.writeUInt32(2,version);
            String[] fields = {operation,login,password,replacement,token,message};
            for (int i=0;i<fields.length;i++) if (!fields[i].isEmpty()) out.writeString(i+3,fields[i]);
            if (change) out.writeBool(9,true);
            if (wizard) out.writeBool(10,true);
            if (registration) out.writeBool(11,true);
            if (!Roster.EMPTY.equals(roster)) out.writeByteArray(16,roster.encode());
            if (play!=null) out.writeByteArray(17,play.encode());
            if (special!=null) out.writeByteArray(18,special.toByteArray());
            out.flush();
            return buffer.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /**
     * @param bytes bounded WebSocket payload
     * @return decoded packet with proto3 defaults
     * @throws IOException on invalid wire type, duplicate known field, malformed UTF-8 or excess size
     */
    public static AccountPacket decode(byte[] bytes) throws IOException {
        return decode(bytes,false);
    }

    /**
     * @param bytes framed message
     * @param response whether a larger server snapshot is allowed
     * @return parsed message
     * @throws IOException for malformed or oversized input
     */
    public static AccountPacket decode(byte[] bytes,boolean response) throws IOException {
        if (bytes.length > (response ? 262144 : 4096)) throw new IOException("Message too large");
        var in = CodedInputStream.newInstance(bytes);
        long id = 0;
        int version = 0;
        String[] fields = {"","","","","",""};
        boolean change = false, wizard = false, registration = false;
        Roster roster = Roster.EMPTY;
        Play play = null;
        com.google.protobuf.Struct special=null;
        int seen = 0;
        for (int tag; (tag=in.readTag())!=0;) {
            int field = tag >>> 3;
            if (field <= 11 || field==16 || field==17 || field==18) {
                int bit = 1 << field;
                if ((seen & bit)!=0) throw new IOException("Duplicate field");
                seen |= bit;
            }
            switch (tag) {
                case 8 -> id = in.readUInt64();
                case 16 -> version = in.readUInt32();
                case 26,34,42,50,58,66 -> fields[field-3] = in.readStringRequireUtf8();
                case 72 -> change = in.readBool();
                case 80 -> wizard = in.readBool();
                case 88 -> registration = in.readBool();
                case 146 -> special=com.google.protobuf.Struct.parseFrom(in.readByteArray());
                case 138 -> play = Play.decode(in.readByteArray(),response);
                case 130 -> roster = Roster.decode(in.readByteArray());
                default -> {
                    if (field<=11 || field==16 || field==17 || field==18 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid field");
                }
            }
        }
        return new AccountPacket(id,version,fields[0],fields[1],fields[2],fields[3],fields[4],fields[5],
                change,wizard,registration,roster,play,special);
    }

    @Override public String toString() { return "AccountPacket[request="+request+"]"; }
}
