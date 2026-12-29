package de.jadventure.world.profession;

import java.util.List;
import java.util.Map;
import org.jadv.protocol.model.Vocation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Learning and authorization use one immutable set of choices. */
@Tag("JADV-106")
final class ClassProfileTest {
    /** Exercise every gate on the same actor, including downgrades and class changes. */
    @Test void gates() {
        var training=new Training(null);
        int total=0;
        for (var family:Vocation.HUMAN) {
            var paths=new java.util.ArrayList<>(family.paths());
            paths.addFirst("");
            for (var path:paths) for (int level=1;level<=50;level++) {
                if (level<10 && !path.isEmpty()) continue;
                training.load(family.family(),level,path,List.of(10,10,10,10,10,10));
                for (int practice:new int[]{0,9,10,14,15,24,25,29,30,49,50,74,75,99,100}) {
                    training.setHealing(practice);
                    training.getMage().setFire(practice);
                    var arts=training.arts();
                    assertSame(arts,training.arts());
                    for (var art:arts) assertSame(art,training.requireArt(art.title()));
                    total+=arts.size();
                }
            }
        }
        assertEquals(248017,total);
        training.load("PRIEST",1,"",training.stats());
        training.setHealing(14);
        assertThrows(IllegalArgumentException.class,()->training.requireArt("Grundheilung 1"));
        training.setHealing(15);
        assertEquals(15,training.requireArt("Grundheilung 1").price());
        assertThrows(UnsupportedOperationException.class,()->training.arts().clear());
    }

    /** The configured pool and any free action apply to delayed payments too. */
    @Test void reservationTracksProfile() {
        var training=new Training(null);
        var lesson=new ClassProfile.Lesson("Lichtfunke",1,ClassProfile.Pool.Ausdauer,10,0);
        assertEquals(Map.of("Ausdauer",10000),training.reservation(lesson.art(),1));
        assertEquals(Map.of(),training.reservation(new Training.Art("Gebet",7,"Mana",0,90),1));
    }

    /** Reject invalid ranges, inconsistent strategies and duplicate action names before use. */
    @Test void invalidRules() {
        var priest=Vocation.require("priest");
        var heal=ClassProfile.Effect.HEAL;
        assertThrows(IllegalArgumentException.class,()->new ClassProfile.Rank("A",heal,15,0,20,10,25));
        var rank=new ClassProfile.Rank("A",heal,15,15,25,25,25);
        var invalid=new ClassProfile.Rank("B",ClassProfile.Effect.FIREBALL,30,15,10,25,25);
        for (var ranks:List.of(List.of(rank,rank),List.of(rank,invalid))) {
            var rules=new ClassProfile.Definition(Map.of("Heilkunst",150),ranks,List.of(),Map.of(),true);
            assertThrows(IllegalArgumentException.class,()->new ClassProfile(priest,rules));
        }
    }
}
