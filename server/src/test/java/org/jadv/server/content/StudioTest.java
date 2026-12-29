package org.jadv.server.content;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Typed edits and explicit server behaviour contracts. */
@Tag("JADV-127") @Tag("JADV-126") @Tag("JADV-125")
final class StudioTest {
    /** Created by JUnit. */
    StudioTest() {}

    /** @throws Exception on malformed output */
    @Test void isolation() throws Exception {
        var editor=new Studio(UUID.randomUUID());
        var json=CatalogStore.encode(Sandbox.bundle(editor));
        assertFalse(json.contains(editor.getOwner().toString()));
        var sandbox=new Sandbox();
        var part=java.util.Base64.getEncoder().encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var compare=data("mode","compare","offset",0,"part",part,"last",1);
        assertTrue(sandbox.respond(editor,compare).getFieldsOrThrow("compared").getBoolValue());
        var late=data("mode","compare","offset",part.length(),"part","AAAA","last",0);
        assertTrue(text(sandbox.respond(editor,late),"message").contains("ungültig"));
        assertTrue(text(sandbox.respond(editor,data("mode","adopt")),"message").contains("ungültig"));
        assertTrue(sandbox.respond(editor,compare).getFieldsOrThrow("compared").getBoolValue());
        assertThrows(java.sql.SQLException.class,()->CatalogStore.decode(json+"{}",Sandbox.Bundle.class));
        editor.version++;
        assertTrue(text(sandbox.respond(editor,data("mode","adopt")),"message").contains("ungültig"));
        editor.version--;
        sandbox.respond(editor,compare);
        assertTrue(text(sandbox.respond(editor,data("mode","adopt")),"message").contains("Importiert"));
        var first=Sandbox.preview(Sandbox.parse(json),4000,19);
        assertEquals(first,Sandbox.preview(Sandbox.parse(json),4000,19));
        assertTrue(first.contains("WARRIOR") && first.contains("MAGE") && first.contains("PRIEST"));
        assertThrows(java.sql.SQLException.class,()->Sandbox.parse(json.replace(Sandbox.SOURCE,"remote")));
        assertThrows(java.sql.SQLException.class,()->Sandbox.parse("{\"account\":123,"+json.substring(1)));
        assertThrows(java.sql.SQLException.class,()->Sandbox.parse("{\"script\":true,"+json.substring(1)));
        assertThrows(java.sql.SQLException.class,()->Sandbox.parse(json+"{}"));
    }

    /** Full coverage and field-level errors. */
    @Test void linkedRules() {
        var preset=new Scenarios(Scenarios.DEFAULTS);
        assertEquals(75,preset.farm(2).copper());
        assertTrue(Boolean.parseBoolean(preset.values().get("quest.shared")));
        var table=Scenarios.table(preset.values());
        for (var job:de.jadventure.world.inventory.Gear.Profession.values())
            for (var q:de.jadventure.world.inventory.Craft.Quality.values())
                assertTrue(table.options().stream().anyMatch(o->o.matches(job,q)));
        java.util.Map.of("dialogue.letter","farmer","dialogue.help","missing","quest.threshold","2",
                "recipe.resale","61","recipe.recovery","60","class.mage","sword","loot.chances","1,2").forEach((key,value)->{
            var fields=new java.util.HashMap<>(preset.values());
            fields.put(key,value);
            assertTrue(assertThrows(IllegalArgumentException.class,()->new Scenarios(fields)).getMessage().contains(key));
        });
        var changed=new java.util.HashMap<>(preset.values());
        changed.put("trade.price","11");
        assertThrows(IllegalArgumentException.class,()->new Scenarios(changed));
        changed.put("trade.price","12");
        assertEquals("12",new Scenarios(changed).values().get("trade.price"));
        changed.put("trade.special","poison");
        assertEquals("poison",new Scenarios(changed).values().get("trade.special"));
    }

    /** Verify that rejected edits leave the preceding proposal unchanged. */
    @Test void inheritance() {
        var studio=new Studio(UUID.randomUUID());
        for (String id:java.util.List.of("sword","smith","child")) {
            var result=studio.respond(data("mode","put","id",id,"kind",id.equals("sword")?"ITEM":"NPC",
                    "base",id.equals("child")?"smith":"","field","power","operation",id.equals("child")?"INHERIT":"SET",
                    "type","INTEGER","value","5","implementation",id.equals("child")?Studio.SMITH:"",
                    "parameter","","reference",id.equals("smith")?"sword":""));
            assertTrue(text(result,"message").contains("geprüft"));
        }
        var child=studio.entries.get("child");
        assertTrue(Village.describe(child,studio.entries).contains("Vorgabe"));
        assertTrue(Studio.resolve(child,studio.entries).contains("smith"));
        assertThrows(IllegalArgumentException.class,()->new Studio.Entry("x","NPC","","name","SET","INTEGER","x","","",""));
        assertThrows(IllegalArgumentException.class,()->new Studio.Entry("x","NPC","","name","SET","INTEGER","5","Unknown","",""));
        var before=java.util.Map.copyOf(studio.entries);
        for (String value:java.util.List.of("x","5")) {
            var rejected=studio.respond(data("mode","put","id","child","kind","NPC","base","smith",
                    "field","power","operation","SET","type","INTEGER","value",value,
                    "implementation",value.equals("5")?"Unknown":"","parameter","","reference",""));
            assertTrue(text(rejected,"message").startsWith("Fehler"));
            assertEquals(before,studio.entries);
        }
        var invalid=studio.respond(data("mode","put","id","bad","kind","ITEM","base","",
                "field","name","operation","SET","type","STRING","value","unknown_item_type",
                "implementation","","parameter","","reference",""));
        assertTrue(text(invalid,"message").contains("bad.value"));
        assertEquals(before,studio.entries);
        assertEquals(3,studio.entries.size());
    }
}
