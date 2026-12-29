package org.jadv.server.account;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.trade.Market;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Actual ordinary class creation applies the checked starter definitions before first admission. */
@Tag("JADV-187")
@Tag("JADV-194")
public final class AuthoredStartKitTest {
    /** Each test uses a newly exported package and an isolated H2 ledger. */
    @TempDir
    Path directory;

    /** Inspect all five actual start kits and submit ordinary trade requests for two protected items.
     * @throws Exception if a package, account, inventory or ledger cannot be read */
    @Test
    void createsAllFiveBoundGrayKitsInTheBundledWorld() throws Exception {
        var cases = List.of(
                new Kit("warrior", "Ward", "chest", List.of("sword", "shield"), Map.of("bread", 5, "potion", 3)),
                new Kit("paladin", "Palai", "chest", List.of("mace", "shield"), Map.of("bread", 5, "potion", 2, "mana", 2)),
                new Kit("rogue", "Rogue", "chest", List.of("dagger", "dagger", "bow"),
                        Map.of("bread", 5, "potion", 3, "arrow", 40, "poison", 1)),
                new Kit("mage", "Magus", "robe", List.of("wand"), Map.of("bread", 5, "potion", 1, "mana", 3)),
                new Kit("priest", "Pater", "robe", List.of("staff"), Map.of("bread", 5, "potion", 1, "mana", 3)));
        try (var game = new StartGame(directory)) {
            var players = new ArrayList<Player>();
            for (var kit : cases) {
                var player = game.enter(kit.vocation, kit.name);
                players.add(player);
                assertKit(game, player, kit);
            }
            assertTradingRestrictions(game, players.get(2), players.getFirst());
        }
    }

    /** Compare visible inventory with authoritative properties that the private view abbreviates.
     * @param game active packaged authority
     * @param player admitted ordinary account
     * @param kit expected item counts and classifications
     * @throws Exception if the ledger or ordinary frame cannot be read */
    private static void assertKit(StartGame game, Player player, Kit kit) throws Exception {
        var hero = player.hero;
        assertFalse(game.sessions.privileged(player.token));
        assertEquals(kit.vocation, hero.vocation());
        assertNotNull(new HeroStarts(game.database).load(hero.id()));
        var frame = game.frame(player, null);
        var self = frame.actors().stream().filter(row -> row.observation() == 0).findFirst().orElseThrow();
        assertNotNull(self.inspection());
        assertEquals(1, self.inspection().level());
        long copper = game.database.transaction(connection -> Rewards.money(connection, hero.id(), 0));
        assertEquals(0, copper);

        var owned = owned(game, player);
        var shown = rows(game.inventory(player), "items");
        assertEquals(owned.size(), shown.size());
        var equipment = owned.stream().filter(piece -> piece.craft() != null).toList();
        var expected = new ArrayList<>(kit.weapons);
        expected.addAll(List.of(kit.chest, "legs", "boots"));
        assertEquals(expected.stream().sorted().toList(), equipment.stream().map(ItemInstance::typeId).sorted().toList());
        for (var piece : equipment) {
            assertEquals(1, piece.craft().itemLevel(), piece.typeId());
            assertEquals(ItemGrade.POOR, piece.grade());
            assertEquals(Craft.Target.CHARACTER, piece.craft().binding().target());
            assertEquals(hero.id(), piece.craft().binding().key());
            assertEquals(!piece.typeId().equals("bow"), piece.equipped(), piece.typeId());
            var row = shown.stream().filter(entry -> text(entry, "id").equals(piece.id())).findFirst().orElseThrow();
            assertEquals(ItemGrade.POOR.display(), text(row, "grade"));
            assertEquals(ItemGrade.POOR.colour(), text(row, "colour"));
            assertTrue(text(row, "detail").contains("Gebunden"));
            assertTrue(text(row, "detail").contains("Itemlevel 1"));
        }

        assertEquals(kit.supplies.size(), owned.size() - equipment.size());
        for (var piece : owned) {
            if (piece.craft() != null) continue;
            assertNotNull(piece.lot(), piece.typeId());
            assertEquals("start", piece.lot().properties());
            assertEquals(kit.supplies.get(piece.typeId()), piece.units(), piece.typeId());
            assertEquals(piece.units(), frame.amounts().get(piece.id()), piece.typeId());
        }
        assertEquals(kit.supplies.keySet(),
                owned.stream().filter(piece -> piece.lot() != null).map(ItemInstance::typeId).collect(java.util.stream.Collectors.toSet()));
        if (kit.vocation.equals("rogue")) {
            assertEquals(List.of("main", "off"), equipment.stream().filter(piece -> piece.typeId().equals("dagger"))
                    .map(ItemInstance::place).sorted().toList());
            var arrows = find(owned, "arrow");
            assertTrue(arrows.equipped());
            assertEquals("ammo", arrows.place());
        }
        if (kit.chest.equals("robe")) assertEquals(find(equipment, "robe").id(), self.slots().get("chest"));
        System.out.printf("AUTHORED_START_KIT %s gear=%d supplies=%s copper=%d%n", kit.vocation, equipment.size(),
                kit.supplies, copper);
    }

    /** Check rejection of an unworn bound weapon and a free starting provision.
     * @param game active bundled authority
     * @param seller actual rogue owning both selected pieces
     * @param receiver independently admitted nearby player
     * @throws Exception when durable wallet inspection fails */
    private static void assertTradingRestrictions(StartGame game, Player seller, Player receiver) throws Exception {
        var initial = owned(game, seller);
        var bow = find(initial, "bow");
        var bread = find(initial, "bread");
        assertFalse(bow.equipped());
        assertFalse(bread.equipped());

        // The public authored merchant is introduced separately. Exercise the existing ledger's real sale preview.
        var menu = game.accounts.getMarket().respond(seller.hero.id(), "smith", data("mode", "menu"), game.clock.millis());
        assertEquals("menu", text(menu, "state"));
        assertTrue(rows(menu, "offers").stream().anyMatch(offer -> text(offer, "id").equals("bread")));
        for (var piece : List.of(bow, bread)) {
            assertFalse(rows(menu, "offers").stream().anyMatch(offer -> text(offer, "id").equals(piece.id())));
            var denied = assertThrows(Market.Rejected.class,
                    () -> game.accounts.getMarket().respond(seller.hero.id(), "smith",
                            data("mode", "preview", "cart", List.of(data("id", piece.id(), "count", 1))), game.clock.millis()));
            assertEquals("Ware oder Menge ungültig", denied.getMessage());
        }

        var deal = game.sessions.belongings(seller.token,
                data("action", "exchange", "mode", "invite", "name", receiver.hero.name()));
        assertEquals(receiver.hero.name(), text(deal, "peer"));
        assertTrue(rows(deal, "items").isEmpty());
        for (var piece : List.of(bow, bread)) {
            var denied = assertThrows(IllegalArgumentException.class, () -> game.sessions.belongings(seller.token,
                    data("action", "exchange", "mode", "edit", "key", text(deal, "key"),
                            "revision", index(deal, "revision"), "copper", "0",
                            "pieces", List.of(data("id", piece.id(), "count", 1)))));
            assertEquals("Ware nicht verfügbar", denied.getMessage());
        }
        game.sessions.belongings(seller.token, data("action", "exchange", "mode", "cancel", "key", text(deal, "key"),
                "revision", index(deal, "revision")));
        assertEquals(initial, owned(game, seller));
        long unchanged = game.database.transaction(connection -> Rewards.money(connection, seller.hero.id(), 0));
        assertEquals(0, unchanged);
    }

    /** @param game active authority
     * @param player authorised inventory owner
     * @return the owner's exact authoritative pieces sorted by stable identity */
    public static List<ItemInstance> owned(StartGame game, Player player) {
        UUID hero = player.hero.id();
        return game.party(player).inventoryState(hero).pieces().values().stream()
                .filter(piece -> hero.toString().equals(piece.owner()))
                .sorted(java.util.Comparator.comparing(ItemInstance::id)).toList();
    }

    /** @param owned original matchable pieces
     * @param type exact item template
     * @return first exact piece of the requested type */
    static ItemInstance find(List<ItemInstance> owned, String type) {
        return owned.stream().filter(piece -> piece.typeId().equals(type)).findFirst().orElseThrow();
    }

    /** @param vocation released class key
     * @param name displayed character name
     * @param chest issued torso covering
     * @param weapons exact weapon and shield types including the stowed option
     * @param supplies exact issued stack sizes */
    private record Kit(String vocation, String name, String chest, List<String> weapons, Map<String, Integer> supplies) {}

    /** @param token ordinary authenticated session
     * @param hero created and admitted player */
    public record Player(String token, Hero hero) {}

    /** Actual sample package routed through an in-process ordinary authority with explicit serial turns. */
    public static final class StartGame implements AutoCloseable {
        /** Isolated authoritative world and wallet ledger. */
        public final Database database;
        /** Account, belongings and market entry points. */
        public final Accounts accounts;
        /** Controlled wall clock, shared by ordinary sessions and their simulation. */
        public final VisitClock clock = new VisitClock(600000);
        /** Ordinary owner-authorised game session endpoint. */
        public final Sessions sessions;

        /** @param directory isolated package and database directory
         * @throws Exception if packaging, database setup or runtime admission fails */
        StartGame(Path directory) throws Exception {
            this(directory,BundledWorldFixture.snapshot(directory.resolve("bundle")),753173L);
        }

        /** @param directory isolated database directory @param sample unchanged checked package
         * @param seed reproducible population choices @throws Exception on storage or admission failure */
        public StartGame(Path directory,de.jadventure.world.content.exchange.ContentPackage.Snapshot sample,long seed) throws Exception {
            this(embedded(directory,sample),seed,false);
        }

        /** @param database independently prepared PostgreSQL world @param seed established population choices */
        public StartGame(Database database,long seed) {
            this(database,seed,true);
        }

        /**
         * @param database inspected store @param seed deterministic population choices
         * @param separateWriter claim the private PostgreSQL deployment's ordinary standalone fence
         */
        private StartGame(Database database,long seed,boolean separateWriter) {
            this.database=database;
            try {
                if (separateWriter) {
                    database.retain();
                    database.allowStart();
                }
                accounts=new Accounts(database);
                sessions=new Sessions(accounts,clock);
                sessions.getWorlds().populationSeed(seed);
                sessions.getWorlds().restartAuthored();
                sessions.getWorlds().start(null);
            } catch (RuntimeException | Error failure) {
                database.release();
                throw failure;
            }
        }

        /**
         * @param directory isolated embedded catalogue @param sample unchanged checked package
         * @return first installed world in the H2 reference fixture
         * @throws Exception on storage or content validation failure
         */
        private static Database embedded(Path directory,de.jadventure.world.content.exchange.ContentPackage.Snapshot sample) throws Exception {
            var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                    "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",directory.resolve("world").toString()));
            database.migrate();
            assertTrue((boolean)database.transaction(connection->WorldContentStore.initialize(connection,sample)));
            return database;
        }

        /** @param vocation the ordinary roster selector
         * @param name unique visible fixture name
         * @return created and admitted ordinary visitor */
        public Player enter(String vocation, String name) { return enter("human",vocation,name); }

        /** @param race ordinary roster race @param vocation ordinary roster vocation @param name visible fixture name
         * @return the admitted ordinary visitor */
        public Player enter(String race,String vocation,String name) {
            String password = Passwords.token();
            String login = "startup-" + name.toLowerCase(java.util.Locale.ROOT);
            accounts.create(login, password, false, false, false);
            String token = sessions.login(login, password, false).token();
            var hero = sessions.roster(token, "create", Roster.command(name, race, null)
                    .choose(vocation)).heroes().getFirst();
            assertEquals(hero.id(), sessions.roster(token, "enter", Roster.command("", "", hero.id())).selected());
            return new Player(token, hero);
        }

        /** @param player authorised character
         * @return currently occupied authored instance */
        public Party party(Player player) { return sessions.getWorlds().party(player.hero.id()); }

        /** @param player ordinary owner
         * @return current private inventory */
        Struct inventory(Player player) { return sessions.belongings(player.token, data("action", "read")); }

        /** Read ordinary views through the binary account codec.
         * @param player genuine current observer
         * @param intention optional regular gameplay command
         * @return the ordinary recipient's reconstructed frame
         * @throws IOException if the binary response cannot be read */
        public Frame frame(Player player, Command intention) throws IOException {
            var action = Play.request(intention, 0);
            if (intention != null && intention.op().equals("equip")) {
                action = action.inventory(Long.parseLong(text(inventory(player), "version")), null, null);
            }
            var request = AccountPacket.command(1, intention == null ? "frame" : "play", "", "", "", "")
                    .withPlay(action);
            var answer = sessions.play(player.token, request, new Updates());
            var decoded = AccountPacket.decode(request.withPlay(answer).encode(), true);
            var view = new Updates().apply(decoded.play());
            assertNotNull(view);
            return view;
        }

        @Override public void close() {
            try {
                sessions.stop();
            } finally {
                database.release();
            }
        }
    }
}
