package de.jadventure.business.world.dungeon;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.List;
import java.util.Map;

/**
 * Authoritative private-run definitions from the current offline world.
 *
 * <p>The catalog is restored under {@link #ADDRESS}. It contains the current {@link RunDefinition}
 * for each authored private map. Its definitions govern new admissions. Each existing run's bindings
 * and deadlines live separately in the {@link RunBook}.</p>
 */
@Getter
@Accessors(fluent = true)
public final class RunCatalog extends GameObject {
    /** Exact address of the operator-owned definitions. */
    public static final String ADDRESS = "run-catalog/world";
    /** Current definitions by distinct map ID. */
    @ManualAttributes("definitions")
    private final List<RunDefinition> definitions;

    /**
     * Assemble the currently authored run definitions.
     * @param definitions one definition per map ID
     * @throws IllegalArgumentException if a map occurs twice
     */
    public RunCatalog(List<RunDefinition> definitions) {
        super("world");
        this.definitions = List.copyOf(definitions);
        if (this.definitions.stream().map(RunDefinition::name).distinct().count() != this.definitions.size()) {
            throw new IllegalArgumentException("Duplicate private map definition");
        }
    }

    /**
     * Restore the offline catalogue from embedded attributes.
     * @param attributes authored definitions
     * @throws IllegalArgumentException if the identity or definitions are inconsistent
     */
    @RestoreConstructor
    RunCatalog(Attributes attributes) {
        this(attributes.objects("definitions", RunDefinition.class));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Unexpected private run catalogue");
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("definitions", definitions.stream().map(RunDefinition::attributes).toList());
    }
}
