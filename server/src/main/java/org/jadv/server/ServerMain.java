package org.jadv.server;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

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
            String command=switch (args.length) {
                case 0 -> "";
                case 1 -> switch (args[0]) {
                    case "--migrate","--initialize","--check-ready","--check-config" -> args[0];
                    default -> throw new IllegalArgumentException("Unbekannter Serverbefehl.");
                };
                default -> throw new IllegalArgumentException("Nur einen Serverbefehl angeben.");
            };
            var database=new Database(settings,command.equals("--migrate") || settings.local && command.isEmpty());
            if (command.equals("--check-config")) {
                settings.describe();
                return;
            }
            if (!command.isEmpty() && (!database.configured() || settings.local))
                throw new IllegalArgumentException("JADV_MODE für den Kontodienst angeben.");
            if (command.equals("--migrate") || command.equals("--initialize")) {
                if (!settings.roles.contains(ServerSettings.Role.REGISTRY))
                    throw new IllegalArgumentException("JADV_ROLES benötigt REGISTRY.");
                if (command.equals("--migrate")) {
                    database.migrate();
                    if (settings.values.containsKey("JADV_FIXED_ZONES")) ClusterNode.prepare(database,true);
                }
                else {
                    database.verify(false,true);
                    new Accounts(database).start();
                    database.verify(true);
                }
                System.out.println("JAdventure · "+command+" abgeschlossen");
                return;
            }
            if (settings.mode==ServerSettings.Mode.CLUSTER) {
                if (!settings.roles.contains(ServerSettings.Role.SIMULATION))
                    throw new IllegalStateException("JADV_ROLES benötigt SIMULATION für den festen Zonenbetrieb.");
                ClusterNode.prepare(database,false);
            }
            if (command.equals("--check-ready")) {
                database.verify(true,true);
                System.out.println("JAdventure · Datenbank bereit");
                return;
            }
            settings.configure();
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw new IllegalStateException(failure.getMessage());
        }
        Quarkus.run(args);
    }
}
