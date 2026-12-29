package de.jadventure.world.combat.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests reward-circle admission and its immutable personal entitlement at a defeat. */
@Tag("JADV-192")
final class GroupProximityTest {
    /** A second group can earn rights on step 19, and a third group acting on step 20 cannot. */
    @Test
    void admitsTwoGroupsAndSealsEachActorOnce() {
        var firstGroup=UUID.randomUUID();
        var secondGroup=UUID.randomUUID();
        var thirdGroup=UUID.randomUUID();
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var lateAttacker=UUID.randomUUID();
        var switched=UUID.randomUUID();
        var firstMember=UUID.randomUUID();
        var secondMember=UUID.randomUUID();
        var thirdMember=UUID.randomUUID();
        var history=new Participation(UUID.randomUUID(),false);
        history.credit(100,first,firstGroup,"damage",10,true);
        history.level(first,3);
        history.credit(108,switched,firstGroup,"heal",2,false);
        history.member(118,switched,secondGroup);
        history.credit(119,second,secondGroup,"damage",15,true);
        history.credit(120,lateAttacker,thirdGroup,"damage",16,true);
        history.death(first);

        var nearby=new HashMap<>(Map.of(switched,secondGroup,firstMember,firstGroup,
                secondMember,secondGroup,thirdMember,thirdGroup));
        var sealed=history.records(122,nearby);
        nearby.clear();
        history.member(123,thirdMember,secondGroup);

        var levels=history.eligibleLevels(sealed,id->id.equals(first)?0:2);
        assertEquals(Set.of(first,second,switched,firstMember,secondMember),levels.keySet());
        assertEquals(3,levels.get(first));
        assertEquals(2,levels.get(secondMember));
        assertTrue(sealed.get(first).died());
        assertFalse(sealed.get(first).proximity());
        assertEquals(firstGroup,sealed.get(switched).circle());
        assertEquals(Map.of("heal",2L),sealed.get(switched).amounts());
        var observation=sealed.get(secondMember);
        assertEquals(secondGroup,observation.circle());
        assertEquals(122,observation.entered());
        assertTrue(observation.proximity());
        assertEquals(-1,observation.first());
        assertEquals(-1,observation.last());
        assertTrue(observation.amounts().isEmpty());
        assertFalse(sealed.get(lateAttacker).eligible());
        assertEquals(120,sealed.get(lateAttacker).first());
        assertFalse(sealed.containsKey(thirdMember));
    }

    /** Abandonment survives absence, rejoining and a later proximity candidate for the original group. */
    @Test
    void abandonedActorsCannotRegainRights() {
        var group=UUID.randomUUID();
        var source=UUID.randomUUID();
        var member=UUID.randomUUID();
        var departed=UUID.randomUUID();
        var late=UUID.randomUUID();
        var history=new Participation(UUID.randomUUID(),false);
        history.credit(0,source,group,"damage",10,true);
        history.member(1,member,group);
        history.abandon(member);
        history.abandon(departed);
        history.member(20,member,group);
        history.member(20,late,group);
        var nearby=Map.of(member,group,departed,group,late,group);
        var sealed=history.records(21,nearby);
        assertTrue(sealed.get(member).fled());
        assertFalse(sealed.get(member).eligible());
        assertFalse(sealed.containsKey(departed));
        assertTrue(sealed.get(late).proximity());
        assertFalse(history.finish("dragon").records().get(late).eligible());
        assertFalse(history.finish("ordinary-legacy").records().get(late).eligible());
    }
}
