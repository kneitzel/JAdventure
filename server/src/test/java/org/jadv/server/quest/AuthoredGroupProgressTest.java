package org.jadv.server.quest;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.content.projection.AuthoredLootH2Test.Marks;
import org.jadv.server.content.projection.AuthoredLootH2Test.Player;
import org.jadv.server.content.projection.AuthoredLootH2Test.World;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.content.projection.AuthoredLootH2Test.database;
import static org.jadv.server.content.projection.AuthoredLootH2Test.findFor;
import static org.jadv.server.content.projection.AuthoredLootH2Test.flag;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises real group victories, the fixed quest prize and pre-purchase in the bundled account world. */
@Tag("JADV-193") @Tag("JADV-192") @Tag("JADV-100") @Tag("JADV-177")
final class AuthoredGroupProgressTest {
    /** @param title display name @param vocation released class @param weapon ordinary market type @param offer released label */
    private record Starter(String title, String vocation, String weapon, String offer) {}

    /** @param directory isolated H2 file and bundled content @throws Exception on unconfirmed play or settlement */
    @Test
    void eightVictoriesAndDeliveryLeaveFivePlayersAtLevelOneWithEnoughForAnUpgrade(@TempDir Path directory) throws Exception {
        var snapshot = BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var roles = List.of(new Starter("Edna", "mage", "wand", "Zauberstab"),
                new Starter("Doran", "warrior", "sword", "Kurzschwert"),
                new Starter("Jora", "rogue", "dagger", "Dolch"),
                new Starter("Tilla", "priest", "staff", "Stab"),
                new Starter("Willa", "paladin", "mace", "Streitkolben"));
        int[] ordinaryRolls = new int[80];
        Arrays.fill(ordinaryRolls, 999999);
        int[] questRolls = new int[40];
        Arrays.fill(questRolls, 0, 10, 7500);
        Arrays.fill(questRolls, 10, 40, 7499);
        var ordinary = new Marks(ordinaryRolls);
        var quest = new Marks(questRolls);
        try (var game = new World(database(directory.resolve("world"), snapshot), new VisitClock(600000))) {
            var circle = roles.stream().map(role -> game.create(role.title(), role.vocation())).toList();
            var hunter = circle.getFirst();
            for (var member : circle.subList(1, circle.size())) game.invite(hunter, member);
            assertEquals(5, rows(game.social(hunter), "members").size());
            for (int i = 0; i < circle.size(); i++) {
                var member = circle.get(i);
                assertEquals(Quests.Status.ACTIVE, game.acceptSoup(member).status());
                assertSame(game.party(hunter), game.party(member));
                assertEquals(0, game.progress(member).rest());
                assertEquals("0", text(game.loot(member), "balance"));
                game.huntingPoint(member, i);
            }
            var practices = new ArrayList<Map<String, Integer>>();
            for (var member : circle) practices.add(game.progress(member).practice());
            game.draws(ordinary);
            game.accounts.getRewards().questDraws(attempt -> quest);
            var attempts = new HashSet<UUID>();
            for (int i = 1; i <= 8; i++) {
                var target = game.huntLiveHare(hunter);
                assertEquals(1, target.actor().inspection().level());
                assertEquals(100, target.actor().inspection().lifePercent());
                var attempt = findFor(game.hareCorpse(hunter, target)).attempt();
                assertTrue(attempts.add(attempt));
                int quantity = i <= 2 ? 2 : 1;
                int gathered = i + Math.min(i, 2);
                for (var member : circle) {
                    var share = game.lastShare(member);
                    assertEquals(2, share.xp());
                    assertEquals(1, share.npcLevel());
                    assertTrue(share.claims().isEmpty());
                    assertEquals(quantity, share.questFinds().getFirst().units());
                    assertTrue(flag(game.collect(member, "all", UUID.randomUUID().toString(), attempt), "confirmed"));
                    var run = game.soup(member);
                    assertEquals(gathered, run.count(run.definition().authored().objectives().getFirst().evidence()));
                    assertEquals(2L * i, game.progress(member).rest());
                    assertEquals(i, game.rewards(member));
                    assertEquals("0", text(game.loot(member), "balance"));
                }
            }
            for (int i = 1; i < circle.size(); i++) {
                assertEquals(practices.get(i), game.progress(circle.get(i)).practice());
            }
            assertTrue(ordinary.remaining.isEmpty());
            assertTrue(quest.remaining.isEmpty());
            for (int i = 0; i < circle.size(); i++) {
                var member = circle.get(i);
                deliver(game, member);
                var state = game.progress(member);
                assertEquals(91, state.rest());
                assertEquals(1, state.level());
                assertEquals("10", text(game.loot(member), "balance"));
                buyForLevelTwo(game, member, roles.get(i));
            }
        }
        System.out.println("AUTHORED_GROUP_PROGRESS actors=5 victories=8 shares=2 quest=75 total=91 level=1 preorders=5 wear-before-level-two=refused");
    }

    /** @param game active authority @param member purchaser with an eligible quest
     * @throws Exception on missing contact or unconfirmed receipt */
    private static void deliver(World game, Player member) throws Exception {
        var run = game.soup(member);
        assertEquals(Quests.Status.READY, run.status());
        String reference = game.service(member, "COOK");
        var menu = game.sessions.belongings(member.token(), data("action", "cook", "mode", "menu", "reference", reference));
        assertEquals("READY", text(menu, "status"));
        assertEquals(run.id().toString(), text(menu, "run"));
        var proposal = game.sessions.belongings(member.token(), data("action", "cook", "mode", "preview",
                "reference", reference, "key", text(menu, "key"), "id", "deliver"));
        String key = text(proposal, "key");
        var result = game.sessions.belongings(member.token(), data("action", "cook", "mode", "confirm", "reference", reference, "key", key));
        assertEquals("DONE", text(result, "status"));
        assertTrue(text(result, "message").contains("75 EP · 10 Kupfer"));
        assertEquals(result, game.sessions.belongings(member.token(), data("action", "cook", "mode", "receipt", "key", key)));
        assertNull(game.soup(member));
        assertFalse(game.journal(member).containsFields("questItems"));
    }

    /** @param game active authority @param member level-one buyer @param role compatible weapon data
     * @throws Exception on failed purchase or inventory check */
    private static void buyForLevelTwo(World game, Player member, Starter role) throws Exception {
        var counter = game.counter(member);
        var menu = game.marketMenu(member, counter);
        var offer = rows(menu, "offers").stream().filter(row -> row.containsFields("itemLevel")
                && index(row, "itemLevel") == 2 && text(row, "label").startsWith("Kauf · " + role.offer() + " · "))
                .findFirst().orElseThrow();
        assertFalse(flag(offer, "usable"));
        assertEquals(2, index(offer, "minimumLevel"));
        assertTrue(text(offer, "reason").contains("Stufe 2"));
        var proposal = game.marketPreview(member, counter, text(offer, "id"));
        String key = text(proposal, "key");
        assertEquals("preview", text(proposal, "state"));
        assertEquals("paid", text(game.marketAnswer(member, "confirm", key), "state"));
        assertEquals("paid", text(game.marketAnswer(member, "receipt", key), "state"));
        long balance = Long.parseLong(text(game.loot(member), "balance"));
        assertTrue(balance >= 0 && balance < 10);
        var piece = game.accounts.getPossessions().load().pieces().values().stream().filter(item -> item.typeId().equals(role.weapon())
                && member.hero().id().toString().equals(item.owner()) && item.craft() != null && item.craft().itemLevel() == 2)
                .findFirst().orElseThrow();
        assertFalse(piece.equipped());
        var belongings = game.sessions.belongings(member.token(), data("action", "read"));
        var refused = assertThrows(IllegalArgumentException.class, () -> game.sessions.belongings(member.token(),
                data("action", "toggle", "id", piece.id(), "target", "", "consent", "NONE", "units", 1,
                        "version", text(belongings, "version"), "request", UUID.randomUUID().toString())));
        assertEquals("Stufe 2 erforderlich", refused.getMessage());
        assertEquals(1, game.progress(member).level());
    }
}
