package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.MessageLite;
import com.google.protobuf.WireFormat;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

/** Length-delimited messages in a single recipient-owned array. Visit the same
 * ordered fields first to count them, then to emit them. Only nested lengths
 * survive the counting pass. Nothing is retained between calls. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class Protobuf {
    /** One stable sequence of fields for both passes. */
    @FunctionalInterface
    public interface Fields {
        /** Traverse the selected fields.
         * @param out length counter or exact destination
         * @throws IOException on encoder failure */
        void write(Protobuf out) throws IOException;
    }

    /** Sum during measurement, final byte count during emission. */
    private int size;
    /** Lengths of embedded messages in traversal order. */
    private int[] lengths;
    /** Next embedded message index. */
    private int cursor;
    /** Absent while counting. */
    private CodedOutputStream output;

    /** Encode an immutable snapshot. No partial result escapes on failure.
     * @param fields selected fields in wire order
     * @return one fresh array with no trailing capacity
     * @throws IllegalArgumentException on excessive size
     * @throws IllegalStateException on inconsistent passes
     * @throws UncheckedIOException on in-memory encoder failure */
    public static byte[] encode(Fields fields) {
        try {
            var message=new Protobuf();
            fields.write(message);
            int count=message.cursor;
            message.cursor=0;
            var bytes=new byte[message.size];
            message.output=CodedOutputStream.newInstance(bytes);
            fields.write(message);
            if (message.cursor!=count) throw new IllegalStateException("Changed message count");
            message.output.checkNoSpaceLeft();
            return bytes;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Charge the wire budget before allocating the output array.
     * @param bytes additional encoded length
     * @throws IllegalArgumentException on overflow */
    private void add(int bytes) {
        if (bytes<0 || bytes>Wire.LIMIT-size) throw new IllegalArgumentException("Nachricht zu groß.");
        size+=bytes;
    }

    /** Write an embedded message without a temporary stream or byte array.
     * @param field field number
     * @param fields nested fields
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded
     * @throws IllegalStateException if the nested length changed */
    public void nested(int field,Fields fields) throws IOException {
        int index=cursor++;
        if (output==null) {
            // Every embedded message consumes at least a tag and a length byte.
            if (index>=Wire.LIMIT/2) throw new IllegalArgumentException("Nachricht zu groß.");
            if (lengths==null) lengths=new int[4];
            if (index==lengths.length) lengths=Arrays.copyOf(lengths,index*2);
            int before=size;
            fields.write(this);
            int length=size-before;
            lengths[index]=length;
            add(CodedOutputStream.computeTagSize(field)+CodedOutputStream.computeUInt32SizeNoTag(length));
        } else {
            if (lengths==null || index>=lengths.length) throw new IllegalStateException("Unexpected message");
            int length=lengths[index];
            output.writeTag(field,WireFormat.WIRETYPE_LENGTH_DELIMITED);
            output.writeUInt32NoTag(length);
            int before=output.getTotalBytesWritten();
            fields.write(this);
            if (output.getTotalBytesWritten()-before!=length) throw new IllegalStateException("Changed message length");
        }
    }

    /** Measure or write an unsigned 64-bit integer.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    public void writeUInt64(int field,long value) throws IOException {
        if (output==null) add(CodedOutputStream.computeUInt64Size(field,value));
        else output.writeUInt64(field,value);
    }

    /** Measure or write an unsigned 32-bit integer.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    public void writeUInt32(int field,int value) throws IOException {
        if (output==null) add(CodedOutputStream.computeUInt32Size(field,value));
        else output.writeUInt32(field,value);
    }

    /** Measure or write a zigzag-encoded signed integer.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    void writeSInt32(int field,int value) throws IOException {
        if (output==null) add(CodedOutputStream.computeSInt32Size(field,value));
        else output.writeSInt32(field,value);
    }

    /** Measure or write a boolean.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    void writeBool(int field,boolean value) throws IOException {
        if (output==null) add(CodedOutputStream.computeBoolSize(field,value));
        else output.writeBool(field,value);
    }

    /** Measure or write a double.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    public void writeDouble(int field,double value) throws IOException {
        if (output==null) add(CodedOutputStream.computeDoubleSize(field,value));
        else output.writeDouble(field,value);
    }

    /** Measure or write UTF-8 text.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    public void writeString(int field,String value) throws IOException {
        if (output==null) add(CodedOutputStream.computeStringSize(field,value));
        else output.writeString(field,value);
    }

    /** Measure or write an immutable byte sequence.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    void writeBytes(int field,ByteString value) throws IOException {
        if (output==null) add(CodedOutputStream.computeBytesSize(field,value));
        else output.writeBytes(field,value);
    }

    /** Measure or write a library message.
     * @param field field number
     * @param value field value
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException if the envelope limit is exceeded */
    void writeMessage(int field,MessageLite value) throws IOException {
        if (output==null) add(CodedOutputStream.computeMessageSize(field,value));
        else output.writeMessage(field,value);
    }
}
