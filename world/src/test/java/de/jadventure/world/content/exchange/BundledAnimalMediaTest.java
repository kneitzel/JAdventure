package de.jadventure.world.content.exchange;

import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the independently approved runtime media used by the bundled animal families. */
@Tag("JADV-174")
final class BundledAnimalMediaTest {
    /** Real project-owned authored content and independently packaged descriptors. */
    private static final Path SOURCE=Path.of("..","content","JAdventure");
    /** The four built-in model families. */
    private static final List<String> FAMILIES=List.of("alpha","hare","rat","wolf");
    /** Public runtime paths used by NPC definitions. */
    private static final String ASSETS="Assets/Animals/";
    /** JAR resource namespace for these files. */
    private static final String RESOURCES="models/animals/";

    /** Dedicated scratch trees, with no writes to authored originals. */
    @TempDir Path temp;

    /** Constructed by JUnit. */
    BundledAnimalMediaTest() {}

    /**
     * Exact bundled GLBs need no separate operator input and the local renderer detects damaged resources.
     * @throws IOException on invalid asset or scratch paths
     */
    @Test
    void acceptsOnlyExactBundledAnimalResourcesAndExportsTheirReferences() throws IOException {
        var packagePath=temp.resolve("bundled-package");
        ContentPackage.export(SOURCE,packagePath,null,Set.of(),Map.of());
        var edition=ContentPackage.snapshot(packagePath,Map.of()).edition();
        var paths=new ArrayList<String>();
        for (String family:FAMILIES) {
            String glb=family+".glb", descriptor=family+".json";
            paths.add(ASSETS+glb);
            var model=Files.readAllBytes(SOURCE.resolve(ASSETS+glb));
            var data=Files.readAllBytes(Path.of("..").resolve(RESOURCES+descriptor));
            assertTrue(ContentPackage.mediaApproved(edition.world(),ASSETS+glb,ContentPackage.checksum(model),Map.of()));
            assertTrue(BundledAnimalMedia.approvedResource(RESOURCES+glb,model));
            assertTrue(BundledAnimalMedia.approvedResource("/"+RESOURCES+descriptor,data));
            data[0]^=1;
            assertFalse(BundledAnimalMedia.approvedResource(RESOURCES+descriptor,data));
            assertFalse(BundledAnimalMedia.approvedResource(RESOURCES+glb,null));
        }
        assertEquals(paths,edition.media().stream().map(ContentPackage.Media::path).filter(path->path.startsWith(ASSETS)).toList());
    }

    /**
     * Neither a missing file nor new local bytes at a built-in model path can enter a prepared release.
     * @throws IOException on test setup failure
     */
    @Test
    void refusesMissingOrAlteredBundledGlbEvenWithASuppliedDigest() throws IOException {
        var draft=copy("invalid-source");
        String asset=ASSETS+"hare.glb";
        var path=draft.resolve(asset);
        var original=Files.readAllBytes(path);
        Files.delete(path);
        var missing=assertThrows(IOException.class,()->ContentPackage.export(draft,temp.resolve("missing"),null,Set.of(),Map.of()));
        assertTrue(missing.getMessage().contains(asset),missing.getMessage());
        original[original.length-1]^=1;
        Files.write(path,original);
        var attempted=Map.of(asset,ContentPackage.checksum(original));
        var altered=assertThrows(IOException.class,()->ContentPackage.export(draft,temp.resolve("altered"),null,Set.of(),attempted));
        assertTrue(altered.getMessage().contains(asset),altered.getMessage());
        assertFalse(Files.exists(temp.resolve("altered")));
    }

    /**
     * Other worlds still need explicit approvals, even if they independently use the same path and bytes.
     * @throws IOException on test setup failure
     */
    @Test
    void unrelatedWorldsKeepTheirOwnExplicitOperatorApproval() throws IOException {
        var external=copy("external");
        var path=external.resolve("World.json");
        var world=(com.fasterxml.jackson.databind.node.ObjectNode)WorldProject.JSON.readTree(Files.readString(path));
        UUID identity=UUID.fromString("a1180000-0000-4000-8000-000000000075");
        world.put("id",identity.toString());
        Files.writeString(path,WorldProject.JSON.writeValueAsString(world));
        assertThrows(IOException.class,()->ContentPackage.export(external,temp.resolve("unapproved"),null,Set.of(),Map.of()));
        var approved=new HashMap<String,String>();
        for (String family:FAMILIES) {
            String asset=ASSETS+family+".glb";
            approved.put(asset,ContentPackage.checksum(Files.readAllBytes(external.resolve(asset))));
        }
        var archive=temp.resolve("owner-approved");
        ContentPackage.export(external,archive,null,Set.of(),approved);
        assertThrows(IOException.class,()->ContentPackage.snapshot(archive,Map.of()));
        assertEquals(identity,ContentPackage.snapshot(archive,approved).edition().world());
    }

    /**
     * @param name unique name of a disposable authoring copy
     * @return the independent source tree
     * @throws IOException when the fixture cannot be copied
     */
    private Path copy(String name) throws IOException {
        var target=temp.resolve(name);
        try (var files=Files.walk(SOURCE)) {
            for (var path:files.toList()) {
                var destination=target.resolve(SOURCE.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path,destination);
            }
        }
        return target;
    }
}
