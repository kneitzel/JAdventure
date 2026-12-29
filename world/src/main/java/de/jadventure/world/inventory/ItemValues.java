package de.jadventure.world.inventory;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Direct equipment effects in one effective profile, before an attribute's normal downstream effects.
 * @param values amounts by concrete effect key */
public record ItemValues(Map<String,BigDecimal> values) {
    /** Concrete attribute targets supported by the game. */
    private static final Set<String> ATTRIBUTES=Set.of("strength","dexterity","constitution","intellect","wisdom","charisma");

    /** Normalize amounts and own an independent copy. */
    public ItemValues { values=amounts(values); }

    /** @param key exact concrete effect key
     * @return the direct amount, or zero when absent */
    public BigDecimal value(String key) { return values.getOrDefault(key,BigDecimal.ZERO); }

    /** @param source nonnegative amounts by symbolic or concrete effect key
     * @return immutable stable order with canonical decimals
     * @throws IllegalArgumentException on an invalid value */
    static Map<String,BigDecimal> amounts(Map<String,BigDecimal> source) {
        var result=new TreeMap<String,BigDecimal>();
        source.forEach((key,amount)->{
            if (key==null || key.isBlank() || amount==null || amount.signum()<0)
                throw new IllegalArgumentException("Ungültiger Gegenstandswert.");
            result.put(key,amount.stripTrailingZeros());
        });
        return Collections.unmodifiableMap(result);
    }

    /** @param key symbolic or already concrete effect
     * @param attributes active primary and secondary targets, required for a relative attribute
     * @return the concrete attribute or the original nonrelative key */
    static String concrete(String key,List<String> attributes) {
        int index=switch (key) {
            case "primaryAttribute" -> 0;
            case "secondaryAttribute1" -> 1;
            case "secondaryAttribute2" -> 2;
            default -> -1;
        };
        if (index<0) return key;
        if (attributes==null) throw new IllegalArgumentException("Für relative Attribute fehlt die Klasse.");
        return attributes.get(index);
    }

    /** @param assigned published primary and secondary targets for each overriding profession
     * @return complete immutable table, with default targets for unlisted professions
     * @throws IllegalArgumentException for unknown or repeated attributes or incomplete assignments */
    static Map<Gear.Profession,List<String>> attributes(Map<Gear.Profession,List<String>> assigned) {
        var result=new EnumMap<Gear.Profession,List<String>>(Gear.Profession.class);
        for (var profession:Gear.Profession.values()) result.put(profession,defaults(profession));
        assigned.forEach((profession,order)->{
            if (profession==null || order==null || order.size()!=3
                    || order.stream().anyMatch(key->key==null || !ATTRIBUTES.contains(key)) || new HashSet<>(order).size()!=3)
                throw new IllegalArgumentException("Ungültige Haupt- und Nebenattribute für "+profession+".");
            result.put(profession,List.copyOf(order));
        });
        return Map.copyOf(result);
    }

    /** @param wearer registered profession @return default primary and secondary targets */
    private static List<String> defaults(Gear.Profession wearer) {
        return switch (wearer) {
            case WARRIOR -> List.of("strength","constitution","dexterity");
            case MAGE -> List.of("intellect","wisdom","constitution");
            case PRIEST -> List.of("wisdom","intellect","constitution");
            case ROGUE -> List.of("dexterity","constitution","strength");
            case PALADIN -> List.of("strength","constitution","wisdom");
        };
    }
}
