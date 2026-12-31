package de.jadventure.application.world;

import de.jadventure.application.cluster.ClusterAccess;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.EquipmentProfile;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.craft.GatheringStock;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.reward.RewardBook;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.AttributeRegistry;
import de.jadventure.model.world.GeneratedAttributeRegistry;
import de.jadventure.model.world.Attributes;
import jakarta.inject.Inject;
import io.quarkus.runtime.Startup;
import jakarta.inject.Singleton;

import de.jadventure.business.world.wizard.WizardRecord;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.Optional;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Converts game objects to and from attribute snapshots and coordinates their durable writes.
 *
 * <h2>Independent snapshots</h2>
 * <p>Inject this service to save a root with {@link #save(GameObject)} or restore an independent
 * object with {@link #load(String)}. {@link PersistenceId} defines which roots have their own
 * storage address. {@link Store} handles the storage format and the commit of complete snapshots.
 * The application services that coordinate gameplay changes use staged snapshots and publish live
 * changes according to their respective commit contracts.</p>
 *
 * <p>For restoration, the saved class name selects an explicit binding from {@link AttributeRegistry}.
 * Each binding constructs the concrete type, including any embedded state restored with the same resolver.
 * A restored {@link GameObject} must pass {@linkplain GameObject#validate() validation}. Malformed,
 * incompatible or invalid stored state fails the load. For shared identity and a checked runtime type
 * at the lookup boundary, use {@link ObjectManagement#load(String, Class)}.</p>
 *
 * <h2>Copying and shared definitions</h2>
 * <p>Use {@link #copy(GameObject)} to re-create an object from its current attributes. For example,
 * {@code Player copy = persistence.copy(player);} restores a separate player, including separate
 * inventory state and the original concrete types of embedded items. The copy keeps attribute
 * values such as names and saved IDs. It starts with freshly constructed runtime state and is
 * validated during restoration. Copying neither writes a snapshot nor publishes the copy.
 * A stored reference such as an area's map can still require a read.</p>
 *
 * <p>A managed load uses the directory to share the immutable map definition. A standalone load
 * resolves it through the store. A staged update of an active area keeps the definition already
 * in use by that area.</p>
 *
 * @see GameObject#attributes()
 * @see ObjectManagement
 */
@Singleton
public final class Persistence {
    /** Storage port for snapshots addressed by ID. */
    private final Store store;
    /** Typed constructors for supported snapshots. */
    private final AttributeRegistry registry;
    /** Immutable authored valuation effective for this persistence session. */
    private volatile EquipmentProfile equipmentProfile;
    /** Dedicated once-only initialization for standalone users outside server startup. */
    private final Object equipmentProfileLock = new Object();
    /** Resolver for independent snapshot loads and copies. */
    private final Attributes.Resolver standalone = resolver(null, null);

    /**
     * Configure the store used for addressed snapshots.
     * @param store selected storage adapter
     */
    @Inject
    public Persistence(Store store) {
        this(store, GeneratedAttributeRegistry.INSTANCE);
    }

    /**
     * Configure an explicitly extended set of snapshot types.
     * @param store selected storage adapter
     * @param registry generated registry with any additional bindings
     */
    public Persistence(Store store, AttributeRegistry registry) {
        this.store = Objects.requireNonNull(store, "store");
        this.registry = Objects.requireNonNull(registry, "attribute registry");
    }

    /** Initialize the server's published valuation before admitting its first character. */
    @Startup
    void initializeEquipmentProfile() {
        equipmentProfile();
    }

    /**
     * Resolve the published profile once for this runtime or standalone valuation.
     * @return checked valuation definition shared for this persistence session
     * @throws IllegalArgumentException if the currently published profile cannot be restored
     */
    public EquipmentProfile equipmentProfile() {
        var initialized = equipmentProfile;
        if (initialized != null) {
            return initialized;
        }
        synchronized (equipmentProfileLock) {
            if (equipmentProfile == null) {
                equipmentProfile = readEquipmentProfile();
            }
            return equipmentProfile;
        }
    }

    /**
     * Read the active definition once and preserve legacy behavior when absent.
     * @return startup valuation profile
     * @throws IllegalArgumentException if an authored profile cannot be validated
     */
    private EquipmentProfile readEquipmentProfile() {
        try {
            return load(EquipmentProfile.ADDRESS);
        } catch (NoSuchFileException absent) {
            return EquipmentProfile.standard();
        } catch (IOException | ClassCastException malformed) {
            throw new IllegalArgumentException("Invalid published equipment profile: " + malformed.getMessage(), malformed);
        }
    }

    /**
     * Save a root object and its embedded state under an ID derived from the object.
     * @param object object to save
     * @throws IOException if the snapshot cannot be written
     * @throws IllegalArgumentException if the object is invalid, pending deletion or deleted,
     *                                  the class has no ID rule or restoration binding,
     *                                  or the store rejects the derived ID
     */
    public void save(GameObject object) throws IOException {
        String id = PersistenceId.getId(object);
        AttributeMap attributes = snapshot(object);
        requireStorable(object, attributes);
        store.save(id, attributes);
    }

    /**
     * Expose the cluster authority supplied by the selected store.
     * @return configured cluster authority for this process, if selected
     */
    public Optional<ClusterAccess> cluster() {
        return store.cluster();
    }

    /**
     * Guard one world operation with this process's exact area fence when in cluster mode.
     * @param area original area of the operation
     * @param action ordinary world operation
     * @param <T> ordinary result
     * @return the action's result after validating its authority
     * @throws IOException if the authority or the operation fails
     */
    public <T> T duringArea(AreaId area, ClusterAccess.Operation<T> action) throws IOException {
        var cluster = cluster();
        return cluster.isPresent() ? cluster.orElseThrow().during(area, action) : action.run();
    }

    /**
     * Load an independent object using the binding for the saved class.
     * @param id storage address, for example {@code player/robin}
     * @param <T> game object type inferred at the call site
     * @return restored object of the saved concrete class. The call site checks any narrower assignment type
     * @throws IOException if the snapshot is missing, malformed or cannot restore a game object
     */
    @SuppressWarnings("unchecked")
    public <T extends GameObject> T load(String id) throws IOException {
        // The assignment at the call site checks any narrower type than GameObject.
        return (T) loadSnapshot(id, GameObject.class, standalone);
    }

    /**
     * Restore a managed object with immutable map references shared through its directory.
     * @param id snapshot address
     * @param objects directory of the current server
     * @return restored game object
     * @throws IOException if the snapshot or a referenced map cannot be resolved
     */
    GameObject loadManaged(String id, ObjectManagement objects) throws IOException {
        Class<? extends GameObject> type = id.startsWith("map/") ? Map.class : GameObject.class;
        var restored = loadSnapshot(id, type, resolver(objects, null));
        requireActive(restored);
        return restored;
    }

    /**
     * Prevent publication of a private load whose durable run has ended.
     * @param object candidate object being admitted to the directory
     * @throws IOException if a durable end marker exists or cannot be read
     */
    void requireActive(GameObject object) throws IOException {
        if (object instanceof Instance instance) {
            var id = new AreaId("instance:" + instance.instanceId());
            if (runBook().run(id).filter(run -> run.endedAt().isPresent()).isPresent()) {
                throw new IOException("Private run has ended: " + id.value());
            }
        }
    }

    /**
     * Stage a separate area using the same immutable map currently active on the server.
     * @param area live area guarded by its monitor
     * @return detached candidate with independently restored ground state
     */
    Area copyArea(Area area) {
        return resolver(null, area.map()).restore(snapshot(area), Area.class);
    }

    /**
     * Restore the newest saved ownership on the same immutable character basis.
     * @param player live character
     * @return saved state or the live character before its first save
     * @throws IllegalArgumentException if the saved object has a different character basis
     * @throws IOException if a saved character cannot be read
     */
    Player committedPlayer(Player player) throws IOException {
        try {
            Player saved = load(PersistenceId.getId(player));
            if (!player.sameOwnershipBasis(saved)) {
                throw new IllegalArgumentException("Player attributes differ from the saved player: " + player.name());
            }
            return saved;
        } catch (NoSuchFileException newPlayer) {
            return player;
        }
    }

    /**
     * Save the final live position with the durable ownership, including any previously unacknowledged booking.
     * @param player exact departing character under its visit lock
     * @throws IOException if the current saved ownership cannot be read or the final snapshot cannot be written
     */
    void saveDeparture(Player player) throws IOException {
        saveDeparture(player, null);
    }

    /**
     * Store the final position and optional seat change in one confirmed batch.
     * @param player exact departing character under its visit lock
     * @param runs detached run directory, or null when no seat changes
     * @throws IOException if the current saved ownership or final batch cannot be confirmed
     */
    void saveDeparture(Player player, RunBook runs) throws IOException {
        Player saved;
        try {
            saved = committedPlayer(player);
        } catch (IllegalArgumentException | ClassCastException incompatible) {
            throw new IOException("Saved ownership is incompatible with the departing character", incompatible);
        }
        Player.Ownership confirmed = saved.ownership();
        if (confirmed.snapshotVersion() < player.ownership().snapshotVersion()) {
            throw new IOException("Saved ownership is older than departing character");
        }
        if (runs != null) {
            confirmed = new Player.Ownership(Math.incrementExact(confirmed.snapshotVersion()), confirmed.possessions());
        }
        var snapshot = snapshot(player, confirmed, saved.name());
        requireStorable(player, snapshot);
        if (runs == null) {
            store.save(PersistenceId.getId(player), snapshot);
        } else {
            var updates = new LinkedHashMap<String, AttributeMap>();
            addSnapshot(updates, player, snapshot);
            includeSnapshot(updates, runs);
            store.saveAll(updates);
        }
        player.publishOwnership(confirmed);
    }

    /**
     * Commit a full player snapshot with its receipt and the changed area in one store operation.
     * @param player live player whose unrelated attributes and position are preserved
     * @param ownership staged ownership and order receipt
     * @param displayName last saved display name or the live name if this is the first snapshot
     * @param ground optional detached area snapshot for a ground change
     * @throws IOException if the store rejects or cannot atomically write the batch
     * @throws IllegalArgumentException if a staged root cannot be restored by its registered restoration function
     */
    void commitPossession(Player player, Player.Ownership ownership, String displayName, Area ground) throws IOException {
        commitPossession(player, ownership, displayName, ground, null);
    }

    /**
     * Commit claim consumption with the recipient's exact inventory and receipt in one batch.
     * @param player live player whose unrelated attributes and position are preserved
     * @param ownership staged ownership and order receipt
     * @param displayName previously saved character display name
     * @param rewards detached next reward book version, or null for a rejection
     * @throws IOException if the store rejects or cannot atomically write the batch
     */
    void commitRewardClaim(Player player, Player.Ownership ownership, String displayName, RewardBook rewards)
            throws IOException {
        commitPossession(player, ownership, displayName, null, rewards);
    }

    /**
     * Commit a staged ground update alone using the same installed area version as possession bookings.
     * @param ground detached next area version
     * @throws IOException if the previous version changed or the new version cannot be saved
     */
    void commitGround(Area ground) throws IOException {
        String id = PersistenceId.getId(ground);
        var attributes = snapshot(ground);
        requireStorable(ground, attributes);
        try {
            store.saveAll(java.util.Map.of(id, attributes));
        } catch (IOException failed) {
            try {
                if (attributes.equals(store.load(id))) {
                    return;
                }
            } catch (IOException unreadable) {
                failed.addSuppressed(unreadable);
            }
            throw failed;
        }
    }

    /**
     * Confirm a defeat and all its awards in one store operation.
     * @param area detached next area version with the pending victory consumed
     * @param rewards detached next reward book version
     * @param runs changed private stage and lifetime, or null when no run advances
     * @param quests personal progress recorded by this exact victory
     * @param wallets versioned exact shares of the original copper payout
     * @param owners still-existing account character snapshots authorizing this booking
     * @throws IOException if the store rejects or cannot atomically write the batch
     */
    void commitVictory(Area area, RewardBook rewards, RunBook runs, List<QuestBook> quests, List<Wallet> wallets,
                       Set<String> owners) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        includeSnapshot(snapshots, area);
        includeSnapshot(snapshots, rewards);
        if (runs != null) {
            includeSnapshot(snapshots, runs);
        }
        quests.forEach(quest -> includeSnapshot(snapshots, quest));
        wallets.forEach(wallet -> includeSnapshot(snapshots, wallet));
        store.saveForOwners(snapshots, owners);
    }

    /**
     * Confirm a private loot preference or a batch receipt that changed no inventory.
     * @param rewards exact next reward book version
     * @throws IOException if a conflicting owner action or storage failure prevents publication
     */
    void commitLootState(RewardBook rewards) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        includeSnapshot(snapshots, rewards);
        store.saveAll(snapshots);
    }

    /**
     * Restore the run index without loading any runtime area from it.
     * @return existing directory or an empty directory on first use
     * @throws IOException if a present index cannot be read safely
     */
    RunBook runBook() throws IOException {
        try {
            return load(RunBook.ADDRESS);
        } catch (NoSuchFileException absent) {
            return new RunBook();
        }
    }

    /**
     * Book an exact private-run change and any affected instance and player state together.
     * @param runs next index, or null when only opening an existing door without a run change
     * @param area detached changed instance, or null for a directory-only change
     * @param owner player snapshot carrying a consumed key, or null when no key is consumed
     * @throws IOException if any checked snapshot cannot commit
     */
    void commitPrivate(RunBook runs, Instance area, TradePlayer owner) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        if (runs != null) {
            includeSnapshot(snapshots, runs);
        }
        if (area != null) {
            includeSnapshot(snapshots, area);
        }
        if (owner != null) {
            addSnapshot(snapshots, owner.live(), snapshot(owner.live(), owner.ownership(), owner.displayName()));
        }
        store.saveAll(snapshots);
    }

    /**
     * Restore only the authorized character's quest history, with an empty first-run default.
     * @param character exact canonical character
     * @return the book for that character
     * @throws IOException if a saved book is unreadable
     */
    QuestBook questBook(String character) throws IOException {
        try {
            return load(QuestBook.address(character));
        } catch (NoSuchFileException absent) {
            return new QuestBook(character);
        }
    }

    /**
     * Publish one personal quest decision and any associated cumulative experience atomically.
     * @param quests detached personal book with original decision and faction standing
     * @param rewards detached reward book when the decision pays experience, or null
     * @throws IOException if the book or associated payout cannot commit
     */
    void commitQuest(QuestBook quests, RewardBook rewards) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        includeSnapshot(snapshots, quests);
        if (rewards != null) {
            includeSnapshot(snapshots, rewards);
        }
        store.saveAll(snapshots);
    }

    /**
     * Save the exact private incident settlement and its associated currency payment together.
     * @param quests complete staged private book with the original settlement receipt
     * @param wallet exact owner's staged wallet
     * @throws IOException if the expected versions cannot be committed together
     * @throws de.jadventure.application.cluster.ClusterAccess.BookingClosed if new cluster commerce is paused
     */
    void commitRestitution(QuestBook quests, Wallet wallet) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        includeSnapshot(snapshots, quests);
        includeSnapshot(snapshots, wallet);
        store.saveCommerce(snapshots);
    }

    /**
     * Confirm a quest item issue or removal with the matching original decision and any resulting experience.
     * @param quests staged personal acceptance, delivery or closure
     * @param rewards staged cumulative reward ledger, or null for a partial delivery or issued letter
     * @param player live player whose unrelated attributes and position are preserved
     * @param ownership staged possession state containing the issued item or excluding the delivered item
     * @param displayName previously saved display spelling
     * @throws IOException if the joint batch cannot be committed
     */
    void commitQuestDelivery(QuestBook quests, RewardBook rewards, Player player, Player.Ownership ownership,
                             String displayName) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        includeSnapshot(snapshots, quests);
        if (rewards != null) {
            includeSnapshot(snapshots, rewards);
        }
        var character = snapshot(player, ownership, displayName);
        requireStorable(player, character);
        snapshots.put(PersistenceId.getId(player), character);
        store.saveAll(snapshots);
    }

    /**
     * Confirm a character's class and resources together with its original starter items.
     * @param player current character whose other attributes are preserved
     * @param ownership staged version and confirmed inventory
     * @param displayName previously stored spelling of the player's name
     * @param career staged training state
     * @param resources resources derived from the same training decision
     * @throws IOException if the current version changed or writing cannot finish
     */
    void commitCareer(Player player, Player.Ownership ownership, String displayName, Career career, CombatVitals resources)
            throws IOException {
        var attributes = snapshotCareer(player, ownership, displayName, career, resources);
        requireStorable(player, attributes);
        store.saveAll(java.util.Map.of(PersistenceId.getId(player), attributes));
    }

    /**
     * Assemble the full state and write the shared booking batch.
     * @param player live player
     * @param ownership detached ownership and receipt
     * @param displayName previously persisted name
     * @param ground optional detached ground candidate
     * @param rewards optional detached personal claim ledger
     * @throws IOException if the store cannot atomically write the batch
     */
    private void commitPossession(Player player, Player.Ownership ownership, String displayName, Area ground,
                                  RewardBook rewards) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        var expectedPlayer = snapshot(player, ownership, displayName);
        requireStorable(player, expectedPlayer);
        snapshots.put(PersistenceId.getId(player), expectedPlayer);
        if (ground != null) {
            includeSnapshot(snapshots, ground);
        }
        if (rewards != null) {
            includeSnapshot(snapshots, rewards);
        }
        store.saveAll(snapshots);
    }

    /**
     * Include one complete, restorable snapshot in the batch.
     * @param snapshots batch being staged
     * @param object game object with an ordinary save address
     */
    private void includeSnapshot(java.util.Map<String, AttributeMap> snapshots, GameObject object) {
        AttributeMap attributes = snapshot(object);
        requireStorable(object, attributes);
        snapshots.put(PersistenceId.getId(object), attributes);
    }

    /**
     * Write the pending arrival and the original travel receipt as one versioned store transaction.
     * @param player live character whose confirmed state is preserved in the candidate
     * @param arrival checked destination that has not been published yet
     * @param journal staged personal travel journal
     * @param roots extra upstream roots committed with an authorized private transfer
     * @return the new shared player snapshot version and unchanged possessions
     * @throws IOException if the store rejects or cannot atomically write the batch
     * @throws IllegalArgumentException if the saved class contract is invalid
     * @throws ArithmeticException if the shared player snapshot version overflows
     */
    Player.Ownership commitTravel(Player player, PlayerLocation arrival, TravelJournal journal, GameObject... roots)
            throws IOException {
        var snapshots = new java.util.ArrayList<GameObject>();
        snapshots.add(journal);
        snapshots.addAll(java.util.List.of(roots));
        return commitLocation(player, arrival, snapshots);
    }

    /**
     * Publish one confirmed player location with its original journey, wallet or terminal receipt.
     * @param player live character with the current confirmed ownership
     * @param arrival staged location
     * @param roots original separately addressed bookings
     * @return confirmed version and unchanged possessions
     * @throws IOException if the transaction or its authority cannot be confirmed
     */
    Player.Ownership commitLocation(Player player, PlayerLocation arrival, java.util.List<? extends GameObject> roots)
            throws IOException {
        var booking = locationBooking(player, arrival, roots);
        store.saveAll(booking.snapshots());
        return booking.ownership();
    }

    /**
     * Stage ordinary attributes for a location commit whose cluster scope is checked by the placement adapter.
     * @param player live character carrying the most recently confirmed ownership
     * @param arrival staged location
     * @param roots separately addressed source bookings
     * @return detached candidate attributes and version to publish only after confirmation
     */
    LocationBooking locationBooking(Player player, PlayerLocation arrival, List<? extends GameObject> roots) {
        var current = player.ownership();
        var next = new Player.Ownership(Math.incrementExact(current.snapshotVersion()), current.possessions());
        var values = new LinkedHashMap<>(snapshot(player, next, player.name()).values());
        values.put("location", arrival.attributes());
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        addSnapshot(snapshots, player, new AttributeMap(values));
        roots.forEach(root -> addSnapshot(snapshots, root, snapshot(root)));
        return new LocationBooking(next, java.util.Map.copyOf(snapshots));
    }

    /**
     * Detached location handoff using the same snapshot versions as ordinary travel.
     * @param ownership original possessions with the proposed next version
     * @param snapshots complete atomic snapshot roots
     */
    record LocationBooking(Player.Ownership ownership, java.util.Map<String, AttributeMap> snapshots) { }

    /**
     * Confirm every validated projectile cost for the same simultaneously resolved area step.
     * @param ammunition player snapshots with matching exact consumption receipts and technique payment
     * @throws IOException if the complete batch cannot be committed
     */
    void commitAmmunition(java.util.List<AmmoCharge> ammunition) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        for (var staged : ammunition) {
            var values = new LinkedHashMap<>(snapshot(staged.live(), staged.ownership(), staged.live().name()).values());
            values.put("combatVitals", staged.resources().attributes());
            addSnapshot(snapshots, staged.live(), new AttributeMap(values));
        }
        store.saveAll(snapshots);
    }

    /**
     * One complete snapshot belonging to a released projectile.
     * @param live confirmed shooter after movement
     * @param ownership original identified stack consumption and its durable receipt
     * @param resources shooter including the single confirmed cost
     */
    record AmmoCharge(Player live, Player.Ownership ownership, CombatVitals resources) { }

    /**
     * Atomically commit staged ownership snapshots together with wallets, stock and receipts.
     * @param players live characters with their staged ownership and saved display names
     * @param roots separately addressed staged objects
     * @throws IOException if the batch cannot be committed
     * @throws IllegalArgumentException if two staged objects use the same address
     * @throws de.jadventure.application.cluster.ClusterAccess.BookingClosed if new cluster commerce is paused
     */
    void commitTrade(java.util.List<TradePlayer> players, java.util.List<? extends GameObject> roots)
            throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        players.forEach(staged -> addSnapshot(snapshots, staged.live(),
                snapshot(staged.live(), staged.ownership(), staged.displayName())));
        roots.forEach(root -> addSnapshot(snapshots, root, snapshot(root)));
        store.saveCommerce(snapshots);
    }

    /**
     * Player snapshot contribution to one atomic trade.
     * @param live live player whose unrelated attributes and position are preserved
     * @param ownership staged ownership
     * @param displayName previously saved display name or the live name for a new player
     */
    record TradePlayer(Player live, Player.Ownership ownership, String displayName) { }

    /**
     * Check and append a single staged object.
     * @param snapshots batch under construction
     * @param object staged root
     * @param attributes full compatible attributes
     */
    private void addSnapshot(java.util.Map<String, AttributeMap> snapshots, GameObject object, AttributeMap attributes) {
        requireStorable(object, attributes);
        var id = PersistenceId.getId(object);
        if (snapshots.putIfAbsent(id, attributes) != null) {
            throw new IllegalArgumentException("Duplicate trade snapshot: " + id);
        }
    }

    /**
     * Confirm a private work preparation independently of any unperformed result.
     * @param book detached private work and training
     * @throws IOException if the book cannot be committed
     */
    void commitCraftBook(CraftBook book) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        addSnapshot(snapshots, book, snapshot(book));
        store.saveAll(snapshots);
    }

    /**
     * Commit consumed inputs, work receipt, training and any shared stock in one atomic image.
     * @param player currently admitted player
     * @param displayName previously saved display spelling
     * @param ownership staged complete possession result
     * @param book new private work and training history
     * @param stock checked shared remainder when a gathering is paid
     * @throws IOException if the batch cannot be committed
     */
    void commitCraft(Player player, String displayName, Player.Ownership ownership, CraftBook book,
                     Optional<GatheringStock> stock) throws IOException {
        var snapshots = new LinkedHashMap<String, AttributeMap>();
        addSnapshot(snapshots, player, snapshot(player, ownership, displayName));
        addSnapshot(snapshots, book, snapshot(book));
        stock.ifPresent(source -> addSnapshot(snapshots, source, snapshot(source)));
        store.saveAll(snapshots);
    }

    /**
     * Book changed V2 object state and its original wizard receipt in one storage publication.
     * @param staged private detached area or player with the validated intervention
     * @param record exact operator and effect to acknowledge after the same commit
     * @throws IOException if the atomically confirmed batch cannot be written
     */
    void commitWizard(GameObject staged, WizardRecord record) throws IOException {
        var updates = new LinkedHashMap<String, AttributeMap>();
        addSnapshot(updates, staged, snapshot(staged));
        addSnapshot(updates, record, snapshot(record));
        store.saveAll(updates);
    }

    /**
     * Capture an object with the writers of this persistence instance.
     * @param object source of the snapshot
     * @return detached snapshot
     */
    AttributeMap snapshot(GameObject object) {
        return registry.capture(object::attributes);
    }

    /**
     * Capture an atomic player update using this persistence instance's writers.
     * @param player live player
     * @param ownership original or staged ownership state
     * @param displayName confirmed display name
     * @return detached player snapshot
     */
    private AttributeMap snapshot(Player player, Player.Ownership ownership, String displayName) {
        return registry.capture(() -> player.snapshotWithOwnership(ownership, displayName));
    }

    /**
     * Capture career, resources and possessions in the same snapshot context.
     * @param player live player
     * @param ownership original or staged ownership state
     * @param displayName previously confirmed display name
     * @param career staged training state
     * @param resources resources derived from that training state
     * @return detached player snapshot
     */
    AttributeMap snapshotCareer(Player player, Player.Ownership ownership, String displayName,
                                Career career, CombatVitals resources) {
        return registry.capture(() -> player.snapshotWithCareer(ownership, displayName, career, resources));
    }

    /**
     * Check the runtime class and its public restoration contract before writing a snapshot.
     * @param object game object whose concrete type was written
     * @param attributes full saved state
     * @throws IllegalArgumentException if the type is wrong or lacks the registered restoration function
     */
    private void requireStorable(GameObject object, AttributeMap attributes) {
        attributes.requireClass(object.getClass());
        registry.require(object.getClass().getName(), object.getClass());
        requireSnapshotCandidate(object);
    }

    /**
     * Prevent an invalid or ending reference from becoming a fresh snapshot or copy.
     * @param object candidate to snapshot
     */
    private static void requireSnapshotCandidate(GameObject object) {
        var status = object.status();
        if (status == GameObject.Status.DELETED || status == GameObject.Status.DELETION_PENDING
                || status == GameObject.Status.INVALID) {
            throw new IllegalArgumentException("Cannot snapshot " + object.name() + " in state " + status);
        }
    }

    /**
     * Provide embedded restoration and a map resolver for the selected load context.
     * @param objects directory for shared map references, or null for independent loads
     * @param pinnedMap current definition used by a detached area candidate, or null
     * @return resolver used by restored objects
     */
    private Attributes.Resolver resolver(ObjectManagement objects, Map pinnedMap) {
        return new Attributes.Resolver() {
            /** {@inheritDoc} */
            @Override
            public <T extends AttributeObject> T restore(AttributeMap attributes, Class<T> type) {
                return Persistence.this.restore(attributes, type, this);
            }

            /** {@inheritDoc} */
            @Override
            public <T extends AttributeObject> T load(String id, Class<T> type) {
                try {
                    if (pinnedMap != null && type == Map.class && pinnedMap.id().equals(Id.normalize(id))) {
                        return type.cast(pinnedMap);
                    }
                    if (objects != null && type == Map.class && Id.normalize(id).startsWith("map:")) {
                        return type.cast(objects.id(id, Map.class).get());
                    }
                    return loadSnapshot(Id.normalize(id).replace(':', '/'), type, this);
                } catch (IOException | ClassCastException failure) {
                    throw new IllegalArgumentException("Cannot resolve object reference " + id, failure);
                }
            }
        };
    }

    /**
     * Restore a snapshot with an expected type, also used to resolve references.
     * @param id storage address
     * @param type expected stored type
     * @param resolver supplies embedded objects and references
     * @param <T> expected stored type
     * @return restored object
     * @throws IOException if the snapshot is missing or cannot be restored
     */
    private <T extends AttributeObject> T loadSnapshot(String id, Class<T> type, Attributes.Resolver resolver)
            throws IOException {
        AttributeMap attributes = store.load(id);
        try {
            T restored = resolver.restore(attributes, type);
            if (restored instanceof GameObject object) {
                PersistenceId.requireLoadAddress(object, id);
            }
            return restored;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid snapshot for " + id + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Reconstruct an existing game object and its embedded state in memory.
     * @param source game object whose attributes to copy
     * @param <T> type of the source game object
     * @return a new object with the source's concrete class and saved state
     * @throws IllegalArgumentException if the source is invalid, pending deletion or deleted,
     *                                  or if its attributes cannot be restored
     */
    @SuppressWarnings("unchecked")
    public <T extends GameObject> T copy(T source) {
        requireSnapshotCandidate(source);
        // GameObject.attributes() records the source's concrete class, which is a subtype of T.
        return (T) restoreDetached(snapshot(source), source.getClass());
    }

    /**
     * Restore a detached snapshot with the standard resolver.
     * @param snapshot saved object attributes
     * @param expectedType expected concrete or abstract type
     * @param <T> expected attribute object type
     * @return detached fully restored object
     */
    <T extends AttributeObject> T restoreDetached(AttributeMap snapshot, Class<T> expectedType) {
        return standalone.restore(snapshot, expectedType);
    }

    /**
     * Construct an object from its own map and the same resolver for its children.
     * @param attributes saved object snapshot
     * @param expectedType expected type at this position in the object tree
     * @param resolver supplies embedded objects and references
     * @param <V> expected object type
     * @return restored object
     */
    private <V extends AttributeObject> V restore(AttributeMap attributes, Class<V> expectedType,
                                                  Attributes.Resolver resolver) {
        String name = attributes.require("class", String.class);
        var binding = registry.require(name, expectedType);
        V restored;
        try {
            var candidate = binding.restore().apply(new Attributes(attributes, resolver));
            restored = expectedType.cast(binding.type().cast(Objects.requireNonNull(candidate)));
        } catch (IllegalArgumentException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new IllegalArgumentException("Cannot restore " + name, failure);
        }
        if (restored instanceof GameObject object) {
            var validation = object.validate();
            if (!validation.isValid()) {
                throw new IllegalArgumentException("Cannot restore " + name + ": " + validation.problems());
            }
        }
        return restored;
    }
}
