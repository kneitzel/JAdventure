package de.jadventure.business.world.combat;

import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.player.Possessions.Hand;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves typed combat references to server-owned rules and their confirmed equipment inputs.
 *
 * <p>Call {@link #resolve(CombatActionId, Map, Optional)} with the confirmed equipment in hand and the
 * player's optional career. A returned {@link Profile} gives the effect, range, cost and timing.
 * An absent profile means the registered action cannot use the supplied inputs.
 * {@link #trainedFor(CombatActionId, Optional)} checks the class requirement separately.</p>
 *
 * <p>Profiles capture the applicable rule before the application coordinates permission, payment
 * and world-state changes. {@link DamageResolution} owns the arithmetic for a single resolved impact.</p>
 */
public final class CombatActions {
    /** Registered, independently implemented rules. */
    private static final Map<CombatActionId, Rule> RULES = Map.ofEntries(
            Map.entry(CombatActionId.ATTACK, CombatActions::normalAttack),
            Map.entry(CombatActionId.BLOCK, CombatActions::shieldBlock),
            Map.entry(CombatActionId.HEAL, hands -> Optional.of(new Profile(Effect.HEAL, 4, 2, 8, 1, 1, 0, null))),
            Map.entry(CombatActionId.CHANNEL_HEAL, hands -> Optional.of(new Profile(Effect.HEAL, 4, 2, 4, 2, 3, 2, null))),
            Map.entry(CombatActionId.PROVOKE, hands -> Optional.of(new Profile(Effect.PROVOKE, 4, 2, 1, 1, 1, 0, null))),
            Map.entry(CombatActionId.WARRIOR_STRIKE, hands -> swordTechnique(hands, 4, 10)),
            Map.entry(CombatActionId.RECKLESS_STRIKE, hands -> swordTechnique(hands, 6, 14)
                    .map(rule -> rule.withPayment(3, 40))),
            Map.entry(CombatActionId.FIREBALL, hands -> Optional.of(new Profile(Effect.DAMAGE, 5, 10, 9, 2, 1, 0, null))),
            Map.entry(CombatActionId.RENEWAL, hands -> Optional.of(new Profile(Effect.HEAL, 4, 2, 8, 1, 6, 2, null))),
            Map.entry(CombatActionId.RESTORING_AURA, hands -> Optional.of(new Profile(Effect.AURA, 4, 3, 4, 1, 1, 0, null).withPayment(0, 20))),
            Map.entry(CombatActionId.QUICK_STRIKE, hands -> swordTechnique(hands, 5, 7)),
            Map.entry(CombatActionId.LAY_HANDS, hands -> Optional.of(new Profile(Effect.HEAL, 1, 12, 32, 1, 1, 0, null))));

    /** Class authorities attached to the five class-specific techniques. */
    private static final Map<CombatActionId, Profession> CLASS_RULES = Map.of(
            CombatActionId.WARRIOR_STRIKE, Profession.WARRIOR, CombatActionId.RECKLESS_STRIKE, Profession.WARRIOR,
            CombatActionId.FIREBALL, Profession.MAGE,
            CombatActionId.RENEWAL, Profession.PRIEST, CombatActionId.RESTORING_AURA, Profession.PRIEST,
            CombatActionId.QUICK_STRIKE, Profession.ROGUE,
            CombatActionId.LAY_HANDS, Profession.PALADIN);

    /** Stateless server rule registry. */
    private CombatActions() {
    }

    /**
     * Determine the registered rule's actual profile for the confirmed hands.
     * @param id registered action key
     * @param hands inventory service's confirmed equipment
     * @return profile with the required piece identity, or empty when equipment cannot perform the action
     */
    public static Optional<Profile> resolve(CombatActionId id, Map<Hand, ItemPiece> hands) {
        return resolve(id, hands, Optional.empty());
    }

    /**
     * Resolve a registered technique from the confirmed class and equipment.
     * @param id registered action key
     * @param hands inventory service's confirmed equipment
     * @param career confirmed profession and independently trained direction
     * @return profile with the original equipment identity if the actor can perform the technique
     */
    public static Optional<Profile> resolve(CombatActionId id, Map<Hand, ItemPiece> hands, Optional<Career> career) {
        if (!trainedFor(id, career)) {
            return Optional.empty();
        }
        var profile = RULES.get(Objects.requireNonNull(id, "action ID")).resolve(hands);
        if (CLASS_RULES.containsKey(id) && career.filter(confirmed -> !confirmed.active().isEmpty()).isPresent()) {
            return profile.map(rule -> new Profile(rule.effect(), rule.range(), rule.cost(), rule.amount() + 2,
                    rule.windup(), rule.pulses(), rule.interval(), rule.equipment(), rule.healthCost(), rule.cooldown()));
        }
        return profile;
    }

    /**
     * Check the required class independently of a missing weapon or resource.
     * @param id registered action key
     * @param career currently confirmed class, if selected
     * @return whether the class is authorized for the action
     */
    public static boolean trainedFor(CombatActionId id, Optional<Career> career) {
        Profession required = CLASS_RULES.get(id);
        return required == null || career.filter(confirmed -> confirmed.profession() == required).isPresent();
    }

    /**
     * Bind a close-range class action to a confirmed main-hand blade.
     * @param hands current confirmed hand assignments
     * @param cost required class resource per release
     * @param amount amount of direct damage
     * @return equipment-bound profile or an unavailable action
     */
    private static Optional<Profile> swordTechnique(Map<Hand, ItemPiece> hands, int cost, int amount) {
        ItemPiece blade = hands.get(Hand.MAIN);
        return blade != null && blade.kind() == Kind.SWORD && (blade.wear() == null || blade.wear().remaining() > 0)
                ? Optional.of(new Profile(Effect.DAMAGE, 1, cost, amount, 1, 1, 0, blade.pieceId())) : Optional.empty();
    }

    /**
     * Resolve the normal strike from the confirmed main hand.
     * @param hands confirmed equipment
     * @return strike with the bound equipment identity when applicable
     */
    private static Optional<Profile> normalAttack(Map<Hand, ItemPiece> hands) {
        ItemPiece main = hands.get(Hand.MAIN);
        return weapon(main).map(type -> new Profile(Effect.DAMAGE, type.range, type.cost, type.amount, 2, 1, 0,
                main == null ? null : main.pieceId()));
    }

    /**
     * Bind an actual separately equipped off-hand blade.
     * @param hands current confirmed hand assignments
     * @return exact blade UUID, when the off-hand slot is occupied by one
     */
    public static Optional<UUID> offHand(Map<Hand, ItemPiece> hands) {
        return Optional.ofNullable(hands.get(Hand.OFF)).filter(item -> item.kind() == Kind.OFF_HAND_BLADE
                        && (item.wear() == null || item.wear().remaining() > 0))
                .map(ItemPiece::pieceId);
    }

    /**
     * Classify the original confirmed weapon by its stable authored identity.
     * @param main confirmed main hand or null
     * @return weapon profile, or empty for a held nonweapon
     */
    public static Optional<Weapon> weapon(ItemPiece main) {
        if (main == null) {
            return Optional.of(Weapon.FIST);
        }
        if (main.wear() != null && main.wear().remaining() == 0) {
            return Optional.empty();
        }
        Weapon type = switch (main.templateId()) {
            case "item:starter-wand" -> Weapon.WAND;
            case "item:starter-staff" -> Weapon.STAFF;
            case "item:starter-dagger" -> Weapon.DAGGER;
            case "item:starter-mace" -> Weapon.MACE;
            case "item:starter-bow" -> Weapon.BOW;
            default -> switch (main.kind()) {
                case SWORD -> Weapon.SWORD;
                case TWO_HANDED -> Weapon.TWO_HANDED;
                default -> null;
            };
        };
        return Optional.ofNullable(type);
    }

    /** Registered main-hand rules, independent of the user-visible item names. */
    public enum Weapon {
        /** Empty hand. */
        FIST(1, 1, 6, 2),
        /** Ordinary blade. */
        SWORD(1, 2, 12, 2),
        /** Heavier extended reach armament. */
        TWO_HANDED(2, 3, 16, 3),
        /** Wand with a short ranged attack. */
        WAND(4, 0, 9, 2),
        /** Staff with reach and higher energy cost. */
        STAFF(2, 0, 11, 3),
        /** Brief recovery close-range dagger. */
        DAGGER(1, 2, 8, 1),
        /** Slow close-range mace. */
        MACE(1, 3, 14, 3),
        /** Ranged weapon that requires a separately confirmed ammunition transaction. */
        BOW(6, 3, 13, 3);

        /** Maximum attack distance in grid cells. */
        private final int range;
        /** Resource cost of the ordinary attack. */
        private final int cost;
        /** Original impact before effective-attribute adjustments. */
        private final int amount;
        /** Completed simulation steps before the next ordinary attack. */
        private final int recovery;

        /**
         * Register the fixed terms used when resolving this weapon.
         * @param range maximum attack distance in cells
         * @param cost resource cost
         * @param amount unrated impact size
         * @param recovery completed recovery steps
         */
        Weapon(int range, int cost, int amount, int recovery) {
            this.range = range;
            this.cost = cost;
            this.amount = amount;
            this.recovery = recovery;
        }

        /** @return required authored ammunition family, or an empty string for a nonprojectile attack */
        public String ammunition() {
            return this == BOW ? "item:starter-arrows" : "";
        }

        /** @return completed recovery steps after release before an ordinary attack may start */
        public int recovery() {
            return recovery;
        }
    }

    /**
     * Bind the defensive action to the confirmed shield in the correct hand.
     * @param hands confirmed equipment
     * @return block profile, empty without a confirmed shield
     */
    private static Optional<Profile> shieldBlock(Map<Hand, ItemPiece> hands) {
        ItemPiece shield = hands.get(Hand.OFF);
        return shield != null && shield.kind() == Kind.SHIELD
                ? Optional.of(new Profile(Effect.BLOCK, 0, 1, 4, 1, 1, 0, shield.pieceId())) : Optional.empty();
    }

    /** Business role required of the target and kind of effect to stage. */
    public enum Effect {
        /** Player to a living hostile NPC. */
        DAMAGE,
        /** Player to a lawful registered NPC, which attempts to switch to this exact actor. */
        PROVOKE,
        /** Player to a living current player in the same area, including self. */
        HEAL,
        /** Lasting same-area aura assigned to an authorized living recipient. */
        AURA,
        /** Shield bearer to self. */
        BLOCK
    }

    /**
     * Validated server-owned action profile for one order.
     * @param effect effect kind and permitted target role
     * @param range maximum Manhattan distance in cells
     * @param cost energy consumed per release
     * @param amount damage, healing, provocation strength, or block duration in steps according to the effect
     * @param windup number of complete steps from acceptance to first release
     * @param pulses number of scheduled releases
     * @param interval positive steps between repeated releases, zero for single release actions
     * @param equipment required confirmed piece UUID, null for unarmed or equipment-independent actions
     * @param healthCost additional health that must be paid without causing death
     * @param cooldown personal exclusive delay in ordered steps after a confirmed release
     */
    public record Profile(Effect effect, int range, int cost, int amount, int windup, int pulses, int interval,
                          UUID equipment, int healthCost, int cooldown) {
        /** Validate fixed rule timing, magnitude and cost at registration. */
        public Profile {
            Objects.requireNonNull(effect, "effect");
            if (range < 0 || cost < 0 || amount <= 0 || windup <= 0 || pulses <= 0
                    || healthCost < 0 || cooldown < 0 || (pulses == 1 ? interval != 0 : interval <= 0)) {
                throw new IllegalArgumentException("Invalid combat rule profile");
            }
        }

        /**
         * Construct the established single-pool profile.
         * @param effect registered kind
         * @param range horizontal reach
         * @param cost main resource payment
         * @param amount base magnitude
         * @param windup number of complete preparation steps
         * @param pulses total releases
         * @param interval ordered steps between releases
         * @param equipment required original piece, when applicable
         */
        public Profile(Effect effect, int range, int cost, int amount, int windup, int pulses, int interval, UUID equipment) {
            this(effect, range, cost, amount, windup, pulses, interval, equipment, 0, 0);
        }

        /**
         * Bind extra cost and post-release cooldown to an already registered set of inputs.
         * @param hp nonlethal health payment
         * @param ready delay in steps after successful release
         * @return complete registered behavior
         */
        private Profile withPayment(int hp, int ready) {
            return new Profile(effect, range, cost, amount, windup, pulses, interval, equipment, hp, ready);
        }

    }

    /** Server implementation resolving an action from confirmed equipment. */
    @FunctionalInterface
    private interface Rule {
        /**
         * Resolve the profile for a player currently able to act.
         * @param hands equipment confirmed by possession booking
         * @return resolved profile, or empty if equipment is incompatible
         */
        Optional<Profile> resolve(Map<Hand, ItemPiece> hands);
    }
}
