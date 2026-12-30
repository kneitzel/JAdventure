package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.Roster;

import java.io.IOException;
import java.util.UUID;

/**
 * Verify that an authored candidate is playable through the packaged generated client.
 *
 * <p>Connect to a fresh isolated preview server and create its synthetic character.
 * Confirm the expected route and quest interaction through the ordinary account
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
     * @param args isolated listener port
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
