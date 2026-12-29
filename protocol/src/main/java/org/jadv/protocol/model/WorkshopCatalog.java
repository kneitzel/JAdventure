package org.jadv.protocol.model;

import java.util.List;
import java.util.Map;

/** Ordered choices at the original village smith. Authored merchant menus are separate.
 * @param recipes supported operations
 * @param sites gathering choices */
public record WorkshopCatalog(List<Recipe> recipes,List<Site> sites) {
    /** @param key stable wire value
     * @param label visible caption
     * @param creates creates a new piece without a target */
    public record Recipe(String key,String label,boolean creates) {}

    /** @param job required trade
     * @param tool held working implement
     * @param material gathered type
     * @param label visible caption */
    public record Site(String job,String tool,String material,String label) {}

    /** Reject ambiguous identifiers. */
    public WorkshopCatalog {
        recipes=List.copyOf(recipes);
        sites=List.copyOf(sites);
        if (recipes.isEmpty() || sites.isEmpty()
                || recipes.stream().map(Recipe::key).distinct().count()!=recipes.size()
                || sites.stream().map(Site::material).distinct().count()!=sites.size()
                || recipes.stream().anyMatch(r->r.key.isBlank() || r.label.isBlank())
                || sites.stream().anyMatch(s->s.job.isBlank() || s.label.isBlank()))
            throw new IllegalArgumentException("Werkstatt");
    }

    /** @param items account catalog
     * @return checked choices */
    public WorkshopCatalog validate(Map<String,ItemType> items) {
        for (var site:sites) if (!items.containsKey(site.tool) || !items.containsKey(site.material))
            throw new IllegalArgumentException(site.material);
        return this;
    }

    /** @param key requested recipe
     * @return supported operation */
    public boolean offers(String key) { return recipes.stream().anyMatch(r->r.key.equals(key)); }

    /** @param key requested recipe
     * @return operation creates a new piece */
    public boolean creates(String key) { return recipes.stream().anyMatch(r->r.key.equals(key) && r.creates); }

    /** @param type gatherable material
     * @return supported gathering choice */
    public boolean gathers(String type) { return sites.stream().anyMatch(site->site.material.equals(type)); }
}
