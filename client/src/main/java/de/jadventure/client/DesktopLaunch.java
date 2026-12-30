package de.jadventure.client;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Start the account desktop or a disposable local meadow from an unpacked application image.
 *
 * <p>The shell launchers supply the image directory. This launcher uses its own
 * {@code java.home} for every child, so the image provides the same runtime for the
 * desktop and the local loopback server. A double start creates one private server
 * and two clients with separate temporary directories. The two windows may close
 * independently. Closing both, interrupting the launcher or encountering a fatal
 * child error ends the local server and cleans up the temporary data.</p>
 */
public final class DesktopLaunch {
    /** IPv4 loopback address required by both local game transports. */
    private static final String LOOPBACK = "127.0.0.1";
    /** Default end point for an independently started account server. */
    private static final String ACCOUNT_PORT = "8790";
    /** Maximum time for the disposable server to start listening. */
    private static final long SERVER_WAIT = Duration.ofSeconds(25).toNanos();
    /** macOS requires the graphical Java entry point to start on its first thread. */
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    /** Windows images contain the executable with a filename extension. */
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    /** The process entry point creates one launch at a time. */
    private DesktopLaunch() { }

    /**
     * Start the selected image workflow and return the child's exit status to the launcher.
     * @param args image directory followed by {@code --account [PORT [PROFILE]]},
     *             {@code --account-tls HOST PORT CERTIFICATE [PROFILE]},
     *             {@code --meadow}, {@code --check} or {@code --version}
     */
    public static void main(String[] args) {
        if (args.length == 0) {
            System.err.println("An unpacked desktop image directory is required.");
            System.exit(2);
        }
        Path image = Path.of(args[0]).toAbsolutePath().normalize();
        String[] options = Arrays.copyOfRange(args, 1, args.length);
        try {
            int status = run(image, options);
            if (status != 0) {
                System.exit(status);
            }
        } catch (IllegalArgumentException | IOException failure) {
            System.err.println(failure.getMessage());
            System.exit(2);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            System.exit(130);
        }
    }

    /**
     * Dispatch the packaged entry point using an isolated temporary process scope.
     * @param image resolved image directory
     * @param args requested mode and arguments
     * @return the exit status of the selected workflow
     * @throws IOException if a temporary directory, server or client cannot start
     * @throws InterruptedException if waiting for a child or server was interrupted
     */
    private static int run(Path image, String[] args) throws IOException, InterruptedException {
        List<String> options = args.length == 0 ? List.of("--account") : List.of(args);
        if (options.equals(List.of("--version"))) {
            System.out.printf("JAdventure V2 · %s %s · %s%n", System.getProperty("java.vendor"),
                    Runtime.version(), System.getProperty("java.home"));
            return 0;
        }
        try (Launch launch = new Launch(image)) {
            return switch (options.getFirst()) {
                case "--account" -> launch.window(account(options), "account").waitFor();
                case "--account-tls" -> launch.window(securedAccount(options), "account-tls").waitFor();
                case "--meadow" -> options.size() == 1 ? launch.meadow()
                        : launch.window(options, "meadow-client").waitFor();
                case "--check" -> launch.window(options, "preview").waitFor();
                default -> throw new IllegalArgumentException("Use --account, --account-tls, --meadow, --check or --version.");
            };
        }
    }

    /**
     * Resolve the local server port and profile before starting the account window.
     * @param options account mode and optional user-supplied values
     * @return arguments for the native account desktop
     */
    private static List<String> account(List<String> options) {
        String port = options.size() > 1 ? options.get(1) : ACCOUNT_PORT;
        if (options.size() > 3 || DesktopPreferences.port(port) == 0) {
            throw new IllegalArgumentException("Use --account [PORT [PROFILE]] with a valid local port.");
        }
        String configured = System.getenv("JADV_DESKTOP_PREFERENCES");
        Path profile = options.size() == 3 ? Path.of(options.get(2)) : configured == null || configured.isBlank()
                ? Path.of(System.getProperty("user.home"), ".config", "jadventure-v2", "desktop.properties")
                : Path.of(configured);
        return List.of("--account", port, profile.toAbsolutePath().toString());
    }

    /**
     * Hand the exact selected address and certificate path to the native account process.
     * @param options secure account mode with local host, port, certificate and optional preference path
     * @return arguments with resolved input and profile paths
     * @throws IllegalArgumentException if the protected account profile is incomplete
     */
    private static List<String> securedAccount(List<String> options) {
        if (options.size() < 4 || options.size() > 5 || DesktopPreferences.port(options.get(2)) == 0) {
            throw new IllegalArgumentException("Use --account-tls HOST PORT CERTIFICATE [PROFILE].");
        }
        Path profile = options.size() == 5 ? Path.of(options.get(4))
                : Path.of(System.getProperty("user.home"), ".config", "jadventure-v2", "desktop-tls.properties");
        return List.of("--account-tls", options.get(1), options.get(2), Path.of(options.get(3)).toAbsolutePath().toString(),
                profile.toAbsolutePath().toString());
    }

    /**
     * Own the child processes and temporary files for a single image invocation.
     * Keep account presentation preferences outside this scope so they persist between launches.
     */
    private static final class Launch implements AutoCloseable {
        /** Unpacked image including the client archives and server. */
        private final Path image;
        /** The executable of the image runtime running this launcher. */
        private final Path java = Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java");
        /** Disposable server saves, client homes and native library extraction destinations. */
        private final Path work = Files.createTempDirectory("jadventure-desktop-");
        /** Children that must stop before their temporary files are removed. */
        private final List<Process> children = new ArrayList<>();
        /** Apply the same cleanup to interruption and user termination. */
        private final Thread shutdown;
        /** Whether cleanup has already started. */
        private boolean closed;

        /**
         * Install a process scope and its shutdown hook.
         * @param image unpacked image directory
         * @throws IOException if no temporary directory can be created
         */
        private Launch(Path image) throws IOException {
            this.image = image;
            shutdown = new Thread(this::finish, "jadventure-desktop-cleanup");
            Runtime.getRuntime().addShutdownHook(shutdown);
        }

        /**
         * Start a window using the image's runtime and a private extraction directory.
         * @param options arguments for {@link PreviewClient#main(String[])}
         * @param profile temporary directory label for this process
         * @return running client
         * @throws IOException if an image component or client cannot start
         */
        private Process window(List<String> options, String profile) throws IOException {
            Path home = Files.createDirectory(work.resolve(profile));
            var command = new ArrayList<String>();
            if (MAC) {
                command.add("-XstartOnFirstThread");
            }
            command.addAll(List.of("--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true",
                    "-Dorg.lwjgl.system.allocator=system", "-Duser.home=" + home, "-Djava.io.tmpdir=" + home,
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + home,
                    "-cp", image.resolve("app") + File.separator + "*", PreviewClient.class.getName()));
            command.addAll(options);
            return start(command, home);
        }

        /**
         * Run two desktop profiles against one temporary loopback world.
         * @return zero when both windows close normally or the first fatal client status
         * @throws IOException if no port or bundled server is available
         * @throws InterruptedException if waiting for a child or server was interrupted
         */
        private int meadow() throws IOException, InterruptedException {
            int port;
            try (var reserve = new ServerSocket()) {
                reserve.bind(new InetSocketAddress(LOOPBACK, 0));
                port = reserve.getLocalPort();
            }
            Path snapshots = Files.createDirectory(work.resolve("snapshots"));
            Process server = start(List.of("-Dquarkus.http.host=" + LOOPBACK, "-Dquarkus.http.port=" + port,
                    "-Djadventure.v2.meadow.enabled=true", "-Djadventure.v2.persistence.directory=" + snapshots,
                    "-jar", image.resolve("server/quarkus-run.jar").toString()), work);
            awaitServer(server, port);
            var robin = window(List.of("--meadow", "Robin", Integer.toString(port)), "Robin");
            var mira = window(List.of("--meadow", "Mira", Integer.toString(port)), "Mira");
            while (server.isAlive() && (robin.isAlive() || mira.isAlive())) {
                for (Process client : List.of(robin, mira)) {
                    if (!client.isAlive() && client.exitValue() != 0) {
                        return client.exitValue();
                    }
                }
                Thread.sleep(100);
            }
            if (!server.isAlive()) {
                throw new IOException("The local meadow server stopped while its windows were active.");
            }
            return robin.exitValue() == 0 ? mira.exitValue() : robin.exitValue();
        }

        /**
         * Wait for the local server's listener within the startup budget.
         * @param server exact child that owns the test world
         * @param port fresh IPv4 loopback port
         * @throws IOException if the server exits or never listens
         * @throws InterruptedException if the startup wait was interrupted
         */
        private void awaitServer(Process server, int port) throws IOException, InterruptedException {
            long deadline = System.nanoTime() + SERVER_WAIT;
            while (server.isAlive() && System.nanoTime() - deadline < 0) {
                try (var probe = new Socket()) {
                    probe.connect(new InetSocketAddress(LOOPBACK, port), 150);
                    return;
                } catch (IOException waiting) {
                    Thread.sleep(40);
                }
            }
            throw new IOException("The local meadow server did not start on IPv4 loopback.");
        }

        /**
         * Register each process before allowing the shutdown hook to clean up.
         * @param arguments Java command arguments
         * @param directory current directory for the process
         * @return running child
         * @throws IOException if the process group is closing or Java cannot start
         */
        private synchronized Process start(List<String> arguments, Path directory) throws IOException {
            if (closed) {
                throw new IOException("The desktop image is closing.");
            }
            var command = new ArrayList<String>();
            command.add(java.toString());
            command.addAll(arguments);
            Process child = new ProcessBuilder(command).directory(directory.toFile()).inheritIO().start();
            children.add(child);
            return child;
        }

        /** Stop the children before removing their temporary directories, at most once. */
        private synchronized void finish() {
            if (closed) {
                return;
            }
            closed = true;
            children.stream().filter(Process::isAlive).forEach(Process::destroy);
            for (Process child : children) {
                try {
                    if (!child.waitFor(4, TimeUnit.SECONDS)) {
                        child.destroyForcibly().waitFor();
                    }
                } catch (InterruptedException stopped) {
                    child.destroyForcibly();
                    Thread.currentThread().interrupt();
                }
            }
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            } catch (IOException failure) {
                System.err.println("Could not clean the temporary desktop profile: " + failure.getMessage());
            }
        }

        /** {@inheritDoc} */
        @Override
        public void close() {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdown);
            } catch (IllegalStateException shuttingDown) {
                // The registered hook owns cleanup during JVM shutdown.
            }
            finish();
        }
    }
}
