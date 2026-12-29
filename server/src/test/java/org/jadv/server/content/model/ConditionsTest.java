package org.jadv.server.content.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.trade.business.Smith;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.content.model.Conditions.*;
import static org.jadv.server.content.model.Conditions.Logic.*;
import static org.jadv.server.content.model.Conditions.Operator.*;
import static org.jadv.server.content.model.Conditions.Status.*;
import static org.junit.jupiter.api.Assertions.*;

/** The same smith checks each visitor independently. */
@Tag("JADV-75")
final class ConditionsTest {
    /** Stable smith and visitor within the fixture. */
    private final UUID smith = UUID.randomUUID(), robin = UUID.randomUUID(), mira = UUID.randomUUID();
    /** Default graph. */
    private final Conditions rules = new Conditions(Map.of());
    /** Single persisted outcome. */
    private final Rule lucky = compare(new Draw("offer"), LT, number(10));

    /** Created by JUnit. */
    ConditionsTest() {}

    /** @param n exact integer
     * @return constant */
    private static Literal number(long n) {
        return new Literal(new Catalog.Value(Catalog.Type.INTEGER, Long.toString(n)));
    }

    /** @param visitor active character
     * @param now fixed clock
     * @return personal snapshot */
    private Context context(UUID visitor, long now) {
        return new Context(Map.of(Role.SELF, smith, Role.ACTOR, visitor),
                Map.of(Role.ITEM,new Element(Catalog.seed(),"sword", Catalog.Patch.EMPTY)), Map.of("offer",7L),
                List.of(new Attitude(new Direction(smith,robin), Grade.FRIENDLY_II, 1, Long.MAX_VALUE),
                        new Attitude(new Direction(smith,robin), Grade.FRIENDLY_III, 2, 100),
                        new Attitude(new Direction(mira,smith), Grade.HOSTILE_III, 1, Long.MAX_VALUE)), now);
    }

    /** No new roll, no transfer of attitudes between actors, recheck after effect expiration. */
    @Test void smithMenu() {
        var behavior = new Smith(Map.of("discount", lucky));
        var visitor = context(robin, 99);
        var offers = behavior.menu(visitor);
        assertEquals(List.of("talk","special","discount"), offers.stream().map(Offer::code).toList());
        assertEquals(offers, behavior.menu(visitor));
        assertEquals(7L, visitor.draws().get("offer"));
        assertEquals(List.of("talk"), behavior.menu(context(mira, 99)).stream().map(Offer::code).toList());
        assertEquals(Grade.HOSTILE_III, context(mira,99).relationship(Role.ACTOR,Role.SELF));
        assertTrue(behavior.permits("discount", visitor));
        assertFalse(behavior.permits("discount", context(robin,100)));
        assertFalse(behavior.permits("unknown", visitor));
        for (var grade : Grade.values()) {
            var c = new Context(visitor.actors(), visitor.values(), visitor.draws(),
                    List.of(new Attitude(new Direction(smith,robin),grade,1,100)), 99);
            assertEquals(grade.compareTo(Grade.NEUTRAL) >= 0, behavior.permits("talk",c));
        }
    }

    /** Nested, named, immutable conditions. */
    @Test void logic() {
        var visitor = context(robin, 99);
        var low = compare(new Draw("offer"), LT, number(3));
        assertThrows(IllegalArgumentException.class,()->new Group(null,0,List.of(lucky)));
        var nested = new Group(ALL, 0, List.of(new Group(ANY,0,List.of(lucky,low)),
                new Group(NOT,0,List.of(low)), new Group(NONE,0,List.of(low)),
                new Group(AT_LEAST,2,List.of(lucky,low,lucky))));
        var ref = new Reference("smith.offer",1);
        assertEquals(PASSED, new Conditions(Map.of(ref,nested)).evaluate(ref,visitor));
        assertThrows(IllegalArgumentException.class, () -> new Conditions(Map.of(ref, ref)));
        assertEquals(ERROR, rules.evaluate(ref, visitor));
        assertEquals(FAILED, rules.evaluate(new Group(AT_LEAST,2,List.of(lucky,low)),visitor));
        Rule chain = lucky;
        for (int i=0; i<17; i++) chain = new Group(NOT,0,List.of(chain));
        assertEquals(ERROR, rules.evaluate(chain,visitor));
        assertEquals(ERROR, rules.evaluate(new Group(ALL,0,java.util.Collections.nCopies(256,lucky)),visitor));
    }

    /** User-facing feedback is explicit and independent of technical failure details. */
    @Test void safeFailure() {
        var bad = compare(new Property(Role.ITEM,"internal.secret.key"), ABSENT);
        var visitor = context(robin,99);
        for (var logic : Logic.values()) {
            var children = new ArrayList<Rule>();
            children.add(bad);
            if (logic != NOT) children.add(lucky);
            assertEquals(ERROR, rules.evaluate(new Group(logic,logic == AT_LEAST ? 1 : 0,children), visitor));
        }
        Rule hidden = new Leaf(c -> { throw new IllegalStateException("geheim"); });
        var menu = rules.preview(List.of(new Action("secret","Versteckt", hidden, "geheim"),
                new Action("locked","Gesperrt", new Leaf(c -> FAILED),"Stufe fehlt")),visitor);
        assertEquals(List.of(new Offer("locked","Gesperrt",false,"Stufe fehlt")), menu);
        assertFalse(new Smith(Map.of("talk",bad)).permits("talk",visitor));
        assertEquals(ERROR, rules.evaluate(compare(new Draw("missing"), LT, number(3)),visitor));
    }

    /** Number boundaries, mixed numeric types, presence and suppression. */
    @Test void values() {
        var visitor = context(robin,99);
        var name = new Property(Role.ITEM, "core.item.name");
        assertEquals(PASSED, rules.evaluate(compare(name,PRESENT), visitor));
        assertEquals(PASSED, rules.evaluate(compare(name,CONTAINS,
                new Literal(new Catalog.Value(Catalog.Type.STRING,""))),visitor));
        var suppressed = new Context(visitor.actors(), Map.of(Role.ITEM, new Element(Catalog.seed(),"sword",
                new Catalog.Patch(Map.of(), java.util.Set.of(name.key())))), visitor.draws(), List.of(),99);
        assertEquals(PASSED, rules.evaluate(compare(name,ABSENT),suppressed));
        assertEquals(ERROR,rules.evaluate(compare(name,GT,number(7)),suppressed));
        assertEquals(ERROR,rules.evaluate(compare(number(7),EQ,name),suppressed));
        assertEquals(ERROR, rules.evaluate(compare(name,EQ,number(7)),visitor));
        var sample = new Draw("offer");
        assertEquals(PASSED, rules.evaluate(compare(sample,BETWEEN,number(7),number(9)),visitor));
        assertEquals(PASSED, rules.evaluate(compare(sample,IN,number(6),number(7)),visitor));
        assertEquals(PASSED, rules.evaluate(compare(sample,EQ,
                new Literal(new Catalog.Value(Catalog.Type.FLOAT,"7.0"))),visitor));
        assertEquals(PASSED, rules.evaluate(compare(number(Long.MAX_VALUE),GT,number(Long.MAX_VALUE-1)),visitor));
    }
}
