package org.jadv.client;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Runs one or two windows and their optional loopback service using only the supplied Java runtime. */
public final class PackagedGame {
    /** Match the reported listener of the owned child process, never an arbitrary service on a port. */
    private static final Pattern SERVER_READY = Pattern.compile("\\[io\\.quarkus\\].*Listening on: http://127\\.0\\.0\\.1:(\\d+)\\b");
    /** JVM options which could redirect package paths or inject user-specific dependencies. */
    private static final List<String> JAVA_OVERRIDES = List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH");
    /** Last visible startup failure for a desktop launch without a terminal, within this profile only. */
    private static final Path ERROR = Path.of(System.getProperty("user.home"), ".jadventure", "package-start.txt");
    /** Optional report produced even by native launchers without a console. */
    private static final String CHECK_OUTPUT = "--check-output=";

    /** Start the verified application image without a source tree or a build tool.
     * @param args normal game arguments, optionally prefixed by --two or --check-package
     */
    public static void main(String[] args) {
        var options = new ArrayList<>(List.of(args));
        boolean check = options.contains("--check-start") || options.contains("--check-package");
        int status = 2;
        try {
            try (var report = checkOutput(options, check)) {
                try {
                    status = run(Bundle.read(), options, report);
                    if (status == Launcher.DISPLAY_UNAVAILABLE) {
                        status = Launcher.WINDOW_ERROR;
                        failure(Launcher.DISPLAY_MESSAGE, report, check);
                    } else if (status != 0) failure("Spielprozess beendet mit Status " + status + ".", report, check);
                } catch (IOException | IllegalArgumentException ex) {
                    failure(ex.getMessage(), report, check);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    status = 130;
                }
                if (report != null && report.checkError()) status = 2;
            }
        } catch (IOException | IllegalArgumentException ex) {
            failure(ex.getMessage(), null, check);
        }
        System.exit(status);
    }

    /** Open an optional new result file for explicit probes, leaving the player's files alone.
     * @param options remove the package probe option before launching game windows
     * @param check whether an explicit probe was requested
     * @return result stream, or null to keep normal terminal behavior
     * @throws IOException if the result file already exists or is inaccessible
     */
    private static PrintStream checkOutput(List<String> options, boolean check) throws IOException {
        var output = options.stream().filter(option -> option.startsWith(CHECK_OUTPUT)).toList();
        if (output.isEmpty()) return null;
        if (!check || output.size() != 1 || output.getFirst().length() == CHECK_OUTPUT.length())
            throw new IllegalArgumentException("--check-output=<neue Datei> gehört zu einer Paketprüfung.");
        options.remove(output.getFirst());
        Path path = Path.of(output.getFirst().substring(CHECK_OUTPUT.length())).toAbsolutePath();
        return new PrintStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW), true, StandardCharsets.UTF_8);
    }

    /** List one installation after validating its locked payload and launch runtime.
     * @param app directory containing the application jars
     * @param java executable from the image's own runtime
     * @param target platform and architecture declared by the builder
     * @param classpath verified client jar and explicit dependency names
     */
    private record Bundle(Path app, Path java, String target, String classpath) {
        /** @return image resolved from this class's owning jar rather than the working directory
         * @throws IOException for an incomplete, altered or incompatible image */
        static Bundle read() throws IOException {
            final Path jar;
            try {
                jar = Path.of(PackagedGame.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            } catch (URISyntaxException invalid) {
                throw new IOException("Ungültiger Paketpfad.", invalid);
            }
            var app = jar.getParent();
            var settings = new Properties();
            try (var in = Files.newInputStream(app.resolve("game-image.properties"))) {
                settings.load(in);
            } catch (IOException missing) {
                throw new IOException("Paketangaben fehlen. Das vollständige Spielarchiv entpacken.", missing);
            }
            String target = settings.getProperty("target", "");
            if (!target.equals(platform())) throw new IOException("Spielpaket für " + target + ", Java-Laufzeit für " + platform() + ". Passendes Archiv verwenden.");
            if (Runtime.version().feature() != 25 || !"Temurin-25.0.5.1+2".equals(System.getProperty("java.vendor.version")))
                throw new IOException("Die geprüfte Java-Laufzeit aus dem Spielpaket fehlt.");
            Path runtime = app.getParent().resolve(target.equals("macos-arm64") ? "runtime/Contents/Home" : "runtime");
            Path home = Path.of(System.getProperty("java.home")).toRealPath();
            if (!Files.isDirectory(runtime) || !home.equals(runtime.toRealPath()))
                throw new IOException("Das Spielpaket muss mit seiner eigenen Java-Laufzeit gestartet werden.");
            Path java = home.resolve(target.startsWith("windows") ? "bin/java.exe" : "bin/java");
            if (!Files.isRegularFile(java) || !Files.isExecutable(java)) throw new IOException("Paketlaufzeit fehlt: " + java.getFileName());
            var jars = verifyPayload(app);
            if (jars.isEmpty()) throw new IOException("Spielbibliotheken fehlen.");
            jars.addFirst(jar);
            if (jars.stream().anyMatch(file -> file.toString().contains(File.pathSeparator)))
                throw new IOException("Spielverzeichnis enthält das Java-Pfadtrennzeichen " + File.pathSeparator + ".");
            return new Bundle(app, java, target, jars.stream().map(Path::toString)
                    .collect(Collectors.joining(File.pathSeparator)));
        }
    }

    /** Determine the platform of the running packaged Java binary.
     * @return the supported target identifier, or the reported OS and architecture
     */
    private static String platform() {
        String os = System.getProperty("os.name", ""), arch = System.getProperty("os.arch", "");
        if (os.startsWith("Mac") && "aarch64".equals(arch)) return "macos-arm64";
        if (("amd64".equals(arch) || "x86_64".equals(arch))) {
            if (os.startsWith("Windows")) return "windows-x64";
            if (os.startsWith("Linux")) return "linux-x64";
        }
        return os + " / " + arch;
    }

    /** Check every staged jar, example and notice before any native library is loaded.
     * @param app verified bundle root
     * @return the ordered approved client classpath libraries
     * @throws IOException if a required input is missing, redirected or altered
     */
    private static List<Path> verifyPayload(Path app) throws IOException {
        var root = app.toRealPath();
        var list = root.resolve("payload.sha256");
        if (!Files.isRegularFile(list)) throw new IOException("Dateiliste des Spielpakets fehlt.");
        var jars = new ArrayList<Path>();
        for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
            int split = line.indexOf("  ");
            if (split != 64) throw new IOException("Ungültige Dateiliste des Spielpakets.");
            String name = line.substring(split + 2);
            Path file = root.resolve(name).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file) || !file.toRealPath().equals(file))
                throw new IOException("Datei im Spielpaket fehlt: " + name);
            if (!line.substring(0, split).equals(digest(file))) throw new IOException("Datei im Spielpaket verändert: " + name);
            if (name.startsWith("lib/") && name.endsWith(".jar")) jars.add(file);
        }
        return jars;
    }

    /** @param file required image payload
     * @return SHA-256 digest of its bytes
     * @throws IOException on an unreadable file */
    private static String digest(Path file) throws IOException {
        try (var in = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException brokenJava) {
            throw new IOException("Prüfsummenfunktion fehlt in der Spiel-Laufzeit.", brokenJava);
        }
    }

    /** Start and supervise only children belonging to this launch.
     * @param bundle checked application image
     * @param args validated options handled by the ordinary game menu
     * @param report optional console-independent probe output
     * @return resulting game exit code
     * @throws IOException on startup or process supervision failure
     * @throws InterruptedException on shutdown
     */
    private static int run(Bundle bundle, List<String> args, PrintStream report) throws IOException, InterruptedException {
        PrintStream output = report == null ? System.out : report;
        if (args.equals(List.of("--check-package"))) {
            output.println("PACKAGE_OK " + bundle.target());
            return 0;
        }
        boolean paired = !args.isEmpty() && args.getFirst().equals("--two");
        var options = new ArrayList<>(paired ? args.subList(1, args.size()) : args);
        String example = "";
        if (paired && options.size() == 1 && List.of("--example=nachschub", "--example=frei", "--example=gesperrt").contains(options.getFirst()))
            example = options.removeFirst().substring("--example=".length());
        boolean check = options.contains("--check-start");
        boolean local = options.stream().noneMatch(option -> option.startsWith("--server="))
                && (!check || paired || options.contains("--meadow"));
        try (var children = new PackageProcesses()) {
            Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(children::close));
            var logs = new ArrayList<Path>();
            try {
                var directory = children.directory();
                var windows = new ArrayList<Process>();
                for (String player : paired ? List.of("Robin", "Mira") : List.of("")) {
                    var builder = window(bundle, directory, options, player, local, check);
                    if (report != null) {
                        builder.command().addAll(1, List.of("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"));
                        Path log = builder.directory().toPath().resolve("game.log");
                        builder.redirectErrorStream(true).redirectOutput(log.toFile());
                        logs.add(log);
                    }
                    windows.add(children.start(builder));
                }
                return supervise(bundle, children, windows, directory, local, check, example, output);
            } finally {
                for (Path log : logs) if (Files.isRegularFile(log)) Files.copy(log, output);
            }
        }
    }

    /** Create the same game command as the development launcher, with this runtime and isolated natives.
     * @param bundle checked app and runtime
     * @param directory current launch directory
     * @param options original game command line
     * @param player paired selection or empty for a menu start
     * @param local whether a loopback service may be requested
     * @param check whether to isolate profile files for the explicit probe
     * @return unstarted JVM process builder
     * @throws IOException if the private work directory cannot be created
     */
    private static ProcessBuilder window(Bundle bundle, Path directory, List<String> options,
                                         String player, boolean local, boolean check) throws IOException {
        Path work = Files.createDirectory(directory.resolve(player.isEmpty() ? "game" : player));
        var cmd = new ArrayList<>(List.of(bundle.java().toString(), "--enable-native-access=ALL-UNNAMED",
                "-D" + Launcher.PACKAGE_CHILD + "=true", "-Djava.awt.headless=true", "-Dorg.lwjgl.system.allocator=system", "-Djava.io.tmpdir=" + work,
                "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + work));
        if (bundle.target().equals("macos-arm64")) cmd.add("-XstartOnFirstThread");
        if (local) cmd.add("-Djadventure.demo.directory=" + directory);
        if (!player.isEmpty()) cmd.add("-Djadventure.pair.directory=" + directory);
        if (check) {
            cmd.addAll(List.of("-Duser.home=" + work, "-Djadventure.check.home=" + work));
            if (local) cmd.add("-Djadventure.check.liveLocal=true");
        }
        cmd.addAll(List.of("-cp", bundle.classpath(), "org.jadv.client.Launcher"));
        if (!player.isEmpty()) cmd.addAll(List.of("--meadow", "--player=" + player, "--pair=true"));
        cmd.addAll(options);
        var builder = new ProcessBuilder(cmd).directory(work.toFile()).inheritIO();
        windowEnvironment(builder.environment(), bundle.target());
        return builder;
    }

    /** Configure the packaged game child, preserving an explicit SDL backend choice.
     * @param environment child process variables
     * @param target checked package target
     */
    static void windowEnvironment(Map<String, String> environment, String target) {
        JAVA_OVERRIDES.forEach(environment::remove);
        if ("linux-x64".equals(target)) environment.putIfAbsent("SDL_VIDEO_DRIVER", "x11,wayland");
    }

    /** Start a private server on demand and keep it owned until all windows exit.
     * @param bundle checked app and runtime
     * @param children owned process group
     * @param windows actual game processes
     * @param directory launch directory and handshake location
     * @param local whether this launch can request its own server
     * @param check whether all data must stay inside the disposable work directory
     * @param example selected disposable demonstration or empty for the regular meadow
     * @param output terminal or explicit result file
     * @return first unsuccessful exit code, otherwise zero
     * @throws IOException when the owned local service cannot start
     * @throws InterruptedException on shutdown
     */
    private static int supervise(Bundle bundle, PackageProcesses children, List<Process> windows,
                                 Path directory, boolean local, boolean check, String example,
                                 PrintStream output) throws IOException, InterruptedException {
        Process server = null;
        boolean ready = false;
        long deadline = 0;
        Path log = directory.resolve("server.log");
        while (true) {
            int running = 0;
            for (Process window : windows) {
                if (window.isAlive()) running++;
                else if (window.exitValue() != 0) return window.exitValue();
            }
            if (running == 0) return 0;
            if (local && server == null && Files.isRegularFile(directory.resolve("request"))) {
                server = children.start(server(bundle, directory, log, check, example));
                deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            }
            if (server != null && !server.isAlive()) {
                writeReply(directory.resolve("failed"), "Lokale Wiese beendet. Spielstand und Port prüfen.");
                throw new IOException("Lokaler Spielserver beendet (Status " + server.exitValue()
                        + "). Spielstand und Port prüfen.");
            }
            if (server != null && !ready && Files.isRegularFile(log)) {
                // Match the ASCII address even if the child has only written part of its last line.
                var match = SERVER_READY.matcher(Files.readString(log, StandardCharsets.ISO_8859_1));
                if (match.find()) {
                    var url = "ws://127.0.0.1:" + match.group(1);
                    writeReply(directory.resolve("ready"), url);
                    if (check) output.println("PACKAGE_DEMO_READY");
                    ready = true;
                } else if (System.nanoTime() - deadline >= 0) {
                    writeReply(directory.resolve("failed"), "Wiese konnte nicht starten. Zeitlimit überschritten.");
                    throw new IOException("Lokaler Spielserver hat seine Adresse nicht bestätigt.");
                }
            }
            TimeUnit.MILLISECONDS.sleep(60);
        }
    }

    /** Publish a complete handshake result with one atomic rename.
     * @param path destination in the private launch directory
     * @param text local endpoint or safe diagnostic
     * @throws IOException on a failed publication
     */
    private static void writeReply(Path path, String text) throws IOException {
        var temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temporary, text);
        Files.move(temporary, path, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    /** Start the packaged server in DEMO mode without inheriting account settings.
     * @param bundle checked app and runtime
     * @param directory private launch directory
     * @param log destination for owned process readiness
     * @param check choose a disposable save for the explicit probe
     * @param example selected disposable demonstration or empty for the regular meadow
     * @return unstarted owned loopback service
     * @throws IOException if the persistent game profile is inaccessible
     */
    private static ProcessBuilder server(Bundle bundle, Path directory, Path log, boolean check, String example) throws IOException {
        String externalSave = System.getenv("JADV_SAVE");
        Path save = check || !example.isEmpty() ? directory.resolve("save") : externalSave == null || externalSave.isBlank()
                ? ERROR.getParent().resolve("meadow") : Path.of(externalSave).toAbsolutePath();
        String externalPort = System.getenv("JADV_PORT");
        String port = check || externalPort == null || externalPort.isBlank() ? "0" : externalPort;
        if (!port.matches("[0-9]{1,5}") || Integer.parseInt(port) > 65535) throw new IOException("Ungültiger JADV_PORT.");
        Files.createDirectories(save);
        var command = List.of(bundle.java().toString(), "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-Dquarkus.console.color=false", "-Dquarkus.http.host=127.0.0.1",
                "-Dquarkus.http.port=" + port, "-Djadv.save=" + save,
                "-jar", bundle.app().resolve("demo/quarkus-run.jar").toString());
        var builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        var env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("JADV_") || key.startsWith("QUARKUS_") || JAVA_OVERRIDES.contains(key));
        env.put("JADV_MODE", "DEMO");
        env.put("JADV_SAVE", save.toString());
        env.put("JADV_PORT", port);
        if (example.equals("nachschub")) env.put("JADV_SPAWNS", bundle.app().resolve("examples/spawns.json").toString());
        else if (!example.isEmpty()) {
            env.put("JADV_WORLD", bundle.app().resolve("examples/muehlenweg.json").toString());
            env.put("JADV_LEVEL", example);
        }
        return builder;
    }

    /** Leave a diagnostic for an app opened directly by the system shell.
     * @param message local launch failure without credentials
     * @param report optional console-independent result stream
     * @param check whether the ordinary profile must remain untouched
     */
    private static void failure(String message, PrintStream report, boolean check) {
        String text = message == null || message.isBlank() ? "Spielpaket konnte nicht starten." : message;
        (report == null ? System.err : report).println(text);
        if (check) return;
        try {
            Files.createDirectories(ERROR.getParent());
            Files.writeString(ERROR, text + System.lineSeparator());
        } catch (IOException unavailable) { System.err.println("Keine lokale Startdiagnose gespeichert."); }
    }
}
