package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.ViewWire;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Verify that an authored candidate is playable through the packaged generated client.
 *
 * <p>Connect to a fresh isolated preview server and create its synthetic character.
 * Confirm route, quest or confirmed combat outcomes through the ordinary account
 * contract. Use a disposable preview so earlier characters cannot affect the result.</p>
 */
final class EditorAccountProbe {
    /** Disposable credential only for the loopback preview test. */
    private static final String PASSWORD = "Preview-only-P247";

    /** Prevent instantiation. */
    private EditorAccountProbe() {
    }

    /**
     * Register a fresh local figure, enter at the selected named start and accept the edited conversation.
     * @param args isolated listener port, optionally followed by graphical or definitions and a technique key
     * @throws Exception if a connection, request or assertion fails
     */
    public static void main(String[] args) throws Exception {
        try (var link = AccountLink.personal(Integer.parseInt(args[0]))) {
            expect(link, Account.newBuilder().setOperation("register").setLogin("author247").setPassword(PASSWORD), "REGISTERED");
            var roster = expect(link, Account.newBuilder().setOperation("login").setLogin("author247")
                    .setPassword(PASSWORD), "SIGNED_IN").getRoster();
            require(roster.getHeroesCount() == 0, "fresh roster on each author preview");
            roster = expect(link, Account.newBuilder().setOperation("create")
                    .setRoster(Roster.newBuilder().setName("Yard Runner").setRace("orc")), "CHARACTER_CREATED").getRoster();
            expect(link, Account.newBuilder().setOperation("select")
                    .setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId())), "CHARACTER_SELECTED");
            expect(link, Account.newBuilder().setOperation("enter"), "ENTERED");
            var frame = link.request(Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
            if (args.length == 2 && args[1].equals("graphical")) {
                graphical(link, frame);
                return;
            }
            if (args.length == 3 && args[1].equals("definitions")) {
                technique(link, frame, args[2]);
                return;
            }
            var actor = frame.getActorsList().stream().filter(item -> item.getName().equals("Yard Runner")).findFirst().orElseThrow();
            require(actor.getX() == 3.5 && actor.getY() == 1.5, "normal client starts at the selected lookout");
            long speaker = frame.getActorsList().stream().filter(item -> item.getName().equals("River Keeper"))
                    .findFirst().orElseThrow().getReference();
            require(quest(link, QuestExchange.newBuilder().setCommand(Command.TALK).setSpeaker(speaker)).getOptionsCount() == 1,
                    "edited world offers the expected dialogue");
            var offer = quest(link, QuestExchange.newBuilder().setCommand(Command.PREVIEW).setChoice(Choice.ACCEPT)
                    .setSpeaker(speaker).setQuest("watch-the-bank")).getOffer();
            require(offer.getRevision() == 2 && offer.getText().equals("Follow the fresh trail along the south bank."),
                    "preview reads the stored edit revision and dialogue text");
            var result = quest(link, QuestExchange.newBuilder().setCommand(Command.CONFIRM).setOfferId(offer.getId())
                    .setOrder(UUID.randomUUID().toString())).getDecision();
            require(!result.getRun().isBlank(), "ordinary quest booking runs only in the isolated store");
            System.out.println("EDITOR_ACCOUNT_P247_OK named-start edited-dialogue fresh-roster");
        }
    }

    /**
     * Check the regular client's authoritative view of the saved grid edits.
     * @param link connection using the normal packaged account transport
     * @param frame filtered initial scene from the server at the selected porch
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static void graphical(AccountLink link, Play frame) throws IOException, InterruptedException {
        var actor = frame.getActorsList().stream().filter(item -> item.getName().equals("Yard Runner")).findFirst().orElseThrow();
        require(actor.getX() == 30.5 && actor.getY() == 4.5, "normal client starts at the selected porch");
        var terrain = frame.getTerrain();
        var pieces = terrain.getDecorationsList();
        require(pieces.stream().anyMatch(part -> part.getArtwork().equals("straight-wall")
                && part.getCell() == ViewWire.pair(29, 3) && part.getTurns() == 0), "original checked wall cell");
        require(pieces.stream().anyMatch(part -> part.getArtwork().equals("straight-wall")
                && part.getCell() == ViewWire.pair(32, 3) && part.getTurns() == 1), "moved and rotated checked wall cell");
        int tile = (5 - ViewWire.y(terrain.getOrigin())) * ViewWire.SIDE + 31 - ViewWire.x(terrain.getOrigin());
        require(ViewWire.symbols(terrain.getOwn()).stream().anyMatch(symbol -> symbol.index() == tile && symbol.value() == '#'),
                "personal terrain shows the painted boundary");
        expect(link, Account.newBuilder().setOperation("play")
                .setPlay(Play.newBuilder().setAction("move").setX(31.5).setY(5.5)), "UNAVAILABLE");
        expect(link, Account.newBuilder().setOperation("play")
                .setPlay(Play.newBuilder().setAction("move").setX(29.5).setY(3.5)), "ACCEPTED");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            var next = link.request(Account.newBuilder().setOperation("frame")
                    .setPlay(Play.newBuilder().setBase(0))).getPlay();
            if (next.getActorsList().stream().anyMatch(visible -> visible.getOwn()
                    && visible.getX() == 29.5 && visible.getY() == 3.5)) {
                System.out.println("EDITOR_GRID_P260_OK named-start checked-wall-turns checked-terrain-collision");
                return;
            }
            Thread.sleep(30);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("The server did not confirm arrival on the cosmetic wall's cell");
    }

    /**
     * Compare an actual ordinary account release with the chosen editor report.
     * @param link personally admitted actor in an isolated candidate server
     * @param frame authoritative initial scene from the checked trial entry
     * @param expected registered key resolved and released in the seeded editor trial
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static void technique(AccountLink link, Play frame, String expected) throws IOException, InterruptedException {
        require(frame.getActorsList().stream().anyMatch(visible -> visible.getOwn()
                && visible.getX() == 5.5 && visible.getY() == 1.5), "real account starts at the same checked trial entry");
        var chosen = link.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder()
                .setCareerOrder(CareerOrder.newBuilder().setOperation(CareerOrder.Operation.CHOOSE).setChoice("WARRIOR")))).getPlay();
        require(chosen.getCareerState().getProfession().equals("WARRIOR"), "ordinary class selection grants the published kit");
        var inventory = link.request(Account.newBuilder().setOperation("play")
                .setPlay(Play.newBuilder().setAction("inventory"))).getPlay().getCarryingState();
        require(inventory.getPiecesList().stream().anyMatch(piece -> piece.getTemplate().equals("item:starter-sword")
                && piece.getWhere().equals("equipped")), "checked trial and account both use the actual starter sword");
        long target = frame.getActorsList().stream().filter(visible -> visible.hasAnimal() && visible.getAnimal().equals("wolf"))
                .mapToLong(visible -> visible.getReference()).filter(id -> id > 0).findFirst().orElseThrow();
        String id = UUID.randomUUID().toString();
        var action = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT).setOrderId(id)
                .setTechnique(expected).setTarget(target);
        var booked = link.request(Account.newBuilder().setOperation("play")
                .setPlay(Play.newBuilder().setCombatOrder(action))).getPlay().getCombatState();
        require(booked.getDecision().equals("ACCEPTED"), "confirmed class technique: " + booked.getDecision());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var status = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.STATUS).setOrderId(id);
        do {
            var state = link.request(Account.newBuilder().setOperation("play")
                    .setPlay(Play.newBuilder().setCombatOrder(status))).getPlay().getCombatState();
            for (var release : state.getOutcomesList()) {
                if (release.getOrderId().equals(id)) {
                    require(release.getTechnique().equals(expected) && release.getDecision().equals("ACCEPTED"),
                            "real confirmed release agrees with editor: " + release);
                    System.out.println("EDITOR_DEFINITION_ACCOUNT_P262_OK " + release.getTechnique());
                    return;
                }
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("The server did not release the compared class technique");
    }

    /**
     * Verify a regular account response.
     * @param link current protocol connection
     * @param command generated account request
     * @param status expected exact result
     * @return matching account reply
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static Account expect(AccountLink link, Account.Builder command, String status) throws IOException, InterruptedException {
        var reply = link.request(command);
        require(reply.getMessage().equals(status), "expected " + status + ", got " + reply.getMessage());
        return reply;
    }

    /**
     * Dispatch one personal quest command over the same authenticated socket.
     * @param link exact current play connection
     * @param command generated quest request
     * @return scoped result
     * @throws IOException if a real quest request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static QuestExchange quest(AccountLink link, QuestExchange.Builder command) throws IOException, InterruptedException {
        var reply = link.request(Account.newBuilder().setOperation("play")
                .setPlay(Play.newBuilder().setAction("quest").setQuest(command)));
        require(reply.getPlay().hasQuest(), "authorized quest request: " + reply.getMessage());
        return reply.getPlay().getQuest();
    }

    /**
     * Report a concrete protocol regression without including user credentials.
     * @param condition result being verified
     * @param label readable assertion description
     */
    private static void require(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }
}
