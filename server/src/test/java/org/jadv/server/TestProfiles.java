package org.jadv.server;

import java.nio.file.Path;
import java.util.Map;

/** JADV-133. Run H2 first and verify a separately configured empty cluster before use. */
public final class TestProfiles {
    /** Static helpers only. */
    private TestProfiles() {}

    /** One suite, including its restart checks. */
    @FunctionalInterface
    public interface Suite {
        /** Run against an isolated database.
         * @param settings verified database settings
         * @throws Exception on test failure */
        void run(Map<String,String> settings) throws Exception;
    }

    /** Exercise both profiles when the suite-specific runner requested PostgreSQL.
     * @param directory isolated H2 directory
     * @param portName suite-specific environment variable
     * @param suite checks to execute
     * @throws Exception on identity mismatch or test failure */
    public static void run(Path directory,String portName,Suite suite) throws Exception {
        suite.run(Map.of("JADV_DB_PROFILE","h2","JADV_TEST_DIR",directory.toString(),
                "JADV_DB_PATH",directory.resolve("inventory").toString()));
        String port=System.getenv(portName);
        if (port==null) return;
        var settings=Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_USER","jadv",
                "JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+Integer.parseInt(port)+"/jadv_test",
                "JADV_TEST_PG_PORT",port,
                "JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"),
                "JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD"));
        LoadSeed.disposable(settings,true);
        suite.run(settings);
    }
}
