package de.jadventure.business.world.npc;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.behavior.NpcBehaviorReference;
import de.jadventure.business.world.quest.FactionProtection;
import de.jadventure.business.world.reward.NpcLoot;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reusable initial state for an NPC.
 *
 * <p>The stable {@link #id()} can be stored in an authored placement. The template supplies the
 * initial health, protection, appearance and optional behavior configuration used to create each
 * {@link Npc}. {@link #assess(int)} can derive the approved balance projection for a specific level
 * when a distribution was authored.</p>
 */
@Getter
@Accessors(fluent = true)
public final class NpcTemplate extends GameObject {
    /** Prefix of a separately stored NPC template. */
    private static final String PREFIX = "npc:";
    /** Syntax of a template's stable key. */
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_-]*");
    /** Effective fields allowed on a percentage-rated template. */
    private static final Set<String> RELATIVE_FIELDS = Set.of("species", "class", "name", "key", "stackSize", "behavior",
            "balance", "rewardMaterials", "factionProtection", "loot");
    /** Stable key independent of the display name. */
    @StoredAttribute("key")
    private final String key;
    /** Maximum health assigned to each new NPC. */
    @ManualAttributes("maxHealth")
    private final int maxHealth;
    /** Behavior reference inherited by NPCs created from this template. */
    @ManualAttributes("behavior")
    private final Optional<NpcBehaviorReference> behavior;
    /** Optional checked percentage allocation for ordinary opponents. */
    @ManualAttributes("balance")
    private final Optional<NpcBalance> balance;
    /** Initial independently consumed defenses for each new actor. */
    @ManualAttributes("defense")
    private final NpcDefense defense;
    /** Explicit species independent of the selected habitat behavior. */
    @ManualAttributes("species")
    private final Optional<Species> species;
    /** Guaranteed personal material rewards for each original eligible contributor. */
    @ManualAttributes("rewardMaterials")
    private final List<String> rewardMaterials;
    /** Optional authored copper, eligibility, and weighted personal equipment policy. */
    @ManualAttributes("loot")
    private final Optional<NpcLoot> loot;
    /** Authored terms for this resident's personally recognized offences, when applicable. */
    @ManualAttributes("factionProtection")
    private final Optional<FactionProtection> factionProtection;

    /**
     * Create a reusable NPC template.
     * @param key stable storage key
     * @param name displayed NPC name
     * @param maxHealth positive maximum health
     * @throws IllegalArgumentException if the key or maximum health is invalid
     */
    public NpcTemplate(String key, String name, int maxHealth) {
        this(key, name, maxHealth, Optional.empty(), Optional.empty(), NpcDefense.none(), List.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * Create a reusable static NPC with the given combat defenses.
     * @param key stable storage key
     * @param name displayed NPC name
     * @param maxHealth positive maximum health
     * @param defense authored mitigation and shield budget
     */
    public NpcTemplate(String key, String name, int maxHealth, NpcDefense defense) {
        this(key, name, maxHealth, Optional.empty(), Optional.empty(), defense, List.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * Create a template with an optional checked behavior reference.
     * @param key stable storage key
     * @param name displayed NPC name
     * @param maxHealth positive maximum health
     * @param behavior registered behavior selection, if any
     * @param balance optional checked percentage allocation
     * @param defense immutable original protection profile
     * @param rewardMaterials distinct material template addresses
     * @param species optional authored appearance
     * @param factionProtection optional exact terms for recognized aggression
     * @param loot optional authored personal payout and eligibility rules
     * @throws IllegalArgumentException if the name, key, maximum health, rewards or behavior budget are invalid
     */
    private NpcTemplate(String key, String name, int maxHealth, Optional<NpcBehaviorReference> behavior,
                        Optional<NpcBalance> balance, NpcDefense defense,
                        List<String> rewardMaterials, Optional<Species> species, Optional<FactionProtection> factionProtection,
                        Optional<NpcLoot> loot) {
        super(name);
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid NPC template key: " + key);
        }
        this.key = key;
        this.balance = balance;
        this.behavior = behavior;
        if (balance.isEmpty() && behavior.filter(reference -> reference.parameters().values().containsKey("hunt")).isPresent()) {
            throw new IllegalArgumentException("behavior.parameters.hunt requires a complete balance allocation");
        }
        this.maxHealth = balance.map(value -> value.assess(1, behavior.orElseThrow(() ->
                new IllegalArgumentException("balance requires a costed behavior.id"))).effective().health())
                .orElseGet(() -> requireMaxHealth(maxHealth));
        this.defense = java.util.Objects.requireNonNull(defense, "NPC protection profile");
        this.rewardMaterials = List.copyOf(rewardMaterials);
        this.species = species;
        this.factionProtection = factionProtection;
        this.loot = loot;
        if (loot.filter(NpcLoot::openDragon).isPresent() && species.filter(Species.DRAGON::equals).isEmpty()) {
            throw new IllegalArgumentException("loot.openDragon requires dragon species");
        }
        if (loot.filter(payout -> payout.partyRadius() > 0).isPresent() && species.filter(Species.DRAGON::equals).isPresent()) {
            throw new IllegalArgumentException("loot.partyRadius is available for ordinary encounters");
        }
        if (this.rewardMaterials.size() > 32 || new HashSet<>(this.rewardMaterials).size() != this.rewardMaterials.size()) {
            throw new IllegalArgumentException("Invalid count of distinct NPC reward materials");
        }
        this.rewardMaterials.forEach(ItemTemplate::requireId);
    }

    /**
     * Restore the template from its stored attributes.
     * @param attributes saved template data
     * @param key saved key value
     * @throws IllegalArgumentException if the attributes contain an invalid template or reward reference
     */
    @RestoreConstructor
    NpcTemplate(Attributes attributes, String key) {
        this(key, attributes.require("name", String.class), attributes.map().values().containsKey("balance") ?
                relativeHealth(attributes)                         : attributes.require("maxHealth",
                BigInteger.class).intValueExact(), attributes.map().values().containsKey("behavior")
                ? Optional.of(NpcBehaviorReference.read(attributes.require("behavior", AttributeMap.class)))
                : Optional.empty(), attributes.map().values().containsKey("balance")                         ?
                Optional.of(NpcBalance.read(attributes.require("balance", AttributeMap.class))) :
                Optional.empty(), attributes.map().values().containsKey("defense") ?
                attributes.object("defense", NpcDefense.class) : NpcDefense.none(),
                attributes.map().values().containsKey("rewardMaterials")                         ?
                attributes.map().requireList("rewardMaterials", String.class) : List.of(),
                Species.read(attributes), readFactionProtection(attributes),
                attributes.map().values().containsKey("loot")
                        ? Optional.of(NpcLoot.read(attributes.require("loot", AttributeMap.class))) : Optional.empty());
    }

    /**
     * Read optional terms shared by the authored NPC and its saved incarnations.
     * @param attributes attributes of the owning template or placed actor
     * @return the retained original terms where supplied
     */
    static Optional<FactionProtection> readFactionProtection(Attributes attributes) {
        return attributes.map().values().containsKey("factionProtection")
                ? Optional.of(FactionProtection.read(attributes.require("factionProtection", AttributeMap.class))) : Optional.empty();
    }

    /**
     * Reject a mix of absolute and relative health on the same effective definition.
     * @param attributes effective template after authoring inheritance
     * @return unused legacy argument when all stats are relative
     * @throws IllegalArgumentException if the author supplies absolute health as well
     */
    private static int relativeHealth(Attributes attributes) {
        for (String field : attributes.map().values().keySet()) {
            if (!RELATIVE_FIELDS.contains(field)) {
                throw new IllegalArgumentException(field + " cannot accompany an NPC balance allocation");
            }
        }
        return 0;
    }

    /**
     * Resolve the effective profile for one drawn level.
     * @param level chosen spawn level
     * @return checked assessment, empty for an existing absolute-health template
     * @throws IllegalArgumentException if this level does not satisfy the balancing bounds
     */
    public Optional<NpcBalance.Assessment> assess(int level) {
        return balance.map(value -> value.assess(level, behavior.orElseThrow()));
    }

    /**
     * Access the stable reference to this template.
     * @return NPC template address
     */
    public String id() {
        return PREFIX + key;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        species.ifPresent(value -> attributes.put("species", value.key()));
        if (balance.isPresent()) {
            attributes.put("balance", balance.orElseThrow().attributes());
        } else {
            attributes.put("maxHealth", maxHealth);
        }
        behavior.ifPresent(value -> attributes.put("behavior", value.attributes()));
        factionProtection.ifPresent(value -> attributes.put("factionProtection", value.attributes()));
        loot.ifPresent(value -> attributes.put("loot", value.attributes()));
        if (!defense.empty()) {
            attributes.put("defense", defense.attributes());
        }
        if (!rewardMaterials.isEmpty()) {
            attributes.put("rewardMaterials", rewardMaterials);
        }
    }

    /**
     * Validate the maximum shared by a template and its created NPCs.
     * @param maxHealth proposed maximum health
     * @return the valid maximum health
     * @throws IllegalArgumentException if the maximum is not positive
     */
    static int requireMaxHealth(int maxHealth) {
        if (maxHealth < 1) {
            throw new IllegalArgumentException("NPC maximum health must be positive");
        }
        return maxHealth;
    }

    /**
     * Validate a template address kept in an NPC snapshot.
     * @param id stored template address
     * @return valid template address
     * @throws IllegalArgumentException if the address is invalid
     */
    public static String requireId(String id) {
        if (!id.startsWith(PREFIX) || !KEY.matcher(id.substring(PREFIX.length())).matches()) {
            throw new IllegalArgumentException("Invalid NPC template ID: " + id);
        }
        return id;
    }
}
