package de.jadventure.business.world.quest;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Map;

/**
 * Current authoring revisions, shared by every visit to the same configured world.
 *
 * <p>Use the shared {@link #ADDRESS} for the current authored catalog. Its definitions provide
 * the published revision and wording for new offers. An accepted {@link QuestRun} retains
 * its original terms and deadlines after later edits to the catalog.</p>
 */
@Getter
@Accessors(fluent = true)
public final class QuestCatalog extends GameObject {
    /** Exact persistent authoring root. */
    public static final String ADDRESS = "quest-catalog/world";
    /** Published definitions in the operator's order. */
    @ManualAttributes("definitions")
    private final List<QuestDefinition> definitions;

    /**
     * Publish at most one current revision for each stable quest key.
     * @param definitions current reviewed definitions
     * @throws IllegalArgumentException if the catalogue duplicates a quest or exceeds its wire planning bound
     */
    public QuestCatalog(List<QuestDefinition> definitions) {
        super("world");
        this.definitions = List.copyOf(definitions);
        if (this.definitions.size() > 128
                || this.definitions.stream().map(QuestDefinition::name).distinct().count() != this.definitions.size()) {
            throw new IllegalArgumentException("Invalid quest catalogue");
        }
        var current = this.definitions.stream().collect(Collectors.toMap(QuestDefinition::name, Function.identity()));
        for (QuestDefinition definition : this.definitions) {
            Set<String> seen = new HashSet<>();
            String key = definition.name();
            while (!key.isEmpty()) {
                if (!seen.add(key) || !current.containsKey(key)) {
                    throw new IllegalArgumentException("Unknown or circular quest prerequisite: " + key);
                }
                key = current.get(key).requiredQuest();
            }
        }
    }

    /**
     * Restore the catalogue from ordinary embedded attributes.
     * @param attributes saved current definitions
     * @throws IllegalArgumentException if the catalogue identity or definitions are invalid
     */
    @RestoreConstructor
    QuestCatalog(Attributes attributes) {
        this(attributes.objects("definitions", QuestDefinition.class));
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Unexpected quest catalogue identity");
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("definitions", definitions.stream().map(QuestDefinition::attributes).toList());
    }
}
