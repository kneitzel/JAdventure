package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestDecision;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.Roster;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Check personal quest state and receipts across a packaged server restart.
 *
 * <p>Stage an interaction using a released speaker and persist the result through
 * the generated account request. Reopen the same test account after restart and
 * verify the recorded action independently of another visitor's personal state.</p>
 */
final class QuestAccountProbe {
    /** Disposable credential only for the isolated loopback exercise. */
    private static final String PASSWORD = "Exercise-only-P244";

    /** Prevent instantiation. */
    private QuestAccountProbe() { }

    /**
     * Exercise one live or restarted packaged server.
     * @param args isolated port, file for the original receipt, and probe mode
     * @throws Exception if a connection, negotiation or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path receipt = Path.of(args[1]);
        try (var first = AccountLink.personal(port); var other = AccountLink.personal(port)) {
            if ("restart".equals(args[2])) {
                enter(first, "west44", "Runner West", false);
                enter(other, "east44", "Runner East", false);
                var original = QuestDecision.parseFrom(Files.readAllBytes(receipt));
                require(original.equals(quest(first, command(Command.RECEIPT).setOrder(original.getOrder()))
                        .getPlay().getQuest().getDecision()), "original private receipt after restarting the package");
                require(quest(other, command(Command.RECEIPT).setOrder(original.getOrder())).getMessage().equals("QUEST_UNAVAILABLE"),
                        "a second authenticated character cannot read the original receipt");
                var journal = quest(first, command(Command.JOURNAL)).getPlay();
                require(journal.getQuest().getJournal(0).getPinned() && journal.getQuestGuides(0).getDirection() == 10
                        && !journal.getQuestGuides(0).hasExploredCell(), "restore only the original owner's coarse guide");
                System.out.println("QUEST_ACCOUNT_RESTART_OK");
            } else {
                require(quest(first, command(Command.JOURNAL)).getMessage().equals("ACCOUNT_REQUIRED"), "guest journal denied");
                enter(first, "west44", "Runner West", true);
                enter(other, "east44", "Runner East", true);
                stage(first, other, receipt);
                try (var narrow = new AccountLink(port)) {
                    enter(narrow, "narrow44", "Runner Narrow", true);
                    require(quest(narrow, command(Command.JOURNAL)).getMessage().equals("QUEST_UNAVAILABLE"),
                            "the narrow dialect cannot open a personal journal");
                }
                System.out.println("QUEST_ACCOUNT_P244_OK");
            }
        }
    }

    /**
     * Negotiate private contacts, confirm one original offer and pin only the chosen character's guide.
     * @param first owner of the offered assignment
     * @param other separately authorized visitor
     * @param path disposable evidence used after restarting the server
     * @throws Exception if a real account request or write fails
     */
    private static void stage(AccountLink first, AccountLink other, Path path) throws Exception {
        var mixed = first.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder()
                .setCareerOrder(CareerOrder.newBuilder().setOperation(CareerOrder.Operation.CHOOSE).setChoice("mage"))
                .setQuest(command(Command.JOURNAL))));
        require(mixed.getMessage().equals("MIXED_CAREER_ORDER"), "mixed private commands rejected");
        var unchanged = first.request(Account.newBuilder().setOperation("play").setPlay(
                Play.newBuilder().setCareerOrder(CareerOrder.getDefaultInstance())));
        require(unchanged.getPlay().getCareerState().getProfession().isEmpty(), "mixed request applies no career changes");
        long ownerSpeaker = speaker(first);
        long otherSpeaker = speaker(other);
        require(ownerSpeaker > 0 && otherSpeaker > 0 && ownerSpeaker != otherSpeaker, "distinct observation references");
        require(quest(other, command(Command.TALK).setSpeaker(ownerSpeaker)).getMessage().equals("QUEST_UNAVAILABLE"),
                "the other character cannot use the owner reference");
        var choices = quest(first, command(Command.TALK).setSpeaker(ownerSpeaker)).getPlay().getQuest().getOptionsList();
        require(choices.size() == 1 && choices.getFirst().getChoice() == Choice.ACCEPT, "exact authored dialogue choice");
        var offer = quest(first, command(Command.PREVIEW).setChoice(Choice.ACCEPT).setSpeaker(ownerSpeaker)
                .setQuest(choices.getFirst().getQuest())).getPlay().getQuest().getOffer();
        require(offer.getRevision() == 1 && offer.getExperience() == 0, "explicit preview before saving an acceptance");
        require(quest(first, command(Command.JOURNAL)).getPlay().getQuest().getJournalCount() == 0, "preview does not accept a quest");
        String order = UUID.randomUUID().toString();
        var confirmation = command(Command.CONFIRM).setOfferId(offer.getId()).setOrder(order);
        require(quest(other, confirmation.clone()).getMessage().equals("QUEST_UNAVAILABLE"), "foreign confirmation denied");
        var original = quest(first, confirmation).getPlay().getQuest().getDecision();
        require(order.equals(original.getOrder()) && original.getChoice() == Choice.ACCEPT, "original accepted order");
        require(original.equals(quest(first, command(Command.CONFIRM).setOfferId(offer.getId())
                .setOrder(UUID.randomUUID().toString())).getPlay().getQuest().getDecision()), "fresh retry returns the original receipt");
        var guide = quest(first, command(Command.PIN).setRun(original.getRun())).getPlay();
        require(guide.getQuest().getJournal(0).getPinned() && guide.getQuestGuidesCount() == 1
                && guide.getQuestGuides(0).getDirection() == 10 && !guide.getQuestGuides(0).hasExploredCell(),
                "unknown destination is onward without coordinates");
        var stranger = quest(other, command(Command.JOURNAL)).getPlay();
        require(stranger.getQuest().getJournalCount() == 0 && stranger.getQuestGuidesCount() == 0
                && stranger.getQuest().getFactionsCount() == 0, "journal, faction and guide are private");
        Files.write(path, original.toByteArray());
    }

    /**
     * Resolve the speaker's reference under a fresh confirmed full frame.
     * @param link personally admitted connection
     * @return own speaker reference
     * @throws IOException if the account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static long speaker(AccountLink link) throws IOException, InterruptedException {
        return link.request(Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)))
                .getPlay().getActorsList().stream().filter(actor -> "Trail Keeper".equals(actor.getName()))
                .findFirst().orElseThrow().getReference();
    }

    /**
     * Start or resume an ordinary account character using only the generated contract.
     * @param link active account connection
     * @param login original local account
     * @param name display name used when creating the roster entry
     * @param create whether this account is new
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    static void enter(AccountLink link, String login, String name, boolean create) throws IOException, InterruptedException {
        if (create) {
            expect(link, Account.newBuilder().setOperation("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        }
        var signedIn = expect(link, Account.newBuilder().setOperation("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        Roster roster = create ? expect(link, Account.newBuilder().setOperation("create")
                .setRoster(Roster.newBuilder().setName(name).setRace("human")), "CHARACTER_CREATED").getRoster() : signedIn.getRoster();
        expect(link, Account.newBuilder().setOperation("select")
                .setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId())), "CHARACTER_SELECTED");
        expect(link, Account.newBuilder().setOperation("enter"), "ENTERED");
    }

    /**
     * Send one ordinary account command and check its result.
     * @param link current link
     * @param request generated command
     * @param status exact expected account status
     * @return matched response
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static Account expect(AccountLink link, Account.Builder request, String status) throws IOException, InterruptedException {
        Account result = link.request(request);
        require(status.equals(result.getMessage()), "expected " + status + ", received " + result.getMessage());
        return result;
    }

    /**
     * Send a quest command through the same authenticated play route.
     * @param link active link and its current visit authorization
     * @param request command variant
     * @return private or denied reply
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    static Account quest(AccountLink link, QuestExchange.Builder request) throws IOException, InterruptedException {
        return link.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setAction("quest").setQuest(request)));
    }

    /**
     * Start a specific generated quest command.
     * @param type command discriminator
     * @return request without unrelated fields
     */
    static QuestExchange.Builder command(Command type) {
        return QuestExchange.newBuilder().setCommand(type);
    }

    /**
     * Report a reproducible probe failure without dumping any private account fields.
     * @param condition expected outcome
     * @param description checked behavior
     */
    static void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
