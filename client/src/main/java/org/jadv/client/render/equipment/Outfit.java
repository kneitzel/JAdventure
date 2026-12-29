package org.jadv.client.render.equipment;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.ItemGrade;

/** Immutable appearance of one human, never persisted or sent as a command.
 * @param styles local replacements for the base garments
 * @param equipment visible type keys from one confirmed release or the isolated preview
 * @param slots explicit appearance bindings from the current released observation
 * @param grades optional base grades for supported equipped slots
 */
public record Outfit(Map<Region, Style> styles, Set<Gear.Type> equipment, Map<String, Gear.Type> slots,
              Map<String, ItemGrade> grades) {
    /** Build equipment assignments with no grade information.
     * @param styles local garment replacements
     * @param equipment visible pieces
     * @param slots released slot bindings
     */
    Outfit(Map<Region, Style> styles, Set<Gear.Type> equipment, Map<String, Gear.Type> slots) {
        this(styles, equipment, slots, Map.of());
    }

    /** Build the local preview or a view from an older peer.
     * @param styles local garment replacements
     * @param equipment visible pieces without explicit assignments
     */
    public Outfit(Map<Region, Style> styles, Set<Gear.Type> equipment) {
        this(styles, equipment, Map.of());
    }

    /** Seven independent garment regions in picker order. */
    @lombok.RequiredArgsConstructor
    public enum Region {
        /** Tunic and trim. */ CHEST("Brust"),
        /** Shoulder caps. */ SHOULDERS("Schultern"),
        /** Sleeves. */ ARMS("Arme"),
        /** Gloves. */ HANDS("Hände"),
        /** Trousers. */ LEGS("Beine"),
        /** Footwear. */ BOOTS("Schuhe"),
        /** Hair or headwear. */ HEAD("Kopf");
        /** German region label. */
        @lombok.Getter
        private final String label;
    }

    /** Styles sharing one skeleton and animation set. */
    @lombok.RequiredArgsConstructor
    public enum Style {
        /** Village clothing. */ BASE("Basis"),
        /** Forest clothing. */ RANGER("Waldläufer"),
        /** Knight clothing. */ KNIGHT("Ritter");
        /** German set label. */
        @lombok.Getter
        private final String label;
    }

    /** Unarmed and dressed in the base set. */
    public static final Outfit BASE = new Outfit(Map.of(), Set.of());

    /** Snapshot both selections even if the source changes in the next frame. */
    public Outfit {
        styles = Map.copyOf(styles);
        equipment = Set.copyOf(equipment);
        slots = Map.copyOf(slots);
        grades = Map.copyOf(grades);
    }

    /** Resolve released piece handles only through this frame's type table.
     * @param actor confirmed observation
     * @param frame current personal release
     * @return visible equipment or plain clothing when details are withheld
     */
    public static Outfit confirmed(Actor actor, Frame frame) {
        if (actor.equipped().isEmpty()) return BASE;
        var worn = java.util.EnumSet.noneOf(Gear.Type.class);
        for (String id : actor.equipped()) {
            var type = Gear.Type.resolve(frame.types().get(id));
            if (type != null) worn.add(type);
        }
        if (worn.isEmpty()) return BASE;
        var slots = new java.util.HashMap<String, Gear.Type>();
        var grades = new java.util.HashMap<String, ItemGrade>();
        actor.slots().forEach((slot, id) -> {
            var type = Gear.Type.resolve(frame.types().get(id));
            if (type == null || !handCompatible(slot, type)) return;
            slots.put(slot, type);
            var grade = actor.gearGrades().get(id);
            if (grade != null && Actor.GRADE_MODELS.contains(type.key())) grades.put(slot, grade);
        });
        return new Outfit(Map.of(), worn, slots, grades);
    }

    /** Reject a mismatched prop in a hand before attempting to attach its grip.
     * @param slot authorised place
     * @param type visible type
     * @return true for an appropriate hand prop or any non-hand slot
     */
    private static boolean handCompatible(String slot, Gear.Type type) {
        return switch (slot) {
            case "main" -> switch (type) {
                case SWORD, GREATSWORD, DAGGER, MACE, WAND, STAFF, BOW -> true;
                default -> false;
            };
            case "off" -> switch (type) {
                case SHIELD, DAGGER, GREATSWORD, STAFF, BOW -> true;
                default -> false;
            };
            default -> true;
        };
    }

    /** @param slot main or off hand
     * @return confirmed prop or the stable local preview choice */
    Gear.Type hand(String slot) {
        if (!slots.isEmpty()) return slots.get(slot);
        return equipment.stream().filter(type -> handCompatible(slot, type))
                .filter(type -> !slot.equals("off") || type == Gear.Type.SHIELD || twoHanded(type))
                .min(java.util.Comparator.comparing((Gear.Type type) -> !twoHanded(type)).thenComparingInt(Enum::ordinal))
                .orElse(null);
    }

    /** @param type resolved weapon or null
     * @return whether the model has an independent secondary grip */
    static boolean twoHanded(Gear.Type type) {
        return type == Gear.Type.GREATSWORD || type == Gear.Type.BOW || type == Gear.Type.STAFF;
    }

    /** @param slot resolved local equipment position
     * @return known base grade for supported probe equipment in that position */
    ItemGrade grade(String slot) { return grades.get(slot); }

    /** @return whether the preview contains one of the two grade probe items */
    public boolean gradable() { return equipment.contains(Gear.Type.DAGGER) || equipment.contains(Gear.Type.ROBE); }

    /** Apply a temporary grade only to supported preview equipment.
     * @param grade selected preview quality, outside any server state
     * @return dressed preview with explicit accents
     */
    public Outfit previewGrade(ItemGrade grade) {
        if (equipment.contains(Gear.Type.DAGGER)) return new Outfit(styles, equipment, slots, Map.of("main", grade));
        if (equipment.contains(Gear.Type.ROBE)) return new Outfit(styles, equipment, slots, Map.of("chest", grade));
        return this;
    }

    /** Resolve a garment including the default set.
     * @param region requested body part
     * @return selected style underneath any armour
     */
    public Style style(Region region) {
        return styles.getOrDefault(region, Style.BASE);
    }

    /** Replace one garment, even under armour.
     * @param region only part to change
     * @param style requested variant
     * @return independent selection
     */
    public Outfit with(Region region, Style style) {
        var next = new EnumMap<Region, Style>(Region.class);
        next.putAll(styles);
        if (style == Style.BASE) next.remove(region);
        else next.put(region, style);
        return new Outfit(next, equipment, slots, grades);
    }
}
