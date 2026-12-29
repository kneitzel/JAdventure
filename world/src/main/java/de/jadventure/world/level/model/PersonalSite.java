package de.jadventure.world.level.model;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** A quest objective placed on the floor, independently of physical item stock.
 * @param position validated site position
 * @param requirement permitted quest progress */
public record PersonalSite(Point position, Requirement requirement) {
    /** Reject incomplete author data before use. */
    public PersonalSite {
        Objects.requireNonNull(position);
        Objects.requireNonNull(requirement);
    }

    /** @param quest stable story identifier
     * @param phase required stage
     * @param action target of the personal GATHER evidence */
    public record Requirement(String quest, String phase, String action) {
        /** Accept the same restricted identifiers in the editor and level reader. */
        public Requirement {
            if (!key(quest) || !key(phase) || !key(action))
                throw new IllegalArgumentException("Auftrag, Phase und Sammelziel benötigen gültige Kennungen.");
        }

        /** @param value authored key
         * @return true for nonempty, safe quest identifiers */
        private static boolean key(String value) {
            return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}");
        }
    }

    /** Derive a stable reference tied to the exact run, also used as its once-only evidence.
     * @param scope stable released map or offline level
     * @param site persistent local entry key
     * @param run quest run or offline preview profile
     * @return opaque current personal result identifier */
    public static UUID reference(String scope,String site,UUID run) {
        return UUID.nameUUIDFromBytes(("personal-site\n"+scope+"\n"+site+"\n"+run).getBytes(StandardCharsets.UTF_8));
    }
}
