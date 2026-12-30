package de.jadventure.business.world.craft;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.Attributes;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;

/**
 * Define one finite shared gathering site in a public area.
 *
 * <p>The author's named entry identifies the contact cell. Its original stock
 * applies only until the first paid gathering booking. {@link GatheringStock}
 * persists the shared remainder independently of the offline definition, and
 * the ordinary workshop service checks the revision, contact and tool again
 * before spending a unit.</p>
 */
@Getter
@Accessors(fluent = true)
public final class GatheringSite extends GameObject implements WorkDefinition {
    /** Largest initial number of paid visits to a source. */
    static final int MAX_STOCK = 1_000;
    /** Exact released definition selected at the start of work. */
    @ManualAttributes("revision")
    private final long revision;
    /** Public zone at which the source physically exists. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Named entry providing the source's ordinary contact cell. */
    @ManualAttributes("entry")
    private final String entry;
    /** Exact reusable template of the required durable tool. */
    @ManualAttributes("tool")
    private final String tool;
    /** Material whose one unit is awarded on a successful booking. */
    @ManualAttributes("material")
    private final String material;
    /** Initial number of units for this source's first deployment. */
    @ManualAttributes("initialStock")
    private final int initialStock;
    /** Independent training track advanced after paid work. */
    @ManualAttributes("craft")
    private final String craft;
    /** Training requirement in tenths. */
    @ManualAttributes("minimumExperience")
    private final int minimumExperience;
    /** Greatest number of tenths this gathering site can teach. */
    @ManualAttributes("trainingLimit")
    private final int trainingLimit;

    /**
     * Restore a new authored site and check its public binding and limits.
     * @param attributes complete offline definition
     * @throws IllegalArgumentException if identity, area, stock or a training condition is invalid
     */
    @RestoreConstructor
    GatheringSite(Attributes attributes) {
        super(attributes);
        CraftRecipe.key(name());
        revision = attributes.require("revision", BigInteger.class).longValueExact();
        area = new AreaId(attributes.require("area", String.class));
        entry = CraftRecipe.key(attributes.require("entry", String.class));
        tool = ItemTemplate.requireId(attributes.require("tool", String.class));
        material = ItemTemplate.requireId(attributes.require("material", String.class));
        initialStock = attributes.require("initialStock", BigInteger.class).intValueExact();
        craft = CraftRecipe.key(attributes.require("craft", String.class));
        minimumExperience = attributes.valueOr("minimumExperience", BigInteger.class, BigInteger.ZERO).intValueExact();
        trainingLimit = attributes.valueOr("trainingLimit", BigInteger.class, BigInteger.valueOf(200)).intValueExact();
        CraftRecipe.checkTraining(minimumExperience, trainingLimit);
        if (revision < 1 || area.zoneMapId().isEmpty() || initialStock < 1 || initialStock > MAX_STOCK || tool.equals(material)) {
            throw new IllegalArgumentException("Invalid gathering site");
        }
    }

    /** @return exact offline snapshot address of this authored site */
    public String address() {
        return "gathering-site/" + name();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("revision", revision);
        attributes.put("area", area.value());
        attributes.put("entry", entry);
        attributes.put("tool", tool);
        attributes.put("material", material);
        attributes.put("initialStock", initialStock);
        attributes.put("craft", craft);
        attributes.put("minimumExperience", minimumExperience);
        attributes.put("trainingLimit", trainingLimit);
    }
}
