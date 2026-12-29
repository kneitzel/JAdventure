package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.WorldProject.Kind;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JADV-181 · Definitions coupled by dependencies enter the active catalogue together. */
final class WorldActivationTest {
    /** Builds syntactically checked fixture fields. */
    private static final JsonMapper JSON = new JsonMapper();

    /** A new offer waits for its cook and dialogue while an unrelated item activates immediately. */
    @Test
    void offerFollowsNewService() throws IOException {
        var oldLevel = definition(Kind.LEVELS, 10, 1, "Levels/Village.json",
                """
                {"name":{"de":"Dorf"}}
                """);
        var level = definition(Kind.LEVELS, 10, 2, "Levels/Village.json",
                """
                {"name":{"de":"Dorf"},"services":[{"key":"cook","npc":"npc:Cook","position":[1,1],
                "dialog":"dialog:Cook"}]}
                """);
        var cook = definition(Kind.NPCS, 11, 1, "NPCs/Cook.json",
                """
                {"name":{"de":"Koch"},"protected":true,"role":"QUEST_GIVER"}
                """);
        var quest = definition(Kind.QUESTS, 12, 1, "Quests/Soup.json",
                """
                {"name":{"de":"Suppe"},"offerAndReturn":["level:Village#cook"]}
                """);
        var dialogue = definition(Kind.DIALOGS, 13, 1, "Dialogs/Cook.json", "{\"quest\":\"quest:Soup\"}");
        var independent = definition(Kind.ITEMS, 14, 1, "Items/Bread.json", "{\"name\":{\"de\":\"Brot\"}}");

        var current = world(balance(1), oldLevel);
        var candidate = world(balance(1), level, cook, quest, dialogue, independent);
        var plan = WorldActivation.plan(current, candidate);

        assertEquals(List.of(
                new WorldActivation.Group(WorldActivation.Point.IMMEDIATE, Set.of(independent.id())),
                new WorldActivation.Group(WorldActivation.Point.NEXT_LEVEL_LOAD,
                        Set.of(level.id(), cook.id(), quest.id(), dialogue.id()))), plan.groups());
        var early = WorldActivation.apply(current, candidate, plan.groups().getFirst());
        assertTrue(early.definition(independent.id()).isPresent());
        assertTrue(early.definition(quest.id()).isEmpty());
        assertEquals(1, early.definition(level.id()).orElseThrow().revision());
        var active = WorldActivation.apply(early, candidate, plan.groups().getLast());
        assertEquals(candidate.definitions(), active.definitions());
    }

    /** Preview cannot plan an orphaned quest or activate its missing placement by itself. */
    @Test
    void rejectsUnavailablePlacement() throws IOException {
        var level = definition(Kind.LEVELS, 10, 1, "Levels/Village.json", "{\"name\":{\"de\":\"Dorf\"}}");
        var quest = definition(Kind.QUESTS, 11, 1, "Quests/Soup.json",
                """
                {"name":{"de":"Suppe"},"offerAndReturn":["level:Village#cook"]}
                """);
        var current = world(balance(1), level);
        var candidate = world(balance(1), level, quest);

        var refusal = assertThrows(IOException.class, () -> WorldActivation.plan(current, candidate));
        assertTrue(refusal.getMessage().contains("missing placement cook"));
        assertTrue(current.definition(quest.id()).isEmpty());
    }

    /** A changed factor is independent and an unchanged dependency can link two authored changes. */
    @Test
    void factorsWaitAndUnchangedLootMediates() throws IOException {
        var loot = definition(Kind.LOOT_TABLES, 10, 1, "LootTables/Rabbit.json",
                """
                {"independentRolls":[{"chanceBp":3000,"item":"item:Fur","count":1}]}
                """);
        var animal = definition(Kind.NPCS, 11, 1, "NPCs/Rabbit.json",
                """
                {"name":{"de":"Hase"},"loot":"loot:Rabbit","roam":2}
                """);
        var updatedAnimal = definition(Kind.NPCS, 11, 2, "NPCs/Rabbit.json",
                """
                {"name":{"de":"Hase"},"loot":"loot:Rabbit","roam":3}
                """);
        var fur = definition(Kind.ITEMS, 12, 1, "Items/Fur.json", "{\"name\":{\"de\":\"Fell\"},\"sellCopper\":1}");
        var updatedFur = definition(Kind.ITEMS, 12, 2, "Items/Fur.json", "{\"name\":{\"de\":\"Fell\"},\"sellCopper\":2}");
        var current = world(balance(1), loot, animal, fur);
        var candidate = world(balance(2), loot, updatedAnimal, updatedFur);

        var plan = WorldActivation.plan(current, candidate);
        assertEquals(List.of(
                new WorldActivation.Group(WorldActivation.Point.NEXT_SPAWN, Set.of(animal.id(), fur.id())),
                new WorldActivation.Group(WorldActivation.Point.RESTART, Set.of(balance(2).id()))), plan.groups());
        var early = WorldActivation.apply(current, candidate, plan.groups().getFirst());
        assertEquals(1, early.definition(balance(2).id()).orElseThrow().revision());
        assertEquals(candidate.definitions(),
                WorldActivation.apply(early, candidate, plan.groups().getLast()).definitions());
    }

    /** A different selected balancing profile waits, while equivalent references and labels are immediate. */
    @Test @Tag("JADV-199")
    void selectedBalanceWaitsOnlyForAnotherIdentity() throws IOException {
        var start=balance(1);
        var alternate=definition(Kind.BALANCING,3,1,"Balancing/Alternate.json","{\"partyRadius\":20}");
        var current=world(start,alternate);
        var changed=world("balancing:Alternate","Spielwelt",2,start,alternate);
        var matching=world("Start","Neue Spielwelt",2,start,alternate);
        var label=world("balancing:Start","Neue Spielwelt",2,start,alternate);
        var world=current.definitions().getFirst().id();
        assertEquals(List.of(new WorldActivation.Group(WorldActivation.Point.RESTART,Set.of(world))),
                WorldActivation.plan(current,changed).groups());
        var immediate=List.of(new WorldActivation.Group(WorldActivation.Point.IMMEDIATE,Set.of(world)));
        assertEquals(immediate,WorldActivation.plan(current,matching).groups());
        assertEquals(immediate,WorldActivation.plan(current,label).groups());
    }

    /** Previous reference edges keep removals safe even when the candidate has no corresponding edge. */
    @Test
    void removalWaitsForFormerUser() throws IOException {
        var cook = definition(Kind.NPCS, 10, 1, "NPCs/Cook.json", "{\"name\":{\"de\":\"Koch\"}}");
        var occupied = definition(Kind.LEVELS, 11, 1, "Levels/Village.json",
                """
                {"name":{"de":"Dorf"},"services":[{"key":"cook","npc":"npc:Cook","position":[1,1]}]}
                """);
        var empty = definition(Kind.LEVELS, 11, 2, "Levels/Village.json", "{\"name\":{\"de\":\"Dorf\"}}");
        var current = world(balance(1), cook, occupied);
        var candidate = world(balance(1), empty);
        var planned = WorldActivation.plan(current, candidate).groups();

        assertEquals(List.of(new WorldActivation.Group(WorldActivation.Point.NEXT_LEVEL_LOAD,
                Set.of(cook.id(), occupied.id()))), planned);
        assertThrows(IOException.class, () -> WorldActivation.apply(current, candidate,
                new WorldActivation.Group(WorldActivation.Point.NEXT_SPAWN, Set.of(cook.id()))));
        assertFalse(WorldActivation.apply(current, candidate, planned.getFirst()).definition(cook.id()).isPresent());
        assertTrue(current.definition(cook.id()).isPresent());
    }

    /** Reusing an authored path for a different identity cannot make two rows active there temporarily. */
    @Test
    void replacedPathKeepsBothChangesTogether() throws IOException {
        var old = definition(Kind.SKILLS, 10, 1, "Skills/Strike.json", "{\"name\":{\"de\":\"Hieb\"}}");
        var next = definition(Kind.SKILLS, 11, 1, "Skills/Strike.json", "{\"name\":{\"de\":\"Stoß\"}}");
        var current = world(balance(1), old);
        var candidate = world(balance(1), next);
        var planned = WorldActivation.plan(current, candidate).groups();

        assertEquals(List.of(new WorldActivation.Group(WorldActivation.Point.IMMEDIATE,
                Set.of(old.id(), next.id()))), planned);
        assertEquals(candidate.definitions(), WorldActivation.apply(current, candidate, planned.getFirst()).definitions());
    }

    /**
     * @param revision authored revision
     * @return test factor set
     * @throws IOException if a test definition cannot be decoded
     */
    private static Definition balance(long revision) throws IOException {
        return definition(Kind.BALANCING, 2, revision, "Balancing/Start.json",
                "{\"partyRadius\":" + (29 + revision) + "}");
    }

    /**
     * @param definitions additional definitions after the world manifest
     * @return in-memory test world
     * @throws IOException if a test definition is invalid
     */
    private static WorldProject world(Definition... definitions) throws IOException {
        return world("balancing:Start","Spielwelt",1,definitions);
    }

    /** @param balance selected factor reference @param name displayed world name @param revision authored revision
     * @param definitions additional definitions after the world manifest
     * @return in-memory test world @throws IOException if a test definition is invalid */
    private static WorldProject world(String balance,String name,long revision,Definition... definitions) throws IOException {
        var entries = new ArrayList<>(List.of(definitions));
        var world=JSON.createObjectNode().put("defaultLocale","de").put("balance",balance).put("currency","COPPER");
        world.putObject("name").put("de",name);
        entries.add(definition(Kind.WORLD,1,revision,"World.json",world.toString()));
        return WorldProject.fromDefinitions(entries);
    }

    /**
     * @param kind authored directory kind
     * @param key stable test key
     * @param revision positive authored revision
     * @param path original relative path
     * @param contents JSON object of editable fields
     * @return test definition with fixture metadata
     * @throws IOException if fixture JSON is not valid
     */
    private static Definition definition(Kind kind, long key, long revision, String path, String contents)
            throws IOException {
        UUID id = new UUID(0, key);
        var data = (ObjectNode) JSON.readTree(contents);
        data.put("format", 1).put("id", id.toString()).put("revision", revision);
        return new Definition(kind, id, revision, path, data);
    }
}
