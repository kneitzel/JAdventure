package de.jadventure.world.combat.model;

import com.fasterxml.jackson.databind.JsonNode;

/** Published ordinary weapon skill limits for effective use against an authored opponent.
 * @param base limit before the opponent's level is included
 * @param perLevel additional limit for each opponent level
 * @param cap greatest skill that the exercise can teach */
public record WeaponPractice(int base,int perLevel,int cap) {
    /** Validate the authored factors.
     * @throws IllegalArgumentException on negative factors or a cap above the skill ceiling */
    public WeaponPractice {
        if (base<0 || perLevel<0 || cap<0 || cap>100)
            throw new IllegalArgumentException("Ungültige Übungsgrenze für Waffen.");
    }

    /** @param values effective Balancing.weaponPractice object
     * @return checked curve, with the published starter defaults for omitted factors
     * @throws IllegalArgumentException on an invalid profile */
    public static WeaponPractice fromProfile(JsonNode values) {
        if (values==null || !values.isObject()) throw new IllegalArgumentException("Ungültiges Profil für Waffenübung.");
        return new WeaponPractice(whole(values,"base",15),whole(values,"perLevel",2),whole(values,"cap",100));
    }

    /** @param values effective curve @param field optional factor @param fallback published default
     * @return exact nonnegative factor as stored @throws IllegalArgumentException on an invalid number */
    private static int whole(JsonNode values,String field,int fallback) {
        var value=values.get(field);
        if (value==null) return fallback;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<0)
            throw new IllegalArgumentException("Ungültige Übungsgrenze für Waffen: "+field);
        return value.intValue();
    }

    /** @param opponent actual level of the living opponent at weapon contact
     * @return greatest whole skill value for this opponent
     * @throws IllegalArgumentException when the opponent lacks a positive level */
    public int limit(int opponent) {
        if (opponent<1) throw new IllegalArgumentException("Ungültige Stufe für Waffenübung.");
        return (int)Math.min(cap,base+(long)perLevel*opponent);
    }

    /** @param type actual released weapon type
     * @return established skill name or null for a non-weapon attack */
    public static String skill(String type) {
        return switch (type) {
            case "sword", "greatsword" -> "Schwerter";
            case "dagger" -> "Dolch";
            case "mace" -> "Hämmer und Streitkolben";
            case "staff" -> "Stab";
            case "wand" -> "Zauberstab";
            case "bow" -> "Bogen";
            default -> null;
        };
    }
}
