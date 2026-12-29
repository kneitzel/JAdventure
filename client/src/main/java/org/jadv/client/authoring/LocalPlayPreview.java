package org.jadv.client.authoring;

import de.jadventure.world.content.authoring.WorldDocuments;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;

/** Owns one disposable authoring exercise, including both loopback processes and all their files. */
public final class LocalPlayPreview implements AutoCloseable {
    enum Gear { STARTER, UNARMED, EMPTY }
    record Setup(UUID level,Point point,String race,Vocation vocation,int rank,Gear gear) {
        Setup {
            if (level==null || point==null || !Double.isFinite(point.x()) || !Double.isFinite(point.y())
                    || !Set.of("human","orc").contains(race) || vocation==null || rank<1 || rank>50 || gear==null)
                throw new IllegalArgumentException("Ort, Volk, Klasse, Ausrüstung und Stufe 1–50 wählen.");
        }
    }
    public record Status(String text,boolean running) {}

    private static final Pattern LISTENER=Pattern.compile("\\[io\\.quarkus\\].*Listening on: http://127\\.0\\.0\\.1:(\\d+)\\b");
    private static final List<String> ENVIRONMENT=List.of("PATH","LANG","LC_ALL","DISPLAY","WAYLAND_DISPLAY","XDG_RUNTIME_DIR",
            "XAUTHORITY","DBUS_SESSION_BUS_ADDRESS","SystemRoot","WINDIR","TEMP","TMP");
    private static final int TIMEOUT=60;
    private volatile Status status=new Status("",false);
    /** Game entry point selected by the editor at startup. */
    private final Class<?> launcher;

    /** @param launcher game entry point for the isolated process */
    LocalPlayPreview(Class<?> launcher) {
        this.launcher = launcher;
    }

    private Thread worker;
    private Process child;
    private Process service;

    Status status() { return status; }

    /** The checked draft is copied before allowing another editor input to change its snapshot. */
    synchronized void start(WorldDocuments documents,Setup setup,Map<String,String> approvals) throws IOException {
        if (worker!=null) throw new IOException("Eine Spielprobe läuft bereits.");
        Path server=Path.of(System.getProperty("jadventure.editor.server","server/target/quarkus-app/quarkus-run.jar"))
                .toAbsolutePath().normalize();
        if (!Files.isRegularFile(server)) throw new IOException("Server fehlt. Zuerst ./mvnw -pl server -am -DskipTests package ausführen.");
        Path root=temporary();
        try {
            documents.copyTo(root.resolve("draft"));
            if (!approvals.isEmpty()) Files.write(root.resolve("approved-media.json"),Game.JSON.writeValueAsBytes(approvals));
        } catch (IOException | RuntimeException error) {
            delete(root);
            throw error;
        }
        status=new Status("Testkonten für die Spielprobe werden vorbereitet …",true);
        worker=Thread.ofPlatform().daemon().name("JAdventure Weltprobe").start(()->run(root,server,setup));
    }

    private void run(Path root,Path jar,Setup setup) {
        String result="Spielprobe beendet. Der Entwurf bleibt geöffnet.";
        try {
            Path store=Files.createDirectory(root.resolve("store"));
            Path clientHome=Files.createDirectory(root.resolve("client"));
            Path setupFile=root.resolve("scene.json");
            var data=Game.JSON.createObjectNode().put("level",setup.level().toString()).put("x",setup.point().x())
                    .put("y",setup.point().y()).put("race",setup.race()).put("vocation",setup.vocation().key())
                    .put("rank",setup.rank()).put("gear",setup.gear().name());
            Files.write(setupFile,Game.JSON.writeValueAsBytes(data));
            command(store,jar,"--prepare-local-test="+store,"Testkonten konnten nicht vorbereitet werden.");
            status=new Status("Die Entwurfskopie wird geprüft und geladen …",true);
            command(store,jar,"--import-world="+root.resolve("draft"),"Der Entwurf ist nicht spielbar.");
            status=new Status("Startpunkt und Ausgangsfigur werden geprüft …",true);
            command(store,jar,"--prepare-world-preview="+setupFile,"Die Ausgangsfigur kann hier nicht starten.");
            status=new Status("Örtlicher Spielserver wird gestartet …",true);
            Path serverLog=store.resolve("server.log");
            var backend=launch(server(store,jar).redirectErrorStream(true).redirectOutput(serverLog.toFile()),true);
            int port=awaitPort(backend,serverLog);
            status=new Status("Spielfenster wartet auf den örtlichen Spieleintritt …",true);
            Path clientLog=clientHome.resolve("client.log");
            var desktop=launch(client(clientHome,store.resolve("access.json"),port)
                    .redirectErrorStream(true).redirectOutput(clientLog.toFile()),false);
            awaitEntry(desktop,backend,clientLog);
            status=new Status("Spielprobe geöffnet. Das Spielfenster schließen, um zum Entwurf zurückzukehren.",true);
            while (!desktop.waitFor(250,TimeUnit.MILLISECONDS)) {
                if (!backend.isAlive()) throw failure("Der örtliche Spielserver wurde beendet.",serverLog);
            }
            if (desktop.exitValue()!=0) throw failure("Das Probefenster wurde beendet.",clientLog);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException error) {
            result=error.getMessage()==null?"Spielprobe konnte nicht gestartet werden.":error.getMessage();
        } finally {
            // Process termination and scratch cleanup must also work after cancellation.
            boolean interrupted=Thread.interrupted();
            synchronized (this) {
                stop(child);
                stop(service);
                child=null;
                service=null;
                delete(root);
                status=new Status(result,false);
                worker=null;
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private void command(Path store,Path jar,String option,String message) throws IOException,InterruptedException {
        Path output=store.resolveSibling("prepare.log");
        var builder=server(store,jar);
        builder.command().add(option);
        // LocalTestSetup requires the store to be empty while creating the test accounts.
        var process=launch(builder.redirectErrorStream(true).redirectOutput(output.toFile()),false);
        if (!process.waitFor(TIMEOUT,TimeUnit.SECONDS)) throw new IOException(message+" Zeitlimit erreicht.");
        if (process.exitValue()!=0) throw failure(message,output);
    }

    private synchronized Process launch(ProcessBuilder builder,boolean server) throws IOException,InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        var process=builder.start();
        if (server) service=process;
        else child=process;
        return process;
    }

    private static ProcessBuilder server(Path store,Path jar) {
        var builder=process(store,List.of(java(),"-Duser.home="+store,"-Dquarkus.http.host=127.0.0.1","-jar",jar.toString()));
        var env=builder.environment();
        env.put("JADV_MODE","STANDALONE");
        env.put("JADV_LOCAL_TEST","1");
        env.put("JADV_DB_PROFILE","h2");
        env.put("JADV_DB_PATH",store.resolve("world").toString());
        env.put("JADV_ACCOUNT_LEVEL","jadventure");
        env.put("JADV_PORT","0");
        env.put("JADV_WEB_HOST","127.0.0.1");
        env.put("JADV_WEB_PORT","0");
        Path approvals=store.resolveSibling("approved-media.json");
        if (Files.isRegularFile(approvals)) env.put("JADV_WORLD_MEDIA_APPROVALS",approvals.toString());
        return builder;
    }

    private ProcessBuilder client(Path home,Path access,int port) {
        var args=new ArrayList<>(List.of(java(),"-Duser.home="+home,"--enable-native-access=ALL-UNNAMED",
                "-Djava.awt.headless=true","-Dorg.lwjgl.system.allocator=system","-Djava.io.tmpdir="+home,
                "-Dorg.lwjgl.system.SharedLibraryExtractPath="+home));
        if (System.getProperty("os.name","").startsWith("Mac")) args.add("-XstartOnFirstThread");
        String[] parts=System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator),-1);
        var paths=new ArrayList<String>();
        for (String part:parts) paths.add(Path.of(part).toAbsolutePath().normalize().toString());
        args.addAll(List.of("-cp",String.join(File.pathSeparator,paths),launcher.getName(),
                "--server=ws://127.0.0.1:"+port,"--editor-preview="+access));
        return process(home,args);
    }

    private static ProcessBuilder process(Path directory,List<String> args) {
        var builder=new ProcessBuilder(new ArrayList<>(args)).directory(directory.toFile());
        builder.environment().keySet().removeIf(key->!ENVIRONMENT.contains(key));
        builder.environment().put("HOME",directory.toString());
        return builder;
    }

    private static String java() {
        boolean windows=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");
        return Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString();
    }

    private static int awaitPort(Process child,Path log) throws IOException,InterruptedException {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(TIMEOUT);
        while (child.isAlive() && System.nanoTime()<until) {
            if (Files.isRegularFile(log)) {
                var match=LISTENER.matcher(Files.readString(log));
                if (match.find()) return Integer.parseInt(match.group(1));
            }
            Thread.sleep(100);
        }
        throw failure("Örtlicher Spielserver konnte nicht starten.",log);
    }

    private static void awaitEntry(Process client,Process server,Path log) throws IOException,InterruptedException {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(TIMEOUT);
        while (client.isAlive() && server.isAlive() && System.nanoTime()<until) {
            try (var lines=Files.lines(log)) {
                if (lines.anyMatch("WORLD_PREVIEW entered"::equals)) return;
            }
            Thread.sleep(100);
        }
        throw failure("Spielansicht der örtlichen Probe konnte nicht geöffnet werden.",log);
    }

    private static IOException failure(String fallback,Path log) {
        try (var lines=Files.lines(log)) {
            var reason=lines.map(String::strip).filter(line->line.length()<=300)
                    .filter(line->line.contains("Exception: ") || line.startsWith("WORLD_PREVIEW_ERROR "))
                    .map(line->line.contains("Exception: ")?line.substring(line.indexOf("Exception: ")+11)
                            :line.substring("WORLD_PREVIEW_ERROR ".length()))
                    .filter(line->!line.isBlank() && !line.contains("password") && !line.contains("access.json"))
                    .reduce((first,last)->last).orElse("");
            if (!reason.isBlank()) return new IOException(fallback+" "+reason);
        } catch (IOException unavailable) { /* Use the contextual diagnosis. */ }
        return new IOException(fallback);
    }

    private static Path temporary() throws IOException {
        if (File.separatorChar=='/') return Files.createTempDirectory("jadv-preview-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        return Files.createTempDirectory("jadv-preview-");
    }

    private static void stop(Process process) {
        if (process==null || !process.isAlive()) return;
        process.destroy();
        try {
            if (process.waitFor(2,TimeUnit.SECONDS)) return;
            process.destroyForcibly();
            process.waitFor(2,TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private static void delete(Path root) {
        try (var paths=Files.walk(root)) {
            for (var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException unavailable) { /* The private temporary directory remains owned by this user. */ }
    }

    synchronized void cancel() {
        if (worker!=null) worker.interrupt();
    }

    @Override public void close() {
        Thread active;
        synchronized (this) {
            active=worker;
            cancel();
        }
        if (active!=null) {
            try { active.join(TimeUnit.SECONDS.toMillis(12)); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }
    }
}
