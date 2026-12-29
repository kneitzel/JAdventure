package de.jadventure.world.profession;

import com.fasterxml.jackson.databind.DeserializationFeature;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.profession.Training.Art;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;

/** A single immutable curriculum shared by every character of a family. */
public final class ClassProfile {
    /** Resource names used by the action ledger. */
    enum Pool { Mana, Wut, Ausdauer, Energie }

    /** Approved calculations selected once when decoding the rank. */
    enum Effect {
        HEAL {
            @Override long power(int amount,Training state) {
                return (amount+state.stats.get(4))*(state.path.equals("Heiler")?11000L:10000L);
            }
        },
        LAY_HANDS {
            @Override long power(int amount,Training state) {
                long raw=10000L*(amount+state.stats.get(4))+2500L*state.stats.get(0);
                return state.path.equals("Lichtbringer")?Damage.scale(raw,11000):raw;
            }
        },
        FIREBALL {
            @Override long power(int amount,Training state) {
                return amount*10000L+state.stats.get(3)*6000L;
            }
        };

        /** @param amount chosen base power in the validated range
         * @param state caster
         * @return fixed-point power */
        abstract long power(int amount,Training state);
    }

    /** Practice-gated ability. */
    record Rank(String title,Effect effect,int practice,int mana,int base,int maximum,int range) {
        Rank {
            Objects.requireNonNull(effect);
            if (title.isBlank() || practice<1 || practice>100 || mana<0 || mana>1000 || base<1
                    || maximum<base || maximum>10000 || range<1 || range>100
                    || effect!=Effect.FIREBALL && base!=maximum) throw new IllegalArgumentException(title);
        }
    }

    /** Level-gated ability with whole costs and seconds. */
    record Lesson(String title,int level,Pool pool,int price,int seconds) {
        Lesson {
            Objects.requireNonNull(pool);
            if (title.isBlank() || level<1 || level>50 || price<0 || price>1000 || seconds<0 || seconds>86400)
                throw new IllegalArgumentException(title);
        }

        /** @return ledger representation */
        Art art() { return new Art(title,level,pool.name(),price,seconds); }
    }

    /** Only the packaged reader sees mutable input collections. */
    record Definition(Map<String,Integer> practice,List<Rank> ranks,List<Lesson> basic,
                      Map<String,List<Lesson>> paths,boolean sharedVariants) {}

    /** Released class identity, version and supported paths. */
    private final Vocation vocation;

    /** @return original published family */
    public Vocation vocation() { return vocation; }

    /** Starting proficiency in tenths. */
    private final Map<String,Integer> practice;
    /** Ordered rank gates. */
    private final List<Rank> ranks;
    /** Constant-time cast lookup. */
    private final Map<String,Rank> byName;
    /** Unconditional curriculum. */
    private final List<Art> basic;
    /** Milestones by path. */
    private final Map<String,List<Art>> paths;
    /** Apply common specialization discounts and alternatives. */
    private final boolean sharedVariants;

    /** @param family published class
     * @param data decoded rules */
    ClassProfile(Vocation family,Definition data) {
        vocation=family;
        practice=Map.copyOf(data.practice);
        if (practice.isEmpty() || practice.entrySet().stream().anyMatch(e->
                e.getKey().isBlank() || e.getValue()<0 || e.getValue()>1000))
            throw new IllegalArgumentException(family.key());
        ranks=List.copyOf(data.ranks);
        var index=new HashMap<String,Rank>();
        int last=0;
        for (var rank:ranks) {
            if (rank.practice<=last || index.put(rank.title,rank)!=null || !family.family().equals(switch (rank.effect) {
                case HEAL -> "PRIEST";
                case LAY_HANDS -> "PALADIN";
                case FIREBALL -> "MAGE";
            })) throw new IllegalArgumentException(rank.title);
            last=rank.practice;
        }
        byName=Map.copyOf(index);
        var titles=new HashSet<>(index.keySet());
        basic=data.basic.stream().map(Lesson::art).toList();
        for (var art:basic) if (!titles.add(art.title())) throw new IllegalArgumentException(art.title());
        sharedVariants=data.sharedVariants;
        var options=new HashMap<String,List<Art>>();
        if (basic.isEmpty()) throw new IllegalArgumentException(family.key());
        if (!data.paths.keySet().equals(new HashSet<>(family.paths()))) throw new IllegalArgumentException(family.key());
        data.paths.forEach((path,lessons)->{
            if (lessons.isEmpty()) return;
            if (lessons.getFirst().level!=15 || sharedVariants && lessons.size()!=1) throw new IllegalArgumentException(path);
            var names=new HashSet<>(titles);
            if (sharedVariants) {
                String core=lessons.getFirst().title;
                for (String variant:List.of(core+" · sparsam",core+" · schnell","Erholung","Konzentrationsübung"))
                    if (!names.add(variant)) throw new IllegalArgumentException(variant);
            }
            for (var lesson:lessons) if (lesson.level<15 || !names.add(lesson.title))
                throw new IllegalArgumentException(lesson.title);
            options.put(path,lessons.stream().map(Lesson::art).toList());
        });
        paths=Map.copyOf(options);
    }

    /** Packaged definitions are loaded together, before offering any choice. */
    private static final Map<String,ClassProfile> ALL=load();

    /** @return validated profiles */
    private static Map<String,ClassProfile> load() {
        var profiles=new HashMap<String,ClassProfile>();
        var reader=Game.JSON.readerFor(Definition.class).with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for (var family:Vocation.HUMAN) {
            String resource="/content/classes/"+family.key()+".json";
            try (var in=Objects.requireNonNull(ClassProfile.class.getResourceAsStream(resource),resource)) {
                profiles.put(family.family(),new ClassProfile(family,reader.readValue(in)));
            } catch (IOException failure) {
                throw new IllegalStateException(resource,failure);
            }
        }
        return Map.copyOf(profiles);
    }

    /** @param family permanent profession key
     * @return shared curriculum */
    public static ClassProfile of(String family) {
        var profile=ALL.get(family);
        if (profile==null) throw new IllegalArgumentException(family);
        return profile;
    }

    /** @return immutable starting proficiencies in tenths */
    public Map<String,Integer> practice() { return practice; }

    /** @param title exact ability
     * @return learned rank definition or null for a level-based ability */
    Rank rank(String title) { return byName.get(title); }

    /** @param path specialization
     * @param scope cooldown key
     * @return eligible for shared variants */
    boolean core(String path,String scope) {
        var lessons=paths.get(path);
        return sharedVariants && lessons!=null && lessons.getFirst().scope().equals(scope);
    }

    /** @param state current learning gates
     * @return choices in display order */
    List<Art> learned(Training state) {
        var result=new ArrayList<Art>();
        int level=state.getLevel();
        for (var rank:ranks) {
            int skill=rank.effect==Effect.FIREBALL?state.getMage().getFire():state.getHealing();
            if (skill>=rank.practice) result.add(new Art(rank.title,1,"Mana",rank.mana,0));
        }
        for (var art:basic) if (level>=art.level()) result.add(art);
        var options=paths.get(state.path());
        if (options!=null && level>=15) {
            if (sharedVariants) result.addAll(state.variants(options.getFirst()));
            else for (var art:options) if (level>=art.level())
                result.add(art==options.getFirst() && level>=45?art.variant("",15,100,95):art);
        }
        return List.copyOf(result);
    }
}
