package de.jadventure.application.world;

import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.craft.CraftRecipe;
import de.jadventure.business.world.craft.GatheringSite;
import de.jadventure.business.world.craft.GatheringStock;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.exploration.Exploration;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.EquipmentProfile;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.CharacterDeletion;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.QuestCatalog;
import de.jadventure.business.world.reward.RewardBook;
import de.jadventure.business.world.social.IgnoredCharacters;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.trade.TradeCommit;
import de.jadventure.business.world.trade.TradeReceipt;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.business.world.travel.ClusterJourney;
import de.jadventure.business.world.wizard.WizardRecord;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * Defines stable storage addresses for game objects that have their own snapshots.
 *
 * <p>Rules return slash-separated addresses, for example {@code player/robin}, {@code map/orkvillage}
 * or {@code instance/<uuid>}. The first matching rule in declaration order applies to a concrete type
 * and its subclasses. Place a more specific rule before a broader one when the two would otherwise
 * match the same object. The values used by a rule must represent a stable identity.</p>
 *
 * <p>{@link Persistence#save(GameObject)} requires a matching rule. An object stored only as part of
 * another object's attributes can have a restoration binding without a storage address of its own.
 * {@link #requireLoadAddress(GameObject, String)} enforces an exact address for rules that opt in.
 * For example, an instance must load under its own UUID. A player snapshot may be read from a
 * different address. The shared directory's handling of such aliases belongs to {@link ObjectManagement}.</p>
 *
 * @see Id
 */
enum PersistenceId {
    /** Original private character deletion outcome. */
    CHARACTER_DELETION(CharacterDeletion.class, CharacterDeletion::id, true),
    /** A player is addressed by its lowercased name. */
    PLAYER(Player.class, player -> "player/" + player.name().toLowerCase(Locale.ROOT), false),
    /** A map is addressed by its key. */
    MAP(Map.class, map -> "map/" + map.name(), true),
    /** A zone is addressed by its map key. */
    ZONE(Zone.class, zone -> "zone/" + zone.map().name(), true),
    /** An instance is addressed by its stable UUID. */
    INSTANCE(Instance.class, instance -> "instance/" + instance.instanceId(), true),
    /** Personal terrain memory is addressed by exact player and area identity. */
    EXPLORATION(Exploration.class, Exploration::id, true),
    /** Independently versioned confirmed character currency. */
    WALLET(Wallet.class, Wallet::id, true),
    /** Registered merchant stock and owned buyback holds. */
    MARKET(Market.class, Market::id, true),
    /** Write-once proposal binding committed with the original order. */
    TRADE_COMMIT(TradeCommit.class, TradeCommit::id, true),
    /** Exact confirmed cart or swap result. */
    TRADE_RECEIPT(TradeReceipt.class, TradeReceipt::id, true),
    /** A reusable NPC template is addressed by its key. */
    NPC(NpcTemplate.class, template -> "npc/" + template.key(), true),
    /** Single published equipment valuation definition. */
    EQUIPMENT_PROFILE(EquipmentProfile.class, profile -> EquipmentProfile.ADDRESS, true),
    /** A reusable item template is addressed by its key. */
    ITEM_TEMPLATE(ItemTemplate.class, template -> "item/" + template.key(), true),
    /** Ordinary encounters share an atomically committed personal reward book. */
    REWARD(RewardBook.class, book -> "reward/" + book.name(), true),
    /** Published quest rules use one authoring root. */
    QUEST_CATALOG(QuestCatalog.class, catalog -> QuestCatalog.ADDRESS, true),
    /** Quest history and reputation belong to exactly one character. */
    QUEST_BOOK(QuestBook.class, QuestBook::address, true),
    /** Confirmed journeys use the same canonical name as the player snapshot. */
    TRAVEL(TravelJournal.class, journal -> "travel/" + journal.name(), true),
    /** One original paid cross-node journey and its terminal disposition. */
    CLUSTER_JOURNEY(ClusterJourney.class, ClusterJourney::address, true),
    /** Private mute choices are keyed by the owner's stable player address. */
    IGNORE(IgnoredCharacters.class, list -> "ignore/" + list.name(), true),
    /** Authored recipe used by a nearby crafting station. */
    RECIPE(CraftRecipe.class, CraftRecipe::address, true),
    /** Offline definition for one finite shared resource. */
    GATHERING_SITE(GatheringSite.class, GatheringSite::address, true),
    /** Versioned shared remainder independent of the offline source. */
    GATHERING_STOCK(GatheringStock.class, GatheringStock::address, true),
    /** Private occupation and work history. */
    CRAFT_BOOK(CraftBook.class, CraftBook::address, true),
    /** Private run admission and terminal markers share one world directory. */
    RUN_BOOK(RunBook.class, book -> RunBook.ADDRESS, true),
    /** Offline definitions of private entrances and stages. */
    RUN_CATALOG(RunCatalog.class, catalog -> RunCatalog.ADDRESS, true),
    /** Original privileged action receipt with the exact operator and area. */
    WIZARD_RECORD(WizardRecord.class, WizardRecord::address, true);

    /** Game object type handled by this rule, including subclasses. */
    private final Class<? extends GameObject> type;

    /** Computes the address after adapting the object to the rule's type. */
    private final Function<GameObject, String> id;
    /** Whether the stored address is part of the object's identity. */
    private final boolean exactLoadAddress;

    /**
     * Bind an address function to the class it accepts.
     * @param type game object type handled by the rule
     * @param id function that derives the address
     * @param exactLoadAddress whether to reject snapshots stored under another address
     * @param <T> game object type accepted by the function
     */
    <T extends GameObject> PersistenceId(Class<T> type, Function<T, String> id, boolean exactLoadAddress) {
        this.type = type;
        this.id = object -> id.apply(type.cast(object));
        this.exactLoadAddress = exactLoadAddress;
    }

    /**
     * Derive a standalone snapshot address with the first matching rule in declaration order.
     * @param object game object to save
     * @return derived snapshot address
     * @throws IllegalArgumentException if no address rule matches the object
     */
    static String getId(GameObject object) {
        return findId(object).orElseThrow(() -> new IllegalArgumentException("Object cannot be saved"));
    }

    /**
     * Look up the standalone address rule for a game object or its superclass.
     * @param object game object whose address to derive
     * @return derived address when there is an applicable rule
     */
    static Optional<String> findId(GameObject object) {
        return findRule(object).map(rule -> rule.id.apply(object));
    }

    /**
     * Reject a mismatched storage address for a type that requires exact identity.
     * @param object restored game object
     * @param address address of the snapshot
     * @throws IllegalArgumentException if the object's address is required and differs
     */
    static void requireLoadAddress(GameObject object, String address) {
        findRule(object).filter(rule -> rule.exactLoadAddress).ifPresent(rule -> {
            if (!rule.id.apply(object).equals(address)) {
                throw new IllegalArgumentException("Saved object does not match its address");
            }
        });
    }

    /**
     * Find the first matching address rule in declaration order.
     * @param object object to match
     * @return matching rule, if any
     */
    private static Optional<PersistenceId> findRule(GameObject object) {
        for (PersistenceId rule : values()) {
            if (rule.type.isInstance(object)) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }
}
