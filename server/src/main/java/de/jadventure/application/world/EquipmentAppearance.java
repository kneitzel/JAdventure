package de.jadventure.application.world;

import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate.Kind;

import java.util.Map;
import java.util.OptionalInt;

/** Approved cosmetic details read from confirmed pieces without exporting template identities. */
public final class EquipmentAppearance {
    /** Original template keys with an available cosmetic form and their required captured categories. */
    private static final Map<String, Form> FORMS = Map.ofEntries(
            Map.entry("item:starter-dagger", new Form("DAGGER", Kind.SWORD)),
            Map.entry("item:starter-side-dagger", new Form("DAGGER", Kind.OFF_HAND_BLADE)),
            Map.entry("item:starter-mace", new Form("MACE", Kind.SWORD)),
            Map.entry("item:starter-bow", new Form("SHORTBOW", Kind.TWO_HANDED)),
            Map.entry("item:starter-staff", new Form("STAFF", Kind.TWO_HANDED)),
            Map.entry("item:starter-wand", new Form("WAND", Kind.SWORD)),
            Map.entry("item:plain-key", new Form("PLAIN_KEY", Kind.MATERIAL)),
            Map.entry("item:ornate-key", new Form("ORNATE_KEY", Kind.MATERIAL)),
            Map.entry("item:starter-boots", new Form("BOOTS", Kind.MATERIAL)),
            Map.entry("item:travel-cloak", new Form("CLOAK", Kind.MATERIAL)),
            Map.entry("item:starter-robe", new Form("ROBE", Kind.MATERIAL)));

    /** The appearance catalogue holds no per-character state. */
    private EquipmentAppearance() { }

    /**
     * Resolve an approved cosmetic form for the piece's confirmed base category.
     * @param item piece being attributed to an already authorized observer
     * @return cosmetic form or an empty string for its generic model
     */
    static String modelForm(ItemPiece item) {
        var form = FORMS.get(item.templateId());
        return form != null && item.kind() == form.kind() ? form.name() : "";
    }

    /**
     * Read the captured base grade for either a private inventory or an identified appearance.
     * @param item piece already identified or held by the recipient
     * @return wire grade from one to six, or empty before an assigned base grade
     */
    public static OptionalInt grade(ItemPiece item) {
        if (item.value() == null) {
            // Starter bindings validate GREY as their recorded initial grade.
            return item.starter() == null ? OptionalInt.empty() : OptionalInt.of(1);
        }
        return OptionalInt.of(switch (item.value().quality()) {
            case GREY -> 1;
            case WHITE -> 2;
            case GREEN -> 3;
            case BLUE -> 4;
            case SILVER -> 5;
            case GOLD -> 6;
        });
    }

    /**
     * One approved cosmetic identifier with an explicit compatibility guard.
     * @param name wire appearance key
     * @param kind required saved equipment category
     */
    private record Form(String name, Kind kind) { }
}
