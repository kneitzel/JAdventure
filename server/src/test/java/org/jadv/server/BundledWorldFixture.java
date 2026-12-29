package org.jadv.server;

import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** Packages the sample through the same authoring and media approval path as an operator. */
public final class BundledWorldFixture {
    /**
     * @param destination new directory inside a disposable test directory
     * @return the checked authored world, including its exact approved model bytes
     * @throws IOException if the local sample cannot be exported or read
     */
    public static ContentPackage.Snapshot snapshot(Path destination) throws IOException {
        ContentPackage.export(Path.of("..","content","JAdventure"),destination,null,Set.of(),Map.of());
        return ContentPackage.snapshot(destination,Map.of());
    }

    /** Test packaging has no separate state. */
    private BundledWorldFixture() {}
}
