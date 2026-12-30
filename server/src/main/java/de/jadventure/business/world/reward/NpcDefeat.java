package de.jadventure.business.world.reward;

import de.jadventure.persistence.Derived;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An actual defeat awaiting confirmation in its area's snapshot.
 *
 * <p>Record the exact defeated NPC UUID, its template and level along with the eligible
 * contributors. Authored placements and confirmed event times can be retained so quest and
 * run objectives can match the original event. A later successful reward booking creates
 * the corresponding {@link VictoryReceipt} without reinterpreting a changed actor.</p>
 */
@Getter
@Accessors(fluent = true)
public final class NpcDefeat extends GameObject {
    /** Canonical character addresses, independent of visit and display name. */
    private static final Pattern CHARACTER = Pattern.compile("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");
    /** The defeated exemplar also identifies the single possible victory. */
    @Derived
    private final UUID npc;
    /** Template used to resolve personal reward definitions. */
    @ManualAttributes("template")
    private final String template;
    /** Original authored placement, even if its occupant changes before booking. */
    @ManualAttributes("placement")
    private final String placement;
    /** Level used in the ordinary-opponent experience formula. */
    @ManualAttributes("level")
    private final int level;
    /** Eligible characters in the order of their first effective contribution. */
    @ManualAttributes("contributors")
    private final List<Contributor> contributors;
    /** Original effective quest contributors, including fighters without a loot award. */
    @ManualAttributes("questWitnesses")
    private final List<String> questWitnesses;
    /** Authoritative time of the encounter event, absent in snapshots from before quest evidence. */
    @ManualAttributes("occurredAt")
    private final Optional<Instant> occurredAt;

    /**
     * Describe a defeat produced by the area simulation.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct eligible contributors
     * @throws IllegalArgumentException if the level or contributor list is invalid
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors) {
        this(npc, template, level, contributors, "", Optional.empty());
    }

    /**
     * Describe a witnessed defeat whose placement was not recorded.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct eligible contributors
     * @param occurredAt original time, empty for an earlier snapshot without time evidence
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors, Optional<Instant> occurredAt) {
        this(npc, template, level, contributors, "", occurredAt);
    }

    /**
     * Describe a witnessed defeat whose event time was not recorded.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct eligible contributors
     * @param placement original authored placement
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors, String placement) {
        this(npc, template, level, contributors, placement, Optional.empty());
    }

    /**
     * Describe a witnessed defeat with its exact original authored placement and time.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct eligible contributors
     * @param occurredAt original event time when known
     * @param placement original authored placement or empty for an unplaced actor or older ledger
     * @throws IllegalArgumentException if the placement, level or contributor list is invalid
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors, String placement,
                     Optional<Instant> occurredAt) {
        this(npc, template, level, contributors, placement, occurredAt,
                contributors.stream().map(Contributor::character).toList());
    }

    /**
     * Describe a witnessed defeat with independent original quest and loot audiences.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct loot-eligible contributors
     * @param occurredAt original event time independent of later booking retries
     * @param questWitnesses all distinct effective participating character addresses
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors, Optional<Instant> occurredAt,
                     List<String> questWitnesses) {
        this(npc, template, level, contributors, "", occurredAt, questWitnesses);
    }

    /**
     * Keep the original authored placement together with both witness audiences.
     * @param npc actual defeated exemplar
     * @param template reusable NPC definition
     * @param level opponent level
     * @param contributors distinct loot-eligible contributors
     * @param placement original placement or empty for an unplaced actor
     * @param occurredAt originally witnessed event time
     * @param questWitnesses all distinct effective participating character addresses
     */
    public NpcDefeat(UUID npc, String template, int level, List<Contributor> contributors, String placement,
                     Optional<Instant> occurredAt, List<String> questWitnesses) {
        super(Objects.requireNonNull(npc, "defeated NPC").toString());
        this.npc = npc;
        this.template = NpcTemplate.requireId(template);
        if (!placement.isEmpty() && !placement.matches("[a-z0-9][a-z0-9_-]*")) {
            throw new IllegalArgumentException("Invalid original defeat placement");
        }
        this.placement = placement;
        this.contributors = List.copyOf(contributors);
        this.questWitnesses = List.copyOf(questWitnesses);
        this.occurredAt = Objects.requireNonNull(occurredAt);
        var characters = new HashSet<String>();
        if (level < 1 || this.questWitnesses.isEmpty()
                || this.questWitnesses.stream().anyMatch(witness -> !CHARACTER.matcher(witness).matches())
                || new HashSet<>(this.questWitnesses).size() != this.questWitnesses.size()
                || this.contributors.stream().anyMatch(contributor -> !characters.add(contributor.character()))
                || !new HashSet<>(this.questWitnesses).containsAll(characters)) {
            throw new IllegalArgumentException("Invalid defeat participants or opponent level");
        }
        this.level = level;
    }

    /**
     * Restore a defeat from the area that witnessed it.
     * @param attributes saved identity and contributions
     * @throws IllegalArgumentException if the saved identity, opponent or contributors are invalid
     */
    @RestoreConstructor
    NpcDefeat(Attributes attributes) {
        this(UUID.fromString(attributes.require("name", String.class)), attributes.require("template", String.class),
                attributes.require("level", BigInteger.class).intValueExact(), readContributors(attributes),
                attributes.valueOr("placement", String.class, ""),
                Optional.ofNullable(attributes.valueOr("occurredAt", String.class, null)).map(Instant::parse),
                readWitnesses(attributes));
        if (!npc.toString().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Non-canonical defeat identity");
        }
    }

    /**
     * Read the saved loot-qualified contributions without assuming the quest list is present.
     * @param attributes saved defeat
     * @return original loot recipients and contribution details
     */
    private static List<Contributor> readContributors(Attributes attributes) {
        return attributes.map().requireList("contributors", AttributeMap.class).stream().map(Contributor::read).toList();
    }

    /**
     * Recover older defeats using their only recorded participant evidence.
     * @param attributes saved defeat
     * @return original witnesses, or the older loot audience where no separate witness list was saved
     */
    private static List<String> readWitnesses(Attributes attributes) {
        return attributes.map().values().containsKey("questWitnesses")
                ? attributes.map().requireList("questWitnesses", String.class)
                : readContributors(attributes).stream().map(Contributor::character).toList();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("template", template);
        if (!placement.isEmpty()) {
            attributes.put("placement", placement);
        }
        attributes.put("level", level);
        attributes.put("contributors", contributors.stream().map(Contributor::attributes).toList());
        attributes.put("questWitnesses", questWitnesses);
        occurredAt.ifPresent(time -> attributes.put("occurredAt", time.toString()));
    }

    /**
     * A character credited with effective participation.
     * @param character canonical character address
     * @param level character level at the defeat
     * @param highestCircleLevel level of the highest eligible character in that circle
     * @param effective points credited by the simulation
     */
    public record Contributor(String character, int level, int highestCircleLevel, long effective) {
        /** Reject an identity or level outside the ordinary reward model. */
        public Contributor {
            if (!CHARACTER.matcher(character).matches() || level < 1 || highestCircleLevel < level || effective < 1) {
                throw new IllegalArgumentException("Invalid victory contributor");
            }
        }

        /** @return the participant fields stored with the defeat */
        AttributeMap attributes() {
            return new AttributeMap(Map.of("character", character, "level", level,
                    "highestCircleLevel", highestCircleLevel, "effective", effective));
        }

        /**
         * Resolve a participant previously recorded by the simulation.
         * @param attributes saved contribution
         * @return validated participant
         */
        static Contributor read(AttributeMap attributes) {
            return new Contributor(attributes.require("character", String.class),
                    attributes.require("level", BigInteger.class).intValueExact(),
                    attributes.require("highestCircleLevel", BigInteger.class).intValueExact(),
                    attributes.require("effective", BigInteger.class).longValueExact());
        }
    }
}
