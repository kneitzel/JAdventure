package org.jadv.protocol.model;

/** Stable cosmetic forms understood by the account server and the local artwork catalogue. */
public enum BodyForm {
    /** Original human appearance and backward-compatible default. */
    HUMAN_MALE("human-male", "human", "Mensch", "männlich"),
    /** Human with the female form. */
    HUMAN_FEMALE("human-female", "human", "Mensch", "weiblich"),
    /** Orc with the male form. */
    ORC_MALE("orc-male", "orc", "Ork", "männlich"),
    /** Orc with the female form. */
    ORC_FEMALE("orc-female", "orc", "Ork", "weiblich");

    /** Persistent and wire identifier, independent of declaration order. */
    private final String key;
    /** Matching race catalogue key. */
    private final String race;
    /** Visible species name. */
    private final String species;
    /** Visible form name. */
    private final String label;

    /**
     * @param key stable wire identifier
     * @param race catalogue identifier
     * @param species name visible at species detail
     * @param label name visible in the picker
     */
    BodyForm(String key, String race, String species, String label) {
        this.key = key;
        this.race = race;
        this.species = species;
        this.label = label;
    }

    /** Check whether the catalogue provides the reviewed playable model for this form.
     * @param type advertised race
     * @return whether the model and race are both supported
     */
    public boolean available(Race type) {
        return type.playable() && race.equals(type.id()) && race.equals(type.model());
    }

    /** @return persistent and wire identifier */
    public String key() { return key; }

    /** @return race catalogue key */
    public String race() { return race; }

    /** @return species label for a non-identified appearance */
    public String species() { return species; }

    /** @return complete picker label */
    public String label() { return species + " · " + label; }

    /**
     * @param key exact stored or transmitted identifier
     * @return matching form
     * @throws IllegalArgumentException for an unsupported identifier
     */
    public static BodyForm require(String key) {
        for (var form : values()) if (form.key.equals(key)) return form;
        throw new IllegalArgumentException("Unbekannte Körperform.");
    }

    /**
     * @param race catalogue key, including older roster entries without a form
     * @return default form for this race
     */
    public static BodyForm defaultFor(String race) {
        return "orc".equals(race) ? ORC_MALE : HUMAN_MALE;
    }
}
