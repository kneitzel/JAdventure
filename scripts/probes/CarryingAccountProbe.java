package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CarryingOrder;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import java.util.UUID;

/**
 * Verify the generated carrying and ground routes against the packaged account listener.
 *
 * <p>The probe stages operations using the confirmed inventory, cites exact pieces
 * in its commands and checks typed receipts and reachability as the world advances.
 * Its generated requests use the account profile rather than direct store access.</p>
 */
final class CarryingAccountProbe {
    /** Synthetic disposable password scoped to the isolated package probe. */
    private static final String PASSWORD = "Exercise-only-P253";

    /** Probe uses a dedicated process and carries no state outside it. */
    private CarryingAccountProbe() { }

    /**
     * Verify the same commands used by the desktop account console.
     * @param args isolated local account port
     * @throws Exception if a connection, generated message or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        try (var owner = AccountLink.personal(port); var observer = AccountLink.personal(port)) {
            enter(owner, "carrier53", "Tasche Probe");
            enter(observer, "observer53", "Beobachtung Probe");
            var initial = owner.request(Account.newBuilder().setOperation("frame")).getPlay();
            var bag = initial.getItemsList().stream().filter(item -> item.getType().equals("BAG")).findFirst().orElseThrow();
            var shield = initial.getItemsList().stream().filter(item -> item.getX() == 2.5 && item.getY() == 1.5)
                    .findFirst().orElseThrow();
            require(inventory(owner).getStorageOpen(), "checked local storage contact");
            String bagId = receipt(owner, action("pickup", bag.getId()), "APPLIED").getItem();
            String shieldId = receipt(owner, action("pickup", shield.getId()), "APPLIED").getItem();
            var equipBag = action("equipBag", bagId).setInventoryRevision(inventory(owner).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setSlot("BAG_1"));
            receipt(owner, equipBag, "APPLIED");
            var pack = action("pack", shieldId).setInventoryRevision(inventory(owner).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setTarget(bagId));
            receipt(owner, pack, "APPLIED");
            require(inventory(owner).getPiecesList().stream().anyMatch(item -> item.getId().equals(shieldId)
                    && item.getWhere().equals("contained") && item.getParent().equals(bagId)), "private bag contents");
            require(inventory(observer).getPiecesList().stream().noneMatch(item -> item.getId().equals(shieldId)
                    || item.getId().equals(bagId)), "other account has no bag or equipment IDs");
            var keep = action("gearSave", "").setInventoryRevision(inventory(owner).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setOutfit("Feldsatz"));
            receipt(owner, keep, "APPLIED");
            require(inventory(owner).getOutfits(0).getActive(), "exact current outfit matches");
            receipt(owner, action("unequipBag", bagId).setInventoryRevision(inventory(owner).getRevision()), "REJECTED");
            var unpack = action("unpack", shieldId).setInventoryRevision(inventory(owner).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setTarget(bagId));
            receipt(owner, unpack, "APPLIED");
            receipt(owner, action("store", shieldId), "APPLIED");
            require(inventory(owner).getPiecesList().stream().anyMatch(item -> item.getId().equals(shieldId)
                    && item.getWhere().equals("stored")), "authorized private storage");
            receipt(owner, action("retrieve", shieldId), "APPLIED");
            var drop = action("drop", shieldId).setInventoryRevision(inventory(owner).getRevision());
            receipt(owner, drop, "REJECTED");
            var confirmed = action("drop", shieldId).setInventoryRevision(inventory(owner).getRevision())
                    .setCarryingOrder(CarryingOrder.newBuilder().setAcceptLoss(true));
            var original = receipt(owner, confirmed, "APPLIED");
            require(original.equals(receipt(owner, confirmed, "APPLIED")), "protected drop is an exact durable replay");
            var privateFloor = owner.request(Account.newBuilder().setOperation("frame")).getPlay();
            var release = observer.request(Account.newBuilder().setOperation("frame")).getPlay();
            require(privateFloor.getItemsList().stream().anyMatch(item -> item.getX() == 1.5 && item.getY() == 1.5
                    && item.getType().equals("SHIELD")), "drop is visible to the confirmed owner");
            require(release.getItemsList().stream().noneMatch(item -> item.getX() == 1.5 && item.getY() == 1.5
                    && item.getType().equals("SHIELD")), "drop is withheld from other personal releases");
            require(inventory(owner).getPiecesList().stream().noneMatch(item -> item.getId().equals(shieldId)),
                    "drop leaves one identity on the ground");
        }
        System.out.println("CARRYING_ACCOUNT_P253_OK");
    }

    /**
     * Register, authenticate and admit an exact account character into disposable state.
     * @param link personally negotiated client
     * @param login unique disposable account
     * @param name test character display name
     * @return the confirmed character identity used by the local desktop profile
     * @throws Exception if the account authorization or visit fails
     */
    static UUID enter(AccountLink link, String login, String name) throws Exception {
        require("REGISTERED".equals(link.request(Account.newBuilder().setOperation("register")
                .setLogin(login).setPassword(PASSWORD)).getMessage()), "register");
        require("SIGNED_IN".equals(link.request(Account.newBuilder().setOperation("login")
                .setLogin(login).setPassword(PASSWORD)).getMessage()), "login");
        String id = link.request(Account.newBuilder().setOperation("create").setRoster(Roster.newBuilder()
                .setName(name).setRace("human"))).getRoster().getHeroes(0).getId();
        require("CHARACTER_SELECTED".equals(link.request(Account.newBuilder().setOperation("select")
                .setRoster(Roster.newBuilder().setSelected(id))).getMessage()), "select");
        require("ENTERED".equals(link.request(Account.newBuilder().setOperation("enter")).getMessage()), "enter");
        return UUID.fromString(id);
    }

    /**
     * Read the private generated inventory from the same authorized world session.
     * @param link current account connection
     * @return complete confirmed private inventory and authorized storage
     * @throws Exception if the inventory query fails
     */
    static CarryingState inventory(AccountLink link) throws Exception {
        var reply = link.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setAction("inventory")));
        require(reply.getPlay().hasCarryingState(), "missing private inventory state");
        return reply.getPlay().getCarryingState();
    }

    /**
     * Use a durable fresh order ID for a specific client action.
     * @param action requested operation
     * @param id piece or empty for a named set
     * @return generated play request
     */
    static Play.Builder action(String action, String id) {
        return Play.newBuilder().setAction(action).setItem(id).setActionId(UUID.randomUUID().toString());
    }

    /**
     * Verify the matched public status of a private confirmed transaction.
     * @param link active account connection
     * @param action specific generated intent
     * @param expected expected receipt status
     * @return exact private booking receipt
     * @throws Exception if the transaction or validation fails
     */
    static InventoryResult receipt(AccountLink link, Play.Builder action, String expected) throws Exception {
        var response = link.request(Account.newBuilder().setOperation("play").setPlay(action));
        var receipt = response.getPlay().getReceipt();
        require(expected.equals(receipt.getMessage()), action.getAction() + ": expected " + expected
                + " but got " + receipt.getMessage() + " " + response.getMessage());
        return receipt;
    }

    /**
     * Assert a concrete result from the isolated account server.
     * @param condition expected state
     * @param label readable probe expectation
     */
    static void require(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }
}
