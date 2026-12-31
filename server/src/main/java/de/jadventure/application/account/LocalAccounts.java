package de.jadventure.application.account;

import de.jadventure.application.world.Persistence;
import de.jadventure.business.world.player.CharacterNames;
import de.jadventure.application.world.Store;
import de.jadventure.business.world.player.CharacterDeletion;
import de.jadventure.model.world.AttributeMap;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

/**
 * Maintain the durable account and character register shared by the local account adapters.
 *
 * <p>Open the register before serving account operations. First startup may create the administrator from the
 * operator's bootstrap source. Later startups restore the existing register. The account ID and saved authorization
 * generation let the adapters verify that a session still reflects current account authority.</p>
 *
 * <p>Character operations are scoped to the owning account and use stable world IDs. A durable character-deletion
 * result permits the original operation to be recovered after an uncertain reply. {@link AccountWorld} handles the
 * resulting in-world visit.</p>
 */
@Singleton
public final class LocalAccounts {
    /** One atomically replaced register, separate from the gameplay snapshots. */
    private static final String ADDRESS = "accounts/local";
    /** Maximum allowed characters for a local account. */
    public static final int HERO_LIMIT = 5;
    /** Reused proof shape for unknown logins. */
    private final String dummy = AccountPasswords.hash(AccountPasswords.token());
    /** Account register adapter selected by the server. */
    private final Store store;
    /** Restores typed private deletion outcomes using the ordinary Attributes resolver. */
    private final Persistence persistence;
    /** Version of the account snapshot last published in memory. */
    private long registerVersion;
    /** An unacknowledged atomic change requires re-reading before authorizing from the register. */
    private boolean refreshRequired;
    /** Immutable register publication guarded by this service's monitor. */
    private Map<String, Entry> entries = Map.of();
    /** Whether players can self-register. */
    private boolean registrations = true;

    /**
     * Inject the same addressed store as the world without sharing its snapshot addresses.
     * @param store configured register store
     * @param persistence typed world persistence on the same store
     */
    public LocalAccounts(Store store, Persistence persistence) {
        this.store = store;
        this.persistence = persistence;
    }

    /**
     * Restore the roster or install the explicit first administrator, with mandatory password change.
     * @param initial optional protected operator-supplied initial password
     * @throws IOException if the configured register fails to load or cannot be saved
     * @throws IllegalArgumentException if the store contains invalid account state or the bootstrap password is invalid
     */
    public synchronized void open(Bootstrap initial) throws IOException {
        AttributeMap saved;
        try {
            saved = store.load(ADDRESS);
        } catch (NoSuchFileException absent) {
            String password = initial.password();
            var admin = new User(UUID.randomUUID(), "admin", true, true, false, true, 0);
            try {
                write(Map.of(admin.login(), new Entry(admin, preparePassword(password), List.of())), true);
            } catch (IOException unavailable) {
                if (store.cluster().isEmpty()) {
                    throw unavailable;
                }
                try {
                    restoreRegister(store.load(ADDRESS));
                } catch (IOException readback) {
                    unavailable.addSuppressed(readback);
                    throw unavailable;
                }
            }
            return;
        }
        restoreRegister(saved);
    }

    /**
     * Restore the complete authoritative register before publishing its version and roster.
     * @param saved loaded account snapshot, including legacy unversioned registers
     * @throws IOException if a login is duplicated
     */
    private void restoreRegister(AttributeMap saved) throws IOException {
        var result = new LinkedHashMap<String, Entry>();
        for (AttributeMap item : saved.requireList("accounts", AttributeMap.class)) {
            Entry entry = Entry.read(item);
            if (result.putIfAbsent(entry.user().login(), entry) != null) {
                throw new IOException("Duplicate login in local account register");
            }
        }
        validate(result);
        boolean open = saved.require("registrations", Boolean.class);
        long version = saved.snapshotVersion();
        entries = Map.copyOf(result);
        registrations = open;
        registerVersion = version;
        refreshRequired = false;
    }

    /** Supplies an explicit protected first-administrator input only for an empty store. */
    @FunctionalInterface
    public interface Bootstrap {
        /**
         * Read the initial password on first setup.
         * @return owner-supplied initial password
         * @throws IOException if setup was omitted or the input cannot be read
         */
        String password() throws IOException;
    }

    /** @return whether this account register is shared by explicitly assigned nodes */
    public boolean clusterMode() {
        return store.cluster().isPresent();
    }

    /** @return the shared persisted authorization of every currently active account */
    public synchronized Map<UUID, Long> activeAuthorizations() {
        refreshRegister();
        var result = new LinkedHashMap<UUID, Long>();
        entries.values().stream().map(Entry::user).filter(User::active)
                .forEach(user -> result.put(user.id(), user.authorization()));
        return Map.copyOf(result);
    }

    /** @return whether the operator currently permits self-registration */
    public synchronized boolean registrations() {
        refreshRegister();
        return registrations;
    }

    /** @return a fresh opaque session or form token */
    public String token() {
        return AccountPasswords.token();
    }

    /**
     * Validate password bounds before deriving a password proof off the event loop.
     * @param password user input
     * @return prepared proof
     * @throws IllegalArgumentException if the password does not fit configured bounds
     */
    public String preparePassword(String password) {
        if (password.length() < 12 || password.length() > 128) {
            throw new IllegalArgumentException("PASSWORD_LENGTH");
        }
        return AccountPasswords.hash(password);
    }

    /**
     * Verify a password off the serial world worker. The returned authorization must be rechecked there.
     * @param login supplied username
     * @param password supplied password
     * @return opaque evidence of a matching entry at the time of verification
     */
    public Proof verify(String login, String password) {
        Entry entry;
        synchronized (this) {
            refreshRegister();
            entry = entries.get(login.toLowerCase(Locale.ROOT));
        }
        String proof = entry == null ? dummy : entry.password();
        return password.length() <= 128 && AccountPasswords.matches(password, proof) && entry != null
                ? new Proof(entry.user().login(), proof) : null;
    }

    /**
     * Admit only the same active credentials after the password worker completes.
     * @param proof opaque, transient result of credential verification
     * @return current safe account projection
     * @throws IllegalArgumentException if the verification is absent, stale or blocked
     */
    public synchronized User authenticate(Proof proof) {
        refreshRegister();
        Entry entry = proof == null ? null : entries.get(proof.login);
        if (entry == null || !entry.user().active() || !entry.password().equals(proof.password)) {
            throw new IllegalArgumentException("LOGIN_REJECTED");
        }
        return entry.user();
    }

    /**
     * Create one account with unique case-insensitive login and no privileges.
     * @param rawLogin selected username
     * @param password prepared proof from the password worker
     * @throws IOException if the register cannot commit
     * @throws IllegalArgumentException if the login, registration policy, capacity or prepared proof prevents creation
     */
    public synchronized void register(String rawLogin, String password) throws IOException {
        refreshRegister();
        String login = login(rawLogin);
        if (!registrations || entries.containsKey(login) || entries.size() >= 128) {
            throw new IllegalArgumentException("REGISTRATION_REJECTED");
        }
        replace(new Entry(new User(UUID.randomUUID(), login, true, false, false, false, 0), password, List.of()));
    }

    /**
     * Verify the current password and derive a distinct replacement off the serial worker.
     * @param login normalized login of the authorized account
     * @param previous current password supplied by the user
     * @param replacement new password supplied by the user
     * @return opaque prepared change, scoped to the verified credentials
     * @throws IllegalArgumentException if verification fails or the new password is unchanged or invalid
     */
    public PasswordChange preparePasswordChange(String login, String previous, String replacement) {
        Proof verified = verify(login, previous);
        if (verified == null) {
            throw new IllegalArgumentException("LOGIN_REJECTED");
        }
        if (previous.equals(replacement)) {
            throw new IllegalArgumentException("PASSWORD_UNCHANGED");
        }
        return new PasswordChange(verified, preparePassword(replacement));
    }

    /**
     * Commit a prepared password change if the signed-in user's credentials are still current.
     * @param id account UUID authenticated by the adapter
     * @param change verified current credentials and distinct prepared replacement
     * @throws IllegalArgumentException if the proof is stale or no longer authorizes the account
     * @throws IOException if the register cannot commit
     */
    public synchronized void changePassword(UUID id, PasswordChange change) throws IOException {
        User user = authenticate(change.verified);
        if (!id.equals(user.id())) {
            throw new IllegalArgumentException("LOGIN_REJECTED");
        }
        Entry previous = entries.get(user.login());
        replace(new Entry(new User(id, user.login(), true, user.admin(), user.wizard(), false, Math.incrementExact(user.authorization())),
                change.replacement, previous.heroes()));
    }

    /**
     * Resolve an authenticated account and recheck active status.
     * @param id session owner's account UUID
     * @return safe current account projection
     * @throws IllegalArgumentException if the account is unavailable or locked
     */
    public synchronized User active(UUID id) {
        return owned(id).user();
    }

    /**
     * Return only the current authenticated player's character list.
     * @param id authenticated account UUID
     * @return immutable personal roster
     * @throws IllegalArgumentException if the account is inactive, absent or requires a password change
     */
    public synchronized List<Hero> heroes(UUID id) {
        return playable(id).heroes();
    }

    /**
     * Create an individually owned character and commit it before acknowledgement.
     * @param id authenticated account UUID
     * @param name displayed name and case-insensitive unique key
     * @param race supported race ID
     * @param form selected form of that race, empty for its default
     * @return new confirmed character
     * @throws IOException if the register cannot commit
     * @throws IllegalArgumentException if account, roster, name, race or form validation fails
     */
    public synchronized Hero create(UUID id, String name, String race, String form) throws IOException {
        Entry entry = playable(id);
        if (!CharacterNames.valid(name)
                || !List.of("human", "orc").contains(race)
                || (!form.isEmpty() && !"default".equals(form) && !forms().contains(form))
                || entry.heroes().size() >= HERO_LIMIT
                || entries.values().stream().flatMap(account -> account.heroes().stream())
                        .anyMatch(hero -> hero.name().equalsIgnoreCase(name))) {
            throw new IllegalArgumentException("CHARACTER_REJECTED");
        }
        var hero = new Hero(UUID.randomUUID(), name, race, form.isEmpty() ? "default" : form);
        var roster = new ArrayList<>(entry.heroes());
        roster.add(hero);
        replace(new Entry(entry.user(), entry.password(), roster));
        return hero;
    }

    /**
     * Check an existing outcome, allowing only its exact owning account and figure.
     * @param account currently authorized owner
     * @param character exact character ID from the request
     * @param order previously issued deletion identity
     * @return whether the requested deletion is already confirmed
     * @throws IOException if the durable outcome cannot be read
     * @throws IllegalArgumentException if the receipt belongs to another request
     */
    public synchronized boolean deleted(UUID account, UUID character, UUID order) throws IOException {
        playable(account);
        try {
            CharacterDeletion receipt = persistence.load(CharacterDeletion.address(order));
            if (!receipt.matches(account, character)) {
                throw new IllegalArgumentException("DELETION_UNAVAILABLE");
            }
            return true;
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    /**
     * Remove the selected owned figure and retire its owned snapshots in one durable publication.
     * The connection adapter must prove its confirmation and that the figure is outside the world.
     * @param account authenticated account owner
     * @param character exact previously owned character
     * @param order validated one-use deletion identity
     * @throws IOException if the transaction or its durable recovery fails
     * @throws IllegalArgumentException if the owner, figure or existing outcome does not match
     */
    public synchronized void delete(UUID account, UUID character, UUID order) throws IOException {
        if (deleted(account, character, order)) {
            return;
        }
        Entry entry = playable(account);
        hero(account, character);
        var next = new LinkedHashMap<>(entries);
        next.put(entry.user().login(), new Entry(entry.user(), entry.password(),
                entry.heroes().stream().filter(hero -> !hero.id().equals(character)).toList()));
        validate(next);
        long version = Math.incrementExact(registerVersion);
        var receipt = new CharacterDeletion(order, account, character);
        Set<String> retired = ownedSnapshots(character);
        try {
            store.saveAll(Map.of(ADDRESS, attributes(next, registrations, version), receipt.id(), receipt.attributes()), retired);
        } catch (IOException uncertain) {
            refreshRequired = true;
            try {
                restoreRegister(store.load(ADDRESS));
                if (deleted(account, character, order)) {
                    return;
                }
            } catch (IOException recovery) {
                refreshRequired = true;
                uncertain.addSuppressed(recovery);
            }
            throw uncertain;
        }
        entries = Map.copyOf(next);
        registerVersion = version;
    }

    /**
     * Resolve only owner-specific roots, including private exploration with a hashed address.
     * @param character stable character UUID independently of the reusable display name
     * @return addresses to retire in the atomic deletion
     * @throws IOException if the exact ownership of saved exploration cannot be established
     */
    private Set<String> ownedSnapshots(UUID character) throws IOException {
        String key = "hero-" + character;
        var retired = new HashSet<>(Set.of("player/" + key, "wallet/" + key, "travel/" + key, "ignore/" + key, "quest-book/" + key, "craft/" + key));
        for (String id : store.savedAddresses("exploration")) {
            if (store.load(id).require("playerId", String.class).equals("player:" + key)) {
                retired.add(id);
            }
        }
        return retired;
    }

    /** @return the supported cosmetic body forms for each playable race */
    public static List<String> forms() {
        return List.of("male", "female");
    }

    /**
     * Resolve a character only within the authenticated account's own roster.
     * @param account authenticated account UUID
     * @param id selected character UUID
     * @return confirmed owned identity
     * @throws IllegalArgumentException if the account or requested character is unavailable
     */
    public synchronized Hero hero(UUID account, UUID id) {
        return heroes(account).stream().filter(hero -> hero.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("CHARACTER_UNAVAILABLE"));
    }

    /**
     * List safe account and roster fields for the browser administrator.
     * @param admin authenticated browser account
     * @return administrative account projections
     * @throws IllegalArgumentException if active administrator authorization is unavailable
     */
    public synchronized List<Summary> users(UUID admin) {
        requireAdmin(admin);
        return entries.values().stream().map(entry -> new Summary(entry.user(), entry.heroes())).toList();
    }

    /**
     * Read only the character labels permitted to the administrator's current game session.
     * Unknown or inactive target accounts yield an empty result.
     * @param admin authenticated account UUID
     * @param authorization exact authorization generation of the requesting lease
     * @param rawLogin selected target login
     * @return detached names and races with no character or ownership identifiers
     * @throws IllegalArgumentException if the authorization, role or login syntax is invalid
     */
    public synchronized List<CharacterLabel> inspectRoster(UUID admin, long authorization, String rawLogin) {
        User current = playable(admin).user();
        if (current.authorization() != authorization) {
            throw new IllegalArgumentException("ACCOUNT_REQUIRED");
        }
        if (!current.admin()) {
            throw new IllegalArgumentException("ADMIN_REQUIRED");
        }
        Entry selected = entries.get(login(rawLogin));
        if (selected == null || !selected.user().active()) {
            return List.of();
        }
        return selected.heroes().stream().map(hero -> new CharacterLabel(hero.name(), hero.race())).toList();
    }

    /**
     * The only character fields disclosed by the administrator's read-only roster route.
     * @param name displayed character name
     * @param race display catalogue key
     */
    public record CharacterLabel(String name, String race) { }

    /**
     * Change independent role and activation flags as a browser administrator.
     * @param admin authenticated browser account
     * @param rawLogin target account
     * @param active requested activation
     * @param accountAdmin requested browser administration privilege
     * @param wizard requested game wizard privilege
     * @return changed account UUID for revocation
     * @throws IOException if the register cannot commit
     * @throws IllegalArgumentException if authorization or target validation fails or the last admin would be disabled
     */
    public synchronized UUID flags(UUID admin, String rawLogin, boolean active, boolean accountAdmin, boolean wizard)
            throws IOException {
        requireAdmin(admin);
        Entry old = target(rawLogin);
        User user = old.user();
        replace(new Entry(new User(user.id(), user.login(), active, accountAdmin, wizard, user.change(), Math.incrementExact(user.authorization())),
                old.password(), old.heroes()));
        return user.id();
    }

    /**
     * Mandate a password change with a different administrator-issued proof.
     * @param admin authenticated browser account
     * @param rawLogin target account
     * @param password prepared proof
     * @return changed account UUID
     * @throws IOException if the register cannot commit
     * @throws IllegalArgumentException if authorization, target or prepared proof validation fails
     */
    public synchronized UUID reset(UUID admin, String rawLogin, String password) throws IOException {
        requireAdmin(admin);
        Entry old = target(rawLogin);
        User user = old.user();
        replace(new Entry(new User(user.id(), user.login(), user.active(), user.admin(), user.wizard(), true, Math.incrementExact(user.authorization())),
                password, old.heroes()));
        return user.id();
    }

    /**
     * Change whether self-registration is allowed.
     * @param admin authenticated browser account
     * @param open desired policy
     * @throws IOException if the register cannot commit
     * @throws IllegalArgumentException if active administrator authorization is unavailable
     */
    public synchronized void registrations(UUID admin, boolean open) throws IOException {
        requireAdmin(admin);
        write(entries, open);
    }

    /**
     * Recheck administrator privileges after authentication and mandatory password change.
     * @param id authenticated browser account UUID
     */
    private void requireAdmin(UUID id) {
        if (!playable(id).user().admin()) {
            throw new IllegalArgumentException("ADMIN_REQUIRED");
        }
    }

    /**
     * Check the password change gate for protected actions.
     * @param id authenticated account
     * @return current account entry
     */
    private Entry playable(UUID id) {
        Entry entry = owned(id);
        if (entry.user().change()) {
            throw new IllegalArgumentException("PASSWORD_CHANGE_REQUIRED");
        }
        return entry;
    }

    /**
     * Find only an active account behind a server-issued identity.
     * @param id authenticated account UUID
     * @return active entry
     */
    private Entry owned(UUID id) {
        refreshRegister();
        return entries.values().stream().filter(entry -> entry.user().active() && entry.user().id().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("LOGIN_REJECTED"));
    }

    /**
     * Look up a target after the browser administrator is verified.
     * @param rawLogin supplied username
     * @return target entry
     */
    private Entry target(String rawLogin) {
        Entry old = entries.get(login(rawLogin));
        if (old == null) {
            throw new IllegalArgumentException("ACCOUNT_UNAVAILABLE");
        }
        return old;
    }

    /**
     * Normalize allowed login names.
     * @param raw supplied username
     * @return normalized stable login
     */
    private static String login(String raw) {
        String key = raw.toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z][a-z0-9_-]{2,31}")) {
            throw new IllegalArgumentException("INVALID_LOGIN");
        }
        return key;
    }

    /**
     * Stage a register change before committing it.
     * @param entry complete replacement or new account
     * @throws IOException if the register cannot commit
     */
    private void replace(Entry entry) throws IOException {
        var next = new LinkedHashMap<>(entries);
        next.put(entry.user().login(), entry);
        write(next, registrations);
    }

    /**
     * Validate and persist the complete authorized register before publishing it.
     * @param next proposed account register
     * @param open proposed registration policy
     * @throws IOException if the register cannot commit
     */
    private void write(Map<String, Entry> next, boolean open) throws IOException {
        validate(next);
        if (store.cluster().isPresent()) {
            long version = Math.incrementExact(registerVersion);
            refreshRequired = true;
            store.saveAll(Map.of(ADDRESS, attributes(next, open, version)));
            registerVersion = version;
            refreshRequired = false;
        } else {
            store.save(ADDRESS, attributes(next, open, registerVersion));
        }
        entries = Map.copyOf(next);
        registrations = open;
    }

    /**
     * Encode the complete register using the same snapshot version during ordinary serialized writes.
     * @param accounts authorized roster and account entries
     * @param open registration policy
     * @param version current or newly staged atomic version
     * @return saved register attributes
     */
    private AttributeMap attributes(Map<String, Entry> accounts, boolean open, long version) {
        return new AttributeMap(Map.of("accounts", accounts.values().stream().map(Entry::attributes).toList(),
                "registrations", open, AttributeMap.SNAPSHOT_VERSION, version));
    }

    /**
     * Refresh shared authorization and reconcile any unacknowledged local mutation.
     * @throws UncheckedIOException if the authoritative register is still unreadable
     */
    private void refreshRegister() {
        if (refreshRequired || store.cluster().isPresent()) {
            try {
                restoreRegister(store.load(ADDRESS));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    /**
     * Protect the last administrator and reject ambiguous saved identities before opening.
     * @param next proposed register
     */
    private static void validate(Map<String, Entry> next) {
        if (next.values().stream().noneMatch(entry -> entry.user().active() && entry.user().admin())) {
            throw new IllegalArgumentException("LAST_ADMIN");
        }
        var ids = new java.util.HashSet<UUID>();
        var names = new java.util.HashSet<String>();
        for (Entry entry : next.values()) {
            if (!ids.add(entry.user().id()) || entry.heroes().size() > HERO_LIMIT
                    || !AccountPasswords.valid(entry.password())
                    || entry.heroes().stream().anyMatch(hero -> !ids.add(hero.id())
                            || !names.add(hero.name().toLowerCase(Locale.ROOT)))) {
                throw new IllegalArgumentException("INVALID_ACCOUNT_REGISTER");
            }
        }
    }

    /**
     * Safe account data allowed past the account boundary.
     * @param id stable account UUID
     * @param login normalized login name
     * @param active whether access is permitted
     * @param admin browser account administration permission
     * @param wizard game wizard permission
     * @param change whether a password change is required
     * @param authorization persisted session validity generation
     */
    public record User(UUID id, String login, boolean active, boolean admin, boolean wizard, boolean change, long authorization) { }

    /**
     * Stable character identity bound to one roster.
     * @param id character UUID
     * @param name display name
     * @param race catalogued race
     * @param form stored form
     */
    public record Hero(UUID id, String name, String race, String form) { }

    /**
     * Private account overview for the browser administrator.
     * @param user safe account projection
     * @param heroes owned characters
     */
    public record Summary(User user, List<Hero> heroes) { }

    /** Opaque evidence of one password check, revalidated against live state. */
    public static final class Proof {
        /** Normalized account key. */
        private final String login;
        /** Exact credential state checked by the password worker. */
        private final String password;

        /**
         * Capture a completed verification.
         * @param login normalized account name
         * @param password checked proof
         */
        private Proof(String login, String password) {
            this.login = login;
            this.password = password;
        }
    }

    /** Opaque prepared password change containing only credential proofs. */
    public static final class PasswordChange {
        /** Current credential proof rechecked before storage. */
        private final Proof verified;
        /** Distinct replacement credential proof. */
        private final String replacement;

        /**
         * Retain only the prepared proofs.
         * @param verified current authenticated credentials
         * @param replacement prepared replacement credentials
         */
        private PasswordChange(Proof verified, String replacement) {
            this.verified = verified;
            this.replacement = replacement;
        }
    }

    /**
     * Internal persisted record.
     * @param user safe projection of the account
     * @param password stored proof only
     * @param heroes owned characters
     */
    private record Entry(User user, String password, List<Hero> heroes) {
        /** Snapshot the roster before publishing. */
        private Entry {
            heroes = List.copyOf(heroes);
        }

        /** @return ordinary detached data for this account and its characters */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("id", user.id().toString(), "login", user.login(), "active", user.active(),
                    "admin", user.admin(), "wizard", user.wizard(), "change", user.change(), "authorization", user.authorization(),
                    "passwordProof", password,
                    "heroes", heroes.stream().map(hero -> new AttributeMap(Map.of("id", hero.id().toString(),
                            "name", hero.name(), "race", hero.race(), "form", hero.form()))).toList()));
        }

        /**
         * Read a persisted account and its complete roster.
         * @param map detached snapshot
         * @return decoded record
         */
        private static Entry read(AttributeMap map) {
            return new Entry(new User(UUID.fromString(map.require("id", String.class)), login(map.require("login", String.class)),
                    map.require("active", Boolean.class), map.require("admin", Boolean.class),
                    map.require("wizard", Boolean.class), map.require("change", Boolean.class),
                    map.values().containsKey("authorization") ? map.require("authorization", java.math.BigInteger.class).longValueExact() : 0),
                    map.require("passwordProof", String.class),
                    map.requireList("heroes", AttributeMap.class).stream().map(hero -> new Hero(
                            UUID.fromString(hero.require("id", String.class)), hero.require("name", String.class),
                            hero.require("race", String.class), hero.require("form", String.class))).toList());
        }
    }
}
