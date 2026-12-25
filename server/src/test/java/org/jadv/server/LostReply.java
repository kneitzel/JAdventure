package org.jadv.server;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;

/** JADV-87, JADV-102. Fail a real commit response and optionally its immediate verification. */
final class LostReply extends HikariDataSource {
    /** Original pool owned by the test database. */
    private final HikariDataSource delegate;
    /** One-shot insert prefix. */
    private String prefix;
    /** Number of subsequent reads to reject. */
    private int unavailable;

    /** Install a one-shot failure on a private test pool.
     * @param db disposable store
     * @param table affected insert
     * @param reads unavailable connections immediately after commit
     * @throws ReflectiveOperationException if the private pool changes */
    LostReply(Database db,String table,int reads) throws ReflectiveOperationException {
        db.retain();
        var pool=Database.class.getDeclaredField("pool");
        pool.setAccessible(true);
        delegate=(HikariDataSource)pool.get(db);
        prefix="INSERT INTO game_world."+table+" ";
        unavailable=reads;
        pool.set(db,this);
    }

    @Override public void close() { delegate.close(); }

    @Override public Connection getConnection() throws SQLException {
        if (prefix==null && unavailable>0) {
            unavailable--;
            throw new SQLException("Readback unavailable","08006");
        }
        var actual=delegate.getConnection();
        if (prefix==null) return actual;
        boolean[] affected={false};
        return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},
                (proxy,method,args)->{
                    if (method.getName().equals("prepareStatement") && args[0].toString().contains(prefix))
                        affected[0]=true;
                    try {
                        Object result=method.invoke(actual,args);
                        if (affected[0] && method.getName().equals("commit")) {
                            prefix=null;
                            throw new SQLException("Lost reply","08006");
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }
}
