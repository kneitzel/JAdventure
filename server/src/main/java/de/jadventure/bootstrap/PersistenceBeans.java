package de.jadventure.bootstrap;

import de.jadventure.application.world.Persistence;
import de.jadventure.data.world.JsonAttributeStore;
import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.file.Path;
import java.util.Optional;

/** Connects the world persistence port to the configured V2 file store. */
@Dependent
class PersistenceBeans {
    /**
     * Build the persistence service using the store injected by Quarkus.
     * @param store selected storage adapter
     * @return persistence service
     */
    @Produces
    @Singleton
    @Startup
    Persistence persistence(Persistence.Store store) {
        return new Persistence(store);
    }

    /**
     * Build the JSON adapter with the server's optional local directory.
     * @param directory configured snapshot directory
     * @return store for addressed JSON snapshots
     */
    @Produces
    @Singleton
    Persistence.Store fileStore(@ConfigProperty(name = "jadventure.v2.persistence.directory")
                                Optional<String> directory) {
        return new JsonAttributeStore(directory.map(Path::of));
    }
}
