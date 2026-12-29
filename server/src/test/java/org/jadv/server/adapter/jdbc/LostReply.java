package org.jadv.server.adapter.jdbc;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;

/** JADV-42, JADV-48, JADV-87, JADV-102, JADV-115. Fail a read or a real commit reply and its verification. */
public final class LostReply extends HikariDataSource {
    /** Original pool owned by the test database. */
    private final HikariDataSource delegate;
    /** One-shot query or insert prefix. */
    private volatile String prefix;
    /** Number of subsequent reads to reject. */
    private int unavailable;
    /** Optional fault in an isolated child immediately before the real commit. */
    public Runnable before=()->{};
    /** Optional fault in an isolated child after commit but before the reply. */
    public Runnable after=()->{};
    /** Optional signal while the insert is still uncommitted. */
    public final java.util.concurrent.CountDownLatch committing=new java.util.concurrent.CountDownLatch(1);
    /** Test-controlled release before committing. */
    public java.util.concurrent.CountDownLatch resume=new java.util.concurrent.CountDownLatch(0);
    /** When true, use the same commit gate without discarding the database acknowledgement. */
    public boolean acknowledge;
    /** Fail only after closing the next connection. */
    public boolean failClose;

    /** Install a one-shot failure on a private test pool.
     * @param db disposable store
     * @param table affected insert
     * @param reads unavailable connections immediately after commit
     * @throws ReflectiveOperationException if the private pool changes */
    public LostReply(Database db,String table,int reads) throws ReflectiveOperationException {
        db.retain();
        var pool=Database.class.getDeclaredField("pool");
        pool.setAccessible(true);
        delegate=(HikariDataSource)pool.get(db);
        prefix="INSERT INTO game_world."+table+" ";
        unavailable=reads;
        pool.set(db,this);
    }

    /** Hold a matching read after the worker acquired its guard.
     * @param db disposable store
     * @param query prepared SELECT prefix
     * @return gate to observe and release
     * @throws ReflectiveOperationException if the private pool changes */
    public static LostReply holdRead(Database db,String query) throws ReflectiveOperationException {
        var gate=new LostReply(db,"unused",0);
        gate.resume=new java.util.concurrent.CountDownLatch(1);
        gate.acknowledge=true;
        gate.prefix=query;
        return gate;
    }

    /** Reject the next matching query before any rows are returned.
     * @param db disposable store
     * @param query SQL fragment identifying the read
     * @throws ReflectiveOperationException if the test pool changes */
    public static void rejectRead(Database db,String query) throws ReflectiveOperationException {
        var fault=new LostReply(db,"unused",0);
        fault.prefix=query;
    }

    @Override public void close() { delegate.close(); }

    @Override public Connection getConnection() throws SQLException {
        synchronized (this) {
            if (prefix==null && unavailable>0) {
                unavailable--;
                throw new SQLException("Readback unavailable","08006");
            }
        }
        var actual=delegate.getConnection();
        if (prefix==null) return actual;
        boolean[] affected={false};
        var markers=new java.util.IdentityHashMap<java.sql.Savepoint,Boolean>();
        return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},
                (proxy,method,args)->{
                    boolean matching=false;
                    boolean holding=false;
                    if (method.getName().equals("prepareStatement") && args!=null) {
                        synchronized (this) {
                            if (prefix!=null && args[0].toString().contains(prefix)) {
                                if (prefix.startsWith("SELECT")) {
                                    prefix=null;
                                    if (!acknowledge) throw new SQLException("Unavailable read","08006");
                                    holding=true;
                                } else matching=true;
                            }
                        }
                    }
                    if (holding) {
                        committing.countDown();
                        if (!resume.await(8,java.util.concurrent.TimeUnit.SECONDS)) throw new SQLException("Read gate");
                    }
                    try {
                        if (affected[0] && method.getName().equals("commit")) {
                            before.run();
                            committing.countDown();
                            if (!resume.await(8,java.util.concurrent.TimeUnit.SECONDS)) throw new SQLException("Commit gate");
                        }
                        Object result=method.invoke(actual,args);
                        if (matching) return observe((java.sql.PreparedStatement)result,affected);
                        if (method.getName().equals("close") && failClose) {
                            failClose=false;
                            throw new SQLException("Cleanup after commit");
                        }
                        switch (method.getName()) {
                            case "setSavepoint" -> markers.put((java.sql.Savepoint)result,affected[0]);
                            case "releaseSavepoint" -> markers.remove(args[0]);
                            case "rollback" -> {
                                affected[0]=args!=null && Boolean.TRUE.equals(markers.get(args[0]));
                                if (args==null) markers.clear();
                            }
                            case "commit" -> markers.clear();
                        }
                        if (affected[0] && method.getName().equals("commit")) {
                            synchronized (this) {
                                if (prefix!=null) {
                                    after.run();
                                    prefix=null;
                                    if (!acknowledge) throw new SQLException("Lost reply","08006");
                                }
                            }
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    /** @param statement matching insert
     * @param affected transaction marker
     * @return statement that marks only a successful execution */
    private java.sql.PreparedStatement observe(java.sql.PreparedStatement statement,boolean[] affected) {
        return (java.sql.PreparedStatement)Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{java.sql.PreparedStatement.class},(proxy,method,args)->{
                    try {
                        var result=method.invoke(statement,args);
                        if (method.getName().startsWith("execute") && method.getParameterCount()==0
                                && statement.getLargeUpdateCount()>0) affected[0]=true;
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }
}
