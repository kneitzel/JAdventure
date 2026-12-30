package de.jadventure.business.world.wizard;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A durable intervention receipt saved in the same commit as its effect.
 *
 * <p>The order UUID provides the address for replay. The stored account, area, time
 * and exact change describe the intervention that committed. Reading this evidence
 * does not apply the change again or grant a subsequent request administrative rights.</p>
 */
@Getter
@Accessors(fluent = true)
public final class WizardRecord extends GameObject {
    /** Account that authorized the operation. */
    @StoredAttribute("account")
    private final UUID account;
    /** Stable area in which the operation took effect. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Exclusive wall-clock decision time. */
    @StoredAttribute("at")
    private final Instant at;
    /** Exact kind, target, original and confirmed result attributes for the intervention. */
    @StoredAttribute("change")
    private final AttributeMap change;

    /**
     * Record the committed effect of one local proposal identity.
     * @param order stable order UUID
     * @param account authenticated operator
     * @param area current authorized area
     * @param at decision time
     * @param change checked change and original fields
     */
    public WizardRecord(UUID order, UUID account, AreaId area, Instant at, AttributeMap change) {
        super(order.toString());
        this.account = java.util.Objects.requireNonNull(account);
        this.area = java.util.Objects.requireNonNull(area);
        this.at = java.util.Objects.requireNonNull(at);
        this.change = java.util.Objects.requireNonNull(change);
    }

    /**
     * Restore the original outcome with its operator ID and scope.
     * @param attributes saved audit fields
     * @param account saved account value
     * @param at saved at value
     * @param change saved change value
     * @throws IllegalArgumentException if the time, scope or identity is invalid
     */
    @RestoreConstructor
    WizardRecord(Attributes attributes, UUID account, Instant at, AttributeMap change) {
        this(UUID.fromString(attributes.require("name", String.class)), account, new
                AreaId(attributes.require("area", String.class)), at, change);
    }

    /** @return original persisted audit address */
    public String address() {
        return "wizard-record/" + name();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("area", area.value());
    }
}
