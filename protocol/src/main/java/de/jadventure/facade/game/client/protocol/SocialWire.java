package de.jadventure.facade.game.client.protocol;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;

import java.util.List;

/**
 * Build and read the generated account social envelope using exact field kinds.
 *
 * <p>Use the generated protobuf {@link Struct} for the {@link #OPERATION} payload.
 * The helpers populate text, flags and structured lists. When reading a field,
 * {@link #text(Struct, String, int)} distinguishes absent text from an invalid
 * kind or length, and never coerces another protobuf value into a string.
 * Business rules such as invitation scope and channel access belong to the server.</p>
 */
public final class SocialWire {
    /** Account operation identified independently from play and editor messages. */
    public static final String OPERATION = "social";

    /** The wire helpers own no mutable protocol state. */
    private SocialWire() {
    }

    /**
     * Obtain a bounded string without coercing booleans, objects or numbers.
     * @param message generated special payload
     * @param field expected field name
     * @param max maximal UTF-16 length before domain validation
     * @return supplied text or empty if absent
     * @throws IllegalArgumentException if the supplied kind or length is invalid
     */
    public static String text(Struct message, String field, int max) {
        var value = message.getFieldsMap().get(field);
        if (value == null) {
            return "";
        }
        if (value.getKindCase() != Value.KindCase.STRING_VALUE || value.getStringValue().length() > max) {
            throw new IllegalArgumentException("SOCIAL_DENIED");
        }
        return value.getStringValue();
    }

    /**
     * Set a string field on a generated social payload.
     * @param message target payload
     * @param field field name
     * @param text supplied value
     * @return the same builder
     */
    public static Struct.Builder text(Struct.Builder message, String field, String text) {
        return message.putFields(field, Value.newBuilder().setStringValue(text).build());
    }

    /**
     * Set a boolean field on a generated social payload.
     * @param message target payload
     * @param field field name
     * @param value supplied flag
     * @return the same builder
     */
    public static Struct.Builder flag(Struct.Builder message, String field, boolean value) {
        return message.putFields(field, Value.newBuilder().setBoolValue(value).build());
    }

    /**
     * Set a generated list of structured rows in the response.
     * @param message target payload
     * @param field field name
     * @param rows authorized rows
     * @return the same builder
     */
    public static Struct.Builder rows(Struct.Builder message, String field, List<Struct> rows) {
        var list = ListValue.newBuilder();
        rows.forEach(row -> list.addValues(Value.newBuilder().setStructValue(row)));
        return message.putFields(field, Value.newBuilder().setListValue(list).build());
    }

    /**
     * Set a string as one list value, such as a private ignore-list entry.
     * @param text authorized list member
     * @return generated string value
     */
    public static Value string(String text) {
        return Value.newBuilder().setStringValue(text).build();
    }
}
