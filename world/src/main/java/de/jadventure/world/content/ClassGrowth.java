package de.jadventure.world.content;

import com.fasterxml.jackson.core.type.TypeReference;
import de.jadventure.world.inventory.Gear.Profession;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jadv.protocol.message.Game;

/** Immutable class rules selected at creation and retained across later releases.
 * @param base allocation of the sixty starting points
 * @param cycle three automatic gains for each of four consecutive promotions */
public record ClassGrowth(Map<Attribute,Integer> base,List<List<Attribute>> cycle) {
    /** Stable attribute names. Their declaration order is irrelevant to storage. */
    public enum Attribute {
        /** Kraft. */ STRENGTH,
        /** Geschicklichkeit. */ DEXTERITY,
        /** Konstitution. */ CONSTITUTION,
        /** Intelligenz. */ INTELLIGENCE,
        /** Weisheit. */ WISDOM,
        /** Charisma. */ CHARISMA
    }

    /** Existing order in saves and messages. */
    private static final List<Attribute> ORDER=List.of(Attribute.STRENGTH,Attribute.DEXTERITY,Attribute.CONSTITUTION,
            Attribute.INTELLIGENCE,Attribute.WISDOM,Attribute.CHARISMA);

    /** Validate the effective profile, including inherited values. */
    public ClassGrowth {
        base=Map.copyOf(base);
        cycle=cycle.stream().map(List::copyOf).toList();
        if (base.size()!=ORDER.size() || base.values().stream().anyMatch(v->v<0 || v>60)
                || base.values().stream().mapToInt(Integer::intValue).sum()!=60
                || cycle.size()!=4 || cycle.stream().anyMatch(row->row.size()!=3))
            throw new IllegalArgumentException("60 Startpunkte und vier Aufstiege mit je drei Punkten erforderlich");
    }

    /** Lazily load the original edition after record initialization. */
    private static final class Original {
        /** Immutable fallback for characters saved without a profile. */
        static final Map<Profession,ClassGrowth> VALUES=read();

        /** Namespace. */
        private Original() {}

        /** @return original allocation and advancement for every supported class */
        private static Map<Profession,ClassGrowth> read() {
            try (var in=Objects.requireNonNull(ClassGrowth.class.getResourceAsStream("/content/class-growth.json"))) {
                var values=Game.JSON.readValue(in,new TypeReference<EnumMap<Profession,ClassGrowth>>() {});
                if (values.size()!=Profession.values().length) throw new IllegalArgumentException("Klassenprofil fehlt");
                return Map.copyOf(values);
            } catch (IOException failure) {
                throw new IllegalStateException("Klassenprofile",failure);
            }
        }
    }

    /** @param profession existing permanent class @return original profile for old saves and default worlds */
    public static ClassGrowth original(Profession profession) { return Original.VALUES.get(profession); }

    /** @return starting values in the existing protocol order */
    public List<Integer> initial() { return ORDER.stream().map(base::get).toList(); }

    /** @param stats existing allocation including spent points
     * @param level current level before the promotion
     * @return a copy with exactly three additional points */
    public List<Integer> promote(List<Integer> stats,int level) {
        if (level<1 || stats.size()!=ORDER.size()) throw new IllegalArgumentException("Ungültige Stufe oder Attribute");
        var result=new ArrayList<>(stats);
        for (var key:cycle.get((level-1)%cycle.size())) {
            int index=ORDER.indexOf(key);
            result.set(index,Math.incrementExact(result.get(index)));
        }
        return List.copyOf(result);
    }
}
