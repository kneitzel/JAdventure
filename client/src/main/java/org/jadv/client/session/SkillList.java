package org.jadv.client.session;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.jadv.protocol.extension.Wizard.*;

/** Whole personal release, shared by admission and rendering.
 * @param grants exact active and passive grants in presentation order
 * @param details preparation, confirmation, resources and posture
 */
public record SkillList(Map<String, Grant> grants, List<String> details) {
    /** One personal grant.
     * @param name display name with rank and source, or technique title
     * @param cost confirmed price or passive benefit
     * @param passive whether the effect is automatic
     * @param seconds remaining cooldown rounded up for display
     */
    public record Grant(String name, String cost, boolean passive, long seconds) {
        /** Show a positive wait until the server actually releases the rank.
         * @return remaining time or an empty suffix
         */
        public String delay() { return seconds == 0 ? "" : " · " + seconds + " s"; }
    }

    /** Decode once per consumer without salvaging grants from a partial response.
     * @param body full owner response or null on withdrawal
     * @return validated immutable release
     * @throws IllegalArgumentException on missing, ambiguous or malformed values
     */
    public static SkillList read(Struct body) {
        if (body == null) return new SkillList(Map.of(), List.of());
        var ranks = new LinkedHashMap<String, Grant>();
        for (var row : rows(body, "skills")) {
            String key = text(row, "selection");
            var passive = row.getFieldsOrDefault("passive", Value.getDefaultInstance());
            long wait = index(row, "wait");
            String name = text(row, "name");
            if (key.isBlank() || name.isBlank() || ranks.containsKey(key) || !passive.hasBoolValue())
                throw new IllegalArgumentException("Ungültiger Rang");
            ranks.put(key, new Grant(name, text(row, "cost"), passive.getBoolValue(), (wait + 999) / 1000));
        }
        var status = new ArrayList<String>();
        String preparing = text(body, "preparing");
        if (!preparing.isBlank()) status.add("Vorbereitung · " + preparing);
        String message = text(body, "message");
        if (!message.isBlank()) status.add(message);
        text(body, "resources").lines().filter(line -> !line.isBlank()).forEach(status::add);
        return new SkillList(Collections.unmodifiableMap(ranks), List.copyOf(status));
    }

    /** Recheck a queued rank on the reply that unblocked its transmission.
     * @param key exact source and rank
     * @return whether the grant is active and ready
     */
    public boolean ready(String key) {
        var grant = grants.get(key);
        return grant != null && !grant.passive() && grant.seconds() == 0;
    }
}
