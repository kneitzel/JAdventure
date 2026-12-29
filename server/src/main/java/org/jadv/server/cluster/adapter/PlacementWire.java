package org.jadv.server.cluster.adapter;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.jadv.server.cluster.Placement;
import org.jadv.server.cluster.Registry;
import org.jadv.server.config.NodeSettings;

/** Canonical version-one internal Protobuf envelope, independent of the public client protocol. */
public final class PlacementWire {
    /** Adapters only. */
    private PlacementWire() {}
    /** Payload ceiling in each direction. */
    static final int LIMIT=1024;
    /** Internal contract version. */
    private static final int VERSION=1;

    /** Encode a request or its correlated decision.
     * @param request complete placement input
     * @param decision null for command, otherwise the saved result
     * @return canonical Protobuf
     * @throws IOException on encoding failure */
    public static byte[] encode(Placement.Request request,Boolean decision) throws IOException {
        var bytes=new ByteArrayOutputStream();
        var out=CodedOutputStream.newInstance(bytes);
        out.writeUInt32(1,VERSION);
        out.writeString(2,request.operation().toString());
        out.writeUInt64(3,request.until());
        owner(out,4,request.sender());
        owner(out,10,request.target());
        if (decision!=null) out.writeBool(16,decision);
        out.flush();
        return bytes.toByteArray();
    }

    /** Encode one fixed-width sequence of ownership fields.
     * @param out pending message
     * @param start first field
     * @param owner complete identity
     * @throws IOException on encoding failure */
    private static void owner(CodedOutputStream out,int start,Registry.Owner owner) throws IOException {
        out.writeString(start,owner.instance().toString());
        out.writeString(start+1,owner.server().toString());
        out.writeString(start+2,owner.boot().toString());
        out.writeString(start+3,owner.activation().toString());
        out.writeUInt64(start+4,owner.term());
        out.writeUInt64(start+5,owner.revision());
    }

    /** Decode a command, rejecting unknown versions, reordered tags, duplicates and extra fields.
     * @param bytes bounded input
     * @return strictly validated request
     * @throws IOException on invalid input */
    public static Placement.Request decode(byte[] bytes) throws IOException {
        if (bytes.length>LIMIT) throw invalid();
        var in=CodedInputStream.newInstance(bytes);
        try {
            if (number(in)!=VERSION) throw invalid();
            var request=new Placement.Request(id(in),number(in),owner(in),owner(in));
            if (!java.util.Arrays.equals(bytes,encode(request,null))) throw invalid();
            return request;
        } catch (IllegalArgumentException malformed) { throw invalid(); }
    }

    /** Require the response to echo the exact operation, deadline and both identities.
     * @param request sent command
     * @param reply complete reply
     * @return authenticated decision
     * @throws IOException on mismatch */
    public static boolean result(Placement.Request request,byte[] reply) throws IOException {
        if (java.util.Arrays.equals(reply,encode(request,true))) return true;
        if (java.util.Arrays.equals(reply,encode(request,false))) return false;
        throw invalid();
    }

    /** Decode an identity. Its tags are checked by canonical comparison before dispatch.
     * @param in message
     * @return owner
     * @throws IOException on truncated input */
    private static Registry.Owner owner(CodedInputStream in) throws IOException {
        return new Registry.Owner(id(in),id(in),id(in),id(in),number(in),number(in));
    }

    /** Decode a UUID.
     * @param in input
     * @return canonical identity
     * @throws IOException on invalid bytes */
    private static UUID id(CodedInputStream in) throws IOException {
        in.readTag();
        return NodeSettings.uuid(in.readStringRequireUtf8());
    }

    /** Decode a numeric value.
     * @param in input
     * @return unsigned field
     * @throws IOException on malformed data */
    private static long number(CodedInputStream in) throws IOException {
        in.readTag();
        return in.readUInt64();
    }

    /** Reject invalid input without reflecting payloads.
     * @return safe diagnostic */
    private static IOException invalid() { return new IOException("Interne Protokollversion oder Nachricht prüfen."); }
}
