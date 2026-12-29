package org.jadv.server.character;

import de.jadventure.world.content.ClassGrowth;
import de.jadventure.world.inventory.Gear.Profession;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jadv.server.content.CatalogStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Legacy growth and authored overrides follow the existing save path. */
@Tag("JADV-103")
final class ClassGrowthTest {
    /** Original attribute indices are independent regression fixtures for all 250 combinations. */
    @Test void original() {
        verify(Profession.WARRIOR,List.of(14,10,14,6,8,8),"002012022012");
        verify(Profession.MAGE,List.of(6,10,8,16,12,8),"334234133234");
        verify(Profession.PRIEST,List.of(7,8,11,11,15,8),"244234034234");
        verify(Profession.ROGUE,List.of(10,16,10,10,7,7),"011123112012");
        verify(Profession.PALADIN,List.of(12,7,13,7,11,10),"024024023024");
    }

    private void verify(Profession job,List<Integer> initial,String cycle) {
        var expected=new ArrayList<>(initial);
        var state=Classes.initialProgress(job,null);
        for (int level=1;level<=50;level++) {
            assertEquals(expected,state.stats());
            for (int i=0;i<3;i++) {
                int index=cycle.charAt((level-1)%4*3+i)-'0';
                expected.set(index,expected.get(index)+1);
            }
            state=state.advance(100L*level,Progress.DEFAULT);
        }
    }

    /** Original saves have no extra field. Overrides survive reconnect.
     * @throws SQLException if the production codec fails */
    @Test void save() throws SQLException {
        var job=Profession.PRIEST;
        var legacy=Classes.initialProgress(job,null);
        String json=CatalogStore.encode(legacy);
        assertFalse(json.contains("growth"));
        assertEquals(legacy,CatalogStore.decode(json,Progress.State.class));
        var changed=ClassGrowth.original(Profession.MAGE);
        var hero=Classes.initialProgress(job,changed);
        var loaded=CatalogStore.decode(CatalogStore.encode(hero),Progress.State.class);
        assertEquals(hero,loaded);
        assertEquals(changed.promote(changed.initial(),1),loaded.advance(100,Progress.DEFAULT).stats());
        assertThrows(IllegalArgumentException.class,()->new ClassGrowth(Map.of(),changed.cycle()));
        assertThrows(IllegalArgumentException.class,()->new ClassGrowth(changed.base(),List.of()));
    }
}
