package org.jadv.protocol.model;

import java.util.List;

/** Shared published class description. The server validates choices by key.
 * @param key stable identifier
 * @param version published revision
 * @param name display name
 * @param family training policy
 * @param summary available resources
 * @param paths specialisations */
public record Vocation(String key,int version,String name,String family,String summary,List<String> paths) {
    /** Initial release. */
    public static final List<Vocation> HUMAN=List.of(
            new Vocation("warrior",1,"Krieger","WARRIOR","190 Leben · 148 Ausdauer · Wut",List.of("Verteidiger","Waffenmeister","Berserker")),
            new Vocation("mage",1,"Magier","MAGE","130 Leben · 172 Mana · 102 Ausdauer",List.of("Feuermagier","Frostmagier","Arkanist")),
            new Vocation("priest",1,"Priester","PRIEST","160 Leben · 138 Mana · 119 Ausdauer",List.of("Heiler","Bewahrer","Schattenpriester")),
            new Vocation("rogue",1,"Schurke","ROGUE","150 Leben · 120 Ausdauer · Energie",List.of("Assassine","Duellant","Waldläufer")),
            new Vocation("paladin",1,"Paladin","PALADIN","180 Leben · 98 Mana · 139 Ausdauer",List.of("Beschützer","Richter","Lichtbringer")));

    /** Freeze choices. */
    public Vocation { paths=List.copyOf(paths); }

    /** @param key stable identifier
     * @return approved class */
    public static Vocation require(String key) {
        return HUMAN.stream().filter(v->v.key.equals(key)).findFirst().orElseThrow(()->new IllegalArgumentException("Klasse wählen"));
    }
}
