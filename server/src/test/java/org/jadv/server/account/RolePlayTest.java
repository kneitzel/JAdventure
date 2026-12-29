package org.jadv.server.account;

import java.nio.file.Path;
import java.util.Map;
import org.jadv.server.RewardsCrash;
import org.jadv.server.TestProfiles;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.EffectsTest;
import org.jadv.server.character.ProgressProbe;
import org.jadv.server.inventory.EquipmentProbe;
import org.jadv.server.reward.RewardsProbe;
import org.jadv.server.simulation.JourneyProbe;
import org.jadv.server.simulation.RevivalProbe;
import org.jadv.server.simulation.SimulationProbe;
import org.jadv.server.social.ChatProbe;
import org.jadv.server.social.ParticipationProbe;
import org.jadv.server.trade.SmithProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Domain regression on a fresh H2 file and optionally the dedicated disposable PostgreSQL cluster. */
@Tag("JADV-144") @Tag("JADV-134") @Tag("JADV-107") @Tag("JADV-103") @Tag("JADV-102") @Tag("JADV-100") @Tag("JADV-99") @Tag("JADV-98") @Tag("JADV-94") @Tag("JADV-90") @Tag("JADV-89") @Tag("JADV-87") @Tag("JADV-86") @Tag("JADV-83") @Tag("JADV-82") @Tag("JADV-81") @Tag("JADV-80") @Tag("JADV-79") @Tag("JADV-78")
final class RolePlayTest {
    /** Created by JUnit. */
    RolePlayTest() {}

    /** @param directory isolated file storage
     * @throws Exception on database failure */
    @Test void storage(@TempDir Path directory) throws Exception {
        TestProfiles.run(directory,"JADV_TEST_ROLEPLAY_PORT",this::run);
    }

    /** @param settings authoritatively isolated test profile
     * @throws Exception on persistence failure */
    private void run(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        try {
            db.initialize();
            SmithProbe.run(db);
            EquipmentProbe.exercise(db);
            EffectsTest.visibility(db);
            var expected=CraftProbe.write(db);
            db.release();
            db=new Database(settings);
            db.initialize();
            CraftProbe.read(db,expected);
            CustodyProbe.exercise(db);
            BelongingsProbe.exercise(db);
            ChatProbe.exercise(db);
            var skills=SkillProbe.write(db);
            var arrival=JourneyProbe.exercise(db);
            var fallen=RevivalProbe.write(db,expected);
            var victory=RewardsProbe.write(db);
            var poison=RogueProbe.write(db);
            var authority=new Accounts(db);
            var test=authority.create("crashrewards","crash-test-only",false,false,false);
            var disposable=authority.getHeroes().create(test.id(),"Yuma","human");
            db.release();
            RewardsCrash.run(settings,disposable.id());
            db=new Database(settings);
            db.initialize();
            RewardsProbe.read(db,victory);
            RogueProbe.read(db,poison);
            ClassesProbe.run(db);
            ProgressProbe.run(db);
            ParticipationProbe.run(db);
            JourneyProbe.restore(db,arrival);
            SimulationProbe.run(db);
            SkillProbe.read(db,skills);
            RevivalProbe.read(db,fallen,expected);
            System.out.println("RolePlayTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally {
            db.release();
        }
    }
}
