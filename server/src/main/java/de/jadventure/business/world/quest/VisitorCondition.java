package de.jadventure.business.world.quest;

import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;

/**
 * Check a contact's authored condition against one visitor's confirmed faction facts.
 *
 * <p>The faction key is evaluated in the direction from the contact to the visitor.
 * Rank measures membership status independently of reputation. Evaluation is pure.
 * Callers obtain the facts from the same authoritative book for preview and confirmation.</p>
 */
public record VisitorCondition(String faction, int minimumStanding, int minimumRank, Membership membership,
                               boolean negated) {
    /** A membership rank of zero means that the character does not belong to the faction. */
    public static final int NO_RANK = 0;
    /** Greatest authored membership rank. */
    private static final int MAX_RANK = 100;

    /** Validate the authored operands before evaluating either a preview or a confirmation. */
    public VisitorCondition {
        QuestDefinition.requireKey(faction);
        Objects.requireNonNull(membership, "membership");
        checkRank(minimumRank);
        if (minimumStanding < -1000 || minimumStanding > 1000) {
            throw new IllegalArgumentException("Invalid visitor condition");
        }
    }

    /**
     * Validate the common rank range for conditions, grants and restored receipts.
     * @param rank membership rank, including zero for an absent membership
     * @throws IllegalArgumentException if the rank is outside the supported range
     */
    static void checkRank(int rank) {
        if (rank < NO_RANK || rank > MAX_RANK) {
            throw new IllegalArgumentException("Invalid membership rank");
        }
    }

    /**
     * Evaluate the condition with the given previously confirmed facts.
     * @param facts facts scoped to this faction and to the visiting character
     * @return the result or an error when the supplied facts cannot be used
     */
    public Outcome evaluate(Facts facts) {
        if (facts == null || !faction.equals(facts.faction())) {
            return Outcome.ERROR;
        }
        boolean matches = facts.standing() >= minimumStanding && facts.rank() >= minimumRank
                && membership.accepts(facts.rank() > NO_RANK);
        return matches != negated ? Outcome.PASSED : Outcome.FAILED;
    }

    /** {@return the authored operands for the owning definition's attribute map} */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("faction", faction, "standing", minimumStanding, "rank", minimumRank,
                "membership", membership.name(), "negated", negated));
    }

    /**
     * Restore and validate the typed condition held by a contact definition.
     * @param attributes saved authored operands
     * @return validated condition usable for either preview or confirmation
     */
    public static VisitorCondition read(AttributeMap attributes) {
        return new VisitorCondition(attributes.require("faction", String.class),
                attributes.require("standing", BigInteger.class).intValueExact(),
                attributes.require("rank", BigInteger.class).intValueExact(),
                Membership.valueOf(attributes.require("membership", String.class)),
                attributes.require("negated", Boolean.class));
    }

    /**
     * Exact personal facts used by a contact decision.
     * @param faction directed faction key from the contact's perspective
     * @param standing confirmed reputation with this faction
     * @param rank confirmed membership rank, zero for a nonmember
     */
    public record Facts(String faction, int standing, int rank) {
        /** Reject facts outside the supported standing and rank ranges. */
        public Facts {
            QuestDefinition.requireKey(faction);
            checkRank(rank);
            if (standing < -1000 || standing > 1000) {
                throw new IllegalArgumentException("Invalid visitor facts");
            }
        }
    }

    /** Select a condition's membership requirement independently of its rank and standing. */
    public enum Membership {
        /** Membership is irrelevant to this condition. */
        ANY,
        /** The visitor must be a member. */
        MEMBER,
        /** The visitor must not be a member. */
        NONMEMBER;

        /**
         * Check a membership fact from the visiting character.
         * @param present whether the visitor currently belongs to the faction
         * @return whether the fact satisfies the authored choice
         */
        private boolean accepts(boolean present) {
            return this == ANY || present == (this == MEMBER);
        }
    }

    /** Distinguished outcomes shared by the offer and price evaluators. */
    public enum Outcome {
        /** The authored condition accepts the visitor. */
        PASSED,
        /** The authored condition rejects the visitor. */
        FAILED,
        /** The evaluation failed without deciding eligibility. */
        ERROR
    }
}
