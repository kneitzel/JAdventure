package de.jadventure.world.content.exchange;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/** Exact media approved for the authored world shipped with JAdventure. */
public final class BundledAnimalMedia {
    /** Stable identity of the bundled JAdventure authoring tree. */
    private static final UUID WORLD=UUID.fromString("a1180000-0000-4000-8000-000000000001");
    /** Canonical runtime GLB location inside an authored content package. */
    private static final String ASSETS="Assets/Animals/";
    /** Runtime GLB and descriptor locations inside the client. */
    private static final String MODELS="models/animals/";
    /** Catalog bundled from the reviewed project legal files. */
    private static final String CATALOG="/content/approved-animal-models.properties";
    /** Model families with an individually reviewed runtime inventory. */
    private static final Set<String> FAMILIES=Set.of("hare","rat","wolf","alpha");
    /** Digests cached only after the complete catalog has been validated. */
    private static Map<String,String> reviewed;

    /**
     * @param path full shipped resource path with an optional leading slash
     * @param bytes exact bytes read for the local renderer
     * @return whether the resource is one of the approved models or descriptors and matches its digest
     * @throws IOException when the trusted catalog cannot be read or is invalid
     */
    public static boolean approvedResource(String path,byte[] bytes) throws IOException {
        if (path==null || bytes==null) return false;
        String resource=path.startsWith("/")?path.substring(1):path;
        if (!resource.startsWith(MODELS)) return false;
        String name=resource.substring(MODELS.length());
        if (!known(name)) return false;
        return catalog().get(name).equals(ContentPackage.checksum(bytes));
    }

    /**
     * Looks up a family for a canonical asset in a world whose archive has already passed the media checks.
     * @param world checked world identity
     * @param path effective authored model path
     * @return bundled model family, or null for a model outside of the catalog
     * @throws IOException if a reserved asset uses noncanonical casing
     */
    public static String family(UUID world,String path) throws IOException {
        String asset=bundledAsset(world,path);
        return asset==null ? null : asset.substring(0,asset.length()-4);
    }

    /**
     * @param world package world identity
     * @param path authored media path
     * @param explicit independently provided approval for ordinary authored media
     * @return the expected digest, or null when no approval applies
     * @throws IOException when a reserved path is noncanonical or the legal catalog is invalid
     */
    static String expectedAsset(UUID world,String path,Map<String,String> explicit) throws IOException {
        String name=bundledAsset(world,path);
        return name==null ? explicit.get(path) : catalog().get(name);
    }

    /**
     * @param world package world identity
     * @param path authored asset path
     * @param digest checked hash of actual package bytes
     * @throws IOException when a reserved animal path does not contain its exact approved model
     */
    static void verifyAsset(UUID world,String path,String digest) throws IOException {
        String name=bundledAsset(world,path);
        if (name!=null && !catalog().get(name).equals(digest)) {
            throw new IOException(path+": bundled animal model differs from its approval");
        }
    }

    /**
     * @param world package world identity
     * @param path authored asset path
     * @return a reserved asset name, or null for explicit external approval
     * @throws IOException when a reserved path differs in case from the canonical spelling
     */
    private static String bundledAsset(UUID world,String path) throws IOException {
        if (!WORLD.equals(world) || !path.regionMatches(true,0,ASSETS,0,ASSETS.length())) return null;
        String name=path.substring(ASSETS.length()).toLowerCase(Locale.ROOT);
        if (!name.endsWith(".glb") || !known(name)) return null;
        if (!path.equals(ASSETS+name)) throw new IOException(path+": expected exact bundled path "+ASSETS+name);
        return name;
    }

    /** @param name portable resource basename @return whether the approved catalog supports it */
    private static boolean known(String name) {
        int period=name.lastIndexOf('.');
        return period>0 && FAMILIES.contains(name.substring(0,period))
                && (name.endsWith(".glb") || name.endsWith(".json"));
    }

    /** @return exact reviewed digests @throws IOException when the trusted resource is unavailable or malformed */
    private static synchronized Map<String,String> catalog() throws IOException {
        if (reviewed!=null) return reviewed;
        try (var source=BundledAnimalMedia.class.getResourceAsStream(CATALOG)) {
            if (source==null) throw new IOException("Bundled animal media approvals are missing");
            var properties=new Properties();
            try {
                properties.load(source);
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid bundled animal media approvals",invalid);
            }
            var digests=new HashMap<String,String>();
            for (String name:properties.stringPropertyNames()) {
                String value=properties.getProperty(name);
                if (!known(name) || !value.matches("[0-9a-f]{64}")) {
                    throw new IOException("Invalid bundled animal media approval: "+name);
                }
                digests.put(name,value);
            }
            if (digests.size()!=2*FAMILIES.size()) throw new IOException("Bundled animal media approvals are incomplete");
            reviewed=Map.copyOf(digests);
            return reviewed;
        }
    }

    /** Only static catalog operations. */
    private BundledAnimalMedia() {}
}
