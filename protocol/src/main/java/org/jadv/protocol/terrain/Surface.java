package org.jadv.protocol.terrain;

import com.google.protobuf.Struct;

import static org.jadv.protocol.extension.Wizard.*;

/**
 * Immutable terrain version. Its symbol is meaningful only in the issuing world.
 * @param symbol persistent private-use code unit
 * @param id stable family
 * @param version one-based ordinal in this family
 * @param name display name
 * @param description author explanation
 * @param colour RGB in web notation
 * @param texture lowercase content digest or empty
 * @param walkable allows travel
 * @param speed percentage of the normal stride
 * @param light full transmission or full occlusion
 * @param height centimetres of visual relief without simulation effects
 */
public record Surface(char symbol,String id,int version,String name,String description,String colour,String texture,
                      boolean walkable,int speed,int light,int height) {
    /** First dynamic symbol. */
    public static final int FIRST=0xe000;
    /** Validate before using colour, dimensions or movement settings. */
    public Surface {
        if (!dynamic(symbol) || version<1 || !id.matches("[a-z][a-z0-9_-]{0,31}") || name.isBlank()
                || name.length()>64 || description.isBlank() || description.length()>256
                || !colour.matches("#[a-fA-F0-9]{6}") || !texture.isEmpty() && !texture.matches("[a-f0-9]{64}")
                || speed<10 || speed>200 || light!=0 && light!=100 || height<0 || height>10000)
            throw new IllegalArgumentException("Ungültige Geländeangaben.");
    }

    /** Check for a versioned surface code.
     * @param symbol terrain identifier
     * @return whether a server-defined symbol is required
     */
    public static boolean dynamic(int symbol) { return symbol>=FIRST && symbol<=0xf8ff; }

    /** Encode the public version metadata.
     * @return public description with an immutable texture reference */
    public Struct wire() {
        return data("symbol",(int)symbol,"id",id,"version",version,"name",name,"description",description,
                "colour",colour,"texture",texture,"walkable",walkable,"speed",speed,"light",light,"height",height);
    }

    /** Validate one assigned terrain definition.
     * @param body author input or server reply
     * @param code assigned symbol
     * @param version assigned family version
     * @return checked definition
     */
    public static Surface read(Struct body,int code,int version) {
        var flag=body.getFieldsMap().get("walkable");
        if (!dynamic(code) || flag==null || !flag.hasBoolValue()) throw new IllegalArgumentException("Geländetyp prüfen.");
        return new Surface((char)code,text(body,"id"),version,text(body,"name"),text(body,"description"),
                text(body,"colour"),text(body,"texture"),flag.getBoolValue(),index(body,"speed"),index(body,"light"),
                index(body,"height"));
    }
}
