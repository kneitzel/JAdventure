package org.jadv.server;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Durable dispatch from the personal receipt to the independent shared stock authority. */
@lombok.RequiredArgsConstructor
final class Followups {
    /** Shared capacity, immutable allocation terms, sender and independent receiver evidence. */
    static final List<String> SCHEMA=List.of("""
            ALTER TABLE game_world.merchant_stock ADD COLUMN IF NOT EXISTS held INTEGER DEFAULT 0 NOT NULL CHECK(held>=0)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_terms (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(hero_id,request_id))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_delivery (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                at_ms BIGINT NOT NULL, state VARCHAR(10) NOT NULL CHECK(state IN ('PENDING','DONE','REVIEW')),
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.cart_terms(hero_id,request_id))
            ""","""
            CREATE INDEX IF NOT EXISTS delivery_queue ON game_world.cart_delivery(state,at_ms)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_received (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.cart_terms(hero_id,request_id))
            """);

    /** Same fenced booking target for two distinct units of work. */
    private final Database db;
    /** Last completed poll, without identifiers or payloads. */
    volatile String report="Folgeaufträge noch nicht geprüft";
    /** Pending work or unavailable evidence, independent of report formatting. */
    volatile boolean outstanding;

    /** Immutable delivery shared by retries and acknowledgements.
     * @param hero visitor
     * @param key proposal UUID
     * @param payload exact frozen allocation */
    record Message(UUID hero,UUID key,String payload) {
        /** Bind the buyer before the operation key.
         * @param sql statement starting with the composite key
         * @throws SQLException on binding failure */
        void bind(PreparedStatement sql) throws SQLException {
            sql.setObject(1,hero);
            sql.setObject(2,key);
        }

        /** Persist the exact text that the receiver must match.
         * @param sql insert starting with identity and payload
         * @throws SQLException on write failure */
        void write(PreparedStatement sql) throws SQLException {
            bind(sql);
            sql.setString(3,payload);
            sql.executeUpdate();
        }

        /** Enqueue atomically with the personal payment and its receipt.
         * @param c personal transaction
         * @param now acceptance instant
         * @throws SQLException on storage failure */
        void enqueue(Connection c,long now) throws SQLException {
            try (var save=c.prepareStatement("INSERT INTO game_world.cart_delivery VALUES(?,?,?,?,'PENDING')")) {
                save.setLong(4,now);
                write(save);
            }
        }

        /** Verify allocation, sender and receipt before applying the effect once under the supply lock.
         * @param c separate receiver transaction
         * @return true for a matching completion, false for contradictory evidence
         * @throws SQLException on storage failure */
        boolean receive(Connection c) throws SQLException {
            ItemActions.lockLedger(c);
            try (var read=c.prepareStatement("""
                    SELECT t.payload,d.payload,r.payload,d.state FROM game_world.cart_terms t
                    JOIN game_world.cart_delivery d USING(hero_id,request_id)
                    LEFT JOIN game_world.cart_received r USING(hero_id,request_id)
                    WHERE t.hero_id=? AND t.request_id=?
                    """)) {
                bind(read);
                try (var row=read.executeQuery()) {
                    if (!row.next() || !payload.equals(row.getString(1)) || !payload.equals(row.getString(2))
                            || "REVIEW".equals(row.getString(4))) return false;
                    if (row.getString(3)!=null) return payload.equals(row.getString(3));
                    if (!"PENDING".equals(row.getString(4))) return false;
                }
            }
            var terms=CatalogStore.decode(payload,StockOrder.class);
            var receipt=ItemActions.find(c,hero,"cart-"+key);
            if (!hero.equals(terms.hero()) || !key.equals(terms.key()) || receipt==null
                    || !terms.shop().equals(receipt.order().item()) || !terms.summary().equals(receipt.message())
                    || terms.revision()!=receipt.order().expected() || !"manage".equals(receipt.order().action())) return false;
            for (var transfer:terms.transfers()) transfer.receive(c);
            try (var save=c.prepareStatement("INSERT INTO game_world.cart_received VALUES(?,?,?)")) { write(save); }
            return true;
        }

        /** Acknowledge in a third transaction. Concurrent acknowledgements cannot clear a conflict.
         * @param c sender transaction
         * @param accepted receiver status
         * @throws SQLException on storage failure */
        void acknowledge(Connection c,boolean accepted) throws SQLException {
            try (var update=c.prepareStatement("""
                    UPDATE game_world.cart_delivery SET state=CASE WHEN payload=? AND ? THEN 'DONE' ELSE 'REVIEW' END
                    WHERE hero_id=? AND request_id=? AND state<>'REVIEW'
                    """)) {
                update.setString(1,payload);
                update.setBoolean(2,accepted);
                update.setObject(3,hero);
                update.setObject(4,key);
                if (update.executeUpdate()!=1 && accepted) throw new SQLException("Zustellung ungeklärt","JA006");
            }
        }
    }

    /** Read the oldest command awaiting delivery.
     * @param c transaction inspecting the committed queue
     * @return oldest pending command, or null
     * @throws SQLException on read failure */
    static Message next(Connection c) throws SQLException {
        try (var sql=c.createStatement(); var row=sql.executeQuery("""
                SELECT hero_id,request_id,payload FROM game_world.cart_delivery
                WHERE state='PENDING' ORDER BY at_ms,hero_id,request_id FETCH FIRST ROW ONLY
                """)) {
            return row.next()?new Message(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getString(3)):null;
        }
    }

    /** Protect pending receipt evidence before character deletion under the ledger lock.
     * @param c deletion transaction
     * @param hero character to remove
     * @throws SQLException on read failure
     * @throws IllegalStateException while a committed payment still needs reconciliation */
    static void requireSettled(Connection c,UUID hero) throws SQLException {
        try (var read=c.prepareStatement("""
                SELECT 1 FROM game_world.cart_delivery WHERE hero_id=? AND state<>'DONE' FETCH FIRST ROW ONLY
                """)) {
            read.setObject(1,hero);
            try (var row=read.executeQuery()) {
                if (row.next()) throw new IllegalStateException("Zuerst Handelsbeleg klären.");
            }
        }
    }

    /** Never issue a fresh offer with disputed replenishment.
     * @param c locked offer transaction
     * @throws SQLException on read failure
     * @throws IllegalStateException on disputed evidence */
    static void requireClear(Connection c) throws SQLException {
        try (var sql=c.createStatement(); var row=sql.executeQuery(
                "SELECT 1 FROM game_world.cart_delivery WHERE state='REVIEW' FETCH FIRST ROW ONLY")) {
            if (row.next()) throw new IllegalStateException("Bestandsabgleich erfordert Klärung.");
        }
    }

    /** Preserve successful personal payment through a lost delivery acknowledgement.
     * @param message durably enqueued command */
    void attempt(Message message) {
        try { send(message); }
        catch (SQLException | RuntimeException unavailable) { outstanding=true; report="Folgeaufträge ungeklärt"; }
    }

    /** Deliver without borrowing a connection from another transaction.
     * @param message frozen source command
     * @throws SQLException on unavailable storage */
    void send(Message message) throws SQLException {
        boolean accepted=deliver(message);
        db.transaction(c->{ message.acknowledge(c,accepted); return null; });
    }

    /** Quarantine inconsistent durable data only after rolling back the whole receiver transaction.
     * @param message frozen source command
     * @return true for a completed delivery, false on contradictory evidence
     * @throws SQLException on other storage errors, leaving the command pending */
    private boolean deliver(Message message) throws SQLException {
        try { return db.transaction(message::receive); }
        catch (IllegalArgumentException inconsistent) { return false; }
        catch (SQLException failure) {
            if ("JA006".equals(failure.getSQLState()) || "JA003".equals(failure.getSQLState())) return false;
            throw failure;
        }
    }

    /** Bound each maintenance pass so a shutdown or a failed target can interrupt between batches. */
    void poll() {
        String suffix="";
        try {
            for (int i=0;i<16;i++) {
                var message=db.transaction(Followups::next);
                if (message==null) break;
                send(message);
            }
        } catch (SQLException | RuntimeException unavailable) {
            suffix=" · Zustellung ausstehend";
        }
        try {
            report=db.transaction(c->{
                try (var sql=c.createStatement(); var row=sql.executeQuery("""
                        SELECT COUNT(*),MIN(at_ms),COUNT(CASE WHEN state='REVIEW' THEN 1 END)
                        FROM game_world.cart_delivery WHERE state IN ('PENDING','REVIEW')
                        """)) {
                    row.next();
                    long count=row.getLong(1);
                    outstanding=count>0;
                    long age=count==0?0:Math.max(0,System.currentTimeMillis()-row.getLong(2));
                    return "Folgeaufträge "+count+" offen, ältester "+age+" ms, Klärung "+row.getLong(3);
                }
            })+suffix;
        } catch (SQLException | RuntimeException unavailable) {
            outstanding=true; report="Folgeaufträge ungeklärt";
        }
    }
}
