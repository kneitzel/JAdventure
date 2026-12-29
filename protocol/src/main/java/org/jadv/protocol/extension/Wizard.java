package org.jadv.protocol.extension;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.util.List;

/** Typed access to the privileged protobuf extension. Reject missing or mistyped arguments. */
public final class Wizard {
    /** Select commands based on a previously displayed group revision.
     * @param action social verb
     * @return whether the client should echo its membership revision */
    public static boolean changesGroup(String action) {
        return switch (action) {
            case "invite","request","accept","decline","leave","suppress","allow","restrict","open",
                    "dissolve","delegate","remove","ignore","unignore" -> true;
            default -> false;
        };
    }

    /** Protocol helpers only. */
    private Wizard() {}

    /**
     * @param fields alternating property names and scalar values or lists of records
     * @return bounded message body for a single operation
     */
    public static Struct data(Object... fields) {
        var result=Struct.newBuilder();
        for (int i=0;i<fields.length;i+=2) {
            var value=Value.newBuilder();
            switch (fields[i+1]) {
                case String text -> value.setStringValue(text);
                case Number number -> value.setNumberValue(number.doubleValue());
                case Boolean flag -> value.setBoolValue(flag);
                case List<?> rows -> {
                    var list=ListValue.newBuilder();
                    for (Object row:rows) list.addValues(Value.newBuilder().setStructValue((Struct)row));
                    value.setListValue(list);
                }
                default -> throw new IllegalArgumentException("Unbekanntes Feld");
            }
            result.putFields((String)fields[i],value.build());
        }
        return result.build();
    }

    /**
     * @param record decoded fields
     * @param key required property
     * @param kind required wire type
     * @return validated wire value
     */
    private static Value get(Struct record,String key,Value.KindCase kind) {
        var value=record.getFieldsMap().get(key);
        if (value==null || value.getKindCase()!=kind) throw new IllegalArgumentException("Ungültiges Feld "+key);
        return value;
    }

    /**
     * @param record decoded fields
     * @param key required text property
     * @return value without coercion
     */
    public static String text(Struct record,String key) {
        return get(record,key,Value.KindCase.STRING_VALUE).getStringValue();
    }

    /**
     * @param record decoded fields
     * @param key required number
     * @return finite value
     */
    public static double number(Struct record,String key) {
        double n=get(record,key,Value.KindCase.NUMBER_VALUE).getNumberValue();
        if (!Double.isFinite(n)) throw new IllegalArgumentException("Ungültige Zahl");
        return n;
    }

    /**
     * @param record decoded fields
     * @param key required index
     * @return nonnegative exact index
     */
    public static int index(Struct record,String key) {
        double n=number(record,key);
        if (n<0 || (int)n!=n) throw new IllegalArgumentException("Ungültiger Index");
        return (int)n;
    }

    /**
     * @param record decoded fields
     * @param key collection property
     * @return detached records
     */
    public static List<Struct> rows(Struct record,String key) {
        return get(record,key,Value.KindCase.LIST_VALUE).getListValue().getValuesList().stream().map(v->{
            if (!v.hasStructValue()) throw new IllegalArgumentException("Ungültige Liste");
            return v.getStructValue();
        }).toList();
    }
}
