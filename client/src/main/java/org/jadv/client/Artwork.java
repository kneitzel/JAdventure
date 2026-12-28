package org.jadv.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import org.jadv.protocol.BodyForm;
import org.jadv.protocol.Game;

/** Closed list of independently replaceable exports. Neither a server key nor a descriptor selects a path. */
@lombok.RequiredArgsConstructor
enum Artwork {
    /** Weighted garments. */ WARDROBE("human", "wardrobe", "MeadowHuman", "full"),
    /** Simplified regions on the same human rig. */ WARDROBE_SIMPLE("human", "wardrobe-simple", "MeadowHuman", "simple"),
    /** Full geometry for human-female. */ HUMAN_FEMALE("human", "human-female", "MeadowHuman", "full"),
    /** Simple geometry for human-female. */ HUMAN_FEMALE_SIMPLE("human", "human-female-simple", "MeadowHuman", "simple"),
    /** Full geometry for orc-male. */ ORC_MALE("human", "orc-male", "MeadowHuman", "full"),
    /** Simple geometry for orc-male. */ ORC_MALE_SIMPLE("human", "orc-male-simple", "MeadowHuman", "simple"),
    /** Full geometry for orc-female. */ ORC_FEMALE("human", "orc-female", "MeadowHuman", "full"),
    /** Simple geometry for orc-female. */ ORC_FEMALE_SIMPLE("human", "orc-female-simple", "MeadowHuman", "simple"),
    /** Independent rigid class ornaments. */ CLASS_MARKS("human", "class-marks", "MeadowHuman", "full"),
    /** Optional base-grade detail meshes. */ GRADE_DETAILS("human", "quality-details", "MeadowHuman", "full"),
    /** Additional rigid props. */ GEAR_EXPANSION("human", "gear-expansion", "MeadowHuman", "full"),
    /** Additional weighted apparel. */ WEARABLES("human", "wearables", "MeadowHuman", "full"),
    /** Rigid props. */ GEAR("human", "gear", "MeadowHuman", "full"),
    /** Independent wing rig. */ HATCHLING("dragon", "hatchling", "MeadowDragon", "full"),
    /** Simpler mesh on the same wing rig. */ HATCHLING_SIMPLE("dragon", "hatchling-simple", "MeadowDragon", "simple");

    /** Body family in the packaged layout. */
    private final String body;
    /** Local basename and public diagnostic key. */
    final String id;
    /** Expected armature. */
    private final String skeleton;

    /** Descriptor detail key for this export. */
    private final String detail;

    /** Resolve a form to its reviewed full-detail export.
     * @param form approved form
     * @return matching local artwork
     */
    static Artwork humanoid(BodyForm form) {
        return switch (form) {
            case HUMAN_MALE -> WARDROBE;
            case HUMAN_FEMALE -> HUMAN_FEMALE;
            case ORC_MALE -> ORC_MALE;
            case ORC_FEMALE -> ORC_FEMALE;
        };
    }

    /** @return whether the full model provides the shared humanoid wardrobe */
    boolean wardrobe() {
        return "MeadowHuman".equals(skeleton) && simple() != null;
    }

    /** Identify the smaller export sharing this rig.
     * @return matching lower detail or null for a standalone entry
     */
    Artwork simple() {
        return switch (this) {
            case WARDROBE -> WARDROBE_SIMPLE;
            case HUMAN_FEMALE -> HUMAN_FEMALE_SIMPLE;
            case ORC_MALE -> ORC_MALE_SIMPLE;
            case ORC_FEMALE -> ORC_FEMALE_SIMPLE;
            case HATCHLING -> HATCHLING_SIMPLE;
            default -> null;
        };
    }

    /** Identify the full-detail form whose paint may be inherited.
     * @return matching full detail or null for a full-detail entry
     */
    Artwork full() {
        return switch (this) {
            case WARDROBE_SIMPLE -> WARDROBE;
            case HUMAN_FEMALE_SIMPLE -> HUMAN_FEMALE;
            case ORC_MALE_SIMPLE -> ORC_MALE;
            case ORC_FEMALE_SIMPLE -> ORC_FEMALE;
            case HATCHLING_SIMPLE -> HATCHLING;
            default -> null;
        };
    }

    /** Identify the packaged binary for this variant.
     * @return class path without leading slash
     */
    String path() {
        return "models/" + body + "/" + id + ".glb";
    }

    /** Fetch the reference bytes without consulting any user directory.
     * @return approved binary
     * @throws IOException for a missing or unreadable distribution resource
     */
    byte[] bundled() throws IOException {
        try (var stream = Artwork.class.getResourceAsStream("/" + path())) {
            if (stream == null) throw new IOException("Paketmodell fehlt");
            return stream.readAllBytes();
        }
    }

    /** Check the packaged assignment, also used to fit a replacement to the same skeleton.
     * @return reference descriptor
     * @throws IOException on an absent or incompatible assignment
     */
    JsonNode mapping() throws IOException {
        String path = "/models/" + body + "/" + id + ".json";
        try (var stream = Artwork.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("Zuordnung fehlt: " + id);
            var data = Game.JSON.readTree(stream);
            if (!id.equals(data.path("id").asText()) || !(id + ".glb").equals(data.path("file").asText())
                    || !skeleton.equals(data.path("rig").asText()) || !body.equals(data.path("body").asText())
                    || !detail.equals(data.path("detail").asText())) {
                throw new IOException("Unerwartetes Modell oder Skelett: " + id);
            }
            return data;
        }
    }
}
