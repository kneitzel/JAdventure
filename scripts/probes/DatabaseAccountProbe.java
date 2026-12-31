package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Check ordinary account, possession and travel requests before and after database restart.
 *
 * <p>The first phase creates a test account and captures typed receipts. The reopened
 * connection signs into the same account and checks the recovered state without
 * reading database rows directly.</p>
 */
public final class DatabaseAccountProbe {
    /** Credentials for the disposable account. */
    private static final String PASSWORD = "Disposable-player-P250";
    /** Stable order and exact original response metadata for restart and restored process comparisons. */
    private static final String PICKUP = "00000000-0000-4000-8000-000000000250";
    /** Stable retry ID used to read the original fixture travel result. */
    private static final String TRAVEL = "00000000-0000-4000-8000-000000000251";
    /** Packaged fixture receipt record reused after the database restart. */
    private static final Path RECEIPTS = Path.of("database-account-receipts.pb");

    /** This proof needs no shared state. */
    private DatabaseAccountProbe() { }

    /**
     * Book real items and travel on first run, or confirm exactly the preserved results on later runs.
     * @param args port and optional restart, or TLS mode with host, port, cert and optional restart
     * @throws Exception if a response differs from the accepted result
     */
    public static void main(String[] args) throws Exception {
        if ("--reject-tls".equals(args[0])) {
            rejectTls(endpoint(args));
            return;
        }
        boolean tls = "--tls".equals(args[0]);
        try (var connection = tls ? new AccountLink(endpoint(args), AccountWire.greeting(false))
                : new AccountLink(Integer.parseInt(args[0]))) {
            boolean first = args.length == (tls ? 4 : 1);
            if (first) {
                reply(connection, order("register").setLogin("robin").setPassword(PASSWORD), "REGISTERED");
            }
            var signed = reply(connection, order("login").setLogin("robin").setPassword(PASSWORD), "SIGNED_IN");
            var roster = first ? reply(connection, order("create").setRoster(Roster.newBuilder()
                    .setName("Robin").setRace("human")), "CHARACTER_CREATED").getRoster() : signed.getRoster();
            require(roster.getHeroesCount() == 1, "one confirmed character");
            String hero = roster.getHeroes(0).getId();
            reply(connection, order("select").setRoster(Roster.newBuilder().setSelected(hero)), "CHARACTER_SELECTED");
            reply(connection, order("enter"), "ENTERED");
            if (first) {
                var ground = reply(connection, order("frame"), "").getPlay().getItems(0);
                var picked = reply(connection, order("play").setPlay(Play.newBuilder().setAction("pickup")
                        .setActionId(PICKUP).setItem(ground.getId())), "").getPlay().getReceipt();
                require(picked.getMessage().equals("APPLIED"), "successful pickup and receipt");
                reply(connection, order("play").setPlay(Play.newBuilder().setAction("move").setX(5).setY(1)), "ACCEPTED");
                long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
                while (reply(connection, order("frame"), "").getPlay().getActors(0).getX() != 5.5) {
                    require(System.nanoTime() < deadline, "character reaches the exit");
                    Thread.sleep(25);
                }
                var arrival = reply(connection, order("play").setPlay(Play.newBuilder().setAction("travel").setActionId(TRAVEL)
                        .setItem("zone:fundwiese/zum-uebungsplatz")), "TRAVEL_CONFIRMED").getPlay();
                require(arrival.getNotice().equals("zone:uebungsplatz"), "confirmed arrival in the second zone");
                Files.write(RECEIPTS, Account.newBuilder().setRoster(roster).setPlay(arrival.toBuilder().setReceipt(picked))
                        .build().toByteArray());
            } else {
                var baseline = Account.parseFrom(Files.readAllBytes(RECEIPTS));
                require(baseline.getRoster().getHeroes(0).getId().equals(hero), "same character after database recovery");
                var booked = reply(connection, order("frame").setPlay(Play.newBuilder().setReceiptQuery(PICKUP)), "").getPlay().getReceipt();
                require(booked.equals(baseline.getPlay().getReceipt()), "same possession and original receipt");
                var arrival = reply(connection, order("play").setPlay(Play.newBuilder().setAction("travel-receipt").setActionId(TRAVEL)),
                        "TRAVEL_CONFIRMED").getPlay();
                require(arrival.equals(baseline.getPlay().toBuilder().clearReceipt().build()), "same original travel receipt");
                var view = reply(connection, order("frame"), "").getPlay();
                require(view.getInventoryList().contains(booked.getItem()) && view.getActors(0).getX() == 1.5,
                        "same acquired piece and confirmed arrival");
            }
            reply(connection, order("leave"), "LEFT");
        }
    }

    /**
     * Resolve the profile passed by the protected package test.
     * @param args mode, exact local host, port and selected certificate
     * @return scoped WSS endpoint using the native client's trust configuration
     * @throws IOException if the selected certificate is invalid or unreadable
     */
    private static TlsAccountEndpoint endpoint(String[] args) throws IOException {
        return TlsAccountEndpoint.open(args[1], Integer.parseInt(args[2]), Path.of(args[3]));
    }

    /**
     * Require an actual JSSE rejection before any generated credential can be sent.
     * @param endpoint deliberately mismatched private endpoint or certificate
     * @throws InterruptedException if waiting for the host is interrupted
     */
    private static void rejectTls(TlsAccountEndpoint endpoint) throws InterruptedException {
        try (var ignored = AccountLink.desktop(endpoint, 0)) {
            throw new AssertionError("Unexpected authenticated TLS connection");
        } catch (IOException rejected) {
            Throwable reason = rejected;
            while (reason != null && !(reason instanceof SSLHandshakeException)) {
                reason = reason.getCause();
            }
            require(reason != null, "expected TLS handshake failure");
            System.out.println("LOCAL_TLS_P277_REJECTED " + endpoint.host());
        }
    }

    /**
     * Create an operation using the shared generated account contract.
     * @param name generated account operation name
     * @return account builder with its operation set
     */
    private static Account.Builder order(String name) {
        return Account.newBuilder().setOperation(name);
    }

    /**
     * Send an operation and check its actual status without inspecting any server files.
     * @param link account connection for the acting character
     * @param order generated account builder to send
     * @param expected expected status from the package
     * @return matched typed account reply
     * @throws Exception if the account request or fixture observation fails
     */
    private static Account reply(AccountLink link, Account.Builder order, String expected) throws Exception {
        Account response = link.request(order);
        require(response.getMessage().equals(expected), order.getOperation() + " returned " + response.getMessage());
        return response;
    }

    /**
     * Fail the probe on a mismatched observable result.
     * @param condition whether the result matches the documented scenario
     * @param detail safe diagnostic for a mismatched observable result
     */
    private static void require(boolean condition, String detail) {
        if (!condition) {
            throw new IllegalStateException(detail);
        }
    }
}
