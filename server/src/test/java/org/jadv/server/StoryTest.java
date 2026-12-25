package org.jadv.server;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Domain regression on a fresh H2 file and optionally the dedicated disposable PostgreSQL cluster. */
@Tag("JADV-131") @Tag("JADV-130") @Tag("JADV-129") @Tag("JADV-128") @Tag("JADV-124") @Tag("JADV-123") @Tag("JADV-122") @Tag("JADV-121") @Tag("JADV-120") @Tag("JADV-119") @Tag("JADV-118")
final class StoryTest {
    /** Created by JUnit. */
    StoryTest() {}

    /** @param directory isolated file storage
     * @throws Exception on database failure */
    @Test void storage(@TempDir Path directory) throws Exception {
        run(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",directory.resolve("stories").toString()));
        String port=System.getenv("JADV_TEST_STORY_PORT");
        if (port!=null) {
            run(Map.of("JADV_DB_PROFILE","postgresql","JADV_DB_USER","jadv",
                    "JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+Integer.parseInt(port)+"/jadv_test",
                    "JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"),
                    "JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD")));
        }
    }

    /** @param settings authoritatively isolated test profile
     * @throws Exception on persistence failure */
    private void run(Map<String,String> settings) throws Exception {
        if ("postgresql".equals(settings.get("JADV_DB_PROFILE"))) LoadSeed.disposable(settings,true);
        var db=new Database(settings);
        try {
            db.initialize();
            var pair=QuestProbe.write(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            pair.read(db);
            TalkProbe.run(db,pair);
            var deed=ObjectiveProbe.write(db,pair);
            db.release();
            db=new Database(settings);
            db.initialize();
            ObjectiveProbe.read(db,pair,deed);
            DeliveryProbe.run(db,pair);
            DeliveryProbe.storage(db);
            JusticeProbe.run(db,pair);
            BookProbe.run(db,pair);
            AcademyProbe.run(db);
            ReleaseProbe.run(db);
            AdventureProbe.run(db);
            EvidenceProbe.run(db);
            RestoreProbe.run(db);
            System.out.println("StoryTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally {
            db.release();
        }
    }

    /** Empty phases advance in one revision and task names cannot escape their phase. */
    @Test void transition() {
        var story=new Quests.Definition("farm",1,"Hof","a",Map.of(
                "a",new Quests.Phase("A",Map.of("b/c",1),1,Map.of("next","empty")),
                "empty",new Quests.Phase("B",Map.of(),0,Map.of("next","a/b")),
                "a/b",new Quests.Phase("C",Map.of("c",1),1,Map.of())),0,false);
        var run=new Quests.Run(java.util.UUID.randomUUID(),java.util.UUID.randomUUID(),story,"a",
                Quests.Status.ACTIVE,1,0,Map.of("a/b/c",1),Map.of()).ready();
        org.junit.jupiter.api.Assertions.assertEquals("a/b",run.phase());
        org.junit.jupiter.api.Assertions.assertEquals(0,run.count("c"));
        org.junit.jupiter.api.Assertions.assertEquals(Quests.Status.ACTIVE,run.status());
    }
}
