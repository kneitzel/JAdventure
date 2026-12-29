package org.jadv.client.session;

import com.google.protobuf.Struct;
import java.util.List;

/** One choice made on a visible revision.
 * @param path learned name
 * @param version displayed inventory revision
 * @param save true to remember the worn pieces, false to switch to the saved set
 */
public record OutfitSelection(String path, long version, boolean save) {
    /** Read only an optional text column. Older servers offer no sets.
     * @param data authorised response
     * @param key column name
     * @return individual rows, empty when absent
     */
    public static List<String> names(Struct data, String key) {
        if (data == null || !data.containsFields(key)) return List.of();
        return data.getFieldsOrThrow(key).getStringValue().lines().toList();
    }

    /** Find names released by the trainer.
     * @param data owner's current read
     * @return available paths
     */
    public static List<String> offers(Struct data) {
        return names(data, "sets");
    }
}
