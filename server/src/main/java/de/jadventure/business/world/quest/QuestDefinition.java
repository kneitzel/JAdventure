package de.jadventure.business.world.quest;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Versioned authoring definition for an assignment with one proven victory objective.
 *
 * <p>The definition binds a stable key and version to the speaker, offer text and objective.
 * Its terms give the reputation, reward and time constraints for the offer. Acceptance
 * creates a personal {@link QuestRun} based on that revision. Editing the current definition
 * changes subsequent offers.</p>
 */
@Getter
@Accessors(fluent = true)
public final class QuestDefinition extends GameObject {
    /** Version offered to new characters. Accepted runs embed the whole definition. */
    @ManualAttributes("version")
    private final long version;
    /** Display title and original dialogue text. */
    @ManualAttributes("text")
    private final Text text;
    /** Template allowed to offer the quest. */
    @StoredAttribute("speaker")
    private final String speaker;
    /** Template accepting turn-in, defaulting to the original giver for older quests. */
    @ManualAttributes("recipient")
    private final String recipient;
    /** Original personally claimed item required at turn-in, or empty for proof-only quests. */
    @ManualAttributes("delivery")
    private final String delivery;
    /** Previously completed quest required for this next step, or empty. */
    @ManualAttributes("requiredQuest")
    private final String requiredQuest;
    /** Confirmed carried or equipped template needed before acceptance, or empty. */
    @ManualAttributes("requiredItem")
    private final String requiredItem;
    /** Original recipe required to produce that exact item personally, or empty. */
    @ManualAttributes("requiredRecipe")
    private final String requiredRecipe;
    /** Whether the character needs a confirmed profession. */
    @ManualAttributes("requiredProfession")
    private final boolean requiredProfession;
    /** Eligible supplier template, count and personal guide destination. */
    @ManualAttributes("objective")
    private final Objective objective;
    /** Faction participation rule and personal payout. */
    @ManualAttributes("terms")
    private final Terms terms;

    /**
     * Validate the complete authored assignment before it can be offered.
     * @param key stable quest key
     * @param version positive authored revision
     * @param text player-visible title, offer and progress description
     * @param speaker canonical NPC template address
     * @param objective exact source and its destination guidance
     * @param terms duration, acceptance condition and awards
     * @throws IllegalArgumentException if the key, version or speaker identity is invalid
     */
    public QuestDefinition(String key, long version, Text text, String speaker, Objective objective, Terms terms) {
        this(key, version, text, speaker, objective, terms, speaker, "", "", "", "", false);
    }

    /**
     * Validate an assignment with its own turn-in contact and optional personally claimed material.
     * @param key stable quest key
     * @param version positive authored revision
     * @param text original player-facing prose
     * @param speaker canonical giver template address
     * @param objective exact source and its destination guidance
     * @param terms duration, acceptance condition and awards
     * @param recipient template accepting completed objectives
     * @param delivery original personal loot template or empty for no delivery
     * @param requiredQuest completed predecessor key or empty
     * @param requiredItem owned item required to start or empty
     * @param requiredRecipe own confirmed source recipe for the exact required item or empty
     * @param requiredProfession whether the character must have chosen a profession
     * @throws IllegalArgumentException if the revision, keys or addresses are invalid
     */
    public QuestDefinition(String key, long version, Text text, String speaker, Objective objective, Terms terms,
                           String recipient, String delivery, String requiredQuest, String requiredItem,
                           String requiredRecipe, boolean requiredProfession) {
        super(requireKey(key));
        if (version < 1) {
            throw new IllegalArgumentException("Quest version must be positive");
        }
        this.version = version;
        this.text = Objects.requireNonNull(text);
        this.speaker = NpcTemplate.requireId(speaker);
        this.recipient = NpcTemplate.requireId(recipient);
        this.delivery = delivery.isEmpty() ? "" : ItemTemplate.requireId(delivery);
        this.requiredQuest = requiredQuest.isEmpty() ? "" : requireKey(requiredQuest);
        this.requiredItem = requiredItem.isEmpty() ? "" : ItemTemplate.requireId(requiredItem);
        if (!requiredRecipe.isEmpty() && (this.requiredItem.isEmpty() || !requiredRecipe.matches("[a-z][a-z0-9_-]{0,62}"))) {
            throw new IllegalArgumentException("Required quest recipe needs a valid recipe key and item template");
        }
        this.requiredRecipe = requiredRecipe;
        this.requiredProfession = requiredProfession;
        if (key.equals(requiredQuest)) {
            throw new IllegalArgumentException("Quest requires itself");
        }
        this.objective = Objects.requireNonNull(objective);
        this.terms = Objects.requireNonNull(terms);
    }

    /**
     * Restore the immutable revision with the original terms and text.
     * @param attributes saved authored assignment
     * @param speaker saved speaker value
     * @throws IllegalArgumentException if its authored fields are invalid
     * @throws ArithmeticException if a numeric field cannot be represented
     */
    @RestoreConstructor
    QuestDefinition(Attributes attributes, String speaker) {
        this(attributes.require("name", String.class), number(attributes.map(), "version"),
                Text.read(attributes.require("text", AttributeMap.class)), speaker,
                Objective.read(attributes.require("objective", AttributeMap.class)),
                Terms.read(attributes.require("terms", AttributeMap.class)), attributes.valueOr("recipient",
                String.class, attributes.require("speaker", String.class)), attributes.valueOr("delivery",
                String.class, ""), attributes.valueOr("requiredQuest", String.class, ""),
                attributes.valueOr("requiredItem", String.class, ""), attributes.valueOr("requiredRecipe",
                String.class, ""), attributes.valueOr("requiredProfession", Boolean.class, false));
    }

    /**
     * Require an ASCII key that can be used as a stable quest or faction identifier.
     * @param key authored identifier
     * @return canonical key
     * @throws IllegalArgumentException if the key is not canonical
     */
    static String requireKey(String key) {
        if (!key.matches("[a-z][a-z0-9-]{0,62}")) {
            throw new IllegalArgumentException("Invalid quest or faction key");
        }
        return key;
    }

    /**
     * Read a checked integral attribute.
     * @param map source fields
     * @param key exact numeric field
     * @return representable long
     * @throws ArithmeticException if its value does not fit
     */
    private static long number(AttributeMap map, String key) {
        return map.require(key, BigInteger.class).longValueExact();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("version", version);
        attributes.put("text", text.attributes());
        if (!recipient.equals(speaker)) {
            attributes.put("recipient", recipient);
        }
        if (!delivery.isEmpty()) {
            attributes.put("delivery", delivery);
        }
        if (!requiredQuest.isEmpty()) {
            attributes.put("requiredQuest", requiredQuest);
        }
        if (!requiredItem.isEmpty()) {
            attributes.put("requiredItem", requiredItem);
        }
        if (!requiredRecipe.isEmpty()) {
            attributes.put("requiredRecipe", requiredRecipe);
        }
        if (requiredProfession) {
            attributes.put("requiredProfession", true);
        }
        attributes.put("objective", objective.attributes());
        attributes.put("terms", terms.attributes());
    }

    /**
     * Authored player-facing text, limited to one bounded value per purpose.
     * @param title assignment title
     * @param offer proposal text
     * @param goal objective description without secret position or identity data
     */
    public record Text(String title, String offer, String goal) {
        /** Reject missing or oversized text before it can become a wire payload. */
        public Text {
            validate(title, 80);
            validate(offer, 480);
            validate(goal, 240);
        }

        /**
         * Enforce the authored text limit and reject control characters.
         * @param value text field
         * @param limit maximum UTF-16 length
         */
        private static void validate(String value, int limit) {
            if (value.isBlank() || value.length() > limit || value.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid quest text");
            }
        }

        /** @return original three text fields */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("title", title, "offer", offer, "goal", goal));
        }

        /**
         * Restore validated text from authored fields.
         * @param map saved text
         * @return authored text
         */
        private static Text read(AttributeMap map) {
            return new Text(map.require("title", String.class), map.require("offer", String.class),
                    map.require("goal", String.class));
        }
    }

    /**
     * Original victory evidence and the cell that may be released only after personal exploration.
     * @param supplier canonical NPC template that provides eligible victories
     * @param area exact authored target area
     * @param east east coordinate of the fixed guide point
     * @param north north coordinate of the fixed guide point
     * @param required number of distinct confirmed victories
     */
    public record Objective(String supplier, AreaId area, int east, int north, int required) {
        /** Validate the source, bounded wire coordinates and count. */
        public Objective {
            NpcTemplate.requireId(supplier);
            Objects.requireNonNull(area);
            if (east < 0 || east >= 32768 || north < 0 || north >= 32768 || required < 1 || required > 100) {
                throw new IllegalArgumentException("Invalid quest objective");
            }
        }

        /** @return exact saved objective and guide point */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("supplier", supplier, "area", area.value(), "east", east,
                    "north", north, "required", required));
        }

        /**
         * Restore the stable objective with checked coordinates and count.
         * @param map saved objective fields
         * @return validated objective
         */
        private static Objective read(AttributeMap map) {
            return new Objective(map.require("supplier", String.class), new AreaId(map.require("area", String.class)),
                    Math.toIntExact(number(map, "east")), Math.toIntExact(number(map, "north")),
                    Math.toIntExact(number(map, "required")));
        }
    }

    /**
     * Faction and single confirmed payout associated with a run.
     * @param faction stable faction key
     * @param minimumReputation minimum standing at acceptance and turn-in
     * @param reputation fixed change applied once at turn-in
     * @param experience fixed experience awarded once
     * @param timeLimit lifetime of an accepted run in seconds
     * @param repeatable whether another run may follow completion
     */
    public record Terms(String faction, int minimumReputation, int reputation, long experience, long timeLimit,
                        boolean repeatable) {
        /** Validate standing and time before a draft can be offered. */
        public Terms {
            requireKey(faction);
            if (minimumReputation < -1000 || minimumReputation > 1000 || reputation < -1000 || reputation > 1000
                    || experience < 0 || experience > 1_000_000 || timeLimit < 1
                    || timeLimit > Duration.ofDays(7).toSeconds()) {
                throw new IllegalArgumentException("Invalid quest terms");
            }
        }

        /** @return saved acceptance condition, lifetime and award */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("faction", faction, "minimumReputation", minimumReputation,
                    "reputation", reputation, "experience", experience, "timeLimit", timeLimit,
                    "repeatable", repeatable));
        }

        /**
         * Restore terms as originally authored.
         * @param map saved terms
         * @return validated terms
         */
        private static Terms read(AttributeMap map) {
            return new Terms(map.require("faction", String.class), Math.toIntExact(number(map, "minimumReputation")),
                    Math.toIntExact(number(map, "reputation")), number(map, "experience"), number(map, "timeLimit"),
                    map.require("repeatable", Boolean.class));
        }
    }
}
