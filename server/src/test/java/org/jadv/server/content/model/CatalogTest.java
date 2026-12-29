package org.jadv.server.content.model;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.content.model.Catalog.*;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated property rules and shared JDBC scenarios. */
@Tag("JADV-70")
public final class CatalogTest {
    /** Stable key independent of language. */
    private static final String DAMAGE = "core.item.damage";

    /** Created by JUnit. */
    CatalogTest() {}

    /** @param n integer
     * @return typed scalar */
    private static Value number(long n) { return new Value(Type.INTEGER, Long.toString(n)); }

    /** @param label property display name
     * @param base inherited damage
     * @return complete release */
    private static Catalog swords(String label, int base) {
        var seed = Catalog.seed();
        var properties = new HashMap<>(seed.getProperties());
        properties.put(DAMAGE, new Property(new Label(label, null, 2), null, number(0), number(0), number(100),
                Set.of(Kind.ITEM), Set.of(Writer.GAME), null, null));
        var templates = new HashMap<>(seed.getContent().templates());
        templates.put("weapon", new Template(Kind.ITEM, null, Set.of("steel"), Map.of()));
        templates.put("sword", new Template(Kind.ITEM, "weapon", Set.of(), templates.get("sword").values()));
        var packs = Map.of("steel", new Pack(Map.of(DAMAGE, number(base))));
        return new Catalog(new Content(seed.getContent().groups(), packs, templates), properties);
    }

    /** Check inheritance, zero, suppression and permission boundaries. */
    @Test void overrides() {
        var catalog = swords("Schaden", 12);
        var zero = catalog.change("sword", Patch.EMPTY, Writer.GAME, DAMAGE, number(0), false);
        assertEquals(number(0), catalog.read("sword", zero, DAMAGE));
        var off = catalog.change("sword", zero, Writer.GAME, DAMAGE, null, true);
        assertNull(catalog.read("sword", off, DAMAGE));
        var reset = catalog.change("sword", off, Writer.GAME, DAMAGE, null, false);
        assertEquals(Patch.EMPTY, reset);
        assertEquals(number(12), catalog.read("sword", reset, DAMAGE));
        assertEquals(number(0), catalog.read("shield", reset, DAMAGE));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.change("sword", zero, Writer.WIZARD, DAMAGE, number(1), false));
        for (Value bad : Set.of(number(-1), number(101), new Value(Type.BOOLEAN, "false")))
            assertThrows(IllegalArgumentException.class,
                    () -> catalog.change("sword", zero, Writer.GAME, DAMAGE, bad, false));
    }

    /** All four scalar types share authorization, inheritance and exact override semantics. */
    @Test @Tag("JADV-134") void typedProperties() {
        var base=swords("Schaden",12);
        var properties=new HashMap<>(base.getProperties());
        var enabled=new PropertyKey<>("core.item.enabled",Boolean.class);
        var weight=new PropertyKey<>("core.item.weight",Double.class);
        var label=new PropertyKey<>("core.item.name",String.class);
        var damage=new PropertyKey<>(DAMAGE,Long.class);
        properties.put(enabled.name(),new Property(new Label("Aktiv","",3),"",new Value(Type.BOOLEAN,"true"),
                null,null,Set.of(Kind.ITEM),Set.of(Writer.GAME),null,null));
        properties.put(weight.name(),new Property(new Label("Gewicht","",4),"",new Value(Type.FLOAT,"1.25"),
                null,null,Set.of(Kind.ITEM),Set.of(Writer.GAME),null,null));
        var catalog=new Catalog(base.getContent(),properties);
        var state=catalog.change("sword",Patch.EMPTY,Writer.GAME,damage,0L,false);
        state=catalog.change("sword",state,Writer.GAME,enabled,false,false);
        state=catalog.change("sword",state,Writer.GAME,weight,3.125,false);
        state=catalog.change("sword",state,Writer.WIZARD,label,"01",false);
        for (var key:java.util.List.of(damage,enabled,weight,label))
            assertEquals(catalog.read("sword",state,key.name()).text(),catalog.read("sword",state,key).toString());
        assertEquals(0L,catalog.read("sword",state,damage));
        assertFalse(catalog.read("sword",state,enabled));
        assertEquals(3.125,catalog.read("sword",state,weight));
        assertEquals("01",catalog.read("sword",state,label));
        var off=catalog.change("sword",state,Writer.GAME,enabled,null,true);
        assertNull(catalog.read("sword",off,enabled));
        assertTrue(catalog.read("sword",catalog.change("sword",off,Writer.GAME,enabled,null,false),enabled));
        assertEquals("Schreibschutz",assertThrows(IllegalArgumentException.class,()->
                catalog.change("sword",off,Writer.GAME,label,"x",false)).getMessage());
        assertEquals("Falscher Eigenschaftstyp",assertThrows(IllegalArgumentException.class,()->
                catalog.read("sword",off,new PropertyKey<>(enabled.name(),Long.class))).getMessage());
        assertTrue(assertThrows(IllegalArgumentException.class,()->catalog.read("sword",off,
                new PropertyKey<>("core.item.unknown",Double.class))).getMessage().startsWith("Unbekannte Referenz"));
        assertThrows(IllegalArgumentException.class,()->catalog.change("sword",off,Writer.GAME,damage,101L,false));
    }

    /** Reject invalid graphs even when the broken template has no instances. */
    @Test void invalidGraph() {
        var catalog = swords("Schaden", 7);
        var packs = Map.of("steel", new Pack(Map.of(DAMAGE, number(5))),
                "iron", new Pack(Map.of(DAMAGE, number(10))));
        for (var bad : Set.of(new Template(Kind.ITEM, "sword", Set.of(), Map.of()),
                new Template(Kind.ITEM, null, packs.keySet(), Map.of(DAMAGE, number(7))),
                new Template(Kind.NPC, null, Set.of("iron"), Map.of()),
                new Template(Kind.ITEM, "unknown", Set.of(), Map.of()))) {
            var templates = new HashMap<>(catalog.getContent().templates());
            templates.put("weapon", bad);
            assertThrows(IllegalArgumentException.class, () ->
                    new Catalog(new Content(catalog.getContent().groups(), packs, templates), catalog.getProperties()));
        }
    }

    /** @throws Exception on incorrect JSON type handling */
    @Test void scalars() throws Exception {
        for (var v : Set.of(number(Long.MAX_VALUE), number(Long.MIN_VALUE), new Value(Type.BOOLEAN, "false"),
                new Value(Type.FLOAT, "3.125"), new Value(Type.STRING, "01")))
            assertEquals(v, CatalogStore.decode(CatalogStore.encode(v), Value.class));
        for (String bad : new String[]{"NaN", "Infinity", "1e400"})
            assertThrows(IllegalArgumentException.class, () -> new Value(Type.FLOAT, bad));
        assertThrows(IllegalArgumentException.class, () -> new Value(Type.INTEGER, "9223372036854775808"));
        assertThrows(IllegalArgumentException.class, () -> new Value(Type.BOOLEAN, "yes"));
        for (String type : new String[]{"4", "0", "\"UNKNOWN\""})
            assertThrows(SQLException.class, () ->
                    CatalogStore.decode("{\"type\":" + type + ",\"text\":\"1\"}", Value.class));
    }

    /** @param settings isolated account profile
     * @throws Exception on any loss of version or overrides */
    public static void restart(Map<String,String> settings) throws Exception {
        var db = new Database(settings);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var third = UUID.randomUUID();
        db.transaction(c -> {
            assertEquals(2, CatalogStore.publish(c, 1, swords("Schaden", 12)));
            for (var id : Set.of(first, second)) {
                CatalogStore.bind(c, id, "sword");
                assertEquals(number(12), effective(c, id));
            }
            CatalogStore.change(c, first, 0, Writer.GAME, DAMAGE, number(75), false);
            CatalogStore.change(c, second, 0, Writer.GAME, DAMAGE, null, true);
            assertEquals(3, CatalogStore.publish(c, 2, swords("Trefferwert", 22)));
            CatalogStore.bind(c, third, "sword");
            return null;
        });
        assertEquals("JA004",assertThrows(SQLException.class,()->db.transaction(c->
                CatalogStore.publish(c,2,swords("Veraltet",12)))).getSQLState());
        assertThrows(SQLException.class, () -> db.transaction(c ->
                CatalogStore.publish(c, 3, Catalog.seed())));
        assertThrows(SQLException.class, () -> db.transaction(c -> {
            CatalogStore.change(c, first, 0, Writer.GAME, DAMAGE, number(1), false);
            return null;
        }));
        var restarted = new Database(settings);
        assertTrue(restarted.initialize());
        restarted.transaction(c -> {
            assertEquals(3, CatalogStore.current(c));
            assertEquals("Trefferwert", CatalogStore.load(c, 3).getProperties().get(DAMAGE).name().label());
            assertEquals(number(75), effective(c, first));
            assertNull(effective(c, second));
            CatalogStore.change(c, second, 1, Writer.GAME, DAMAGE, null, false);
            assertEquals(number(12), effective(c, second));
            assertEquals(number(22), effective(c, third));
            return null;
        });
    }

    /** @param c transaction
     * @param id instance key
     * @return resolved damage
     * @throws SQLException on broken reference */
    private static Value effective(java.sql.Connection c, UUID id) throws SQLException {
        var binding = CatalogStore.binding(c, id);
        return CatalogStore.load(c, binding.edition()).read(binding.template(), binding.patch(), DAMAGE);
    }

    /** A long acyclic chain cannot depend on map traversal order. */
    @Test void depth() {
        var seed=Catalog.seed();
        var templates=new HashMap<>(seed.getContent().templates());
        for (int i=0;i<65;i++) templates.put("unit"+i,new Template(Kind.ITEM,i==0?null:"unit"+(i-1),Set.of(),Map.of()));
        assertThrows(IllegalArgumentException.class,()->new Catalog(
                new Content(seed.getContent().groups(),seed.getContent().packs(),templates),seed.getProperties()));
        templates.remove("unit64");
        assertDoesNotThrow(()->new Catalog(new Content(seed.getContent().groups(),seed.getContent().packs(),templates),seed.getProperties()));
    }
}
