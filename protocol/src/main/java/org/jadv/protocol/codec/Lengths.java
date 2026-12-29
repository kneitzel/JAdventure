package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.Descriptors;
import com.google.protobuf.Struct;
import com.google.protobuf.WireFormat;
import java.io.IOException;
import java.util.function.IntUnaryOperator;

/** Check length prefixes before a protobuf reader can narrow them to 32 bits. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
final class Lengths {
    /** Read one tag in an array-backed message. Leave its value for the ordinary reader.
     * @param in message cursor
     * @param bytes same complete input
     * @return field tag or zero
     * @throws IOException on invalid tag or excessive length */
    static int tag(CodedInputStream in,byte[] bytes) throws IOException {
        int tag=in.readTag();
        if ((tag&7)==WireFormat.WIRETYPE_LENGTH_DELIMITED)
            check(in.getTotalBytesRead(),bytes.length,i->bytes[i]);
        return tag;
    }

    /** Read a tag without copying the immutable transport payload.
     * @param in payload cursor
     * @param bytes complete greeting or transfer declaration
     * @return field tag or zero
     * @throws IOException on invalid tag or excessive length */
    static int tag(CodedInputStream in,ByteString bytes) throws IOException {
        int tag=in.readTag();
        if ((tag&7)==WireFormat.WIRETYPE_LENGTH_DELIMITED)
            check(in.getTotalBytesRead(),bytes.size(),bytes::byteAt);
        return tag;
    }

    /** Every size up to 256 KiB fits in three seven-bit groups. Accept zero
     * extension while forbidding any discarded payload bits.
     * @param index group index starting at zero
     * @param value signed source byte
     * @throws IOException on an excessive length */
    private static void checkGroup(int index,int value) throws IOException {
        if (index>=3 && (value&127)!=0) throw new IOException("Excessive message length");
    }

    /** Verify that high groups contribute no bits. The normal reader still checks
     * the lower groups against the size of the enclosing message.
     * @param offset beginning of the length
     * @param end end of the enclosing input
     * @param data signed byte lookup
     * @throws IOException on truncated or overflowing length */
    private static void check(int offset,int end,IntUnaryOperator data) throws IOException {
        for (int i=0;i<10 && offset+i<end;i++) {
            int b=data.applyAsInt(offset+i);
            checkGroup(i,b);
            if (b>=0) return;
        }
        throw new IOException("Missing message length");
    }

    /** Read a bounded size or block number without discarding high bits.
     * @param in current position
     * @return declared value
     * @throws IOException on malformed or overflowing input */
    static int number(CodedInputStream in) throws IOException {
        int value=0;
        for (int i=0;i<10;i++) {
            int b=in.readRawByte();
            checkGroup(i,b);
            value|=(b&127)<<(7*i);
            if (b>=0) return value;
        }
        throw new IOException("Missing message length");
    }

    /** Validate lengths inside the generated structure, including map entries.
     * @param bytes embedded special reply or request
     * @return generated payload
     * @throws IOException on malformed fields or excessive nesting */
    static Struct structure(byte[] bytes) throws IOException {
        verify(CodedInputStream.newInstance(bytes),Struct.getDescriptor(),0);
        return Struct.parseFrom(bytes);
    }

    /** Follow only embedded message fields in the library schema.
     * @param in bounded input
     * @param type schema of the current level
     * @param depth levels below the outer structure
     * @throws IOException on invalid lengths, unsupported groups or excessive depth */
    private static void verify(CodedInputStream in,Descriptors.Descriptor type,int depth) throws IOException {
        if (depth>100) throw new IOException("Excessive structure depth");
        for (int tag;(tag=in.readTag())!=0;) {
            if ((tag&7)!=WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                if ((tag&7)==WireFormat.WIRETYPE_START_GROUP || !in.skipField(tag)) throw new IOException("Invalid structure");
                continue;
            }
            int size=number(in);
            var field=type.findFieldByNumber(tag>>>3);
            if (field!=null && field.getJavaType()==Descriptors.FieldDescriptor.JavaType.MESSAGE) {
                int limit=in.pushLimit(size);
                verify(in,field.getMessageType(),depth+1);
                in.popLimit(limit);
            } else in.skipRawBytes(size);
        }
    }
}
