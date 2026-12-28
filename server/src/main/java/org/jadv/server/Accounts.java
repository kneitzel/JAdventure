package org.jadv.server;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.Console;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Account repository. Administrative authorisation is checked by the session service. */
@Singleton
final class Accounts {
    /** Store shared by bootstrap, web and game. */
    final Database database;

    /** Shared receipts for paid inter-server travel. */
    final Passages passages;
    /** Local portal receipts and fares. */
    final Journeys journeys;
    /** Personal ability state. */
    final Skills skills;
    /** Permanent class choices. */
    final Classes classes;
    /** Optional server-only chat audit. */
    final ChatAudit audit;
    /** Administrative receipts on the same ledger. */
    final Evidence evidence;

    /** Observation point without access to credentials or a checked-out connection. */
    private final Runnable beforeVerification;
    /** A missing login incurs the same password derivation as an invalid password. */
    private static final String UNKNOWN=Passwords.hash(Passwords.token());

    /** Characters sharing these accounts and transactions. */
    final Heroes heroes;
    /** Character checkpoints in the same store. */
    final Positions positions;
    /** Versioned world inventory. */
    final Possessions possessions;
    /** Confirmed victories and collection. */
    final Rewards rewards;
    /** Persistent play clocks for active personal milestone claims. */
    final MilestoneLoot milestoneLoot;
    /** The meadow smith for this server. */
    final Dialogue dialogue;
    /** Authoritative cart service. */
    final Market market;
    /** Direct exchanges under the session monitor. */
    final Exchange exchange;
    /** Personal professional training. */
    final Trades trades;
    /** Active production. */
    final Workshop workshop;
    /** Farmer conversations. */
    final Conversations talks;
    /** Single-player training. */
    final Academy academy;
    /** Validated content store. */
    final Textures textures;

    /** Typed settings accessible to gameplay components. */
    final ServerSettings.Gameplay gameplay;

    /** @return level selected at startup */
    String level() { return database.level; }

    /** @param database selected deployment store */
    @Inject
    Accounts(Database database) {
        this(database,()->{});
    }

    /**
     * @param database account store
     * @param beforeVerification observer after reading the verifier
     */
    Accounts(Database database,Runnable beforeVerification) {
        this.beforeVerification=beforeVerification;
        this.database = database;
        journeys=new Journeys(database);
        passages=new Passages(database);
        skills=new Skills(database);
        classes=new Classes(database);
        gameplay=database.settings.gameplay;
        audit=new ChatAudit(database,database.settings.audit);
        evidence=new Evidence(database,database.settings.values);
        positions = new Positions(database);
        possessions = new Possessions(database);
        Village.install(possessions.events);
        heroes = new Heroes(database,possessions::invalidate);
        rewards=new Rewards(database,possessions);
        milestoneLoot=new MilestoneLoot(database);
        dialogue = new Dialogue(database);
        market=new Market(database,possessions,dialogue);
        exchange=new Exchange(database,possessions);
        trades=new Trades(database,possessions);
        workshop=new Workshop(trades);
        talks=new Conversations(database);
        academy=new Academy(this);
        textures=new Textures(database);
    }

    /**
     * Safe account projection without verifier.
     * @param id stable account key
     * @param login private account name
     * @param change restricted until password replacement
     * @param active login allowed
     * @param admin web administration
     * @param wizard game editing
     * @param authority monotone role revision
     * @param invalidated last revision that revoked all sessions
     */
    record User(UUID id,String login,boolean change,boolean active,boolean admin,boolean wizard,long authority,long invalidated) {}

    /** Creates the initial credential only when a real terminal is available. */
    void start() {
        Console console = System.console();
        bootstrap(console == null || !console.isTerminal() ? null :
                secret -> console.printf("JAdventure admin · Einmalpasswort: %s%n", secret).flush());
    }

    /**
     * Serialises first startup with account writes. Print only after commit.
     * @param terminal trusted terminal sink, null for unattended restarts
     * @throws IllegalStateException for missing bootstrap terminal, unavailable store or absent administrator
     */
    void bootstrap(Consumer<String> terminal) {
        String password = write(connection -> {
            try (var query = connection.createStatement();
                 var rows = query.executeQuery("SELECT active,admin FROM accounts.account ORDER BY admin DESC, active DESC FETCH FIRST ROW ONLY")) {
                if (rows.next()) {
                    if (rows.getBoolean(1) && rows.getBoolean(2)) return null;
                    throw new IllegalStateException("Datenbankstart fehlgeschlagen · Aktiver Administrator fehlt.");
                }
            }
            if (terminal == null) throw new IllegalStateException("Erststart benötigt ein interaktives Terminal.");
            String secret = Passwords.token();
            insert(connection, "admin", Passwords.hash(secret), true, true, false);
            return secret;
        });
        if (password != null) terminal.accept(password);
    }

    /**
     * @param login new private name
     * @param password initial password
     * @param change whether to require a change on first use
     * @param admin grant administration
     * @param wizard grant editing
     * @return inserted user
     */
    User create(String login, String password, boolean change, boolean admin, boolean wizard) {
        if (login == null || !login.matches("[\\p{L}\\p{N}_.-]{1,128}")) {
            throw new IllegalArgumentException("Benutzername mit 1–128 Buchstaben, Ziffern, Punkt, Unter- oder Bindestrich eingeben.");
        }
        String hash = Passwords.hash(password);
        return write(connection -> insert(connection, login, hash, change, admin, wizard));
    }

    /**
     * @param connection locked transaction
     * @param login validated name
     * @param hash verifier
     * @param change password change required
     * @param admin administrative flag
     * @param wizard editor flag
     * @return committed account projection
     * @throws SQLException on insert failure
     */
    private static User insert(Connection connection, String login, String hash, boolean change,
                               boolean admin, boolean wizard) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var sql = connection.prepareStatement("""
                INSERT INTO accounts.account (id, login, password_hash, must_change_password, admin, wizard)
                VALUES (?,?,?,?,?,?)
                """)) {
            sql.setObject(1,id);
            sql.setString(2,login);
            sql.setString(3,hash);
            sql.setBoolean(4,change);
            sql.setBoolean(5,admin);
            sql.setBoolean(6,wizard);
            sql.executeUpdate();
        }
        return new User(id,login,change,true,admin,wizard,0,0);
    }

    /**
     * @param login private login
     * @param password supplied secret
     * @return enabled user, possibly restricted to changing the password
     */
    User authenticate(String login, String password) {
        return confirm(prove(login,password));
    }

    /** Short-lived credential snapshot. Never put this in a binding, offer or log. */
    static final class Proof {
        /** Persistent identity, independent of the login name. */
        private final UUID id;
        /** Salted verifier used for this check only. */
        private final String verifier;

        /**
         * @param id account key
         * @param verifier stored password record
         */
        private Proof(UUID id,String verifier) {
            this.id=id;
            this.verifier=verifier;
        }
    }

    /**
     * @param login supplied login name
     * @param password candidate password
     * @return matching snapshot, still subject to confirmation
     */
    Proof prove(String login,String password) {
        var proof=read(connection -> {
            try (var sql=connection.prepareStatement("SELECT id,password_hash FROM accounts.account WHERE login=?")) {
                sql.setString(1,login);
                try (var rows=sql.executeQuery()) {
                    if (!rows.next()) return new Proof(null,UNKNOWN);
                    return new Proof(rows.getObject(1,UUID.class),rows.getString(2));
                }
            }
        });
        beforeVerification.run();
        if (!Passwords.matches(password,proof.verifier) || proof.id==null) throw rejected();
        return proof;
    }

    /**
     * @param proof previously checked password snapshot
     * @return current roles and restrictions only if the credential is still valid
     */
    User confirm(Proof proof) { return admission(proof,id->true).user(); }

    /** Confirmed identity, with travel replacing normal login when the account is in transit.
     * @param user current account projection
     * @param pending open journey or null */
    record Admission(User user,Passages.Pending pending) {}

    /** Check credentials and travel together under the same account lock.
     * @param proof credential snapshot
     * @param existing whether the credential is for administration or a local reconnect
     * @return current identity and any pending transfer
     * @throws IllegalArgumentException when the account or credential is no longer valid
     * @throws IllegalStateException when another server controls the account or admission is closed */
    Admission admission(Proof proof,java.util.function.Predicate<UUID> existing) {
        return read(connection -> {
            var trip=database.fence==null?null:database.fence.account(connection,proof.id,true);
            try (var sql=connection.prepareStatement("SELECT * FROM accounts.account WHERE id=? AND active")) {
                sql.setObject(1,proof.id);
                try (var rows=sql.executeQuery()) {
                    if (!rows.next() || !proof.verifier.equals(rows.getString("password_hash"))) throw rejected();
                    if (trip==null && !existing.test(proof.id)) Maintenance.requireEntry(database,connection);
                    return new Admission(user(rows),trip);
                }
            }
        });
    }

    /** @return same public error for all credential failures */
    private static IllegalArgumentException rejected() {
        return new IllegalArgumentException("Anmeldung fehlgeschlagen.");
    }

    /**
     * @param id account key
     * @return current account projection
     */
    User get(UUID id) {
        return read(connection -> {
            try (var sql = connection.prepareStatement("SELECT * FROM accounts.account WHERE id=?")) {
                sql.setObject(1,id);
                try (var rows = sql.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("Unbekanntes Konto.");
                    return user(rows);
                }
            }
        });
    }

    /** Single database observation before releasing private output.
     * @param user current rights
     * @param revision authoritative group revision */
    record Grant(User user,long revision) {}

    /** Read both permissions in a single statement.
     * @param id authenticated account
     * @return account and social grants
     * @throws SecurityException on an incomplete observation
     * @throws IllegalStateException when the store cannot confirm the rights */
    Grant grant(UUID id) {
        return read(connection->{
            try (var sql=connection.prepareStatement(
                    "SELECT a.*, f.revision FROM accounts.account a CROSS JOIN accounts.fellowship f WHERE a.id=? AND f.id=1")) {
                sql.setObject(1,id);
                try (var rows=sql.executeQuery()) {
                    if (!rows.next()) throw new SecurityException("Berechtigung fehlt.");
                    return new Grant(user(rows),rows.getLong("revision"));
                }
            }
        });
    }

    /** @return all accounts for the administrative list */
    List<User> list() {
        return read(connection -> {
            var users = new ArrayList<User>();
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT * FROM accounts.account ORDER BY login")) {
                while (rows.next()) users.add(user(rows));
            }
            return List.copyOf(users);
        });
    }

    /**
     * @param rows current result row
     * @return safe account details
     * @throws SQLException for unreadable columns
     */
    private static User user(ResultSet rows) throws SQLException {
        return new User(rows.getObject("id", UUID.class), rows.getString("login"),
                rows.getBoolean("must_change_password"), rows.getBoolean("active"),
                rows.getBoolean("admin"),rows.getBoolean("wizard"),rows.getLong("authority"),rows.getLong("invalidated"));
    }

    /**
     * @param id account to change
     * @param active enable login
     * @param admin grant administration
     * @param wizard grant editing
     */
    void flags(UUID id, boolean active, boolean admin, boolean wizard) {
        flags(null,id,get(id).authority(),active,admin,wizard);
    }

    /** Require the same authorised actor inside the transaction that changes the controlled resource.
     * @param c current booking transaction
     * @param actor operator identity
     * @param revision approved role revision
     * @throws SQLException on storage failure
     * @throws SecurityException on missing, expired or changed authority */
    static void operator(java.sql.Connection c,UUID actor,long revision) throws SQLException {
        requireRole(c,actor,revision,false);
    }

    /** Lock the exact edition and distinguish two independent permissions.
     * @param c current booking transaction
     * @param actor operator identity
     * @param revision approved role revision
     * @param wizard require the in-game role instead of administration
     * @throws SQLException on storage failure
     * @throws SecurityException on missing, expired or changed authority */
    private static void requireRole(Connection c,UUID actor,long revision,boolean wizard) throws SQLException {
        try (var q=c.prepareStatement("""
                SELECT admin,wizard FROM accounts.account WHERE id=? AND active AND NOT must_change_password
                  AND authority=? FOR UPDATE
                """)) {
            q.setObject(1,actor);
            q.setLong(2,revision);
            try (var row=q.executeQuery()) {
                if (!row.next() || !row.getBoolean(wizard?"wizard":"admin"))
                    throw new SecurityException(wizard?"Magierrecht geändert.":"Adminrecht geändert.");
            }
        }
    }

    /** Privileged operation scoped to the current synchronous business request.
     * @param user observed account and rights revision
     * @param wizard require the independent game permission instead of administration */
    private record Authority(User user,boolean wizard) {}

    /** Propagate the original grant through nested game and account repositories only on this thread. */
    private static final ScopedValue<Authority> AUTHORITY=ScopedValue.newInstance();

    /** Tie password hashing, preparation and each resulting transaction to the same operator.
     * @param user authenticated user
     * @param wizard require wizard permission
     * @param action synchronous operation
     * @param <T> return type
     * @param <E> checked failure type
     * @return committed result
     * @throws E on failure of the action */
    static <T,E extends Exception> T authorized(User user,boolean wizard,ScopedValue.CallableOp<T,E> action) throws E {
        return ScopedValue.where(AUTHORITY,new Authority(user,wizard)).call(action);
    }

    /** Compare the original grant before commit, after potentially lengthy preparation.
     * @param c booking transaction
     * @throws SQLException on failed verification
     * @throws SecurityException after revocation or a role change */
    static void validate(Connection c) throws SQLException {
        if (!AUTHORITY.isBound()) return;
        var grant=AUTHORITY.get();
        var user=grant.user;
        requireRole(c,user.id,user.authority,grant.wizard);
    }

    /** Change a local or remote account using the version displayed to the operator.
     * @param actor signed-in administrator or null for a direct store operation
     * @param id affected account
     * @param revision revision at display
     * @param active allow access
     * @param admin grant administration
     * @param wizard grant editing
     * @throws IllegalArgumentException on a missing or stale revision or removal of the final administrator
     * @throws SecurityException on revoked or missing authority
     * @throws IllegalStateException if the store cannot confirm the transaction */
    void flags(User actor,UUID id,long revision,boolean active,boolean admin,boolean wizard) {
        write(connection -> {
            if (actor!=null) operator(connection,actor.id,actor.authority);
            try (var sql = connection.prepareStatement("""
                    UPDATE accounts.account SET active=?, admin=?, wizard=?, authority=authority+1,
                      invalidated=CASE WHEN ? THEN invalidated ELSE authority+1 END WHERE id=? AND authority=?
                    """)) {
                sql.setBoolean(1,active);
                sql.setBoolean(2,admin);
                sql.setBoolean(3,wizard);
                sql.setBoolean(4,active);
                sql.setObject(5,id);
                sql.setLong(6,revision);
                if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Kontorechte geändert. Neu laden.");
            }
            if (database.fence!=null) Passages.invalidate(connection,id);
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT 1 FROM accounts.account WHERE active AND admin")) {
                if (!rows.next()) throw new IllegalArgumentException("Ein aktiver Administrator muss verbleiben.");
            }
            return null;
        });
    }

    /**
     * @param id account key
     * @param previous current password, null only for an authorised reset
     * @param replacement replacement credential
     */
    void password(UUID id, String previous, String replacement) {
        if (replacement.equals(previous)) throw new IllegalArgumentException("Ein neues Passwort wählen.");
        String hash = Passwords.hash(replacement);
        write(connection -> {
            if (database.fence!=null) database.fence.account(connection,id,false);
            if (previous != null) {
                try (var query = connection.prepareStatement("SELECT password_hash FROM accounts.account WHERE id=? AND active")) {
                    query.setObject(1,id);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next() || !Passwords.matches(previous, rows.getString(1))) {
                            throw new IllegalArgumentException("Bisheriges Passwort stimmt nicht.");
                        }
                    }
                }
            }
            try (var sql = connection.prepareStatement(
                    "UPDATE accounts.account SET password_hash=?, must_change_password=? WHERE id=?")) {
                sql.setString(1,hash);
                sql.setBoolean(2,previous == null);
                sql.setObject(3,id);
                if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Unbekanntes Konto.");
            }
            return null;
        });
    }

    /**
     * @param work protected mutation
     * @param <T> result type
     * @return committed result
     */
    private <T> T write(Database.Work<T> work) {
        return read(connection -> {
            // A stable row exists even before the first account. Lock across competing JVMs.
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT version FROM accounts.schema_history WHERE version=1 FOR UPDATE")) {
                if (!rows.next()) throw new SQLException("Missing schema");
            }
            return work.run(connection);
        });
    }

    /**
     * @param work database access
     * @param <T> result type
     * @return materialised value
     */
    private <T> T read(Database.Work<T> work) {
        try {
            return database.transaction(work);
        } catch (SQLException failure) {
            if ("23505".equals(failure.getSQLState())) throw new IllegalArgumentException("Benutzername bereits vergeben.");
            throw new IllegalStateException("Kontodienst nicht verfügbar.");
        }
    }

    /** @return persistent self-registration policy */
    boolean registrations() {
        return read(connection -> {
            try (var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT registrations FROM accounts.policy WHERE id=1")) {
                if (!rows.next()) throw new SQLException("Missing policy");
                return rows.getBoolean(1);
            }
        });
    }

    /** @param enabled allow self-service accounts in either channel */
    void registrations(boolean enabled) {
        write(connection -> {
            try (var sql = connection.prepareStatement("UPDATE accounts.policy SET registrations=? WHERE id=1")) {
                sql.setBoolean(1,enabled);
                if (sql.executeUpdate()!=1) throw new SQLException("Missing policy");
            }
            return null;
        });
    }

    /** @return aggregate store health */
    String report() { return database.report()+possessions.reads.report()+" · "+market.deliveries.report; }
}
