package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * One version-three Transport. Unknown optional fields are skipped outside the reserved range.
 * @param kind unique payload type
 * @param visit connection-local stay
 * @param release permission generation within this stay
 * @param value sequence, transfer or heartbeat number
 * @param number byte count for start or zero-based part index
 * @param body embedded Account, Greeting or data block
 */
public record Wire(Kind kind,long visit,long release,long value,int number,ByteString body) {
    /** Largest complete binary WebSocket message including the envelope. */
    public static final int LIMIT=256*1024;
    /** Maximum data per part. */
    public static final int PART=32*1024;
    /** Preserved domain request limit plus bounded transport overhead. */
    public static final int INPUT=4160;
    /** Correlation, transfers, permission generations and sparse terrain and object changes are mandatory for both modes. */
    private static final int REQUIRED=1|2|4|16|32;
    /** Automatic updates with cumulative acknowledgement. */
    private static final int PUSH=8;

    /** Collect consecutive WebSocket fragments before interpreting any protobuf fields. */
    @lombok.NoArgsConstructor
    public static final class Fragments {
        /** One message, released at each boundary. */
        private byte[] data;
        /** Previous fragments in the current message. */
        private int size;

        /** Drop the incomplete message and its capacity on failure or disconnect. */
        public void clear() {
            data=null;
            size=0;
        }

        /** Append the next fragment on the ordered listener.
         * @param fragment bytes owned by the listener for this call
         * @param last true at the message boundary
         * @return one complete binary message or null
         * @throws IOException on overflow */
        public byte[] append(java.nio.ByteBuffer fragment,boolean last) throws IOException {
            int length=fragment.remaining();
            if (length>LIMIT-size) {
                clear();
                throw new IOException("Nachricht zu groß.");
            }
            int next=size+length;
            if (data==null) data=new byte[next];
            else if (next>data.length) {
                int capacity=last?next:Math.max(next,Math.min(LIMIT,2*data.length));
                data=Arrays.copyOf(data,capacity);
            }
            fragment.get(data,size,length);
            size=next;
            if (!last) return null;
            var bytes=size==data.length?data:Arrays.copyOf(data,size);
            clear();
            return bytes;
        }
    }

    /** Specific withdrawal causes. A lost view does not end an independent editor session. */
    @lombok.RequiredArgsConstructor
    public enum Loss {
        /** New visit. */ VISIT(0),
        /** Rebuild only the game view. */ VIEW(1),
        /** Terminal session loss. */ SESSION(2),
        /** Revoked or closed editor. */ EDITOR(3),
        /** Previous group membership has ended. */ GROUP(4),
        /** Concurrent editor and group revocation. */ BOTH(5),
        /** Automatic new visit with an independent roster response. */ RELOCATION(6);

        /** Stable value in the withdrawal field. */
        @lombok.Getter
        private final long code;

        /** Check a withdrawal before discarding data.
         * @param code wire value
         * @return affected streams
         * @throws IOException on an unknown reason */
        public static Loss from(long code) throws IOException {
            for (var loss:values()) if (loss.code==code) return loss;
            throw invalid();
        }

        /** @return whether the old visit is no longer controlling */
        public boolean travel() { return this==VISIT || this==RELOCATION; }

        /** Check whether the withdrawal applies to editor data.
         * @return true on editor closure, loss or travel */
        public boolean editor() { return this!=VIEW && this!=GROUP; }

        /** Check whether the withdrawal applies to group data.
         * @return true on group loss or travel */
        public boolean group() { return this!=VIEW && this!=EDITOR; }
    }

    /** Authority stamped on one message. Only a withdrawal can advance it.
     * @param visit current visit
     * @param release permission generation within this visit */
    public record Scope(long visit,long release) {
        /** Invalidate dependent output.
         * @param travel whether the actor entered or left a visit
         * @return the only valid successor for this transition */
        public Scope next(boolean travel) { return travel?new Scope(visit+1,1):new Scope(visit,release+1); }

        /** Compare an incoming message to this receiver.
         * @param other scope on the wire
         * @return true for obsolete data */
        public boolean supersedes(Scope other) {
            return other.visit<visit || visit==other.visit && other.release<release;
        }

        /** Stamp a complete envelope.
         * @param kind message discriminator
         * @param value sequence or transfer number
         * @param number size or index
         * @param body binary payload
         * @return message in this scope */
        public Wire message(Kind kind,long value,int number,ByteString body) {
            return new Wire(kind,visit,release,value,number,body);
        }

        /** Stamp one control.
         * @param kind message discriminator
         * @param value control value
         * @return message in this scope */
        public Wire control(Kind kind,long value) { return Wire.control(kind,visit,release,value); }
    }

    /** Identify the visit and generation.
     * @return authority named by this message */
    public Scope scope() { return new Scope(visit,release); }

    /** Payload tags in account.proto. */
    @lombok.RequiredArgsConstructor
    public enum Kind {
        /** Client greeting. */ HELLO(21),
        /** Server greeting. */ READY(22),
        /** One numbered command. */ REQUEST(23),
        /** Correlated reply. */ RESPONSE(24),
        /** Unsolicited private view. */ UPDATE(25),
        /** Highest applied view. */ APPLIED(26),
        /** Missing basis. */ REBUILD(27),
        /** Discard previous grants. */ WITHDRAW(28),
        /** Liveness challenge. */ PING(29),
        /** Echoed challenge. */ PONG(30),
        /** Declare a transfer. */ START(31),
        /** Next part. */ BLOCK(32),
        /** Publish the whole transfer. */ FINISH(33);

        /** Permanent field number, independent of declaration order. */
        private final int field;

        /** Resolve the declared protobuf tag.
         * @param field incoming field number
         * @return matching payload type
         * @throws IOException for reserved tags */
        static Kind resolve(int field) throws IOException {
            for (var candidate:values()) if (candidate.field==field) return candidate;
            throw invalid();
        }

        /** Select the scalar representation for control messages.
         * @return true for control messages with a single unsigned integer */
        boolean scalar() { return switch(this) {
            case APPLIED,REBUILD,WITHDRAW,PING,PONG,FINISH -> true;
            default -> false;
        }; }
    }

    /**
     * Create a scalar control for the current scope.
     * @param kind control message
     * @param visit stay number
     * @param release permission generation
     * @param value control value
     * @return control without a body
     */
    public static Wire control(Kind kind,long visit,long release,long value) {
        return new Wire(kind,visit,release,value,0,ByteString.EMPTY);
    }

    /**
     * Advertise the required and supported capabilities.
     * @param server true to acknowledge the selected features
     * @param push select automatic updates for this connection
     * @param registrations whether the server allows registration
     * @return credential-free greeting
     */
    public static Wire greeting(boolean server,boolean push,boolean registrations) {
        var data=Protobuf.encode(out->{
            out.writeUInt32(1,AccountPacket.VERSION);
            out.writeUInt32(2,REQUIRED|(push?PUSH:0));
            out.writeUInt32(3,REQUIRED|PUSH);
            if (server && registrations) out.writeBool(4,true);
        });
        return new Wire(server?Kind.READY:Kind.HELLO,0,0,0,0,ByteString.copyFrom(data));
    }

    /** Selected features.
     * @param push whether the connection will stream views
     * @param registrations advertised registration policy */
    public record Agreement(boolean push,boolean registrations) {}

    /** Read compatibility before accepting any account operation.
     * @return agreed behaviour
     * @throws IOException on malformed greeting or unsupported requirement */
    public Agreement agree() throws IOException {
        if (visit!=0 || release!=0 || kind!=Kind.HELLO && kind!=Kind.READY) throw invalid();
        var in=body.newCodedInput();
        int version=0,required=0,supported=0,seen=0;
        boolean registrations=false;
        for (int tag;(tag=Lengths.tag(in,body))!=0;) {
            seen=unique(seen,tag,4);
            switch (tag) {
                case 8 -> version=in.readUInt32();
                case 16 -> required=in.readUInt32();
                case 24 -> supported=in.readUInt32();
                case 32 -> registrations=in.readBool();
                default -> skip(in,tag,4);
            }
        }
        if (version!=AccountPacket.VERSION || (required&~(REQUIRED|PUSH))!=0
                || (required&REQUIRED)!=REQUIRED || (required&supported)!=required)
            throw new IOException("Protokollversion oder Pflichtfunktion nicht unterstützt.");
        return new Agreement((required&PUSH)!=0,registrations);
    }

    /** Check multipart declarations before sending and after parsing.
     * @param kind start or data message
     * @param number declared length or block index
     * @param body embedded data
     * @return whether the transfer falls within the negotiated limits */
    private static boolean valid(Kind kind,int number,ByteString body) {
        return kind==Kind.START ? number>PART && number<=LIMIT && body.isEmpty()
                : number>=0 && number<LIMIT/PART && !body.isEmpty() && body.size()<=PART;
    }

    /** Encode the selected payload and enforce all wire limits.
     * @return binary message including routing headers
     * @throws IllegalArgumentException on oversized output or invalid transfer declarations
     * @throws java.io.UncheckedIOException on encoder failure */
    public byte[] encode() {
        if (kind==Kind.START || kind==Kind.BLOCK) {
            if (value<0 || !valid(kind,number,body)) throw new IllegalArgumentException("Ungültige Übertragung.");
        } else if (body.size()>(kind==Kind.REQUEST?4096:PART)) throw new IllegalArgumentException("Nachricht zu groß.");
        var bytes=Protobuf.encode(out->{
            if (visit!=0) out.writeUInt64(19,visit);
            if (release!=0) out.writeUInt64(20,release);
            if (kind.scalar()) out.writeUInt64(kind.field,value);
            else if (kind==Kind.START || kind==Kind.BLOCK) out.nested(kind.field,nested->{
                nested.writeUInt64(1,value);
                nested.writeUInt32(2,number);
                if (kind==Kind.BLOCK) nested.writeBytes(3,body);
            });
            else out.writeBytes(kind.field,body);
        });
        if (kind==Kind.REQUEST && bytes.length>INPUT)
            throw new IllegalArgumentException("Nachricht zu groß.");
        return bytes;
    }

    /** Parse exactly one typed payload with optional routing information.
     * @param message one complete WebSocket message
     * @return validated transport envelope
     * @throws IOException on missing, duplicate, malformed or oversized fields */
    public static Wire decode(byte[] message) throws IOException {
        if (message.length>LIMIT) throw invalid();
        var in=CodedInputStream.newInstance(message);
        long visit=0,release=0,value=0;
        boolean visiting=false,granted=false;
        Kind kind=null;
        ByteString body=ByteString.EMPTY;
        for (int tag;(tag=Lengths.tag(in,message))!=0;) {
            int field=tag>>>3;
            if (tag==152 && !visiting) { visit=in.readUInt64(); visiting=true; }
            else if (tag==160 && !granted) { release=in.readUInt64(); granted=true; }
            else if (field>=21 && field<=33) {
                if (kind!=null) throw invalid();
                kind=Kind.resolve(field);
                if ((tag&7)!=(kind.scalar()?0:2)) throw invalid();
                if (kind.scalar()) value=in.readUInt64();
                else body=in.readBytes();
            } else skip(in,tag,33);
        }
        if (kind==null || visit<0 || release<0 || value<0) throw invalid();
        if (kind==Kind.START || kind==Kind.BLOCK) return transfer(kind,visit,release,body);
        if (body.size()>PART || kind==Kind.REQUEST && (body.size()>4096 || message.length>INPUT)) throw invalid();
        return new Wire(kind,visit,release,value,0,body);
    }

    /**
     * Read and bound the nested transfer fields.
     * @param kind transfer header or data
     * @param visit current visit
     * @param release current permission
     * @param body nested message
     * @return one validated transfer message
     * @throws IOException on malformed or out-of-range fields
     */
    private static Wire transfer(Kind kind,long visit,long release,ByteString body) throws IOException {
        var in=body.newCodedInput();
        long id=0;
        int seen=0,index=0;
        ByteString data=ByteString.EMPTY;
        for (int tag;(tag=Lengths.tag(in,body))!=0;) {
            seen=unique(seen,tag,3);
            switch (tag) {
                case 8 -> id=in.readUInt64();
                case 16 -> index=Lengths.number(in);
                case 26 -> data=in.readBytes();
                default -> skip(in,tag,3);
            }
        }
        if (id<0 || !valid(kind,index,data) || kind==Kind.START && (seen&8)!=0) throw invalid();
        return new Wire(kind,visit,release,id,index,data);
    }

    /** Reject duplicate known fields while preserving forward compatibility.
     * @param seen previous field mask
     * @param tag protobuf tag
     * @param maximum highest known field
     * @return updated mask
     * @throws IOException for a duplicate known field */
    private static int unique(int seen,int tag,int maximum) throws IOException {
        int field=tag>>>3;
        if (field>maximum) return seen;
        if ((seen&(1<<field))!=0) throw invalid();
        return seen|(1<<field);
    }

    /** Ignore only unknown optional fields with valid wire types.
     * @param in message
     * @param tag unrecognised tag
     * @param reserved highest reserved or known field
     * @throws IOException for malformed or reserved fields */
    private static void skip(CodedInputStream in,int tag,int reserved) throws IOException {
        if ((tag>>>3)<=reserved || (tag&7)==3 || !in.skipField(tag)) throw invalid();
    }

    /** Create a diagnostic without including the received payload.
     * @return safe diagnostic without sensitive data */
    private static IOException invalid() { return new IOException("Ungültige Transportnachricht."); }

    @Override public String toString() { return "Wire["+kind+"]"; }
}
