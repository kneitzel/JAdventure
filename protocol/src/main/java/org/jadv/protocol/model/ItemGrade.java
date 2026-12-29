package org.jadv.protocol.model;

/** The display contract for the six immutable base grades of a piece. */
public enum ItemGrade {
    /** First grade, grey. */
    POOR(1,"I","Minderwertig",0x929292),
    /** Second grade, white. */
    COMMON(2,"II","Gewöhnlich",0xffffff),
    /** Third grade, green. */
    UNCOMMON(3,"III","Ungewöhnlich",0x68d66b),
    /** Fourth grade, blue. */
    RARE(4,"IV","Selten",0x529aff),
    /** Fifth grade, silver. */
    EPIC(5,"V","Episch",0xc7d4e4),
    /** Sixth grade, gold. */
    LEGENDARY(6,"VI","Legendär",0xffcc47);

    /** Index the six release values without allocating a new array per piece. */
    private static final ItemGrade[] VALUES=values();
    /** Stable one-based wire number, with zero reserved for absence. */
    private final int number;
    /** Localised grade name without the numeral. */
    private final String label;
    /** Exact visible numeral and name, usable without colour. */
    private final String display;
    /** Exact colour in the hexadecimal inventory format. */
    private final String colour;
    /** Exact colour in packed sRGB. */
    private final int rgb;

    /**
     * @param number stable one-based wire number
     * @param numeral visible Roman numeral
     * @param label visible grade name
     * @param rgb packed sRGB colour
     */
    ItemGrade(int number,String numeral,String label,int rgb) {
        this.number=number;
        this.label=label;
        this.display=numeral+" · "+label;
        this.rgb=rgb;
        this.colour=String.format(java.util.Locale.ROOT,"#%06x",rgb);
    }

    /** @return stable one-based wire number */
    public int number() { return number; }

    /** @return name without a numeral */
    public String label() { return label; }

    /** @return numbered label that does not depend on colour perception */
    public String display() { return display; }

    /** @return exact colour in packed sRGB */
    public int rgb() { return rgb; }

    /** @return exact colour in the hexadecimal inventory format */
    public String colour() { return colour; }

    /**
     * @param number released one-based number
     * @return matching grade or null for an unsupported value
     */
    public static ItemGrade listed(int number) {
        return number>0 && number<=VALUES.length?VALUES[number-1]:null;
    }
}
