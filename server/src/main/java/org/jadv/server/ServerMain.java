package org.jadv.server;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;
import java.nio.file.Path;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.release.ReleaseFightCheck;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.preview.LocalScenarioRun;
import org.jadv.server.preview.LocalTestSetup;
import org.jadv.server.preview.PreviewCharacter;
import org.jadv.server.recovery.Recovery;
import org.jadv.server.recovery.ZoneMove;

/** Routes operator commands before starting any Quarkus listeners. */
@QuarkusMain
public final class ServerMain {
    /** Entry point only. */
    ServerMain() {}

    /**
     * Runs exactly one command or the normal service.
     * @param args empty for service, otherwise one supported switch
     * @throws IllegalStateException on a rejected launch
     */
    public static void main(String... args) {
        try {
            if (args.length==1 && args[0].startsWith("--simulate-world=")) {
                var report=ReleaseFightCheck.offline(Path.of(args[0].substring("--simulate-world=".length())));
                System.out.println(ReleaseFightCheck.json(report));
                if ("FAILED".equals(report.state())) throw new IllegalStateException(report.message());
                return;
            }
            var settings=ServerSettings.deployment();
            if (args.length==1 && args[0].matches("--(backup|restore|approve|reopen|verify-set)=.+")) {
                Recovery.run(settings,args[0]);
                return;
            }
            if (args.length==1 && args[0].matches("--(stage|finish|cancel)-zone=[a-z0-9-]+(/[a-z][a-z0-9-]{0,30})?:[1-9][0-9]{0,17}:db[12]")) {
                ZoneMove.run(new Database(settings,false),args[0]);
                System.out.println("JAdventure · Umzugsschritt abgeschlossen");
                return;
            }
            if (args.length==1 && args[0].startsWith("--prepare-local-test=")) {
                LocalTestSetup.prepare(new Database(settings,true),
                        Path.of(args[0].substring("--prepare-local-test=".length())));
                return;
            }
            if (args.length==1 && args[0].startsWith("--run-local-test=")) {
                LocalScenarioRun.run(new Database(settings,false),
                        Path.of(args[0].substring("--run-local-test=".length())));
                return;
            }
            if (args.length==1 && args[0].startsWith("--prepare-world-preview=")) {
                PreviewCharacter.run(new Database(settings,false),Path.of(args[0].substring("--prepare-world-preview=".length())));
                return;
            }
            if (args.length==1 && WorldContentImport.command(args[0])) {
                WorldContentImport.run(new Database(settings,false),args[0]);
                return;
            }
            String command=switch (args.length) {
                case 0 -> "";
                case 1 -> switch (args[0]) {
                    case "--migrate","--initialize","--check-ready","--check-config" -> args[0];
                    default -> throw new IllegalArgumentException("Unbekannter Serverbefehl.");
                };
                default -> throw new IllegalArgumentException("Nur einen Serverbefehl angeben.");
            };
            var database=new Database(settings,command.equals("--migrate") || settings.isLocal() && command.isEmpty());
            if (command.equals("--check-config")) {
                settings.describe();
                return;
            }
            if (!command.isEmpty() && (!database.configured() || settings.isLocal()))
                throw new IllegalArgumentException("JADV_MODE für den Kontodienst angeben.");
            if (command.equals("--migrate") || command.equals("--initialize")) {
                if (!settings.getRoles().contains(ServerSettings.Role.REGISTRY))
                    throw new IllegalArgumentException("JADV_ROLES benötigt REGISTRY.");
                Runnable setup=command.equals("--migrate")?()->migrate(database):()->initializeAccounts(database);
                if (settings.getMode()==ServerSettings.Mode.STANDALONE && WorldContentImport.REALM.equals(database.getLevel())
                        && "postgresql".equals(settings.getValues().get("JADV_DB_PROFILE"))) {
                    preparePostgresAuthoring(database,setup);
                } else setup.run();
                System.out.println("JAdventure · "+command+" abgeschlossen");
                return;
            }
            if (settings.getMode()==ServerSettings.Mode.CLUSTER) {
                if (!settings.getRoles().contains(ServerSettings.Role.SIMULATION))
                    throw new IllegalStateException("JADV_ROLES benötigt SIMULATION für den festen Zonenbetrieb.");
                ClusterNode.prepare(database,false,PeerKeys::new);
            }
            if (command.equals("--check-ready")) {
                database.verify(true,true);
                TestStore.verifyMode(database);
                WorldContentImport.runtime(database);
                System.out.println("JAdventure · Datenbank bereit");
                return;
            }
            settings.configure();
        } catch (java.io.IOException | IllegalArgumentException | IllegalStateException failure) {
            throw new IllegalStateException(failure.getMessage());
        }
        Quarkus.run(args);
    }

    /**
     * @param database explicitly selected authored PostgreSQL account store
     * @param setup offline migration or account initialization
     * @throws IllegalStateException if the standalone writer or database cannot be reached
     */
    private static void preparePostgresAuthoring(Database database,Runnable setup) {
        try {
            database.maintenance(setup::run);
        } catch (java.sql.SQLException refusal) {
            throw new IllegalStateException("Wartung oder laufenden Dienst prüfen.");
        }
    }

    /**
     * @param database configured account store
     * @throws IllegalStateException if schema or optional fixed zones cannot be installed
     */
    private static void migrate(Database database) {
        database.migrate();
        if (database.getSettings().getValues().containsKey("JADV_FIXED_ZONES")) ClusterNode.prepare(database,true,PeerKeys::new);
    }

    /**
     * @param database standalone or registry store selected by the operator
     * @throws IllegalStateException if schema, test mode, or initial terminal cannot be verified
     */
    private static void initializeAccounts(Database database) {
        database.verify(false,true);
        TestStore.verifyMode(database);
        new Accounts(database).start();
        database.verify(true);
    }
}
