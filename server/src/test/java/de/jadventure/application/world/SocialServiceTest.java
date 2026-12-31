package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.SocialService.Action;
import de.jadventure.application.world.SocialService.Channel;
import de.jadventure.application.world.SocialService.Command;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise invitations, follow controls and private delivery with actual authorized visits.
 *
 * <p>Use the real visit registry to observe changing membership, reattachment and leadership grace. The cases check
 * that stale controls stay unusable and only intended recipients receive projected data.</p>
 */
@Tag("JADV-234")
class SocialServiceTest {
    /** First test zone with a line-of-sight gate and a distant entry. */
    private static final AreaId MEADOW = new AreaId("zone:social-meadow");
    /** Separate area for recipient and transfer checks. */
    private static final AreaId FOREST = new AreaId("zone:social-forest");
    /** Fixed time for reservations, leadership and rate windows. */
    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    /** Real isolated file store for each test. */
    @TempDir
    Path directory;

    /**
     * Race two non-reserving offers for the last seat, then exercise reconnect and timed succession.
     * @throws Exception if a grouped action or concurrent result cannot be obtained
     */
    @Test
    @Tag("JADV-234/A")
    void onePendingOfferWinsTheLastSeatAndLeadershipUsesCurrentAuthority() throws Exception {
        var runtime = new Runtime(directory);
        Visit lead = runtime.enter("Lead", MEADOW, "start");
        var oldMembers = new ArrayList<Visit>();
        for (String name : List.of("Birch", "Cedar", "Dale", "Elm")) {
            Visit member = runtime.enter(name, MEADOW, "start");
            runtime.add(lead, member, name);
            oldMembers.add(member);
        }
        Visit finn = runtime.enter("Finn", MEADOW, "start");
        Visit gail = runtime.enter("Gail", MEADOW, "start");
        runtime.action(lead, Action.INVITE, "Finn");
        runtime.action(lead, Action.INVITE, "Gail");
        UUID finnOffer = runtime.action(finn, Action.READ, "").offers().getFirst().id();
        UUID gailOffer = runtime.action(gail, Action.READ, "").offers().getFirst().id();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(1);
            var first = executor.submit(() -> runtime.tryAccept(finn, finnOffer, ready));
            var other = executor.submit(() -> runtime.tryAccept(gail, gailOffer, ready));
            ready.countDown();
            assertNotEquals(first.get(5, TimeUnit.SECONDS), other.get(5, TimeUnit.SECONDS));
        }
        String group = runtime.action(lead, Action.READ, "").group();
        assertEquals(6, runtime.social.activeGroups(NOW).size());
        assertTrue(runtime.social.activeGroups(NOW).values().stream().allMatch(group::equals));
        var earliest = oldMembers.getFirst();
        assertThrows(IllegalArgumentException.class, () -> runtime.action(earliest, Action.DELEGATE, "Elm"));
        runtime.social.disconnect(lead, NOW);
        runtime.visits.leave(lead);
        assertEquals(5, runtime.social.activeGroups(NOW.plusSeconds(29)).size());
        var before = runtime.command(earliest, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(29), 0);
        assertTrue(before.members().getFirst().leader());
        assertFalse(before.members().getFirst().connected());
        var after = runtime.command(earliest, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(30), 0);
        assertTrue(after.members().stream().anyMatch(member -> member.name().equals("Birch") && member.leader()));
        Visit next = runtime.visits.enter(player("Lead"), MEADOW, "start");
        runtime.social.connect(next, "Lead", NOW.plusSeconds(31));
        assertEquals(group, runtime.command(next, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(31), 0).group());
        assertThrows(IllegalStateException.class, () -> runtime.action(lead, Action.READ, ""));
        runtime.social.disconnect(next, NOW.plusSeconds(31));
        runtime.visits.leave(next);
        var expired = runtime.command(earliest, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(361), 0);
        assertEquals(5, expired.members().size());
    }

    /**
     * A direct-offer opt-out still permits a join request, which a current authorized member must accept.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-234/A")
    void checksInvitationPolicyAndMembershipAgainAtAcceptance() throws IOException {
        var runtime = new Runtime(directory);
        Visit leader = runtime.enter("Robin", MEADOW, "start");
        Visit member = runtime.enter("Mira", MEADOW, "near");
        Visit applicant = runtime.enter("Iris", MEADOW, "behind");
        runtime.add(leader, member, "Mira");
        runtime.action(applicant, Action.SUPPRESS, "");
        assertThrows(IllegalArgumentException.class, () -> runtime.action(member, Action.INVITE, "Iris"));
        runtime.action(applicant, Action.REQUEST, "Mira");
        UUID offer = runtime.action(member, Action.READ, "").offers().getFirst().id();
        runtime.action(leader, Action.RESTRICT, "");
        assertTrue(runtime.action(member, Action.READ, "").offers().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> runtime.command(member,
                new Command(Action.ACCEPT, "", offer, null, ""), NOW, 0));
        assertEquals(offer, runtime.action(leader, Action.READ, "").offers().getFirst().id());
        runtime.command(leader, new Command(Action.ACCEPT, "", offer, null, ""), NOW, 0);
        assertEquals(3, runtime.social.activeGroups(NOW).size());
        assertThrows(IllegalArgumentException.class, () -> runtime.command(leader,
                new Command(Action.ACCEPT, "", offer, null, ""), NOW, 0));
    }

    /**
     * Another member reconnecting during the leader's grace does not take control of the group.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-234/A")
    void preservesLeaderGraceWhileAnotherMemberReconnects() throws IOException {
        var runtime = new Runtime(directory);
        var leader = runtime.enter("Robin", MEADOW, "start");
        var former = runtime.enter("Mira", MEADOW, "start");
        var actual = runtime.enter("Kai", MEADOW, "start");
        runtime.add(leader, former, "Mira");
        runtime.add(leader, actual, "Kai");
        for (var member : List.of(leader, former)) {
            runtime.social.disconnect(member, NOW);
            runtime.visits.leave(member);
        }
        var returned = runtime.visits.enter(player("Mira"), MEADOW, "start");
        runtime.social.connect(returned, "Mira", NOW.plusSeconds(5));
        var during = runtime.command(returned, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(5), 0);
        assertTrue(during.members().stream().anyMatch(member -> member.name().equals("Robin") && member.leader()));
        var after = runtime.command(returned, new Command(Action.READ, "", null, null, ""), NOW.plusSeconds(30), 0);
        assertTrue(after.members().stream().anyMatch(member -> member.name().equals("Mira") && member.leader()));
    }

    /**
     * An already departed inviter cannot invalidate the current recipient's private view.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-234/A")
    void hidesAnOfferFromAnOutdatedVisitWithoutBlockingOtherSocialCommands() throws IOException {
        var runtime = new Runtime(directory);
        var source = runtime.enter("Robin", MEADOW, "near");
        var current = runtime.enter("Mira", FOREST, "start");
        runtime.action(source, Action.INVITE, "Mira");
        assertEquals(1, runtime.action(current, Action.READ, "").offers().size());
        runtime.visits.leave(source);
        assertTrue(runtime.action(current, Action.READ, "").offers().isEmpty());
    }

    /**
     * Position release and its withdrawal do not add cartography or retain an unauthorized route.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-234/B")
    void withdrawsExactFollowAndKeepsPersonalTerrainIndependent() throws IOException {
        var runtime = new Runtime(directory);
        Visit source = runtime.enter("Robin", MEADOW, "near");
        Visit follower = runtime.enter("Mira", MEADOW, "start");
        runtime.add(source, follower, "Mira");
        var views = new PersonalViews(runtime.visits, runtime.persistence, new CombatService(runtime.visits));
        var session = views.open(follower);
        var before = views.frame(session, 0, true).getTerrain();
        assertThrows(IllegalArgumentException.class, () -> runtime.action(follower, Action.FOLLOW, "Robin"));
        runtime.action(source, Action.SHARE, "");
        var state = runtime.action(follower, Action.FOLLOW, "Robin");
        assertEquals("Robin", state.following());
        assertEquals(source.location().cell(), state.members().getFirst().position());
        var after = views.frame(session, 0, true).getTerrain();
        assertEquals(before.getMapped(), after.getMapped());
        assertEquals(before.getOwn(), after.getOwn());

        assertEquals(new Cell(2, 1), runtime.visits.advance(follower, 500_000_000L).cell());
        runtime.action(source, Action.UNSHARE, "");
        assertEquals("", runtime.action(follower, Action.READ, "").following());
        assertTrue(runtime.action(follower, Action.READ, "").members().stream().allMatch(member -> member.position() == null));
        assertEquals(new Cell(2, 1), runtime.visits.advance(follower, 1_000_000_000L).cell());

        runtime.action(source, Action.SHARE, "");
        runtime.action(follower, Action.FOLLOW, "Robin");
        Visit otherArea = runtime.visits.enter(player("Robin"), FOREST, "start");
        runtime.social.transfer(source, otherArea, NOW);
        assertEquals("", runtime.action(follower, Action.READ, "").following());
        assertThrows(IllegalStateException.class, () -> runtime.action(source, Action.READ, ""));
        assertEquals(2, runtime.social.activeGroups(NOW).size());
    }

    /**
     * Verify audience selection, actual line of sight, exact-name mute and rate limits after transfer.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-234/C")
    void routesOnlyPermittedLiveMessagesAndRestoresMutePreferences() throws IOException {
        var runtime = new Runtime(directory);
        Visit robin = runtime.enter("Robin", MEADOW, "near");
        Visit mira = runtime.enter("Mira", MEADOW, "start");
        Visit iris = runtime.enter("Iris", MEADOW, "behind");
        Visit frank = runtime.enter("Frank", FOREST, "start");
        runtime.add(robin, frank, "Frank");
        assertEquals(List.of("Group news"), runtime.chat(robin, Channel.GROUP, "", "Group news").messages()
                .stream().filter(line -> line.channel() == Channel.GROUP).map(SocialService.Message::body).toList());
        assertEquals(List.of("Group news"), runtime.messages(frank, Channel.GROUP));
        assertTrue(runtime.messages(mira, Channel.GROUP).isEmpty());

        runtime.chat(robin, Channel.SAY, "", "A local greeting");
        assertEquals(List.of("A local greeting"), runtime.messages(mira, Channel.SAY));
        assertTrue(runtime.messages(iris, Channel.SAY).isEmpty());
        assertTrue(runtime.messages(frank, Channel.SAY).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> runtime.chat(iris, Channel.SYSTEM, "", "forged"));

        runtime.action(mira, Action.IGNORE, "ROBIN");
        runtime.chat(robin, Channel.WHISPER, "MiRa", "Muted whisper");
        assertTrue(runtime.messages(mira, Channel.WHISPER).isEmpty());
        runtime.chat(robin, Channel.WHISPER, "Someone", "Private absent user");
        runtime.chat(robin, Channel.WHISPER, "Frank", "Exactly five");
        assertThrows(IllegalArgumentException.class, () -> runtime.chat(robin, Channel.WHISPER, "Frank", "Too fast"));
        runtime.command(robin, new Command(Action.CHAT, "Frank", null, Channel.WHISPER, "At the boundary"),
                NOW.plusSeconds(10), 0);
        assertEquals(List.of("Exactly five", "At the boundary"), runtime.messages(frank, Channel.WHISPER));
        assertThrows(IllegalArgumentException.class, () -> runtime.chat(iris, Channel.SAY, "", "x".repeat(501)));

        var restarted = new Runtime(directory);
        Visit newMira = restarted.enter("Mira", MEADOW, "start");
        Visit newRobin = restarted.enter("Robin", MEADOW, "near");
        assertTrue(restarted.social.activeGroups(NOW).isEmpty());
        restarted.chat(newRobin, Channel.WHISPER, "Mira", "Still muted");
        assertTrue(restarted.messages(newMira, Channel.WHISPER).isEmpty());
        restarted.action(newMira, Action.UNIGNORE, "Robin");
        restarted.chat(newRobin, Channel.WHISPER, "Mira", "Explicitly allowed");
        assertEquals(List.of("Explicitly allowed"), restarted.messages(newMira, Channel.WHISPER));
    }

    /**
     * Build an independent test player with the ordinary empty inventory.
     * @param name displayed synthetic name
     * @return player ready to enter
     */
    private static Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /** Test application services with two genuinely independent managed zones. */
    private static final class Runtime {
        /** Store-facing save and restore authority. */
        private final Persistence persistence;
        /** Current world admission and movement. */
        private final PlayerVisits visits;
        /** Social authority under test. */
        private final SocialService social;

        /**
         * Prepare authored terrain and the normal application services.
         * @param directory isolated snapshot directory
         * @throws IOException if definitions cannot be saved
         */
        private Runtime(Path directory) throws IOException {
            persistence = new Persistence(new JsonAttributeStore(directory));
            var objects = new ObjectManagement(persistence);
            var maps = new WorldMaps(objects);
            visits = new PlayerVisits(objects, maps);
            social = new SocialService(visits, new CombatService(visits), persistence);
            var terrain = new Terrain(40, 4, List.of(
                    new Chunk(new ChunkPosition(0, 0), Collections.nCopies(4, ".".repeat(32))),
                    new Chunk(new ChunkPosition(1, 0), Collections.nCopies(4, "........"))));
            persistence.save(new Map("social-meadow", terrain, new Cell(1, 1),
                    java.util.Map.of("barrier", new Cell(6, 1)), List.of(),
                    java.util.Map.of("near", new Cell(4, 1), "behind", new Cell(8, 1)), List.of()));
            persistence.save(new Map("social-forest", 6, 4, new Cell(1, 1), java.util.Map.of()));
        }

        /**
         * Admit a named test player in its chosen area and register a live endpoint.
         * @param name complete synthetic name
         * @param area chosen test area
         * @param entry configured map entry
         * @return active visit
         * @throws IOException if a snapshot cannot be loaded
         */
        private Visit enter(String name, AreaId area, String entry) throws IOException {
            var visit = visits.enter(player(name), area, entry);
            social.connect(visit, name, NOW);
            return visit;
        }

        /**
         * Complete an ordinary invitation from a sponsor.
         * @param sponsor current group actor
         * @param member invited active character
         * @param name invited character name
         * @throws IOException if a requested operation cannot finish
         */
        private void add(Visit sponsor, Visit member, String name) throws IOException {
            action(sponsor, Action.INVITE, name);
            UUID offer = action(member, Action.READ, "").offers().getFirst().id();
            command(member, new Command(Action.ACCEPT, "", offer, null, ""), NOW, 0);
        }

        /**
         * Race an acceptance after both contenders have their private offer keys.
         * @param member answering actor
         * @param offer exact offer
         * @param ready start gate
         * @return whether the offer was confirmed
         * @throws Exception if test synchronization or persistence fails
         */
        private boolean tryAccept(Visit member, UUID offer, CountDownLatch ready) throws Exception {
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            try {
                command(member, new Command(Action.ACCEPT, "", offer, null, ""), NOW, 0);
                return true;
            } catch (IllegalArgumentException denied) {
                return false;
            }
        }

        /**
         * Perform an ordinary action with a name if needed.
         * @param actor current authorized visit
         * @param action typed action
         * @param name optional complete target
         * @return private snapshot
         * @throws IOException if persistent preferences cannot be written
         */
        private SocialService.Snapshot action(Visit actor, Action action, String name) throws IOException {
            return command(actor, new Command(action, name, null, null, ""), NOW, 0);
        }

        /**
         * Submit a live message with one evaluated channel.
         * @param actor current authorized visit
         * @param channel typed channel
         * @param recipient exact direct addressee, if applicable
         * @param text message content
         * @return sender's private response
         * @throws IOException if the operation fails
         */
        private SocialService.Snapshot chat(Visit actor, Channel channel, String recipient, String text) throws IOException {
            return command(actor, new Command(Action.CHAT, recipient, null, channel, text), NOW, 0);
        }

        /**
         * Read live messages in one channel for the current endpoint.
         * @param actor current authorized visit
         * @param channel queried audience type
         * @return delivered bodies
         * @throws IOException if the operation fails
         */
        private List<String> messages(Visit actor, Channel channel) throws IOException {
            return action(actor, Action.READ, "").messages().stream().filter(line -> line.channel() == channel)
                    .map(SocialService.Message::body).toList();
        }

        /**
         * Run the normal application entry point at controlled time.
         * @param actor current visit
         * @param command authorized intent
         * @param now controlled wall clock
         * @param nanos controlled game clock
         * @return private result
         * @throws IOException if a normal storage operation fails
         */
        private SocialService.Snapshot command(Visit actor, Command command, Instant now, long nanos) throws IOException {
            return social.apply(actor, command, now, nanos);
        }
    }
}
