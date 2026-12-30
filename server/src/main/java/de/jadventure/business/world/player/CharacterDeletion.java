package de.jadventure.business.world.player;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;

import java.util.Objects;
import java.util.UUID;

/**
 * Private durable proof that one confirmed character deletion already committed.
 *
 * <p>The order UUID locates the original outcome through {@link #address(UUID)}. Use
 * {@link #matches(UUID, UUID)} before returning that outcome to a retrying caller. The account
 * and figure are both part of the proof, so another owner's request cannot claim the result.</p>
 */
public final class CharacterDeletion extends GameObject {
    /** Account that owned and confirmed the character. */
    @StoredAttribute("account")
    private final UUID account;
    /** Permanently retired character identity. */
    @StoredAttribute("character")
    private final UUID character;

    /**
     * Bind exactly one order to its owner and deleted character.
     * @param order opaque deletion order
     * @param account owning account
     * @param character retired character
     */
    public CharacterDeletion(UUID order, UUID account, UUID character) {
        super(order.toString());
        this.account = Objects.requireNonNull(account);
        this.character = Objects.requireNonNull(character);
    }

    /**
     * Restore the historical deletion receipt.
     * @param name saved order UUID
     * @param account original owner
     * @param character retired identity
     */
    @RestoreConstructor(derivedKeys = "stackSize")
    CharacterDeletion(String name, UUID account, UUID character) {
        this(UUID.fromString(name), account, character);
    }

    /** @return account that confirmed the deletion */
    UUID account() {
        return account;
    }

    /** @return retired character identity */
    UUID character() {
        return character;
    }

    /**
     * Check both identities before disclosing the historical outcome.
     * @param owner currently authorized account
     * @param figure exact character from the confirmation
     * @return whether the receipt belongs to both IDs
     */
    public boolean matches(UUID owner, UUID figure) {
        return account.equals(owner) && character.equals(figure);
    }

    /** @return original snapshot address for this private order */
    public String id() {
        return address(UUID.fromString(name()));
    }

    /**
     * Address the durable original outcome independently of the connection or roster.
     * @param order exact confirmation UUID
     * @return receipt snapshot address
     */
    public static String address(UUID order) {
        return "character-deletion/" + order;
    }

}
