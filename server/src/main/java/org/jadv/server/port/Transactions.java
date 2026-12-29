package org.jadv.server.port;

import java.sql.Connection;
import java.sql.SQLException;

/** Unit of work for services that share one store transaction. */
public interface Transactions {
    /** Repository that measures explicit ledger and checkpoint lock acquisition. */
    interface Measured extends Transactions {
        /** @param nanos elapsed acquisition time */
        void recordLock(long nanos);
    }

    /** Streaming position reads use the configured fetch limit. */
    interface Paged extends Measured {
        /** @return maximum rows per fetch */
        int pageSize();
    }

    /**
     * Operation sharing one transaction across repositories.
     * @param <T> value returned after commit
     */
    @FunctionalInterface
    interface Work<T> {
        /**
         * Performs work without closing the connection.
         * @param connection current transaction
         * @return result independent of open cursors
         * @throws SQLException to abort the transaction
         */
        T run(Connection connection) throws SQLException;
    }

    /**
     * @param work operation using the current connection
     * @param <T> result type
     * @return detached result after commit
     * @throws SQLException if acquisition, execution or commit fails
     */
    <T> T transaction(Work<T> work) throws SQLException;
}
