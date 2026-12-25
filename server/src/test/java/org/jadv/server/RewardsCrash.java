package org.jadv.server;

import de.jadventure.world.Gear.Profession;
import de.jadventure.world.Participation;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated child processes terminate without a pool close immediately beside the commit. */
public final class RewardsCrash {
    /** Test launcher. */
    private RewardsCrash() {}

    /** @param args phase, disposable hero and victory
     * @throws Exception on unexpected storage failure */
    public static void main(String[] args) throws Exception {
        if (!"isolated".equals(System.getenv("JADV_TEST_CRASH"))) throw new IllegalStateException();
        if (args.length!=3 || !java.util.Set.of("before","after").contains(args[0]))
            throw new IllegalArgumentException("Invalid crash phase");
        var hero=UUID.fromString(args[1]);
        var victory=UUID.fromString(args[2]);
        if ("postgresql".equals(System.getenv("JADV_DB_PROFILE"))) LoadSeed.disposable(System.getenv(),false);
        else {
            var root=Path.of(System.getenv("JADV_TEST_DIR")).toRealPath();
            var base=Path.of(System.getenv("JADV_DB_PATH")).toAbsolutePath().normalize();
            var file=Path.of(base+".mv.db");
            if (!"h2".equals(System.getenv("JADV_DB_PROFILE"))
                    || !java.nio.file.Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !file.toRealPath().equals(root.resolve("inventory.mv.db")))
                throw new IllegalStateException("Temporary reward store required");
        }
        var db=new Database(System.getenv());
        db.initialize();
        db.retain();
        var trial=new Participation(victory,false);
        trial.credit(10,hero,null,"damage",1,true);
        db.transaction(c->{
            Progress.store(c,hero,Progress.initial(Profession.MAGE));
            Rewards.book(c,trial.finish("dragon"),101,1000,new java.util.Random(1));
            if (args[0].equals("before")) Runtime.getRuntime().halt(31);
            return null;
        });
        Runtime.getRuntime().halt(32);
    }

    /** @param settings isolated test database settings
     * @param hero dedicated character
     * @throws Exception on missing boundary evidence */
    static void run(Map<String,String> settings,UUID hero) throws Exception {
        var key=UUID.randomUUID();
        for (String phase:new String[]{"before","after"}) {
            var launch=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                    RewardsCrash.class.getName(),phase,hero.toString(),key.toString());
            launch.environment().keySet().removeIf(k->k.startsWith("JADV_"));
            launch.environment().putAll(settings);
            launch.environment().put("JADV_TEST_CRASH","isolated");
            var child=launch.inheritIO().start();
            try {
                assertTrue(child.waitFor(30,TimeUnit.SECONDS));
                boolean after=phase.equals("after");
                assertEquals(after?32:31,child.exitValue());
                var db=new Database(settings);
                db.initialize();
                try {
                    assertEquals(after?101L:0L,db.transaction(c->Rewards.money(c,hero,0)).longValue());
                    var state=db.transaction(c->Progress.read(c,hero));
                    if (after) {
                        assertEquals(2,state.level());
                        var trial=new Participation(key,false);
                        trial.credit(10,hero,null,"damage",1,true);
                        var prior=new Accounts(db).rewards.book(trial.finish("dragon"),2000);
                        assertFalse(prior.fresh());
                        assertEquals(2,prior.result().shares().getFirst().claims().size());
                    } else assertNull(state);
                } finally { db.release(); }
            } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                assertTrue(child.waitFor(5,TimeUnit.SECONDS),"Reward child still running after forced stop");
            }
        }
        }
    }
}
